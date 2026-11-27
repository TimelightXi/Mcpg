package com.itemlorestats;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * @pluginName ItemLoreStats
 * @author AI Assistant (Based on UIPosts template)
 * @version 1.1
 * @description 物品Lore属性统计插件 – 支持通过Lore标签自动附加属性修饰符，并实时显示统计信息。
 *
 * [command]ils|主命令:支持add/remove/list/reload/help[/command]
 * [Permission]ils.admin|允许使用所有命令[/Permission]
 * [Permission]ils.use|允许查看物品统计信息（ActionBar）[/Permission]
 */
public class ItemLoreStats extends JavaPlugin implements Listener, TabCompleter {

    // ======= 配置与常量 =======
    private static final String CONFIG_FILE = "config.yml";
    // 正则：匹配形如 "攻击力: 10" 或 "Attack: 10.5" 的键值对
    private static final Pattern LORE_PATTERN = Pattern.compile("^([\\w\\u4e00-\\u9fa5]+):\\s*([+-]?\\d+\\.?\\d*)$");

    // 默认支持的属性映射（键 -> Attribute）
    private Map<String, Attribute> attributeMap;
    // 是否启用ActionBar显示
    private boolean actionBarEnabled;
    // 缓存：玩家当前显示的统计信息
    private final Map<UUID, String> lastStatCache = new HashMap<>();

    // 配色常量（仿照UIPosts风格）
    public static final ChatColor CMD_HEADER   = ChatColor.GOLD;
    public static final ChatColor CMD_INFO     = ChatColor.AQUA;
    public static final ChatColor CMD_SUCCESS  = ChatColor.GREEN;
    public static final ChatColor CMD_ERROR    = ChatColor.RED;
    public static final ChatColor CMD_WARN     = ChatColor.YELLOW;
    public static final ChatColor LORE_KEY     = ChatColor.LIGHT_PURPLE;
    public static final ChatColor LORE_VALUE   = ChatColor.WHITE;
    public static final ChatColor ACTIONBAR    = ChatColor.GRAY;

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        PluginCommand cmd = getCommand("ils");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        loadDefaultAttributes();
        loadConfig();
        getLogger().info("ItemLoreStats v1.1 已启用 – 兼容Spigot 1.20.1");
    }

    @Override
    public void onDisable() {
        getLogger().info("ItemLoreStats 已关闭");
    }

    // ======= 配置加载 =======
    private void loadDefaultAttributes() {
        attributeMap = new LinkedHashMap<>();
        // 常用属性映射（可根据需要扩展）
        attributeMap.put("攻击力", Attribute.GENERIC_ATTACK_DAMAGE);
        attributeMap.put("攻击速度", Attribute.GENERIC_ATTACK_SPEED);
        attributeMap.put("移动速度", Attribute.GENERIC_MOVEMENT_SPEED);
        attributeMap.put("最大生命", Attribute.GENERIC_MAX_HEALTH);
        attributeMap.put("护甲", Attribute.GENERIC_ARMOR);
        attributeMap.put("护甲韧性", Attribute.GENERIC_ARMOR_TOUGHNESS);
        attributeMap.put("击退抗性", Attribute.GENERIC_KNOCKBACK_RESISTANCE);
        attributeMap.put("幸运", Attribute.GENERIC_LUCK);
        attributeMap.put("AttackDamage", Attribute.GENERIC_ATTACK_DAMAGE);
        attributeMap.put("MovementSpeed", Attribute.GENERIC_MOVEMENT_SPEED);
        attributeMap.put("MaxHealth", Attribute.GENERIC_MAX_HEALTH);
        attributeMap.put("Armor", Attribute.GENERIC_ARMOR);
    }

    private void loadConfig() {
        saveDefaultConfig();
        reloadConfig();
        actionBarEnabled = getConfig().getBoolean("action-bar.enabled", true);
        // 如果配置中有自定义属性映射，可以覆盖
        if (getConfig().isConfigurationSection("attributes")) {
            for (String key : getConfig().getConfigurationSection("attributes").getKeys(false)) {
                String attrName = getConfig().getString("attributes." + key);
                try {
                    Attribute attr = Attribute.valueOf(attrName);
                    attributeMap.put(key, attr);
                } catch (IllegalArgumentException e) {
                    getLogger().warning("无效的属性名称: " + attrName);
                }
            }
        }
    }

    // ============ 命令与补全 =============
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(CMD_ERROR + "请在游戏内执行此命令。");
            return true;
        }
        Player p = (Player) sender;

        if (!p.hasPermission("ils.admin")) {
            p.sendMessage(CMD_ERROR + "你没有权限 (ils.admin)");
            return true;
        }

        if (args.length == 0) {
            sendHelp(p);
            return true;
        }

        String sub = args[0].toLowerCase();
        switch (sub) {
            case "add":
                if (args.length < 3) {
                    p.sendMessage(CMD_WARN + "用法: /ils add <键> <值>");
                    return true;
                }
                handleAdd(p, args[1], args[2]);
                break;
            case "remove":
                if (args.length < 2) {
                    p.sendMessage(CMD_WARN + "用法: /ils remove <键>");
                    return true;
                }
                handleRemove(p, args[1]);
                break;
            case "list":
                handleList(p);
                break;
            case "reload":
                loadConfig();
                p.sendMessage(CMD_SUCCESS + "配置文件已重载。");
                break;
            case "help":
            default:
                sendHelp(p);
                break;
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> completions = new ArrayList<>();
        if (args.length == 1) {
            completions = Arrays.asList("add", "remove", "list", "reload", "help");
        } else if (args.length == 2 && args[0].equalsIgnoreCase("add")) {
            // 提示可用键
            completions.addAll(attributeMap.keySet());
        } else if (args.length == 2 && args[0].equalsIgnoreCase("remove")) {
            // 从手中物品的lore中提取已有键
            if (sender instanceof Player) {
                Player p = (Player) sender;
                ItemStack item = p.getInventory().getItemInMainHand();
                if (item != null && item.hasItemMeta() && item.getItemMeta().hasLore()) {
                    for (String line : item.getItemMeta().getLore()) {
                        Matcher m = LORE_PATTERN.matcher(ChatColor.stripColor(line));
                        if (m.find()) {
                            completions.add(m.group(1));
                        }
                    }
                }
            }
        }
        return completions.stream().filter(s -> s.toLowerCase().startsWith(args[args.length - 1].toLowerCase())).collect(Collectors.toList());
    }

    // ======= 命令处理 =======
    private void handleAdd(Player p, String key, String valueStr) {
        ItemStack item = p.getInventory().getItemInMainHand();
        if (item == null || item.getType() == Material.AIR) {
            p.sendMessage(CMD_ERROR + "请手持一个物品。");
            return;
        }

        double value;
        try {
            value = Double.parseDouble(valueStr);
        } catch (NumberFormatException e) {
            p.sendMessage(CMD_ERROR + "数值格式错误。");
            return;
        }

        ItemMeta meta = item.getItemMeta();
        List<String> lore = meta.hasLore() ? meta.getLore() : new ArrayList<>();
        // 格式化lore行：颜色 + 键: 值
        String newLine = LORE_KEY + key + ": " + LORE_VALUE + value;
        // 检查是否已存在相同键，如果存在则替换
        boolean replaced = false;
        for (int i = 0; i < lore.size(); i++) {
            String stripped = ChatColor.stripColor(lore.get(i));
            if (stripped.startsWith(key + ":")) {
                lore.set(i, newLine);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            lore.add(newLine);
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        p.sendMessage(CMD_SUCCESS + "已" + (replaced ? "更新" : "添加") + " Lore: " + newLine);
    }

    private void handleRemove(Player p, String key) {
        ItemStack item = p.getInventory().getItemInMainHand();
        if (item == null || item.getType() == Material.AIR) {
            p.sendMessage(CMD_ERROR + "请手持一个物品。");
            return;
        }
        ItemMeta meta = item.getItemMeta();
        if (!meta.hasLore()) {
            p.sendMessage(CMD_WARN + "该物品没有Lore。");
            return;
        }
        List<String> lore = meta.getLore();
        boolean removed = lore.removeIf(line -> {
            String stripped = ChatColor.stripColor(line);
            return stripped.startsWith(key + ":");
        });
        if (removed) {
            meta.setLore(lore);
            item.setItemMeta(meta);
            p.sendMessage(CMD_SUCCESS + "已移除键 '" + key + "' 对应的Lore行。");
        } else {
            p.sendMessage(CMD_WARN + "未找到键 '" + key + "'。");
        }
    }

    private void handleList(Player p) {
        p.sendMessage(CMD_HEADER + "=== 当前支持的属性映射 ===");
        for (Map.Entry<String, Attribute> entry : attributeMap.entrySet()) {
            p.sendMessage(CMD_INFO + entry.getKey() + " -> " + entry.getValue().name());
        }
    }

    private void sendHelp(Player p) {
        p.sendMessage(CMD_HEADER + "[ItemLoreStats 帮助]");
        p.sendMessage(CMD_INFO + "/ils add <键> <值>" + ChatColor.GRAY + " - 给手中物品添加/更新Lore属性行");
        p.sendMessage(CMD_INFO + "/ils remove <键>" + ChatColor.GRAY + " - 移除指定键的Lore行");
        p.sendMessage(CMD_INFO + "/ils list" + ChatColor.GRAY + " - 列出所有支持的属性键");
        p.sendMessage(CMD_INFO + "/ils reload" + ChatColor.GRAY + " - 重载配置文件");
        p.sendMessage(CMD_INFO + "/ils help" + ChatColor.GRAY + " - 显示此帮助");
        p.sendMessage(CMD_WARN + "权限: ils.admin (所有命令) , ils.use (查看统计)");
    }

    // ======= 事件监听：物品切换时更新属性修饰符 & ActionBar =======
    @EventHandler
    public void onPlayerItemHeld(PlayerItemHeldEvent event) {
        updatePlayerStats(event.getPlayer());
    }

    @EventHandler
    public void onPlayerSwapHandItems(PlayerSwapHandItemsEvent event) {
        updatePlayerStats(event.getPlayer());
    }

    private void updatePlayerStats(Player player) {
        if (!player.hasPermission("ils.use")) return;

        ItemStack mainHand = player.getInventory().getItemInMainHand();
        ItemStack offHand = player.getInventory().getItemInOffHand();

        // 清除之前添加的所有属性修饰符（通过 PersistentData 标记）
        clearCustomAttributes(player, EquipmentSlot.HAND);
        clearCustomAttributes(player, EquipmentSlot.OFF_HAND);

        // 应用主手物品的Lore属性
        applyAttributesFromItem(player, mainHand, EquipmentSlot.HAND);
        // 应用副手物品的Lore属性
        applyAttributesFromItem(player, offHand, EquipmentSlot.OFF_HAND);

        // 构建ActionBar显示字符串
        if (actionBarEnabled) {
            String stats = buildStatString(mainHand, offHand);
            if (!stats.equals(lastStatCache.getOrDefault(player.getUniqueId(), ""))) {
                // 兼容 Spigot 1.20.1：使用 spigot().sendMessage + ChatMessageType
                player.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(stats));
                lastStatCache.put(player.getUniqueId(), stats);
            }
        }
    }

    private void clearCustomAttributes(Player player, EquipmentSlot slot) {
        // 获取之前保存的修饰符列表并移除
        NamespacedKey key = new NamespacedKey(this, "ils_modifiers_" + slot.name());
        if (player.getPersistentDataContainer().has(key, PersistentDataType.STRING)) {
            String data = player.getPersistentDataContainer().get(key, PersistentDataType.STRING);
            if (data != null && !data.isEmpty()) {
                String[] parts = data.split(",");
                for (String part : parts) {
                    String[] kv = part.split(":");
                    if (kv.length == 2) {
                        try {
                            Attribute attr = Attribute.valueOf(kv[0]);
                            UUID modUuid = UUID.fromString(kv[1]);
                            // 移除修饰符（需要知道UUID）
                            for (AttributeModifier mod : player.getAttribute(attr).getModifiers()) {
                                if (mod.getUniqueId().equals(modUuid)) {
                                    player.getAttribute(attr).removeModifier(mod);
                                }
                            }
                        } catch (Exception ignored) {}
                    }
                }
            }
            player.getPersistentDataContainer().remove(key);
        }
    }

    private void applyAttributesFromItem(Player player, ItemStack item, EquipmentSlot slot) {
        if (item == null || !item.hasItemMeta() || !item.getItemMeta().hasLore()) return;

        List<String> lore = item.getItemMeta().getLore();
        List<String> appliedModifiers = new ArrayList<>(); // 记录 "Attribute:UUID"

        for (String line : lore) {
            String stripped = ChatColor.stripColor(line);
            Matcher matcher = LORE_PATTERN.matcher(stripped);
            if (matcher.find()) {
                String key = matcher.group(1);
                double value = Double.parseDouble(matcher.group(2));
                Attribute attribute = attributeMap.get(key);
                if (attribute != null) {
                    // 创建属性修饰符（加法模式）
                    UUID uuid = UUID.randomUUID();
                    AttributeModifier modifier = new AttributeModifier(uuid, "ils_" + key, value, AttributeModifier.Operation.ADD_NUMBER, slot);
                    // 使用 addModifier() 代替 addTransientModifier()（兼容 Spigot）
                    player.getAttribute(attribute).addModifier(modifier);
                    appliedModifiers.add(attribute.name() + ":" + uuid.toString());
                }
            }
        }

        // 保存本次应用的修饰符列表到玩家的持久数据
        if (!appliedModifiers.isEmpty()) {
            NamespacedKey key = new NamespacedKey(this, "ils_modifiers_" + slot.name());
            player.getPersistentDataContainer().set(key, PersistentDataType.STRING, String.join(",", appliedModifiers));
        }
    }

    private String buildStatString(ItemStack mainHand, ItemStack offHand) {
        StringBuilder sb = new StringBuilder();
        sb.append(ACTIONBAR).append("【物品统计】");
        appendItemStats(sb, mainHand, "主手");
        appendItemStats(sb, offHand, "副手");
        if (sb.length() == 0) {
            sb.append(ACTIONBAR).append("无属性物品");
        }
        return sb.toString();
    }

    private void appendItemStats(StringBuilder sb, ItemStack item, String handName) {
        if (item == null || !item.hasItemMeta() || !item.getItemMeta().hasLore()) return;
        List<String> lore = item.getItemMeta().getLore();
        boolean first = true;
        for (String line : lore) {
            String stripped = ChatColor.stripColor(line);
            Matcher matcher = LORE_PATTERN.matcher(stripped);
            if (matcher.find()) {
                if (first) {
                    sb.append("\n").append(ChatColor.GOLD).append(handName).append(": ");
                    first = false;
                }
                sb.append(LORE_KEY).append(matcher.group(1)).append(":")
                        .append(LORE_VALUE).append(matcher.group(2)).append(" ");
            }
        }
    }

    // ======= 工具方法 =======
    private String stripColor(String input) {
        return ChatColor.stripColor(input);
    }
}