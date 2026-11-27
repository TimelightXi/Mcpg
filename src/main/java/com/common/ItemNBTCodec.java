package com.common;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * 统一 NBT 物品编解码标准 v2（ItemNBTCodec）
 *
 * 以 GiftPack 的 EnhancedNBTManager 为基准统一全工程序列化：
 *   编码主路径 : item.serialize() -> BukkitObjectOutputStream -> URL安全 Base64
 *   编码兜底   : YamlConfiguration 文本 -> 标准 Base64
 *   编码失败   : 返回 null（绝不伪造物品，不再返回石头）
 *
 * 解码兼容全部历史格式（按序尝试）：
 *   1. "basic:材质:数量"                          （GiftPack 旧兜底格式）
 *   2. Base64 -> Bukkit 二进制对象流               （Advancedshop / GiftPack 主格式）
 *   3. Base64 -> YAML 文本                        （GiftPack 兜底 / ItemBinder 全部数据）
 *   4. 裸 YAML 文本                               （Advancedshop 旧 extractNBTData 兜底格式）
 *   解码失败返回 null，由调用方决定回退策略。
 *
 * 每个插件打包时需将本类一并打入 jar（si compiler 请包含 com/common/ 目录）。
 */
public final class ItemNBTCodec {

    /** 数据格式版本号，与 GiftPack giftpack_items.nbt_version 对应 */
    public static final int DATA_VERSION = 2;

    private ItemNBTCodec() {
    }

    // ==================== 编码 ====================

    /**
     * 将物品编码为标准字符串。
     * 成功返回规范格式（URL 安全 Base64 的 Bukkit 二进制流），失败返回 null。
     */
    public static String encode(ItemStack item, Logger logger) {
        if (item == null || item.getType() == Material.AIR) {
            return null;
        }

        // 主路径：Bukkit 对象流（二进制紧凑，与 Advancedshop/GiftPack 主格式一致）
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            BukkitObjectOutputStream dataOut = new BukkitObjectOutputStream(out);
            dataOut.writeObject(item.serialize());
            dataOut.close();
            return Base64.getUrlEncoder().encodeToString(out.toByteArray());
        } catch (Exception e) {
            warn(logger, "二进制序列化失败，降级为YAML格式: " + e.getMessage());
        }

        // 兜底：YAML 文本（与 ItemBinder 历史格式、GiftPack 旧兜底一致）
        try {
            YamlConfiguration config = new YamlConfiguration();
            config.set("item", item);
            return Base64.getEncoder().encodeToString(
                    config.saveToString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            warn(logger, "YAML序列化也失败，编码返回null: " + e.getMessage());
        }
        return null;
    }

    // ==================== 解码 ====================

    /**
     * 从字符串还原物品。兼容所有历史格式，失败返回 null（调用方自行回退）。
     */
    @SuppressWarnings("unchecked")
    public static ItemStack decode(String data, Logger logger) {
        if (data == null) {
            return null;
        }
        data = data.trim();
        if (data.isEmpty()) {
            return null;
        }

        // 1. GiftPack 旧 basic: 格式
        if (data.startsWith("basic:")) {
            String[] parts = data.substring(6).split(":");
            if (parts.length >= 1) {
                Material material = Material.matchMaterial(parts[0]);
                if (material != null) {
                    int amount = 1;
                    if (parts.length >= 2) {
                        try {
                            amount = Integer.parseInt(parts[1]);
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    return new ItemStack(material, Math.max(1, amount));
                }
            }
            warn(logger, "basic:格式数据无法解析: " + data);
            return null;
        }

        // 2. Base64 -> Bukkit 二进制对象流
        byte[] binary = tryDecodeBase64(data);
        if (binary != null) {
            try {
                BukkitObjectInputStream in = new BukkitObjectInputStream(new ByteArrayInputStream(binary));
                Object obj = in.readObject();
                in.close();
                if (obj instanceof Map) {
                    ItemStack item = ItemStack.deserialize((Map<String, Object>) obj);
                    if (item != null && item.getType() != Material.AIR) {
                        return item;
                    }
                }
            } catch (Exception ignored) {
                // 不是二进制格式，继续尝试 YAML
            }

            // 3. Base64 -> YAML 文本
            try {
                String yaml = new String(binary, StandardCharsets.UTF_8);
                ItemStack item = fromYaml(yaml);
                if (item != null) {
                    return item;
                }
            } catch (Exception ignored) {
            }
        }

        // 4. 裸 YAML 文本（Advancedshop 旧 extractNBTData 的降级产物）
        if (data.contains("\n") || data.startsWith("item:") || data.startsWith("type:")) {
            try {
                ItemStack item = fromYaml(data);
                if (item != null) {
                    return item;
                }
            } catch (Exception ignored) {
            }
        }

        warn(logger, "NBT数据无法识别为任何已知格式，解码返回null（长度: "
                + data.length() + "）");
        return null;
    }

    // ==================== 验证 ====================

    /**
     * 验证数据能否完整还原为有效物品。
     * 这是入库前的必经检查（取代旧版"只检查Base64长度>10"的弱验证）。
     */
    public static boolean validate(String data, Logger logger) {
        ItemStack item = decode(data, logger);
        if (item == null || item.getType() == Material.AIR) {
            return false;
        }
        return item.getAmount() > 0;
    }

    // ==================== 哈希 ====================

    /**
     * 对编码字符串计算 SHA-256（十六进制）。
     * 用于 ItemBinder 等处的完整性比对，取代不可靠的 item.toString().hashCode()。
     */
    public static String sha256(String data) {
        if (data == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    // ==================== 内部工具 ====================

    /**
     * 三级 Base64 解码：标准 -> URL 安全 -> 清洗非法字符后重试。
     * 清洗是最后手段且会打警告（可能由损坏数据侥幸解码成功）。
     */
    private static byte[] tryDecodeBase64(String data) {
        try {
            return Base64.getDecoder().decode(data);
        } catch (IllegalArgumentException ignored) {
        }
        try {
            return Base64.getUrlDecoder().decode(data);
        } catch (IllegalArgumentException ignored) {
        }
        // 最后手段：清洗后重试（数据可能已损坏，结果不保证可靠）
        try {
            String cleaned = data.replaceAll("[^A-Za-z0-9+/=_-]", "");
            try {
                return Base64.getDecoder().decode(cleaned.replace('-', '+').replace('_', '/'));
            } catch (IllegalArgumentException e2) {
                return Base64.getDecoder().decode(cleaned);
            }
        } catch (IllegalArgumentException e3) {
            return null;
        }
    }

    /**
     * 从 YAML 文本还原物品，兼容两种历史布局：
     *   a) item: ==: ItemStack ...        （config.set("item", item)）
     *   b) type/amount/meta(display-name/lore) （旧 createBasicItemData 扁平格式）
     */
    private static ItemStack fromYaml(String yaml) {
        YamlConfiguration config = new YamlConfiguration();
        try {
            config.loadFromString(yaml);
        } catch (Exception e) {
            return null;
        }

        if (config.contains("item")) {
            ItemStack item = config.getItemStack("item");
            if (item != null && item.getType() != Material.AIR) {
                return item;
            }
        }

        // 传统扁平格式
        String type = config.getString("type");
        if (type != null) {
            Material material = Material.matchMaterial(type);
            if (material != null) {
                int amount = Math.max(1, config.getInt("amount", 1));
                ItemStack item = new ItemStack(material, amount);
                ConfigurationSection meta = config.getConfigurationSection("meta");
                if (meta != null) {
                    ItemMeta im = item.getItemMeta();
                    if (im != null) {
                        String displayName = meta.getString("display-name");
                        if (displayName != null) {
                            im.setDisplayName(displayName);
                        }
                        List<String> lore = meta.getStringList("lore");
                        if (!lore.isEmpty()) {
                            im.setLore(lore);
                        }
                        item.setItemMeta(im);
                    }
                }
                return item;
            }
        }
        return null;
    }

    private static void warn(Logger logger, String message) {
        if (logger != null) {
            logger.warning(message);
        }
    }
}
