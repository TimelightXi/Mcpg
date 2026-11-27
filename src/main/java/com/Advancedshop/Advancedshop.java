package com.Advancedshop;

import com.common.ItemNBTCodec;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.security.Permission;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @pluginName AdvancedShop
 * @author ScriptIrc Engine
 * @version 1.0.0
 * @description 高级商店插件，支持多经济系统、GUI界面、商品管理、货币兑换等功能
 * [command]shop|打开商店界面[/command]
 * [command]shopadmin|商店管理命令[/command]
 * [note]货币兑换：全部通过商店GUI完成，无命令[/note]
 * [Permission]advancedshop.use|使用商店权限[/Permission]
 * [Permission]advancedshop.admin|商店管理权限[/Permission]
 */
public final class Advancedshop extends JavaPlugin implements CommandExecutor, TabCompleter, Listener, InventoryHolder {
    // 配置变量
    private FileConfiguration config;
    private File itemsFile;
    private FileConfiguration itemsConfig;
    // 添加编辑模式管理
    private final Map<UUID, String> playerEditModes = new HashMap<>();
    private final Map<UUID, ShopItem> playerEditingItems = new HashMap<>();
    // 添加新的Boolean类型字段用于编辑模式状态管理
    private final Map<UUID, Boolean> playerEditStates = new HashMap<>();
    // 新增：BundleAddGUI 映射
    private final Map<UUID, BundleAddGUI> playerBundleGUIs = new HashMap<>();
    // 新增：ItemSetupGUI 映射（物品设置界面）
    private final Map<UUID, ItemSetupGUI> playerItemSetupGUIs = new HashMap<>();
    // 新增：AddItemGUI 映射（新增商品上架界面）
    private final Map<UUID, AddItemGUI> playerAddItemGUIs = new HashMap<>();
    // 新增：ExchangeGUI 映射（点券兑换金币界面）
    private final Map<UUID, ExchangeGUI> playerExchangeGUIs = new HashMap<>();
    // 新增：ExchangeRateEditGUI 映射（汇率编辑界面）
    private final Map<UUID, ExchangeRateEditGUI> playerExchangeRateGUIs = new HashMap<>();
    // 配置值
    private String shopTitle;
    private int shopRows;
    private boolean autoRefresh;
    private int refreshInterval;
    private int itemsPerPage;
    private boolean purchaseConfirmation;
    private int confirmationTimeout;
    private String currencyType; // 修改为字符串类型，支持多种经济类型
    private double exchangeRate;
    private double exchangeFee;
    private double minExchange;
    private double maxExchange;
    private boolean enableCurrencyExchange;
    private int defaultStock;
    private boolean allowSell;
    private double sellPriceRatio;
    private int sellCooldown;
    private int maxSellAmount;
    private int autoSaveInterval;
    // 添加缺失的字段声明
    private final Map<UUID, ShopItem> playerDeleteConfirmations = new HashMap<>();
    private final Map<UUID, ShopGUI> playerGUIs = new HashMap<>();
    private final Map<UUID, EditGUI> playerEditGUIs = new HashMap<>();
    private static Advancedshop instance;
    private Permission permission = null;

    // 经济系统变量 - 模仿ItemBinder设计
    private Object vaultEconomy = null;
    private boolean hasPlayerPoints = false;
    private Object playerPointsAPI = null;
    private static String ecoType = "both"; // 默认经济类型：both/money/points

    // 数据管理
    private final Map<String, ShopItem> shopItems = new HashMap<>();
    private final Map<UUID, Long> playerCooldowns = new HashMap<>();
    private Inventory inventory;

    // 添加自定义的消息获取方法
    private String getMessage(String key) {
        // 从配置文件中获取消息，或使用默认值
        Map<String, String> messages = new HashMap<>();
        messages.put("no-permission", "§c您没有权限执行此命令！");
        messages.put("prefix", "§6[高级商店] §f");
        // 可以添加更多消息键值对

        return messages.getOrDefault(key, "§c未知消息: " + key);
    }

    @Override
    public void onEnable() {
        instance = this;

        // 保存默认配置
        saveDefaultConfig();
        // 加载配置
        loadConfig();
        // 初始化经济系统 - 使用新的初始化方法
        setupEconomy();
        // 加载商品数据
        loadItems();
        loadDefaultItems();

        // 注册命令和事件（货币兑换已全部由GUI完成，不再提供命令）
        getCommand("shop").setExecutor(this);
        getCommand("shopadmin").setExecutor(this);
        getCommand("shopadmin").setTabCompleter(this);

        Bukkit.getPluginManager().registerEvents(this, this);

        // 记录经济系统状态
        getLogger().info("经济系统: " + ecoType);
        getLogger().info("Vault经济: " + (vaultEconomy != null ? "已就绪" : "未就绪"));
        getLogger().info("PlayerPoints: " + (hasPlayerPoints ? "已就绪" : "未就绪"));
        getLogger().info("AdvancedShop 插件已启用！版本 1.0.0");
    }

    @Override
    public void onDisable() {
        saveAllData();
        getLogger().info("AdvancedShop 插件已禁用！");
    }

// ========== 权限检查方法修复 ==========

    /**
     * 检查商店使用权限（普通玩家）
     */
    private boolean checkShopUsePermission(CommandSender sender) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("§c该命令只能由玩家执行！");
            return false;
        }

        if (!sender.hasPermission("advancedshop.use")) {
            sender.sendMessage(getMessage("no-permission"));
            return false;
        }
        return true;
    }

    /**
     * 检查商店管理权限（管理员）
     */
    private boolean checkShopAdminPermission(CommandSender sender) {
        if (!sender.hasPermission("advancedshop.admin")) {
            sender.sendMessage(getMessage("no-permission"));
            return false;
        }
        return true;
    }
    /**
     * 获取静态Logger的便捷方法
     */
    public static java.util.logging.Logger getStaticLogger() {
        if (instance != null) {
            return instance.getLogger();
        }
        // 备用方案：创建独立的Logger
        return java.util.logging.Logger.getLogger("Advancedshop");
    }

    /**
     * 从NBT数据创建物品 - 使用NBT连接而非Material导入
     */
    private ItemStack createItemFromNBTData(String nbtData) {
        // 统一标准：委托 ItemNBTCodec（兼容二进制/YAML/basic 全部历史格式）；
        // 失败返回 null（调用方 validateNBTData 已做 null/AIR 检查），不再伪造石头物品
        return ItemNBTCodec.decode(nbtData, getLogger());
    }

    /**
     * 获取物品显示名称
     */
    private String getItemDisplayName(ItemStack item) {
        if (item == null) return "未知物品";

        if (item.hasItemMeta()) {
            ItemMeta meta = item.getItemMeta();
            if (meta.hasDisplayName()) {
                return meta.getDisplayName();
            }
        }

        // 格式化材料名称
        return formatMaterialName(item.getType());
    }

    /**
     * 格式化材料名称
     */
    private String formatMaterialName(org.bukkit.Material material) {
        String name = material.name().toLowerCase().replace("_", " ");
        String[] words = name.split(" ");
        StringBuilder result = new StringBuilder();

        for (String word : words) {
            if (!word.isEmpty()) {
                result.append(Character.toUpperCase(word.charAt(0)))
                        .append(word.substring(1)).append(" ");
            }
        }

        return result.toString().trim();
    }
    /**
     * 提取物品的完整NBT数据 - 统一修复版本
     */
    public static String extractNBTData(ItemStack item) {
        // 统一标准：encode 内部已含二进制主路径 + YAML 兜底，失败返回 null
        return ItemNBTCodec.encode(item, getStaticLogger());
    }
    /**
     * 使用Bukkit内置序列化提取NBT数据
     */
    private static String extractNBTViaBukkitSerialization(ItemStack item) {
        try {
            // 使用Bukkit官方提供的序列化方法
            Map<String, Object> serialized = item.serialize();
            YamlConfiguration config = new YamlConfiguration();

            // 将序列化数据转换为YAML字符串
            for (Map.Entry<String, Object> entry : serialized.entrySet()) {
                config.set(entry.getKey(), entry.getValue());
            }

            return config.saveToString();

        } catch (Exception e) {
            Advancedshop.getStaticLogger().warning("Bukkit序列化失败: " + e.getMessage());
            throw e;
        }
    }

    /**
     * 使用YAML配置提取NBT数据
     */
    private static String extractNBTViaYAML(ItemStack item) {
        try {
            YamlConfiguration config = new YamlConfiguration();
            config.set("item", item);
            return config.saveToString();

        } catch (Exception e) {
            Advancedshop.getStaticLogger().warning("YAML序列化失败: " + e.getMessage());
            throw e;
        }
    }

    /**
     * 创建基础物品数据（备用方案）
     */
    private static String createBasicItemData(ItemStack item) {
        try {
            Map<String, Object> basicData = new HashMap<>();
            basicData.put("type", item.getType().name());
            basicData.put("amount", item.getAmount());

            if (item.hasItemMeta()) {
                ItemMeta meta = item.getItemMeta();
                Map<String, Object> metaData = new HashMap<>();

                if (meta.hasDisplayName()) {
                    metaData.put("display-name", meta.getDisplayName());
                }

                if (meta.hasLore()) {
                    metaData.put("lore", meta.getLore());
                }

                if (meta.hasEnchants()) {
                    Map<String, Integer> enchants = new HashMap<>();
                    for (Map.Entry<org.bukkit.enchantments.Enchantment, Integer> entry :
                            meta.getEnchants().entrySet()) {
                        enchants.put(entry.getKey().getKey().getKey(), entry.getValue());
                    }
                    metaData.put("enchants", enchants);
                }

                if (!metaData.isEmpty()) {
                    basicData.put("meta", metaData);
                }
            }

            YamlConfiguration config = new YamlConfiguration();
            for (Map.Entry<String, Object> entry : basicData.entrySet()) {
                config.set(entry.getKey(), entry.getValue());
            }

            return config.saveToString();

        } catch (Exception e) {
            Advancedshop.getStaticLogger().warning("从传统配置创建物品失败: " + e.getMessage());
            return "type: " + item.getType().name(); // 最小化数据
        }
    }
    public class NBTManager {

        // 统一标准：委托 com.common.ItemNBTCodec（URL安全Base64 + 多格式兼容解码）
        public static String itemStackToBase64(ItemStack item) {
            return ItemNBTCodec.encode(item, Advancedshop.getStaticLogger());
        }

        public static ItemStack itemStackFromBase64(String data) {
            return ItemNBTCodec.decode(data, Advancedshop.getStaticLogger());
        }
    }


// ========== 数据管理方法 ==========

    /**
     * 加载商品数据
     */
    private void loadItems() {
        try {
            // 创建数据文件夹
            if (!getDataFolder().exists()) {
                getDataFolder().mkdirs();
            }

            // 加载商品配置文件
            itemsFile = new File(getDataFolder(), "items.yml");
            if (!itemsFile.exists()) {
                itemsFile.createNewFile();
            }
            itemsConfig = YamlConfiguration.loadConfiguration(itemsFile);

            // 清空现有商品
            shopItems.clear();

            // 加载商品数据
            ConfigurationSection itemsSection = itemsConfig.getConfigurationSection("items");
            if (itemsSection != null) {
                for (String itemId : itemsSection.getKeys(false)) {
                    ConfigurationSection itemConfig = itemsSection.getConfigurationSection(itemId);
                    if (itemConfig != null) {
                        ShopItem shopItem = new ShopItem(itemId, itemConfig);
                        shopItems.put(itemId, shopItem);
                    }
                }
            }

            getLogger().info("已加载 " + shopItems.size() + " 个商品");

        } catch (Exception e) {
            getLogger().severe("加载商品数据时发生错误: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 加载默认商品 - 纯NBT模式版本
     */
    private void loadDefaultItems() {
        if (!shopItems.isEmpty()) {
            return;
        }

        try {
            int[] defaultSlots = {10, 11, 12};

            // 创建示例物品（使用NBT数据）
            ItemStack[] sampleItems = {
                    new ItemStack(Material.DIAMOND_SWORD),
                    new ItemStack(Material.EXPERIENCE_BOTTLE),
                    new ItemStack(Material.GOLDEN_APPLE)
            };

            String[] displayNames = {
                    "§b钻石剑", "§a经验瓶", "§6金苹果"
            };

            ConfigurationSection defaultItemsSection = itemsConfig.createSection("items");

            for (int i = 0; i < Math.min(sampleItems.length, defaultSlots.length); i++) {
                String itemId = "sample_item_" + (i + 1);

                // 检查是否已存在，避免重复创建
                if (defaultItemsSection.contains(itemId)) {
                    continue;
                }

                ConfigurationSection itemConfig = defaultItemsSection.createSection(itemId);

                // 提取NBT数据
                String nbtData = extractFullNBTData(sampleItems[i]);

                // 设置商品信息（仅使用NBT数据）
                itemConfig.set("display-name", displayNames[i]);
                itemConfig.set("nbt-data", nbtData); // 只保存NBT数据
                itemConfig.set("price", (i + 1) * 500.0);
                itemConfig.set("currency", "money");
                itemConfig.set("stock", -1);
                itemConfig.set("reward-type", "item");
                itemConfig.set("slot", defaultSlots[i]);
                itemConfig.set("page", 0);

                // 设置奖励数据
                ConfigurationSection rewardData = itemConfig.createSection("reward-data");
                rewardData.set("nbt-based", true);
                rewardData.set("amount", 1);
            }

            itemsConfig.save(itemsFile);
            loadItems();
            getLogger().info("已创建" + Math.min(sampleItems.length, defaultSlots.length) + "个默认商品（纯NBT模式）");

        } catch (Exception e) {
            getLogger().severe("创建默认商品时发生错误: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 保存所有数据
     */
    private void saveAllData() {
        try {
            // 保存商品数据
            if (itemsConfig != null && itemsFile != null) {
                // 清空现有配置
                itemsConfig.set("items", null);

                // 保存所有商品
                ConfigurationSection itemsSection = itemsConfig.createSection("items");
                for (Map.Entry<String, ShopItem> entry : shopItems.entrySet()) {
                    ConfigurationSection itemSection = itemsSection.createSection(entry.getKey());
                    entry.getValue().saveToConfig(itemSection);
                }

                itemsConfig.save(itemsFile);
                getLogger().info("商品数据已保存");
            }

            // 保存玩家冷却数据（如果需要）
            if (!playerCooldowns.isEmpty()) {
                File cooldownFile = new File(getDataFolder(), "cooldowns.yml");
                YamlConfiguration cooldownConfig = new YamlConfiguration();

                for (Map.Entry<UUID, Long> entry : playerCooldowns.entrySet()) {
                    cooldownConfig.set(entry.getKey().toString(), entry.getValue());
                }

                cooldownConfig.save(cooldownFile);
                getLogger().info("玩家冷却数据已保存");
            }

        } catch (Exception e) {
            getLogger().severe("保存数据时发生错误: " + e.getMessage());
            e.printStackTrace();
        }
    }

// ========== 命令处理方法 ==========

    /**
     * 处理商店命令
     */
    private boolean handleShopCommand(CommandSender sender, String... args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("§c该命令只能由玩家执行！");
            return true;
        }

        Player player = (Player) sender;

        if (!player.hasPermission("advancedshop.use")) {
            player.sendMessage(getMessage("no-permission"));
            return true;
        }

        // 子命令：/shop help 显示帮助
        if (args != null && args.length > 0) {
            String sub = args[0].toLowerCase();
            if ("help".equals(sub) || "?".equals(sub)) {
                sendShopHelp(player);
                return true;
            }
            player.sendMessage("§c未知的子命令: §e" + args[0] + " §7，使用 §a/shop help §7查看帮助");
            return true;
        }

        // 打开商店GUI
        ShopGUI gui = playerGUIs.get(player.getUniqueId());
        if (gui == null) {
            gui = new ShopGUI(player);
            playerGUIs.put(player.getUniqueId(), gui);
        }

        gui.open();
        return true;
    }

    /**
     * 玩家命令帮助 - /shop help
     */
    private void sendShopHelp(Player player) {
        player.sendMessage("§6§l===== 高级商店 命令帮助 =====");
        player.sendMessage("§e/shop §7- 打开商店界面，左键购买商品");
        player.sendMessage("§e/shop help §7- 显示本帮助");
        player.sendMessage("§6兑换货币§7: 点击商店界面 §6兑换货币 §7按钮（关闭商店旁）");
        player.sendMessage("§7  点券按汇率兑换成金币，§c点券需充值获得，金币不能兑换点券");
        if (player.hasPermission("advancedshop.admin")) {
            player.sendMessage("§6§l--- 管理员功能 ---");
            player.sendMessage("§e/shopadmin help §7- 管理命令帮助（add/remove/list等）");
            player.sendMessage("§7商店界面底部按钮: §e编辑模式 §7/ §a新增物品");
            player.sendMessage("§7编辑模式: 进入后 §e右键商品 §7打开编辑界面");
            player.sendMessage("§7新增物品: 直接放入物品快速上架新商品");
            player.sendMessage("§7调整汇率: 编辑模式中 §f右键兑换货币按钮§7，加减调整并保存");
        }
    }

    /**
     * 点券→金币 单向兑换核心（兑换GUI专用）
     */
    private void doPointsToMoneyExchange(Player player, double amount) {
        // 验证金额范围
        if (amount < minExchange) {
            player.sendMessage("§c兑换点券数量不能低于 " + minExchange);
            return;
        }
        if (amount > maxExchange) {
            player.sendMessage("§c兑换点券数量不能超过 " + maxExchange);
            return;
        }

        // 计算兑换后的金额（无手续费，点券×汇率=金币，方便玩家计算）
        double finalAmount = amount * exchangeRate;

        // 检查点券余额
        double currentBalance = getBalance(player, "points");
        if (currentBalance < amount) {
            player.sendMessage("§c点券不足！当前余额: " + currentBalance);
            return;
        }

        // 执行兑换
        if (withdraw(player, amount, "points") && deposit(player, finalAmount, "money")) {
            player.sendMessage("§a兑换成功！");
            player.sendMessage("§7- " + amount + " 点券");
            player.sendMessage("§7+ " + finalAmount + " " + getCurrencyDisplayName("money"));
            player.sendMessage("§7汇率: 1点券=" + exchangeRate + "金币 §7(无手续费)");
            try {
                player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.2f);
            } catch (Exception ignored) {
            }
            // 兑换界面打开时刷新余额与显示
            ExchangeGUI openExchange = playerExchangeGUIs.get(player.getUniqueId());
            if (openExchange != null) {
                openExchange.refresh();
            }
        } else {
            player.sendMessage("§c兑换失败！");
        }
    }

    /**
     * 验证货币类型是否有效
     */
    private boolean isValidCurrency(String currency) {
        return "money".equals(currency) || "points".equals(currency);
    }

    /**
     * 处理套装预览界面的点击
     */
    /**
     * 修复套装预览界面的点击事件处理
     */
    private void handleBundlePreviewClick(InventoryClickEvent event, Player player, String title) {
        int slot = event.getRawSlot();

        // 修正槽位判断，与界面布局保持一致
        if (slot == 45) { // 返回按钮（左下角）
            returnToShop(player);
        } else if (slot == 53 || event.isShiftClick()) { // 购买按钮（右下角）或Shift点击
            // 提取商品ID从标题中
            String displayName = title.replace("§6套装预览: ", "");
            ShopItem shopItem = findShopItemByDisplayName(displayName);

            if (shopItem != null) {
                player.closeInventory();
                // 延迟执行购买，确保界面已关闭
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    handleItemPurchase(player, shopItem);
                }, 2L);
            }
        }
        // 其他槽位点击不处理，只允许返回和购买
        event.setCancelled(true);
    }
    /**
     * 处理商品购买 - 基础实现版本
     */
    private boolean handleItemPurchase(Player player, ShopItem shopItem){
        if (player == null) {
            return false;
        }

        // 基础购买逻辑
        try {
            // 1. 检查权限
            if (!player.hasPermission("advancedshop.use")) {
                player.sendMessage(getMessage("no-permission"));
                return false;
            }

            // 2. 检查库存
            if (shopItem.getStock() == 0) {
                player.sendMessage("§c该商品已售罄！");
                return false;
            }

            // 3. 检查余额
            double price = shopItem.getPrice();
            String currency = shopItem.getCurrency();
            double balance = getBalance(player, currency);

            if (balance < price) {
                String currencyName = getCurrencyDisplayName(currency);
                player.sendMessage("§c" + currencyName + "不足！需要: §e" + price + "§c, 当前余额: §e" + balance);
                return false;
            }

            // 4. 执行扣款
            if (withdraw(player, price, currency)) {
                // 5. 发放奖励
                if (giveReward(player, shopItem)) {
                    player.sendMessage("§a✓ 购买成功！");

                    // 6. 更新库存
                    if (shopItem.getStock() > 0) {
                        shopItem.setStock(shopItem.getStock() - 1);
                    }

                    return true;
                } else {
                    // 奖励发放失败，退款
                    deposit(player, price, currency);
                    player.sendMessage("§c✗ 购买失败！奖励发放异常，已自动退款。");
                }
            }

        } catch (Exception e) {
            player.sendMessage("§c✗ 购买过程中发生错误！");
            getLogger().warning("购买商品失败: " + e.getMessage());
        }

        return false;
    }

    /**
     * 发放奖励给玩家
     */
    private boolean giveReward(Player player, ShopItem shopItem) {
        try {
            if (shopItem.isBundle()) {
                // 套装商品奖励
                return giveBundleReward(player, shopItem);
            } else {
                // 单个商品奖励
                return giveSingleReward(player, shopItem);
            }
        } catch (Exception e) {
            getLogger().warning("发放奖励失败: " + e.getMessage());
            return false;
        }
    }

    /**
     * 发放套装奖励
     */
    private boolean giveBundleReward(Player player, ShopItem shopItem) {
        // 实现套装奖励发放逻辑
        player.sendMessage("§a获得套装: " + shopItem.getDisplayName());
        return true;
    }

    /**
     * 发放单个商品奖励
     */
    private boolean giveSingleReward(Player player, ShopItem shopItem) {
        // 实现单个商品奖励发放逻辑
        player.sendMessage("§a获得物品: " + shopItem.getDisplayName());
        return true;
    }
    /**
     * 通过显示名称查找商品
     */
    private ShopItem findShopItemByDisplayName(String displayName) {
        for (ShopItem item : shopItems.values()) {
            if (item.getDisplayName().equals(displayName)) {
                return item;
            }
        }
        return null;
    }

// ========== 事件处理方法 ==========

    /**
     * 处理库存点击事件
     */
    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }

        Player player = (Player) event.getWhoClicked();
        Inventory clickedInventory = event.getClickedInventory();
        String title = event.getView().getTitle();

        // 处理套装预览界面
        if (title.contains("套装预览")) {
            event.setCancelled(true);
            handleBundlePreviewClick(event, player, title);
            return;
        }
        // 1. 修复：使用标题判断而不是InventoryHolder
        ShopItem deleteItem = playerDeleteConfirmations.get(player.getUniqueId());
        if (deleteItem != null && clickedInventory != null) {
            title = event.getView().getTitle();
            if (title.contains("确认删除商品")) {
                event.setCancelled(true);
                handleDeleteConfirmationClick(event, player, deleteItem);
                return;
            }
        }

        // 1. 首先处理 BundleAddGUI
        BundleAddGUI bundleGUI = playerBundleGUIs.get(player.getUniqueId());
        if (bundleGUI != null) {
            // 验证点击的是 BundleAddGUI 库存
            if (clickedInventory != null && clickedInventory.getHolder() == bundleGUI) {
                bundleGUI.handleClick(event);
                event.setCancelled(true); // 取消事件防止物品被移动
                return;
            }
            // 如果点击的是玩家库存，允许拖放物品到 BundleAddGUI
            else if (clickedInventory != null && clickedInventory.getType() == InventoryType.PLAYER) {
                // 允许从玩家库存拖放物品到 BundleAddGUI
                handlePlayerInventoryDragToBundle(event, bundleGUI);
                return;
            }
        }

        // 2. 处理 ItemSetupGUI 点击事件（物品摆放界面：摆放区放行原版拖放）
        ItemSetupGUI itemSetupGUI = playerItemSetupGUIs.get(player.getUniqueId());
        if (itemSetupGUI != null) {
            if (clickedInventory != null && clickedInventory.getHolder() == itemSetupGUI) {
                itemSetupGUI.handleClick(event);
                return;
            }
            // 点击玩家自己的背包：放行原版行为（拿取物品）
            return;
        }

        // 2.5 处理 AddItemGUI 点击事件（新增商品上架界面：摆放区放行原版拖放）
        AddItemGUI addItemGUI = playerAddItemGUIs.get(player.getUniqueId());
        if (addItemGUI != null) {
            if (clickedInventory != null && clickedInventory.getHolder() == addItemGUI) {
                addItemGUI.handleClick(event);
                return;
            }
            // 点击玩家自己的背包：放行原版行为（拿取物品）
            return;
        }

        // 3. 处理 EditGUI 点击事件
        EditGUI editGUI = playerEditGUIs.get(player.getUniqueId());
        if (editGUI != null && clickedInventory != null && clickedInventory.getHolder() == editGUI) {
            editGUI.handleClick(event);
            event.setCancelled(true);
            return;
        }

        // 3.1 处理 ExchangeGUI（点券兑换金币界面）与 ExchangeRateEditGUI（汇率编辑界面）点击事件
        ExchangeGUI exchangeGUI = playerExchangeGUIs.get(player.getUniqueId());
        if (exchangeGUI != null && clickedInventory != null && clickedInventory.getHolder() == exchangeGUI) {
            exchangeGUI.handleClick(event);
            return;
        }
        ExchangeRateEditGUI rateEditGUI = playerExchangeRateGUIs.get(player.getUniqueId());
        if (rateEditGUI != null && clickedInventory != null && clickedInventory.getHolder() == rateEditGUI) {
            rateEditGUI.handleClick(event);
            return;
        }

        // 3. 处理 ShopGUI 点击事件
        ShopGUI shopGUI = playerGUIs.get(player.getUniqueId());
        if (shopGUI != null && clickedInventory != null && clickedInventory.getHolder() == shopGUI) {
            shopGUI.handleClick(event);
            event.setCancelled(true);
            return;
        }

        // 4. 处理其他自定义GUI的点击事件
        handleOtherCustomGUIs(event, player);
    }
    /**
     * 处理从玩家库存拖放到 BundleAddGUI 的逻辑
     */
    private void handlePlayerInventoryDragToBundle(InventoryClickEvent event, BundleAddGUI bundleGUI) {
        Player player = (Player) event.getWhoClicked();
        ItemStack cursorItem = event.getCursor();

        if (cursorItem != null && cursorItem.getType() != Material.AIR) {
            // 允许拖放物品到 BundleAddGUI
            event.setCancelled(false); // 允许物品移动

            // 可以添加额外的逻辑，比如限制物品类型等
            player.sendMessage("§a可以将物品拖放到套装添加界面中");
        }
    }

    /**
     * 处理其他自定义GUI的点击事件
     */
    private void handleOtherCustomGUIs(InventoryClickEvent event, Player player) {
        // 可以在这里添加对其他自定义GUI的处理
        // 例如：删除确认界面、位置选择界面等
    }

    /**
     * 处理库存关闭事件 - 需要同步更新
     */
    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player)) {
            return;
        }

        Player player = (Player) event.getPlayer();
        InventoryHolder holder = event.getInventory().getHolder();

        // 清理各种GUI的状态
        if (holder instanceof ShopGUI) {
            playerGUIs.remove(player.getUniqueId());
        } else if (holder instanceof EditGUI) {
            playerEditGUIs.remove(player.getUniqueId());
            // 同时清除编辑模式状态
            clearEditMode(player);
        } else if (holder instanceof BundleAddGUI) {
            playerBundleGUIs.remove(player.getUniqueId());
        } else if (holder instanceof ItemSetupGUI) {
            ItemSetupGUI setupGUI = (ItemSetupGUI) holder;
            // 未保存的摆放物品退回背包，防止丢失
            setupGUI.returnItemsOnClose();
            playerItemSetupGUIs.remove(player.getUniqueId());
        } else if (holder instanceof AddItemGUI) {
            AddItemGUI addGUI = (AddItemGUI) holder;
            // 未保存的摆放物品退回背包，防止丢失
            addGUI.returnItemsOnClose();
            playerAddItemGUIs.remove(player.getUniqueId());
        } else if (holder instanceof ExchangeGUI) {
            playerExchangeGUIs.remove(player.getUniqueId());
        } else if (holder instanceof ExchangeRateEditGUI) {
            playerExchangeRateGUIs.remove(player.getUniqueId());
        } else if (holder instanceof DeleteConfirmationGUI) {
            // 清理删除确认GUI状态
            playerDeleteConfirmations.remove(player.getUniqueId());
        }
    }

    /**
     * 处理删除确认界面的点击事件 - 新增方法
     */
    private void handleDeleteConfirmationClick(InventoryClickEvent event, Player player, ShopItem shopItem) {
        int slot = event.getRawSlot();

        switch (slot) {
            case 11: // 确认删除按钮
                handleConfirmDelete(player, shopItem);
                break;
            case 15: // 取消按钮
                handleCancelDelete(player);
                break;
        }
    }

    /**
     * 处理确认删除逻辑 - 新增方法
     */
    private void handleConfirmDelete(Player player, ShopItem shopItem) {
        try {
            String itemId = shopItem.getId();

            // 从内存中移除
            shopItems.remove(itemId);

            // 从配置文件中移除
            ConfigurationSection itemsSection = itemsConfig.getConfigurationSection("items");
            if (itemsSection != null) {
                itemsSection.set(itemId, null);
                itemsConfig.save(itemsFile);
            }

            player.sendMessage("§a✓ 商品 '" + shopItem.getDisplayName() + "' 已成功删除！");

            // 清理删除确认状态
            playerDeleteConfirmations.remove(player.getUniqueId());

            // 播放成功音效
            player.playSound(player.getLocation(),
                    org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);

            // 返回商店界面
            returnToShop(player);

        } catch (Exception e) {
            player.sendMessage("§c✗ 删除商品时发生错误！");
            getLogger().severe("删除商品失败: " + e.getMessage());
        }
    }

    /**
     * 处理取消删除操作 - 新增方法
     */
    private void handleCancelDelete(Player player) {
        player.closeInventory();
        player.sendMessage("§6删除操作已取消");

        // 清理删除确认状态
        playerDeleteConfirmations.remove(player.getUniqueId());

        // 返回编辑界面
        ShopItem editingItem = playerEditingItems.get(player.getUniqueId());
        if (editingItem != null) {
            openEditGUI(player, editingItem);
        } else {
            returnToShop(player);
        }
    }

    /**
     * 返回商店界面 - 新增方法
     */
    private void returnToShop(Player player) {
        player.closeInventory();
        ShopGUI shopGUI = new ShopGUI(player);
        player.openInventory(shopGUI.getInventory());
        getPlayerGUIs().put(player.getUniqueId(), shopGUI);
    }

    /**
     * 删除确认GUI类 - 新增
     */
    public class DeleteConfirmationGUI implements InventoryHolder {
        private final Player player;
        private final ShopItem shopItem;
        private Inventory inventory;
        private final Advancedshop plugin;

        public DeleteConfirmationGUI(Player player, ShopItem shopItem) {
            this.player = player;
            this.shopItem = shopItem;
            this.plugin = Advancedshop.getInstance();
            createInventory();
        }

        private void createInventory() {
            inventory = Bukkit.createInventory(this, 27, "§c确认删除商品");
            setupInventory();
        }

        private void setupInventory() {
            inventory.clear();

            // 显示要删除的商品信息
            ItemStack itemInfo = shopItem.createDisplayItem();
            if (itemInfo != null) {
                ItemMeta meta = itemInfo.getItemMeta();
                if (meta != null) {
                    List<String> lore = meta.getLore() != null ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
                    lore.add("");
                    lore.add("§c⚠ 即将删除此商品！");
                    lore.add("§c此操作不可撤销！");
                    meta.setLore(lore);
                    itemInfo.setItemMeta(meta);
                }
                inventory.setItem(13, itemInfo);
            }

            // 确认删除按钮
            ItemStack confirmButton = new ItemStack(Material.RED_WOOL);
            ItemMeta confirmMeta = confirmButton.getItemMeta();
            if (confirmMeta != null) {
                confirmMeta.setDisplayName("§c确认删除");
                confirmMeta.setLore(Arrays.asList(
                        "§7商品ID: " + shopItem.getId(),
                        "§7显示名称: " + shopItem.getDisplayName(),
                        "",
                        "§c点击确认删除此商品"
                ));
                confirmButton.setItemMeta(confirmMeta);
            }
            inventory.setItem(11, confirmButton);

            // 取消按钮
            ItemStack cancelButton = new ItemStack(Material.GREEN_WOOL);
            ItemMeta cancelMeta = cancelButton.getItemMeta();
            if (cancelMeta != null) {
                cancelMeta.setDisplayName("§a取消操作");
                cancelMeta.setLore(Collections.singletonList("§7点击返回编辑界面"));
                cancelButton.setItemMeta(cancelMeta);
            }
            inventory.setItem(15, cancelButton);

            // 添加边框装饰
            ItemStack border = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
            ItemMeta borderMeta = border.getItemMeta();
            if (borderMeta != null) {
                borderMeta.setDisplayName(" ");
                border.setItemMeta(borderMeta);
            }

            for (int i = 0; i < 27; i++) {
                if (i < 9 || i >= 18 || i % 9 == 0 || i % 9 == 8) {
                    inventory.setItem(i, border);
                }
            }
        }

        /**
         * 处理点击事件
         */
        public void handleClick(InventoryClickEvent event) {
            event.setCancelled(true);
            int slot = event.getRawSlot();

            switch (slot) {
                case 11: // 确认删除
                    handleConfirmDelete();
                    break;
                case 15: // 取消
                    returnToEditGUI();
                    break;
            }
        }

        /**
         * 处理确认删除 - 修复版本
         */
        private void handleConfirmDelete() {
            try {
                String itemId = shopItem.getId();

                // 从内存中移除
                plugin.shopItems.remove(itemId);

                // 从配置文件中移除
                ConfigurationSection itemsSection = plugin.itemsConfig.getConfigurationSection("items");
                if (itemsSection != null) {
                    itemsSection.set(itemId, null);
                    plugin.itemsConfig.save(plugin.itemsFile);
                }

                player.sendMessage("§a✓ 商品 '" + shopItem.getDisplayName() + "' 已成功删除！");

                // 清理删除确认状态
                plugin.getPlayerDeleteConfirmations().remove(player.getUniqueId());

                // 播放成功音效
                try {
                    player.playSound(player.getLocation(),
                            org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
                } catch (Exception e) {
                    // 忽略音效错误
                }

                // 修复：重新加载商店数据并打开商店界面
                plugin.loadItems(); // 重新加载商品数据
                returnToShop();

            } catch (Exception e) {
                player.sendMessage("§c✗ 删除商品时发生错误！");
                plugin.getLogger().severe("删除商品失败: " + e.getMessage());

                // 出错时返回编辑界面
                returnToEditGUI();
            }
        }

        /**
         * 返回编辑界面
         */
        private void returnToEditGUI() {
            player.closeInventory();
            EditGUI editGUI = new EditGUI(player, shopItem);
            player.openInventory(editGUI.getInventory());
            plugin.getPlayerEditGUIs().put(player.getUniqueId(), editGUI);
        }

        /**
         * 返回商店界面
         */
        private void returnToShop() {
            player.closeInventory();
            ShopGUI shopGUI = new ShopGUI(player);
            player.openInventory(shopGUI.getInventory());
            plugin.getPlayerGUIs().put(player.getUniqueId(), shopGUI);
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
// ========== 其他辅助方法 ==========

    /**
     * 获取商品信息
     */
    public ShopItem getShopItem(String itemId) {
        return shopItems.get(itemId);
    }

    /**
     * 获取所有商品
     */
    public Collection<ShopItem> getAllShopItems() {
        return shopItems.values();
    }

    /**
     * 模仿ItemBinder的经济系统初始化方法
     */
    private void setupEconomy() {
        // Vault 经济支持
        try {
            Class<?> economyClass = Class.forName("net.milkbowl.vault.economy.Economy");
            RegisteredServiceProvider<?> rsp = Bukkit.getServer().getServicesManager().getRegistration(economyClass);
            if (rsp != null) {
                vaultEconomy = rsp.getProvider();
                getLogger().info("已成功挂钩 Vault 经济系统！");
            } else {
                vaultEconomy = null;
                getLogger().warning("Vault 经济系统初始化失败：未找到经济服务提供者");
            }
        } catch (Exception e) {
            vaultEconomy = null;
            getLogger().warning("Vault 经济系统初始化失败: " + e.getMessage());
        }

        // PlayerPoints 支持
        try {
            Class<?> pointsClass = Class.forName("org.black_ixx.playerpoints.PlayerPoints");
            Object pointsPlugin = Bukkit.getPluginManager().getPlugin("PlayerPoints");
            if (pointsPlugin != null && pointsPlugin.getClass().getName().equals("org.black_ixx.playerpoints.PlayerPoints")) {
                Method getAPIMethod = pointsPlugin.getClass().getMethod("getAPI");
                playerPointsAPI = getAPIMethod.invoke(pointsPlugin);
                hasPlayerPoints = true;
                getLogger().info("已成功挂钩 PlayerPoints 点券系统！");
            } else {
                hasPlayerPoints = false;
                getLogger().warning("PlayerPoints 点券系统初始化失败：插件未加载或版本不兼容");
            }
        } catch (Exception e) {
            hasPlayerPoints = false;
            getLogger().warning("PlayerPoints 点券系统初始化失败: " + e.getMessage());
        }

        // 设置经济类型
        setEconomyType(currencyType);
    }

    /**
     * 模仿ItemBinder的设置经济类型方法
     */
    private boolean setEconomyType(String type) {
        if ("money".equals(type)) {
            if (vaultEconomy == null) {
                getLogger().warning("Vault 经济系统不可用！");
                return false;
            }
            ecoType = "money";
            return true;
        } else if ("points".equals(type)) {
            if (!hasPlayerPoints) {
                getLogger().warning("PlayerPoints 点券系统不可用！");
                return false;
            }
            ecoType = "points";
            return true;
        } else if ("both".equals(type)) {
            // 检查两种经济系统是否都可用
            if (vaultEconomy == null || !hasPlayerPoints) {
                getLogger().warning("无法设置为both模式，请检查经济插件是否完整安装");
                return false;
            }
            ecoType = "both";
            return true;
        }
        return false;
    }

    /**
     * 模仿ItemBinder的经济消耗验证和扣款方法
     */
    private boolean consumeMoney(Player player, double amount, String currencyType) {
        if (amount <= 0) {
            return true; // 免费
        }

        if ("money".equals(currencyType) || "both".equals(currencyType)) {
            return consumeVaultMoney(player, amount);
        } else if ("points".equals(currencyType)) {
            return consumePoints(player, (int) Math.round(amount));
        }

        player.sendMessage("§c经济系统配置错误！");
        return false;
    }

    /**
     * 模仿ItemBinder的Vault经济扣款方法
     */
    private boolean consumeVaultMoney(Player player, double amount) {
        if (vaultEconomy == null) {
            player.sendMessage("§c金币经济系统未就绪！");
            return false;
        }

        try {
            // 安全获取余额
            Method getBalanceMethod = vaultEconomy.getClass().getMethod("getBalance", OfflinePlayer.class);
            Object balanceObj = getBalanceMethod.invoke(vaultEconomy, player);
            double balance = convertToDouble(balanceObj);

            if (balance < amount) {
                player.sendMessage("§c金币不足！当前余额: §e" + balance + "§c, 需要: §e" + amount);
                return false;
            }

            // 安全扣款
            Method withdrawMethod = vaultEconomy.getClass().getMethod("withdrawPlayer", OfflinePlayer.class, double.class);
            Object result = withdrawMethod.invoke(vaultEconomy, player, amount);
            boolean success = convertToBoolean(result);

            if (success) {
                player.sendMessage("§a- §e" + amount + "§a金币");
                return true;
            } else {
                player.sendMessage("§c金币扣款失败！");
                return false;
            }

        } catch (Exception e) {
            getLogger().warning("Vault经济操作异常: " + e.getMessage());
            player.sendMessage("§c经济系统操作异常，购买失败！");
            return false;
        }
    }

    /**
     * 模仿ItemBinder的PlayerPoints扣款方法
     */
    private boolean consumePoints(Player player, int amount) {
        if (!hasPlayerPoints) {
            player.sendMessage("§c点券系统未就绪！");
            return false;
        }

        try {
            // PlayerPoints API 调用
            Method lookMethod = playerPointsAPI.getClass().getMethod("look", UUID.class);
            Method takeMethod = playerPointsAPI.getClass().getMethod("take", UUID.class, int.class);

            UUID uuid = player.getUniqueId();
            int balance = (Integer) lookMethod.invoke(playerPointsAPI, uuid);

            if (balance < amount) {
                player.sendMessage("§c点券不足！当前余额: §e" + balance + "§c, 需要: §e" + amount);
                return false;
            }

            Object result = takeMethod.invoke(playerPointsAPI, uuid, amount);
            boolean success = result instanceof Boolean ? (Boolean) result : true;

            if (success) {
                player.sendMessage("§a- §e" + amount + "§a点券");
                return true;
            }

        } catch (Exception e) {
            player.sendMessage("§c点券扣款失败！");
            getLogger().warning("PlayerPoints 操作异常: " + e.getMessage());
        }
        return false;
    }

    /**
     * 类型安全转换方法 - 模仿ItemBinder
     */
    private double convertToDouble(Object obj) {
        if (obj instanceof Double) return (Double) obj;
        if (obj instanceof Integer) return ((Integer) obj).doubleValue();
        if (obj instanceof Float) return ((Float) obj).doubleValue();
        return 0.0;
    }

    private boolean convertToBoolean(Object obj) {
        if (obj instanceof Boolean) return (Boolean) obj;
        return true; // 默认认为成功
    }

    /**
     * 加载配置文件
     */
    private void loadConfig() {
        try {
            reloadConfig();
            this.config = getConfig();

            // 加载商店设置
            this.shopTitle = config.getString("shop.title", "&6&l高级商店");
            this.shopRows = Math.max(1, Math.min(6, config.getInt("shop.rows", 6)));
            this.autoRefresh = config.getBoolean("shop.auto-refresh", true);
            this.refreshInterval = config.getInt("shop.refresh-interval", 10);
            this.itemsPerPage = config.getInt("shop.items-per-page", 45);
            this.purchaseConfirmation = config.getBoolean("shop.purchase-confirmation", true);
            this.confirmationTimeout = config.getInt("shop.confirmation-timeout", 30);

            // 加载经济设置 - 使用新的配置方式
            this.currencyType = config.getString("economy.currency-type", "both");
            this.exchangeRate = config.getDouble("economy.exchange-rate", 100.0);
            this.exchangeFee = config.getDouble("economy.exchange-fee", 5.0) / 100.0;
            this.minExchange = config.getDouble("economy.min-exchange", 1.0);
            this.maxExchange = config.getDouble("economy.max-exchange", 100000.0);
            this.enableCurrencyExchange = config.getBoolean("economy.enable-currency-exchange", true);

            // 加载商品设置
            this.defaultStock = config.getInt("items.default-stock", -1);
            this.allowSell = config.getBoolean("items.allow-sell", false);
            this.sellPriceRatio = config.getDouble("items.sell-price-ratio", 50.0) / 100.0;
            this.maxSellAmount = config.getInt("items.max-sell-amount", 64);
            this.autoSaveInterval = config.getInt("items.auto-save-interval", 5);

            // 验证配置完整性
            validateConfig();

            getLogger().info("配置加载完成: 商店行数=" + shopRows +
                    ", 货币类型=" + currencyType + ", 自动保存间隔=" + autoSaveInterval + "分钟");

        } catch (Exception e) {
            getLogger().severe("加载配置时发生严重错误: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 验证配置完整性
     */
    private void validateConfig() {
        // 检查经济设置
        if (!currencyType.equalsIgnoreCase("vault") &&
                !currencyType.equalsIgnoreCase("points") &&
                !currencyType.equalsIgnoreCase("both")) {
            getLogger().warning("无效的货币类型: " + currencyType + ", 使用默认值: both");
            currencyType = "both";
        }

        // 检查兑换比例
        if (exchangeRate <= 0) {
            getLogger().warning("兑换比例必须大于0, 使用默认值: 100.0");
            exchangeRate = 100.0;
        }

        // 检查商店行数范围
        if (shopRows < 1 || shopRows > 6) {
            getLogger().warning("商店行数必须在1-6之间, 使用默认值: 6");
            shopRows = 6;
        }

        getLogger().info("配置验证完成");
    }

    // ========== 经济操作方法 - 修改为使用新的经济系统 ==========
    public double getBalance(Player player, String currencyType) {
        if ("money".equals(currencyType) || "both".equals(currencyType)) {
            if (vaultEconomy == null) return 0;
            try {
                Method getBalanceMethod = vaultEconomy.getClass().getMethod("getBalance", OfflinePlayer.class);
                Object balanceObj = getBalanceMethod.invoke(vaultEconomy, player);
                return convertToDouble(balanceObj);
            } catch (Exception e) {
                getLogger().warning("获取金币余额失败: " + e.getMessage());
                return 0;
            }
        } else if ("points".equals(currencyType)) {
            if (!hasPlayerPoints) return 0;
            try {
                Method lookMethod = playerPointsAPI.getClass().getMethod("look", UUID.class);
                return (Integer) lookMethod.invoke(playerPointsAPI, player.getUniqueId());
            } catch (Exception e) {
                getLogger().warning("获取点券余额失败: " + e.getMessage());
                return 0;
            }
        }
        return 0;
    }

    public boolean withdraw(Player player, double amount, String currencyType) {
        if (amount <= 0) return true;
        return consumeMoney(player, amount, currencyType);
    }

    public boolean deposit(Player player, double amount, String currencyType) {
        if (amount <= 0) return true;

        if ("money".equals(currencyType) || "both".equals(currencyType)) {
            if (vaultEconomy == null) return false;
            try {
                Method depositMethod = vaultEconomy.getClass().getMethod("depositPlayer", OfflinePlayer.class, double.class);
                Object result = depositMethod.invoke(vaultEconomy, player, amount);
                return convertToBoolean(result);
            } catch (Exception e) {
                getLogger().warning("金币存款失败: " + e.getMessage());
                return false;
            }
        } else if ("points".equals(currencyType)) {
            if (!hasPlayerPoints) return false;
            try {
                Method giveMethod = playerPointsAPI.getClass().getMethod("give", UUID.class, int.class);
                Object result = giveMethod.invoke(playerPointsAPI, player.getUniqueId(), (int) Math.round(amount));
                return result instanceof Boolean ? (Boolean) result : true;
            } catch (Exception e) {
                getLogger().warning("点券存款失败: " + e.getMessage());
                return false;
            }
        }
        return false;
    }

    public String getCurrencyDisplayName(String currencyType) {
        if ("money".equals(currencyType)) {
            return "金币";
        } else if ("points".equals(currencyType)) {
            return "点券";
        } else if ("both".equals(currencyType)) {
            return "金币/点券";
        }
        return "货币";
    }

    // 其他方法保持不变...
    // [原有的商品管理、奖励系统、购买系统、命令处理、GUI系统等方法保持不变]

    // ========== 命令处理 ==========
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        switch (command.getName().toLowerCase()) {
            case "shop":
                return handleShopCommand(sender, args);
            case "shopadmin":
                return handleShopAdminCommand(sender, args);
            default:
                return false;
        }
    }

    // 添加经济类型设置命令
    private boolean handleShopAdminCommand(CommandSender sender, String[] args) {
        if (!sender.hasPermission("advancedshop.admin")) {
            sender.sendMessage(getMessage("no-permission"));
            return true;
        }

        if (args.length == 0) {
            sendAdminHelp(sender);
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "seteco":
                return handleSetEcoCommand(sender, args);
            case "add":
                return handleAddCommand(sender, args);
            case "remove":
                return handleRemoveCommand(sender, args);
            case "list":
                // 支持多种列表模式
                if (args.length > 1) {
                    switch (args[1].toLowerCase()) {
                        case "detail":
                            return handleDetailListCommand(sender);
                        case "simple":
                        case "id":
                            return handleSimpleIDListCommand(sender);  // 简洁ID列表
                        default:
                            return handleListCommand(sender);  // 默认详细列表
                    }
                }
                return handleListCommand(sender);  // 默认详细列表
            case "reload":
                return handleReloadCommand(sender);
            case "give":
                return handleGiveCommand(sender, args);
            case "help":
                sendAdminHelp(sender);
                return true;
            default:
                sendAdminHelp(sender);
                return true;
        }
    }
    /**
     * 处理详细商品列表命令
     */
    private boolean handleDetailListCommand(CommandSender sender) {
        if (!sender.hasPermission("advancedshop.admin")) {
            sender.sendMessage(getMessage("no-permission"));
            return true;
        }

        if (shopItems.isEmpty()) {
            sender.sendMessage("§e当前没有任何商品。");
            return true;
        }

        // 发送详细的商品统计信息
        sender.sendMessage("§6===== 商店商品详细统计 =====");

        int totalItems = shopItems.size();
        int unlimitedItems = 0;
        int moneyItems = 0;
        int pointsItems = 0;
        Map<Integer, Integer> itemsPerPage = new HashMap<>();

        for (ShopItem item : shopItems.values()) {
            // 统计无限库存商品
            if (item.getStock() == -1) {
                unlimitedItems++;
            }

            // 统计货币类型
            if ("money".equals(item.getCurrency())) {
                moneyItems++;
            } else if ("points".equals(item.getCurrency())) {
                pointsItems++;
            }

            // 统计每页商品数量
            itemsPerPage.merge(item.getPage(), 1, Integer::sum);
        }

        sender.sendMessage("§a总商品数: §e" + totalItems);
        sender.sendMessage("§a货币分布: §6金币§7: " + moneyItems + " §b点券§7: " + pointsItems);
        sender.sendMessage("§a库存类型: §2无限§7: " + unlimitedItems + " §6有限§7: " + (totalItems - unlimitedItems));

        // 显示每页商品分布
        if (!itemsPerPage.isEmpty()) {
            sender.sendMessage("§a页面分布:");
            for (Map.Entry<Integer, Integer> entry : itemsPerPage.entrySet()) {
                sender.sendMessage("  §7第 " + (entry.getKey() + 1) + " 页: §e" + entry.getValue() + " 个商品");
            }
        }

        // 显示所有商品的详细信息
        sender.sendMessage("§6===== 所有商品详情 =====");
        return handleListCommand(sender);
    }
    /**
     * 处理设置经济类型命令 - 模仿ItemBinder
     */
    private boolean handleSetEcoCommand(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage("§e用法: /shopadmin seteco <money|points|both>");
            sender.sendMessage("§6money §7- 使用金币经济系统 (Vault)");
            sender.sendMessage("§6points §7- 使用点券经济系统 (PlayerPoints)");
            sender.sendMessage("§6both §7- 同时使用两种经济系统");
            return true;
        }

        String type = args[1].toLowerCase();
        if (setEconomyType(type)) {
            String typeName = "money".equals(type) ? "金币" :
                    "points".equals(type) ? "点券" : "金币/点券";
            sender.sendMessage("§a已设置经济系统为: " + typeName);

            // 保存配置到文件
            config.set("economy.currency-type", type);
            saveConfig();
        } else {
            sender.sendMessage("§c经济系统设置失败！请检查相关插件是否安装。");
        }
        return true;
    }

    /**
     * 更新管理帮助信息
     */
    private void sendAdminHelp(CommandSender sender) {
        sender.sendMessage(getMessage("prefix") + "§6===== 商店管理命令 =====");
        sender.sendMessage("§e/shopadmin add <ID> <价格> [货币] [库存] §7- 添加商品（手持物品）");
        sender.sendMessage("§e/shopadmin remove <ID> §7- 移除商品");
        sender.sendMessage("§e/shopadmin list [detail] §7- 列出商品（detail查看详情）");
        sender.sendMessage("§e/shopadmin give <玩家> <ID> §7- 给予玩家商品");
        sender.sendMessage("§e/shopadmin seteco <money|points|both> §7- 设置经济类型");
        sender.sendMessage("§e/shopadmin reload §7- 重载配置");
        sender.sendMessage("§e/shopadmin help §7- 显示帮助");

        // 显示当前商品统计
        if (!shopItems.isEmpty()) {
            sender.sendMessage("§a当前商品总数: §e" + shopItems.size() + " §a- 使用 §e/shopadmin list §a查看详情");
        }
    }

    // TabCompleter 实现
    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> completions = new ArrayList<>();

        if (!(sender instanceof Player) && !sender.hasPermission("advancedshop.admin")) {
            return completions; // 非玩家且无管理员权限返回空列表
        }

        String commandName = command.getName().toLowerCase();

        switch (commandName) {
            case "shop":
                // /shop help
                if (args.length == 1) {
                    completions.add("help");
                }
                break;

            case "shopadmin":
                completions = handleShopAdminTabComplete(sender, args);
                break;
        }

        // 过滤匹配当前输入的内容
        return filterCompletions(args, completions);
    }

    /**
     * 处理商店管理命令的Tab补全 - 完善add命令版本
     */
    private List<String> handleShopAdminTabComplete(CommandSender sender, String[] args) {
        List<String> completions = new ArrayList<>();

        if (!sender.hasPermission("advancedshop.admin")) {
            return completions;
        }

        switch (args.length) {
            case 1: // 主命令
                completions.addAll(Arrays.asList(
                        "seteco", "add", "remove", "list", "reload", "give", "help"
                ));
                break;

            case 2: // 子命令参数
                String subCommand = args[0].toLowerCase();
                switch (subCommand) {
                    case "seteco":
                        completions.addAll(Arrays.asList("money", "points", "both"));
                        break;

                    case "remove":
                    case "give":
                        // 商品ID补全
                        completions.addAll(getAllItemIds());
                        break;

                    case "add":
                        // 添加命令的第二个参数：新商品ID建议
                        completions.addAll(getNewItemIdSuggestions(sender));
                        break;

                    case "list":
                        // 列表命令的详细模式
                        completions.addAll(Arrays.asList("detail", "simple", "id"));
                        break;
                }
                break;

            case 3: // 第三个参数 - 价格
                if ("add".equals(args[0].toLowerCase())) {
                    completions.addAll(getPriceSuggestions());
                } else if ("give".equals(args[0].toLowerCase())) {
                    // 给予命令的第三个参数：商品ID补全
                    if (isValidPlayerName(args[1])) {
                        completions.addAll(getAllItemIds());
                    }
                }
                break;

            case 4: // 第四个参数 - 货币类型
                if ("add".equals(args[0].toLowerCase())) {
                    completions.addAll(Arrays.asList("money", "points"));
                }
                break;

            case 5: // 第五个参数 - 库存
                if ("add".equals(args[0].toLowerCase())) {
                    completions.addAll(getStockSuggestions());
                }
                break;
        }

        return filterCompletions(args, completions);
    }

    /**
     * 获取新商品ID建议 - 基于玩家手持物品和常用ID
     */
    private List<String> getNewItemIdSuggestions(CommandSender sender) {
        List<String> suggestions = new ArrayList<>();

        // 基于玩家手持物品生成建议
        if (sender instanceof Player) {
            Player player = (Player) sender;
            ItemStack handItem = player.getInventory().getItemInMainHand();

            if (handItem != null && handItem.getType() != Material.AIR) {
                String materialName = handItem.getType().name().toLowerCase();

                // 生成多种ID格式建议
                suggestions.add(materialName); // 基础材料名
                suggestions.add(materialName + "_item"); // 带后缀
                suggestions.add("shop_" + materialName); // 带前缀
                suggestions.add("my_" + materialName); // 个性化前缀

                // 如果有显示名称，基于显示名称生成建议
                if (handItem.hasItemMeta() && handItem.getItemMeta().hasDisplayName()) {
                    String displayName = handItem.getItemMeta().getDisplayName()
                            .replace("§", "").replace("&", "").toLowerCase();
                    String cleanName = displayName.replaceAll("[^a-zA-Z0-9]", "_");
                    if (!cleanName.isEmpty() && cleanName.length() > 2) {
                        suggestions.add(cleanName);
                        suggestions.add("item_" + cleanName);
                    }
                }
            }
        }

        // 添加常用商品ID建议
        suggestions.addAll(Arrays.asList(
                "diamond_sword", "iron_sword", "golden_sword",
                "diamond_pickaxe", "iron_pickaxe", "golden_pickaxe",
                "diamond_axe", "iron_axe", "golden_axe",
                "diamond_chestplate", "iron_chestplate", "golden_chestplate",
                "golden_apple", "enchanted_golden_apple",
                "exp_bottle", "ender_pearl", "eye_of_ender",
                "enchanted_book", "written_book", "writable_book",
                "nether_star", "dragon_egg", "totem_of_undying",
                "elytra", "firework_rocket", "firework_star",
                "potion", "splash_potion", "lingering_potion"
        ));

        return suggestions;
    }

    /**
     * 获取价格建议值
     */
    private List<String> getPriceSuggestions() {
        Set<String> prices = new HashSet<>();

        // 常用价格阶梯
        prices.addAll(Arrays.asList(
                "10", "50", "100", "500", "1000", "5000",
                "10000", "50000", "100000"
        ));

        // 从现有商品中获取价格用于参考
        for (ShopItem item : shopItems.values()) {
            double price = item.getPrice();
            if (price > 0) {
                // 添加整数价格
                if (price == (int) price) {
                    prices.add(String.valueOf((int) price));
                } else {
                    // 对于小数价格，保留一位小数
                    prices.add(String.format("%.1f", price));
                }
            }
        }

        List<String> sortedPrices = new ArrayList<>(prices);
        sortedPrices.sort((a, b) -> {
            try {
                return Double.compare(Double.parseDouble(a), Double.parseDouble(b));
            } catch (NumberFormatException e) {
                return a.compareTo(b);
            }
        });

        return sortedPrices;
    }

    /**
     * 获取库存建议值
     */
    private List<String> getStockSuggestions() {
        Set<String> stocks = new HashSet<>();

        // 常用库存值
        stocks.addAll(Arrays.asList("-1", "1", "5", "10", "16", "32", "64", "128", "256", "512", "1024"));

        // 从现有商品中获取库存值用于参考
        for (ShopItem item : shopItems.values()) {
            int stock = item.getStock();
            if (stock != 0) { // 排除0库存
                stocks.add(String.valueOf(stock));
            }
        }

        List<String> sortedStocks = new ArrayList<>(stocks);
        sortedStocks.sort((a, b) -> {
            try {
                return Integer.compare(Integer.parseInt(a), Integer.parseInt(b));
            } catch (NumberFormatException e) {
                return a.compareTo(b);
            }
        });

        return sortedStocks;
    }

    /**
     * 验证玩家名称是否有效
     */
    private boolean isValidPlayerName(String playerName) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getName().equalsIgnoreCase(playerName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 获取所有商品ID列表
     */
    private List<String> getAllItemIds() {
        return new ArrayList<>(shopItems.keySet());
    }

    /**
     * 过滤补全列表，只返回匹配当前输入的内容
     */
    private List<String> filterCompletions(String[] args, List<String> completions) {
        if (completions.isEmpty()) {
            return completions;
        }

        String currentArg = args[args.length - 1].toLowerCase();
        List<String> filtered = new ArrayList<>();

        for (String completion : completions) {
            if (completion.toLowerCase().startsWith(currentArg)) {
                filtered.add(completion);
            }
        }

        // 如果没有匹配项，返回原始列表（让Bukkit处理）
        return filtered.isEmpty() ? completions : filtered;
    }

    /**
     * 获取商品材料的Tab补全（用于添加商品时）
     */
    private List<String> getMaterialCompletions(String input) {
        List<String> materials = new ArrayList<>();
        for (Material material : Material.values()) {
            if (material.isItem() && !material.isLegacy()) {
                String materialName = material.name().toLowerCase();
                if (input.isEmpty() || materialName.contains(input.toLowerCase())) {
                    materials.add(materialName);
                }
            }
        }
        return materials;
    }

    /**
     * 设置玩家编辑模式状态（Boolean版本）- 修复方法
     */
    public void setPlayerEditMode(UUID playerId, boolean enabled) {
        // 修复：使用正确的Map存储boolean值
        playerEditStates.put(playerId, enabled);
    }

    /**
     * 清除玩家编辑模式状态
     */
    public void clearPlayerEditMode(UUID playerId) {
        playerEditModes.remove(playerId);
    }
    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public static Advancedshop getInstance() {
        return instance;
    }

    // ========== 内部类定义 ==========
    public class ShopGUI implements InventoryHolder {
        private final Player player;
        private Inventory inventory;
        private int currentPage = 0; // 添加缺失的变量声明
        private final Map<Integer, String> slotToItemId = new HashMap<>(); // 添加缺失的变量声明
        private final Advancedshop plugin; // 添加plugin字段
        public ShopGUI(Player player) {
            this.player = player;
            this.plugin = Advancedshop.getInstance(); // 初始化
            createInventory();
        }

        // 在 ShopGUI 类中添加以下方法
        private ShopItem getEditingShopItem(Player player) {
            return plugin.playerEditingItems.get(player.getUniqueId());
        }

        private boolean giveItemRewardLegacy(ConfigurationSection rewardData) {
            try {
                String itemType = rewardData.getString("item-type", "STONE");
                Material material = Material.getMaterial(itemType);
                if (material == null) {
                    material = Material.STONE;
                }

                int amount = rewardData.getInt("amount", 1);
                ItemStack item = new ItemStack(material, amount);

                // 设置显示名称
                if (rewardData.contains("display-name")) {
                    ItemMeta meta = item.getItemMeta();
                    if (meta != null) {
                        meta.setDisplayName(rewardData.getString("display-name"));
                        item.setItemMeta(meta);
                    }
                }

                // 设置附魔
                if (rewardData.contains("enchantments")) {
                    ConfigurationSection enchantSection = rewardData.getConfigurationSection("enchantments");
                    if (enchantSection != null) {
                        ItemMeta meta = item.getItemMeta();
                        for (String enchantKey : enchantSection.getKeys(false)) {
                            org.bukkit.enchantments.Enchantment enchantment =
                                    org.bukkit.enchantments.Enchantment.getByKey(
                                            org.bukkit.NamespacedKey.minecraft(enchantKey));
                            if (enchantment != null) {
                                int level = enchantSection.getInt(enchantKey, 1);
                                meta.addEnchant(enchantment, level, true);
                            }
                        }
                        item.setItemMeta(meta);
                    }
                }

                // 设置Lore
                if (rewardData.contains("lore")) {
                    ItemMeta meta = item.getItemMeta();
                    meta.setLore(rewardData.getStringList("lore"));
                    item.setItemMeta(meta);
                }

                return giveItemToPlayer(item);

            } catch (Exception e) {
                plugin.getLogger().warning("发放传统物品奖励失败: " + e.getMessage());
                return false;
            }
        }

        /**
         * 添加导航按钮 - 增强版本（包含编辑按钮）
         */
        private void addNavigationButtons() {
            int inventorySize = inventory.getSize();

            // 添加上一页按钮（如果有上一页）
            if (currentPage > 0) {
                ItemStack previousPage = createNavigationItem(Material.ARROW, "§a上一页",
                        Collections.singletonList("§7点击切换到上一页"));
                inventory.setItem(inventorySize - 9, previousPage); // 左下角
            }

            // 添加页面信息
            ItemStack pageInfo = createNavigationItem(Material.PAPER, "§6第 " + (currentPage + 1) + " 页",
                    Arrays.asList("§7当前页面: " + (currentPage + 1)));
            inventory.setItem(inventorySize - 5, pageInfo);

            // 添加下一页按钮（如果有下一页）
            if (hasNextPage()) {
                ItemStack nextPage = createNavigationItem(Material.ARROW, "§a下一页",
                        Collections.singletonList("§7点击切换到下一页"));
                inventory.setItem(inventorySize - 1, nextPage); // 右下角
            }

            // 添加兑换货币按钮（所有玩家可见）
            List<String> convertLore = new ArrayList<>(Arrays.asList(
                    "§7点击打开点券兑换金币界面",
                    "§7把点券按当前汇率兑换成金币",
                    "§c点券需充值获得，金币不能兑换点券"));
            if (player.hasPermission("advancedshop.admin")) {
                convertLore.add("");
                convertLore.add("§e编辑模式中 §f右键 §e此按钮可调整汇率");
            }
            ItemStack convertButton = createNavigationItem(Material.GOLD_INGOT, "§6兑换货币", convertLore);
            inventory.setItem(inventorySize - 4, convertButton);

            // 添加关闭按钮
            ItemStack closeButton = createNavigationItem(Material.BARRIER, "§c关闭商店",
                    Collections.singletonList("§7点击关闭商店界面"));
            inventory.setItem(inventorySize - 3, closeButton);

            // 添加编辑按钮（仅对管理员显示）
            if (player.hasPermission("advancedshop.admin")) {
                ItemStack editButton = createNavigationItem(Material.WRITABLE_BOOK, "§e编辑模式",
                        Arrays.asList("§7点击进入编辑模式", "§a管理员功能"));
                inventory.setItem(inventorySize - 6, editButton); // 编辑按钮位置

                // 新增物品按钮（编辑模式旁边）
                ItemStack addButton = createNavigationItem(Material.EMERALD, "§a新增物品",
                        Arrays.asList("§7点击打开上架界面", "§7放入物品保存后直接上架到首页",
                                "§7放1件=单个商品 §7| §7放多件=套装商品", "§a管理员功能"));
                inventory.setItem(inventorySize - 7, addButton); // 新增物品按钮位置
            }
        }
        private void createInventory() {
            String title = Advancedshop.getInstance().getConfig().getString("shop.title", "§6§l高级商店");
            int rows = Math.max(1, Math.min(6, Advancedshop.getInstance().getConfig().getInt("shop.rows", 6)));
            inventory = Bukkit.createInventory(this, rows * 9, ChatColor.translateAlternateColorCodes('&', title));
            updateInventory();
        }

        public void updateInventory() {
            inventory.clear();
            slotToItemId.clear();

            // 添加商品到GUI
            for (Advancedshop.ShopItem item : Advancedshop.getInstance().getAllShopItems()) {
                if (item.getPage() == currentPage && item.getSlot() >= 0 && item.getSlot() < inventory.getSize()) {
                    ItemStack displayItem = item.createDisplayItem();
                    if (displayItem != null) {
                        inventory.setItem(item.getSlot(), displayItem);
                        slotToItemId.put(item.getSlot(), item.getId());
                    }
                }
            }

            // 添加翻页按钮
            addNavigationButtons();
        }

        private ItemStack createNavigationItem(Material material, String name, List<String> lore) {
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(name);
                meta.setLore(lore);
                item.setItemMeta(meta);
            }
            return item;
        }

        private boolean hasNextPage() {
            return Advancedshop.getInstance().getAllShopItems().stream()
                    .anyMatch(item -> item.getPage() > currentPage);
        }

        public void handleClick(InventoryClickEvent event) {
            event.setCancelled(true);
            int slot = event.getRawSlot();

            // 检查是否是导航按钮点击
            if (slot >= inventory.getSize()) {
                return;
            }

            // 处理编辑按钮点击 - 修复版本
            if (slot == inventory.getSize() - 6 && player.hasPermission("advancedshop.admin")) {
                // 切换编辑模式
                toggleEditMode();
                return;
            }

            // 处理新增物品按钮点击
            if (slot == inventory.getSize() - 7 && player.hasPermission("advancedshop.admin")) {
                openAddItemGUI();
                return;
            }

            // 处理翻页按钮
            if (slot == inventory.getSize() - 9 && currentPage > 0) {
                // 上一页
                currentPage--;
                updateInventory();
            } else if (slot == inventory.getSize() - 1 && hasNextPage()) {
                // 下一页
                currentPage++;
                updateInventory();
            } else if (slot == inventory.getSize() - 4) {
                // 兑换货币按钮：编辑模式+管理员+右键 → 汇率编辑界面；否则玩家兑换界面
                if (!enableCurrencyExchange) {
                    player.sendMessage("§c货币兑换功能未启用（economy.enable-currency-exchange）！");
                    return;
                }
                if (isInEditMode() && event.isRightClick() && player.hasPermission("advancedshop.admin")) {
                    openExchangeRateEditGUI();
                } else {
                    openExchangeGUI();
                }
            } else if (slot == inventory.getSize() - 3) {
                // 关闭商店
                player.closeInventory();
            } else {
                // 处理商品点击
                String itemId = slotToItemId.get(slot);
                if (itemId != null) {
                    Advancedshop.ShopItem shopItem = Advancedshop.getInstance().getShopItem(itemId);
                    if (shopItem != null) {
                        handleItemClick(shopItem, event.isRightClick());
                    }
                }
            }
        }

        /**
         * 打开点券兑换金币界面（普通玩家）
         */
        private void openExchangeGUI() {
            player.closeInventory();
            ExchangeGUI exchangeGUI = new ExchangeGUI(player);
            player.openInventory(exchangeGUI.getInventory());
            plugin.getPlayerExchangeGUIs().put(player.getUniqueId(), exchangeGUI);
        }

        /**
         * 打开汇率编辑界面（编辑模式+管理员+右键）
         */
        private void openExchangeRateEditGUI() {
            player.closeInventory();
            ExchangeRateEditGUI rateGUI = new ExchangeRateEditGUI(player);
            player.openInventory(rateGUI.getInventory());
            plugin.getPlayerExchangeRateGUIs().put(player.getUniqueId(), rateGUI);
        }

        /**
         * 打开新增物品界面 - 放入物品保存后直接上架首页
         */
        private void openAddItemGUI() {
            player.closeInventory();
            AddItemGUI addGUI = new AddItemGUI(player);
            player.openInventory(addGUI.getInventory());
            plugin.getPlayerAddItemGUIs().put(player.getUniqueId(), addGUI);
        }

        /**
         * 切换编辑模式 - 新增方法
         */
        private void toggleEditMode() {
            boolean currentMode = isInEditMode();
            setEditMode(!currentMode);

            String message = currentMode ? "§a已退出编辑模式" : "§6已进入编辑模式";
            player.sendMessage(message);

            if (!currentMode) {
                player.sendMessage("§e右键点击商品可进入编辑界面");
            }

            // 刷新界面显示
            updateInventory();
        }

        /**
         * 处理商品点击事件 - 增强版本（支持套装预览）
         */
        private void handleItemClick(Advancedshop.ShopItem shopItem, boolean isRightClick) {
            if (isInEditMode() && isRightClick && player.hasPermission("advancedshop.admin")) {
                // 编辑模式下的右键点击：进入编辑界面
                openEditGUI(shopItem);
            } else if (shopItem.isBundle() && isRightClick) {
                // 普通模式下的右键点击套装：显示详细预览
                showBundlePreview(shopItem);
            } else {
                // 左键点击：购买商品
                handleItemPurchase(shopItem);
            }
        }

        /**
         * 显示套装预览界面
         */
        private void showBundlePreview(Advancedshop.ShopItem shopItem) {
            try {
                player.closeInventory();

                // 创建预览界面
                Inventory previewInv = Bukkit.createInventory(null, 54,
                        "§6套装预览: " + shopItem.getDisplayName());

                // 设置界面内容
                setupBundlePreview(previewInv, shopItem);

                // 打开预览界面
                player.openInventory(previewInv);

                // 播放预览音效
                try {
                    player.playSound(player.getLocation(),
                            org.bukkit.Sound.BLOCK_CHEST_OPEN, 1.0f, 1.0f);
                } catch (Exception e) {
                    // 忽略音效错误
                }

            } catch (Exception e) {
                player.sendMessage("§c打开套装预览失败！");
                plugin.getLogger().warning("显示套装预览失败: " + e.getMessage());
            }
        }

        /**
         * 设置套装预览界面 - 规范化版本
         */
        private void setupBundlePreview(Inventory inventory, Advancedshop.ShopItem shopItem) {
            // 清空界面
            inventory.clear();

            // 定义物品展示区域边界（基于findAvailableSlot标准）
            final int START_ROW = 1;        // 第2行（0-based索引）
            final int END_ROW = 4;          // 倒数第2行（54槽位界面中为第5行）
            final int START_COL = 1;        // 第2列
            final int END_COL = 7;          // 第8列

            // 添加标题信息（居中显示）
            ItemStack infoItem = new ItemStack(Material.BOOK);
            ItemMeta infoMeta = infoItem.getItemMeta();
            if (infoMeta != null) {
                infoMeta.setDisplayName("§6" + shopItem.getDisplayName());

                List<String> lore = new ArrayList<>();
                lore.add("§7套装商品预览");
                lore.add("§7价格: §e" + shopItem.getPrice() + " " +
                        plugin.getCurrencyDisplayName(shopItem.getCurrency()));
                lore.add("§7包含物品: §a" + shopItem.getBundleItems().size() + " 件");
                lore.add("");
                lore.add("§a左键点击任意位置返回商店");
                lore.add("§eShift+左键立即购买此套装");

                infoMeta.setLore(lore);
                infoItem.setItemMeta(infoMeta);
            }
            inventory.setItem(4, infoItem); // 第1行居中

            // 在规范区域内显示套装物品
            List<ItemStack> bundleItems = shopItem.getBundleItems();
            int itemsPerRow = END_COL - START_COL + 1; // 每行7个槽位
            int totalRows = END_ROW - START_ROW + 1;   // 总共4行
            int maxDisplayItems = itemsPerRow * totalRows; // 最多28个物品

            int displayedCount = 0;

            // 按行优先顺序在规范区域内放置物品
            for (int row = START_ROW; row <= END_ROW && displayedCount < bundleItems.size(); row++) {
                for (int col = START_COL; col <= END_COL && displayedCount < bundleItems.size(); col++) {
                    int slot = row * 9 + col;
                    ItemStack item = bundleItems.get(displayedCount);

                    if (item != null) {
                        // 复制物品并添加预览标识
                        ItemStack displayItem = item.clone();
                        ItemMeta meta = displayItem.getItemMeta();

                        if (meta != null) {
                            List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();
                            lore.add("");
                            lore.add("§7套装物品 #" + (displayedCount + 1));
                            lore.add("§7位置: §e(" + (row + 1) + "," + (col + 1) + ")");
                            meta.setLore(lore);
                            displayItem.setItemMeta(meta);
                        }

                        inventory.setItem(slot, displayItem);
                    }
                    displayedCount++;
                }
            }

            // 如果物品数量超过显示区域，添加提示
            if (bundleItems.size() > maxDisplayItems) {
                ItemStack moreItem = new ItemStack(Material.PAPER);
                ItemMeta moreMeta = moreItem.getItemMeta();
                if (moreMeta != null) {
                    moreMeta.setDisplayName("§6... 还有 " + (bundleItems.size() - maxDisplayItems) + " 件物品");
                    moreMeta.setLore(Arrays.asList(
                            "§7套装包含 " + bundleItems.size() + " 件物品",
                            "§7当前显示前 " + maxDisplayItems + " 件",
                            "§7购买后可获得完整套装"
                    ));
                    moreItem.setItemMeta(moreMeta);
                }
                // 放在规范区域的最后一个槽位
                int lastSlot = END_ROW * 9 + END_COL;
                inventory.setItem(lastSlot, moreItem);
            }

            // 功能按钮区域（界面底部）
            addPreviewFunctionButtons(inventory, shopItem);
        }

        /**
         * 添加预览界面功能按钮
         */
        private void addPreviewFunctionButtons(Inventory inventory, Advancedshop.ShopItem shopItem) {
            // 返回按钮（左下角）
            ItemStack backButton = new ItemStack(Material.ARROW);
            ItemMeta backMeta = backButton.getItemMeta();
            if (backMeta != null) {
                backMeta.setDisplayName("§a返回商店");
                backMeta.setLore(Arrays.asList("§7点击返回商店界面"));
                backButton.setItemMeta(backMeta);
            }
            inventory.setItem(45, backButton); // 第6行第1列

            // 页面信息（底部居中）
            ItemStack pageInfo = new ItemStack(Material.MAP);
            ItemMeta pageMeta = pageInfo.getItemMeta();
            if (pageMeta != null) {
                pageMeta.setDisplayName("§6套装预览");
                pageMeta.setLore(Arrays.asList(
                        "§7物品展示区域: §e第2-5行, 第2-8列",
                        "§7符合商店槽位规范标准"
                ));
                pageInfo.setItemMeta(pageMeta);
            }
            inventory.setItem(49, pageInfo); // 第6行第5列

            // 立即购买按钮（右下角）
            ItemStack buyButton = new ItemStack(Material.EMERALD);
            ItemMeta buyMeta = buyButton.getItemMeta();
            if (buyMeta != null) {
                buyMeta.setDisplayName("§e立即购买套装");
                buyMeta.setLore(Arrays.asList(
                        "§7价格: §6" + shopItem.getPrice() + " " +
                                plugin.getCurrencyDisplayName(shopItem.getCurrency()),
                        "",
                        "§aShift+左键立即购买"
                ));
                buyButton.setItemMeta(buyMeta);
            }
            inventory.setItem(53, buyButton); // 第6行第9列
        }

        /**
         * 打开商品编辑界面 - 新增方法
         */
        private void openEditGUI(Advancedshop.ShopItem shopItem) {
            try {
                player.closeInventory();

                // 使用插件实例打开编辑GUI
                plugin.openEditGUI(player, shopItem);

            } catch (Exception e) {
                player.sendMessage("§c打开编辑界面时发生错误！");
                plugin.getLogger().warning("打开编辑GUI失败: " + e.getMessage());

                // 出错时重新打开商店界面
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    open();
                }, 20L);
            }
        }
        /**
         * 打开编辑模式选择器 - 新增方法
         */
        private void openEditModeSelector() {
            try {
                player.closeInventory();

                // 发送编辑模式提示信息
                player.sendMessage("§6===== 编辑模式已激活 =====");
                player.sendMessage("§a左键点击商品 §7- 正常购买");
                player.sendMessage("§e右键点击商品 §7- 进入编辑界面");
                player.sendMessage("§6再次点击编辑按钮返回正常模式");

                // 设置编辑模式状态
                setEditMode(true);

                // 播放音效提示
                try {
                    player.playSound(player.getLocation(),
                            org.bukkit.Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.0f);
                } catch (Exception e) {
                    // 忽略音效错误
                }

                // 延迟重新打开商店界面
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    open();
                }, 10L);

            } catch (Exception e) {
                player.sendMessage("§c切换编辑模式时发生错误！");
                plugin.getLogger().warning("打开编辑模式选择器失败: " + e.getMessage());
            }
        }

        /**
         * 设置编辑模式状态 - 新增方法
         */
        private void setEditMode(boolean enabled) {
            // 存储编辑模式状态到主插件实例
            plugin.setPlayerEditMode(player.getUniqueId(), enabled);
        }

        /**
         * 检查是否处于编辑模式 - 新增方法
         */
        private boolean isInEditMode() {
            return plugin.isPlayerInEditMode(player.getUniqueId());
        }

        /**
         * 处理商品购买 - 增强版本（支持套装）
         */
        private void handleItemPurchase(Advancedshop.ShopItem shopItem) {
            Advancedshop plugin = Advancedshop.getInstance();

            // 检查权限
            if (!player.hasPermission("advancedshop.use")) {
                player.sendMessage(plugin.getMessage("no-permission"));
                return;
            }

            // 检查库存
            if (shopItem.getStock() == 0) {
                player.sendMessage("§c该商品已售罄！");
                return;
            }

            // 检查余额
            double price = shopItem.getPrice();
            String currency = shopItem.getCurrency();
            double balance = plugin.getBalance(player, currency);

            if (balance < price) {
                String currencyName = plugin.getCurrencyDisplayName(currency);
                player.sendMessage("§c" + currencyName + "不足！需要: §e" + price + "§c, 当前余额: §e" + balance);
                return;
            }

            // 执行购买
            if (executePurchase(shopItem)) {
                // 发放奖励
                if (giveReward(shopItem)) {
                    player.sendMessage("§a✓ 购买成功！");

                    // 更新库存和冷却
                    updateItemAfterPurchase(shopItem);

                    // 播放音效
                    try {
                        player.playSound(player.getLocation(),
                                org.bukkit.Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.0f);
                    } catch (Exception e) {
                        // 忽略音效错误
                    }

                } else {
                    // 奖励发放失败，退款
                    plugin.deposit(player, price, currency);
                    player.sendMessage("§c✗ 购买失败！奖励发放异常，已自动退款。");
                }
            } else {
                player.sendMessage("§c✗ 购买失败！请检查经济系统状态。");
            }
        }

        /**
         * 执行购买扣款 - 增强版本（支持套装）
         */
        private boolean executePurchase(Advancedshop.ShopItem shopItem) {
            Advancedshop plugin = Advancedshop.getInstance();
            double price = shopItem.getPrice();
            String currency = shopItem.getCurrency();

            // 扣款
            if (plugin.withdraw(player, price, currency)) {
                String currencyName = plugin.getCurrencyDisplayName(currency);
                player.sendMessage("§a- §e" + price + "§a" + currencyName);
                return true;
            }
            return false;
        }

        /**
         * 发放奖励 - 增强版本（支持套装）
         */
        private boolean giveReward(Advancedshop.ShopItem shopItem) {
            try {
                if (shopItem.isBundle()) {
                    // 套装商品发放逻辑
                    return giveBundleReward(shopItem);
                } else {
                    // 单个商品发放逻辑
                    return giveSingleReward(shopItem);
                }
            } catch (Exception e) {
                plugin.getLogger().warning("发放奖励时发生错误: " + e.getMessage());
                return false;
            }
        }

        /**
         * 发放套装奖励 - 新增方法
         */
        private boolean giveBundleReward(Advancedshop.ShopItem shopItem) {
            try {
                List<ItemStack> failedItems = new ArrayList<>();

                // 发放套装中的所有物品
                for (ItemStack item : shopItem.getBundleItems()) {
                    HashMap<Integer, ItemStack> leftOver = player.getInventory().addItem(item.clone());
                    if (!leftOver.isEmpty()) {
                        failedItems.addAll(leftOver.values());
                    }
                }

                // 处理背包已满的情况
                if (!failedItems.isEmpty()) {
                    for (ItemStack item : failedItems) {
                        player.getWorld().dropItem(player.getLocation(), item);
                    }
                    player.sendMessage("§6背包已满，部分物品已掉落在地面上！");
                }

                player.sendMessage("§a✓ 成功获得套装: " + shopItem.getDisplayName());
                player.sendMessage("§7包含 " + shopItem.getBundleItems().size() + " 件物品");

                return true;

            } catch (Exception e) {
                player.sendMessage("§c✗ 发放套装奖励失败！");
                plugin.getLogger().warning("发放套装奖励时发生错误: " + e.getMessage());
                return false;
            }
        }

        /**
         * 发放单个商品奖励 - 修复版本（基于套装发放逻辑标准）
         */
        private boolean giveSingleReward(Advancedshop.ShopItem shopItem) {
            try {
                Player player = this.player;
                Advancedshop plugin = Advancedshop.getInstance();

                // 1. 验证商品有效性
                if (shopItem == null) {
                    player.sendMessage("§c✗ 商品数据无效，发放奖励失败！");
                    plugin.getLogger().warning("发放奖励失败：商品为null");
                    return false;
                }

                // 2. 根据奖励类型分发处理
                String rewardType = shopItem.getRewardType().toLowerCase();
                ConfigurationSection rewardData = shopItem.getRewardData();

                switch (rewardType) {
                    case "item":
                        return giveItemRewardWithNBT(shopItem, rewardData);

                    case "command":
                        return giveCommandReward(rewardData);

                    case "money":
                        return giveMoneyReward(rewardData);

                    case "points":
                        return givePointsReward(rewardData);

                    case "experience":
                        return giveExperienceReward(rewardData);

                    case "bundle":
                        // 兼容套装类型的单个商品
                        return giveBundleAsSingleReward(shopItem);

                    default:
                        player.sendMessage("§c✗ 未知的奖励类型: " + rewardType);
                        plugin.getLogger().warning("未知奖励类型: " + rewardType);
                        return false;
                }

            } catch (Exception e) {
                Player player = this.player;
                player.sendMessage("§c✗ 发放奖励时发生严重错误！");
                Advancedshop.getInstance().getLogger().severe("发放单个商品奖励失败: " + e.getMessage());
                e.printStackTrace();
                return false;
            }
        }

        /**
         * 发放物品奖励（NBT模式）- 增强版本
         */
        private boolean giveItemRewardWithNBT(Advancedshop.ShopItem shopItem, ConfigurationSection rewardData) {
            try {
                Player player = this.player;

                // 1. 从NBT数据创建完整物品
                ItemStack rewardItem = shopItem.createRewardItem();
                if (rewardItem == null || rewardItem.getType() == Material.AIR) {
                    player.sendMessage("§c✗ 奖励物品数据无效！");
                    return false;
                }

                // 2. 验证背包空间（模仿套装逻辑）
                int requiredSlots = calculateRequiredSlots(rewardItem);
                if (!hasEnoughInventorySpace(player, requiredSlots)) {
                    // 背包已满，尝试掉落物品
                    return handleFullInventoryReward(player, rewardItem);
                }

                // 3. 发放物品到背包
                HashMap<Integer, ItemStack> leftOver = player.getInventory().addItem(rewardItem);

                if (!leftOver.isEmpty()) {
                    // 部分物品无法放入背包，掉落剩余物品
                    return handlePartialRewardDelivery(player, rewardItem, leftOver);
                }

                // 4. 发放成功反馈
                String itemName = getItemDisplayName(rewardItem);
                player.sendMessage("§a✓ 成功获得: " + itemName + " §7x" + rewardItem.getAmount());

                // 5. 播放获得音效
                playRewardSound(player);

                return true;

            } catch (Exception e) {
                player.sendMessage("§c✗ 发放物品奖励失败！");
                Advancedshop.getInstance().getLogger().warning("发放NBT物品奖励失败: " + e.getMessage());
                return false;
            }
        }

        /**
         * 计算所需背包槽位 - 新增方法（模仿套装逻辑）
         */
        private int calculateRequiredSlots(ItemStack item) {
            if (item == null) return 0;

            int amount = item.getAmount();
            int maxStackSize = item.getMaxStackSize();

            // 计算需要的槽位数量
            return (int) Math.ceil((double) amount / maxStackSize);
        }

        /**
         * 检查背包空间 - 新增方法（模仿套装逻辑）
         */
        private boolean hasEnoughInventorySpace(Player player, int requiredSlots) {
            PlayerInventory inventory = player.getInventory();
            int emptySlots = 0;

            // 计算空槽位数量
            for (ItemStack item : inventory.getStorageContents()) {
                if (item == null || item.getType() == Material.AIR) {
                    emptySlots++;
                }
            }

            return emptySlots >= requiredSlots;
        }

        /**
         * 处理背包已满的奖励发放 - 新增方法（模仿套装逻辑）
         */
        private boolean handleFullInventoryReward(Player player, ItemStack rewardItem) {
            try {
                // 直接掉落物品到玩家位置
                player.getWorld().dropItem(player.getLocation(), rewardItem.clone());

                String itemName = getItemDisplayName(rewardItem);
                player.sendMessage("§6📦 背包已满，物品已掉落在地面上: " + itemName);
                player.sendMessage("§7请及时拾取，以免消失！");

                // 播放特殊音效提示
                player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1.0f, 0.5f);

                return true;

            } catch (Exception e) {
                player.sendMessage("§c✗ 物品发放失败，背包已满且无法掉落！");
                return false;
            }
        }

        /**
         * 处理部分奖励发放 - 新增方法（模仿套装逻辑）
         */
        private boolean handlePartialRewardDelivery(Player player, ItemStack originalItem,
                                                    HashMap<Integer, ItemStack> leftOver) {
            try {
                String itemName = getItemDisplayName(originalItem);
                int deliveredAmount = originalItem.getAmount();
                int leftoverAmount = 0;

                // 计算实际发放和剩余的数量
                for (ItemStack leftover : leftOver.values()) {
                    leftoverAmount += leftover.getAmount();
                    deliveredAmount -= leftover.getAmount();
                }

                // 掉落剩余物品
                for (ItemStack leftover : leftOver.values()) {
                    player.getWorld().dropItem(player.getLocation(), leftover);
                }

                // 发送详细反馈
                player.sendMessage("§a✓ 获得: " + itemName + " §7x" + deliveredAmount);
                if (leftoverAmount > 0) {
                    player.sendMessage("§6📦 部分物品掉落: " + itemName + " §7x" + leftoverAmount);
                }

                playRewardSound(player);
                return true;

            } catch (Exception e) {
                player.sendMessage("§c✗ 物品发放出现异常！");
                return false;
            }
        }

        /**
         * 播放奖励获得音效 - 新增方法
         */
        private void playRewardSound(Player player) {
            try {
                player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.0f);
            } catch (Exception e) {
                // 忽略音效错误
            }
        }

        /**
         * 获取物品显示名称 - 增强版本
         */
        private String getItemDisplayName(ItemStack item) {
            if (item == null) return "未知物品";

            if (item.hasItemMeta()) {
                ItemMeta meta = item.getItemMeta();
                if (meta.hasDisplayName()) {
                    return meta.getDisplayName();
                }
            }

            // 格式化材料名称
            return formatMaterialName(item.getType());
        }

        /**
         * 格式化材料名称 - 新增方法
         */
        private String formatMaterialName(Material material) {
            String name = material.name().toLowerCase().replace("_", " ");
            String[] words = name.split(" ");
            StringBuilder result = new StringBuilder();

            for (String word : words) {
                if (!word.isEmpty()) {
                    result.append(Character.toUpperCase(word.charAt(0)))
                            .append(word.substring(1)).append(" ");
                }
            }

            return result.toString().trim();
        }

        /**
         * 将套装作为单个奖励发放 - 兼容性方法
         */
        private boolean giveBundleAsSingleReward(Advancedshop.ShopItem shopItem) {
            try {
                Player player = this.player;

                if (!shopItem.isBundle() || shopItem.getBundleItems().isEmpty()) {
                    player.sendMessage("§c✗ 套装商品数据无效！");
                    return false;
                }

                List<ItemStack> bundleItems = shopItem.getBundleItems();
                List<ItemStack> failedItems = new ArrayList<>();

                player.sendMessage("§6📦 发放套装奖励: " + shopItem.getDisplayName());
                player.sendMessage("§7包含 " + bundleItems.size() + " 件物品");

                // 发放套装中的所有物品
                for (ItemStack item : bundleItems) {
                    HashMap<Integer, ItemStack> leftOver = player.getInventory().addItem(item.clone());
                    if (!leftOver.isEmpty()) {
                        failedItems.addAll(leftOver.values());
                    }
                }

                // 处理无法放入背包的物品
                if (!failedItems.isEmpty()) {
                    for (ItemStack failedItem : failedItems) {
                        player.getWorld().dropItem(player.getLocation(), failedItem);
                    }
                    player.sendMessage("§6部分物品已掉落在地面上（背包空间不足）");
                }

                player.sendMessage("§a✓ 套装奖励发放完成！");
                playRewardSound(player);
                return true;

            } catch (Exception e) {
                player.sendMessage("§c✗ 发放套装奖励失败！");
                return false;
            }
        }

        /**
         * 标记商品为售罄状态
         */
        private void markItemAsSoldOut(Advancedshop.ShopItem shopItem) {
            try {
                int slot = shopItem.getSlot();
                if (slot >= 0 && slot < inventory.getSize() && shopItem.getPage() == currentPage) {
                    ItemStack soldOutItem = createSoldOutItem(shopItem);
                    inventory.setItem(slot, soldOutItem);

                    // 从槽位映射中移除（可选，防止继续点击）
                    slotToItemId.remove(slot);
                }
            } catch (Exception e) {
                plugin.getLogger().warning("标记售罄商品时发生错误: " + e.getMessage());
            }
        }

        /**
         * 创建售罄状态物品 - NBT模式修复版本
         */
        private ItemStack createSoldOutItem(Advancedshop.ShopItem shopItem) {
            try {
                // 从NBT数据创建基础物品
                ItemStack item = shopItem.createRewardItem();
                if (item == null) {
                    // 如果NBT数据无效，使用备用物品
                    item = new ItemStack(Material.BARRIER);
                }

                ItemMeta meta = item.getItemMeta();
                if (meta != null) {
                    // 灰色显示名称表示售罄
                    meta.setDisplayName("§8" + shopItem.getDisplayName() + " §c(售罄)");

                    List<String> lore = new ArrayList<>();
                    lore.add("§7价格: §8" + shopItem.getPrice() + " " +
                            plugin.getCurrencyDisplayName(shopItem.getCurrency()));
                    lore.add("§c✗ 已售罄");
                    lore.add("§7原库存: §8" + (shopItem.getStock() == -1 ? "无限" : shopItem.getStock()));
                    lore.add("");
                    lore.add("§c无法购买");

                    meta.setLore(lore);

                    // 修复皮革装备染色逻辑 - 保持原有逻辑
                    Material material = item.getType();
                    if (material.name().startsWith("LEATHER_")) {
                        // 使用安全的类型检查和转换
                        if (meta instanceof org.bukkit.inventory.meta.LeatherArmorMeta) {
                            org.bukkit.inventory.meta.LeatherArmorMeta leatherMeta =
                                    (org.bukkit.inventory.meta.LeatherArmorMeta) meta;
                            // 使用Bukkit的Color类
                            leatherMeta.setColor(org.bukkit.Color.fromRGB(128, 128, 128)); // 灰色
                        }
                    }

                    item.setItemMeta(meta);
                }

                return item;

            } catch (Exception e) {
                plugin.getLogger().warning("创建售罄物品失败: " + e.getMessage());
                return new ItemStack(Material.BARRIER);
            }
        }
        /**
         * 添加购买成功特效（可选）- 修复版本
         */
        private void addPurchaseEffect(int slot) {
            try {
                // 播放点击音效
                player.playSound(player.getLocation(),
                        org.bukkit.Sound.UI_BUTTON_CLICK, 0.5f, 1.0f);

                // 修复：使用正确的Location类
                org.bukkit.Location effectLoc = player.getEyeLocation();

                // 可以添加粒子效果（需要服务器支持）
                if (Bukkit.getPluginManager().isPluginEnabled("ParticleAPI")) {
                    // 使用粒子API显示效果
                    // 注意：这里需要根据实际的粒子API进行调整
                    // effectLoc.add(0, 1, 0); // 在玩家头顶上方显示效果
                }
            } catch (Exception e) {
                // 忽略特效错误
                plugin.getLogger().warning("添加购买特效时发生错误: " + e.getMessage());
            }
        }
        /**
         * 执行购买扣款
         */
        private boolean executePurchase(ShopItem shopItem, double price, String currency) {
            Advancedshop plugin = Advancedshop.getInstance();

            // 扣款
            if (plugin.withdraw(player, price, currency)) {
                String currencyName = plugin.getCurrencyDisplayName(currency);
                player.sendMessage("§a- §e" + price + "§a" + currencyName);
                return true;
            }
            return false;
        }

        /**
         * 发放物品奖励 - NBT模式
         */
        private boolean giveItemReward(ConfigurationSection rewardData) {
            try {
                // 检查是否为NBT模式
                boolean nbtBased = rewardData.getBoolean("nbt-based", false);

                if (nbtBased) {
                    // NBT模式：直接从商品配置读取NBT数据
                    ShopItem shopItem = getEditingShopItem(player);
                    if (shopItem != null) {
                        ItemStack rewardItem = shopItem.createRewardItem();
                        if (rewardItem != null) {
                            return giveItemToPlayer(rewardItem);
                        }
                    }
                }

                // 回退到旧逻辑（兼容性）
                return giveItemRewardLegacy(rewardData);

            } catch (Exception e) {
                getLogger().warning("发放NBT物品奖励失败: " + e.getMessage());
                return false;
            }
        }

        /**
         * 给予物品到玩家 - 通用方法
         */
        private boolean giveItemToPlayer(ItemStack item) {
            try {
                HashMap<Integer, ItemStack> leftOver = player.getInventory().addItem(item);

                if (!leftOver.isEmpty()) {
                    // 背包已满，掉落物品
                    for (ItemStack leftoverItem : leftOver.values()) {
                        player.getWorld().dropItem(player.getLocation(), leftoverItem);
                    }
                    player.sendMessage("§6背包已满，部分物品已掉落在地面上！");
                }

                player.sendMessage("§a✓ 获得物品: " + getItemDisplayName(item));
                return true;

            } catch (Exception e) {
                player.sendMessage("§c✗ 发放物品失败！");
                return false;
            }
        }
        /**
         * 发放命令奖励
         */
        private boolean giveCommandReward(ConfigurationSection rewardData) {
            try {
                String command = rewardData.getString("command");
                if (command == null || command.isEmpty()) {
                    return false;
                }

                // 替换变量
                command = command.replace("{player}", player.getName())
                        .replace("{displayname}", player.getDisplayName());

                // 执行命令
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
                return true;

            } catch (Exception e) {
                plugin.getLogger().warning("执行命令奖励失败: " + e.getMessage());
                return false;
            }
        }

        /**
         * 发放金币奖励
         */
        private boolean giveMoneyReward(ConfigurationSection rewardData) {
            try {
                double amount = rewardData.getDouble("amount", 0);
                if (amount > 0) {
                    if (plugin.deposit(player, amount, "money")) {
                        player.sendMessage("§a+ §e" + amount + "§a金币");
                        return true;
                    }
                }
                return false;
            } catch (Exception e) {
                plugin.getLogger().warning("发放金币奖励失败: " + e.getMessage());
                return false;
            }
        }

        /**
         * 发放点券奖励
         */
        private boolean givePointsReward(ConfigurationSection rewardData) {
            try {
                double amount = rewardData.getDouble("amount", 0);
                if (amount > 0) {
                    if (plugin.deposit(player, amount, "points")) {
                        player.sendMessage("§a+ §e" + amount + "§a点券");
                        return true;
                    }
                }
                return false;
            } catch (Exception e) {
                plugin.getLogger().warning("发放点券奖励失败: " + e.getMessage());
                return false;
            }
        }

        /**
         * 发放经验奖励
         */
        private boolean giveExperienceReward(ConfigurationSection rewardData) {
            try {
                int exp = rewardData.getInt("amount", 0);
                if (exp > 0) {
                    player.giveExp(exp);
                    player.sendMessage("§a+ §e" + exp + "§a点经验");
                    return true;
                }
                return false;
            } catch (Exception e) {
                plugin.getLogger().warning("发放经验奖励失败: " + e.getMessage());
                return false;
            }
        }

        /**
         * 更新购买后的商品状态 - 修复版本（包含GUI刷新）
         */
        private void updateItemAfterPurchase(ShopItem shopItem) {
            Advancedshop plugin = Advancedshop.getInstance();

            // 更新库存（如果不是无限库存）
            if (shopItem.getStock() > 0) {
                shopItem.setStock(shopItem.getStock() - 1);
            }

            // 记录购买者（可选）
            shopItem.getBuyers().add(player.getUniqueId());

            // 保存数据
            plugin.saveAllData();

            // 修复：立即更新GUI显示
            updateItemDisplay(shopItem);

            // 修复：如果库存为0，标记为售罄
            if (shopItem.getStock() == 0) {
                markItemAsSoldOut(shopItem);
            }

            // 修复：延迟刷新整个界面，确保显示最新状态
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                updateInventory();
                player.updateInventory();
            }, 2L); // 延迟2ticks确保数据已保存
        }

        /**
         * 更新单个商品的显示 - 增强版本
         */
        private void updateItemDisplay(ShopItem shopItem) {
            try {
                // 获取商品在GUI中的槽位
                int slot = shopItem.getSlot();

                // 检查槽位是否有效且在当前页面
                if (slot >= 0 && slot < inventory.getSize() && shopItem.getPage() == currentPage) {
                    // 创建新的显示物品（包含更新后的库存信息）
                    ItemStack updatedItem = shopItem.createDisplayItem();

                    if (updatedItem != null) {
                        // 更新GUI中的物品显示
                        inventory.setItem(slot, updatedItem);

                        // 立即更新玩家看到的界面
                        if (player.getOpenInventory().getTopInventory().getHolder() == this) {
                            player.updateInventory();
                        }
                    }
                }

            } catch (Exception e) {
                plugin.getLogger().warning("更新商品显示时发生错误: " + e.getMessage());
            }
        }

        public void open() {
            player.openInventory(inventory);
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
    public class BundleAddGUI implements InventoryHolder {
        private final Player player;
        private final ShopItem shopItem;
        private Inventory inventory;
        private final Map<Integer, ItemStack> addedItems = new HashMap<>();
        private int currentPage = 0;
        private static final int ITEMS_PER_PAGE = 45; // 5行物品区域
        private static final int TOTAL_PAGES = 2; // 总共2页，支持90个物品
        private final Advancedshop plugin;

        public BundleAddGUI(Player player, ShopItem shopItem) {
            this.player = player;
            this.shopItem = shopItem;
            this.plugin = Advancedshop.getInstance();
            createInventory();
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        private void createInventory() {
            inventory = Bukkit.createInventory(this, 54, "§6套装物品管理 - 第" + (currentPage + 1) + "页");
            setupInventory();
        }

        private void setupInventory() {
            inventory.clear();

            // 1. 添加标题和说明
            addHeaderInfo();

            // 2. 添加物品放置区域（5行×9列，共45个槽位）
            addItemSlots();

            // 3. 添加页面导航
            addPageNavigation();

            // 4. 添加功能按钮（保存、返回等）
            addFunctionButtons();

            // 5. 添加边框装饰
            addBorderDecorations();
        }

        private void addHeaderInfo() {
            // 信息显示物品
            ItemStack infoItem = new ItemStack(Material.BOOK);
            ItemMeta meta = infoItem.getItemMeta();
            meta.setDisplayName("§6套装物品管理");
            meta.setLore(Arrays.asList(
                    "§7当前页面: §a" + (currentPage + 1) + "§7/§a" + TOTAL_PAGES,
                    "§7已添加物品: §e" + addedItems.size() + "§7/§690",
                    "§7可用槽位: §a" + (TOTAL_PAGES * ITEMS_PER_PAGE - addedItems.size()),
                    "",
                    "§a操作指南:",
                    "§7• 拖放物品到空白格子添加",
                    "§7• 左击已放置物品移除",
                    "§7• 右击物品复制到背包",
                    "§7• 使用下方按钮翻页",
                    "",
                    "§6套装商品将一次性出售所有添加的物品"
            ));
            infoItem.setItemMeta(meta);
            inventory.setItem(4, infoItem);
        }

        private void addItemSlots() {
            // 物品放置区域：第2-6行（槽位9-53）
            for (int i = 0; i < ITEMS_PER_PAGE; i++) {
                int slot = 9 + i; // 从第2行开始
                int globalSlot = currentPage * ITEMS_PER_PAGE + i;

                if (addedItems.containsKey(globalSlot)) {
                    // 显示已添加的物品
                    inventory.setItem(slot, addedItems.get(globalSlot));
                } else {
                    // 显示空槽位
                    inventory.setItem(slot, createEmptySlot(globalSlot + 1));
                }
            }
        }

        private ItemStack createEmptySlot(int slotNumber) {
            ItemStack slotItem = new ItemStack(Material.LIGHT_GRAY_STAINED_GLASS_PANE);
            ItemMeta meta = slotItem.getItemMeta();
            meta.setDisplayName("§7套装物品槽位 #" + slotNumber);
            meta.setLore(Arrays.asList(
                    "§a拖放物品到此槽位",
                    "§7每个槽位代表套装中的一个物品",
                    "§e最多支持90个物品"
            ));
            slotItem.setItemMeta(meta);
            return slotItem;
        }

        private void addPageNavigation() {
            // 上一页按钮（左侧）
            if (currentPage > 0) {
                ItemStack prevPage = new ItemStack(Material.ARROW);
                ItemMeta meta = prevPage.getItemMeta();
                meta.setDisplayName("§6上一页");
                meta.setLore(Arrays.asList("§7点击切换到第" + currentPage + "页"));
                prevPage.setItemMeta(meta);
                inventory.setItem(45, prevPage);
            }

            // 页面信息
            ItemStack pageInfo = new ItemStack(Material.MAP);
            ItemMeta pageMeta = pageInfo.getItemMeta();
            pageMeta.setDisplayName("§6页面导航");
            pageMeta.setLore(Arrays.asList(
                    "§7当前: 第" + (currentPage + 1) + "页/" + TOTAL_PAGES + "页",
                    "§7已添加: " + addedItems.size() + "个物品",
                    "§7点击数字快速跳转"
            ));
            pageInfo.setItemMeta(pageMeta);
            inventory.setItem(47, pageInfo);

            // 下一页按钮（右侧）
            if (currentPage < TOTAL_PAGES - 1) {
                ItemStack nextPage = new ItemStack(Material.ARROW);
                ItemMeta meta = nextPage.getItemMeta();
                meta.setDisplayName("§6下一页");
                meta.setLore(Arrays.asList("§7点击切换到第" + (currentPage + 2) + "页"));
                nextPage.setItemMeta(meta);
                inventory.setItem(53, nextPage);
            }
        }

        private void addFunctionButtons() {
            // 清空所有按钮 - 位置 48 (第6行第4列)
            ItemStack clearAll = new ItemStack(Material.BARRIER);
            ItemMeta clearMeta = clearAll.getItemMeta();
            if (clearMeta != null) {
                clearMeta.setDisplayName("§c清空所有物品");
                clearMeta.setLore(Arrays.asList("§7移除所有已添加的物品", "§c此操作不可撤销!"));
                clearAll.setItemMeta(clearMeta);
            }
            inventory.setItem(48, clearAll);

            // 保存按钮 - 位置 49 (第6行第5列)
            ItemStack saveButton = new ItemStack(Material.EMERALD_BLOCK);
            ItemMeta saveMeta = saveButton.getItemMeta();
            if (saveMeta != null) {
                saveMeta.setDisplayName("§a保存套装配置");
                saveMeta.setLore(Arrays.asList(
                        "§7点击保存当前套装",
                        "§a商品将转换为套装模式",
                        "§7包含 " + addedItems.size() + " 个物品"
                ));
                saveButton.setItemMeta(saveMeta);
            }
            inventory.setItem(49, saveButton);

            // 返回按钮 - 位置 50 (第6行第6列)
            ItemStack returnButton = new ItemStack(Material.REDSTONE_BLOCK);
            ItemMeta returnMeta = returnButton.getItemMeta();
            if (returnMeta != null) {
                returnMeta.setDisplayName("§c返回编辑界面");
                returnMeta.setLore(Collections.singletonList("§7返回商品编辑，不保存更改"));
                returnButton.setItemMeta(returnMeta);
            }
            inventory.setItem(50, returnButton);

            // 统计信息按钮 - 位置 52 (第6行第8列)
            ItemStack statsButton = new ItemStack(Material.PAPER);
            ItemMeta statsMeta = statsButton.getItemMeta();
            if (statsMeta != null) {
                statsMeta.setDisplayName("§b套装统计");
                statsMeta.setLore(Arrays.asList(
                        "§7物品总数: " + addedItems.size(),
                        "§7占用槽位: " + (addedItems.size() * 100 / (TOTAL_PAGES * ITEMS_PER_PAGE)) + "%",
                        "§7页面使用: " + getUsedPages() + "/" + TOTAL_PAGES
                ));
                statsButton.setItemMeta(statsMeta);
            }
            inventory.setItem(52, statsButton);
        }

        private int getUsedPages() {
            if (addedItems.isEmpty()) return 0;
            int maxSlot = addedItems.keySet().stream().max(Integer::compareTo).orElse(0);
            return (maxSlot / ITEMS_PER_PAGE) + 1;
        }

        private void addBorderDecorations() {
            ItemStack border = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
            ItemMeta borderMeta = border.getItemMeta();
            if (borderMeta != null) {
                borderMeta.setDisplayName(" ");
                border.setItemMeta(borderMeta);
            }

            // 只添加必要的边框，避开功能按钮区域
            for (int i = 0; i < 54; i++) {
                int row = i / 9;
                int col = i % 9;

                // 只在边缘位置添加边框，避开功能按钮区域（第6行）
                boolean isBorder = (row == 0) ||                    // 顶部边框
                        (row == 5 && (col < 3 || col > 5)) || // 底部边框，避开中间3个按钮
                        (col == 0) ||                    // 左边框
                        (col == 8);                      // 右边框

                if (isBorder) {
                    inventory.setItem(i, border);
                }
            }
        }

        public void handleClick(InventoryClickEvent event) {
            int slot = event.getRawSlot();

            if (slot >= inventory.getSize()) {
                handlePlayerInventoryClick(event);
                return;
            }

            event.setCancelled(true);

            // 处理功能按钮点击
            switch (slot) {
                case 45: // 上一页
                    if (currentPage > 0) {
                        currentPage--;
                        setupInventory();
                    }
                    break;

                case 53: // 下一页
                    if (currentPage < TOTAL_PAGES - 1) {
                        currentPage++;
                        setupInventory();
                    }
                    break;

                case 48: // 清空所有
                    confirmClearAll();
                    break;

                case 49: // 保存
                    handleSaveBundle();
                    break;

                case 50: // 返回
                    returnToEditGUI();
                    break;

                default:
                    // 处理物品槽位点击（槽位9-53）
                    if (slot >= 9 && slot < 54) {
                        handleItemSlotClick(event, slot);
                    }
                    break;
            }
        }

        private void handlePlayerInventoryClick(InventoryClickEvent event) {
            // 允许从玩家物品栏拖放物品到套装界面
            ItemStack cursorItem = event.getCursor();
            if (cursorItem != null && cursorItem.getType() != Material.AIR) {
                // 找到第一个空槽位放置物品
                for (int i = 0; i < TOTAL_PAGES * ITEMS_PER_PAGE; i++) {
                    if (!addedItems.containsKey(i)) {
                        int page = i / ITEMS_PER_PAGE;
                        int slotInPage = i % ITEMS_PER_PAGE;

                        if (page == currentPage) {
                            ItemStack toAdd = cursorItem.clone();
                            toAdd.setAmount(1);
                            addedItems.put(i, toAdd);

                            int guiSlot = 9 + slotInPage;
                            inventory.setItem(guiSlot, toAdd);
                            event.getWhoClicked().setItemOnCursor(null);

                            player.sendMessage("§a已添加物品到槽位 #" + (i + 1));
                            updateHeaderInfo();
                            break;
                        }
                    }
                }
            }
        }

        /**
         * 处理物品槽位点击 - 增强版本（支持堆叠物品）
         */
        private void handleItemSlotClick(InventoryClickEvent event, int slot) {
            int slotInPage = slot - 9;
            int globalSlot = currentPage * ITEMS_PER_PAGE + slotInPage;

            if (event.getCursor() != null && event.getCursor().getType() != Material.AIR) {
                // 放置物品（支持堆叠）
                ItemStack toAdd = event.getCursor().clone();

                // 保持原有堆叠数量，但最大限制为64
                int amount = Math.min(toAdd.getAmount(), 64);
                toAdd.setAmount(amount);

                addedItems.put(globalSlot, toAdd);
                inventory.setItem(slot, toAdd);
                event.getWhoClicked().setItemOnCursor(null);

                String itemName = getItemDisplayName(toAdd);
                player.sendMessage("§a已添加物品: " + itemName + " §7x" + amount);

                // 保存完整NBT数据
                saveItemNBTData(toAdd, globalSlot);

            } else if (addedItems.containsKey(globalSlot)) {
                // 处理已放置物品
                ItemStack existingItem = addedItems.get(globalSlot);

                if (event.getClick() == ClickType.LEFT) {
                    // 左击移除
                    addedItems.remove(globalSlot);
                    inventory.setItem(slot, createEmptySlot(globalSlot + 1));
                    returnItemToPlayer(existingItem);
                    player.sendMessage("§c已移除物品");

                } else if (event.getClick() == ClickType.RIGHT) {
                    // 右击调整堆叠数量
                    handleStackAdjustment(event, existingItem, globalSlot, slot);

                } else if (event.getClick() == ClickType.SHIFT_RIGHT) {
                    // Shift+右击复制最大堆叠
                    handleMaxStackCopy(existingItem, globalSlot, slot);
                }
            }

            updateHeaderInfo();
        }
        /**
         * 处理堆叠数量调整 - 新增方法
         */
        private void handleStackAdjustment(InventoryClickEvent event, ItemStack item, int globalSlot, int guiSlot) {
            int currentAmount = item.getAmount();
            int newAmount;

            if (event.isShiftClick()) {
                // Shift+右击：设置为最大堆叠
                newAmount = item.getMaxStackSize();
            } else {
                // 普通右击：增加堆叠数量
                newAmount = Math.min(currentAmount + 1, item.getMaxStackSize());
            }

            if (newAmount != currentAmount) {
                item.setAmount(newAmount);
                addedItems.put(globalSlot, item);
                inventory.setItem(guiSlot, item);

                player.sendMessage("§e堆叠数量已调整: " + getItemDisplayName(item) + " §7x" + newAmount);
            }
        }

        /**
         * 处理最大堆叠复制 - 新增方法
         */
        private void handleMaxStackCopy(ItemStack originalItem, int globalSlot, int guiSlot) {
            ItemStack maxStack = originalItem.clone();
            maxStack.setAmount(originalItem.getMaxStackSize());

            addedItems.put(globalSlot, maxStack);
            inventory.setItem(guiSlot, maxStack);

            player.sendMessage("§a已设置为最大堆叠: " + getItemDisplayName(originalItem) + " §7x" + maxStack.getAmount());
        }

        /**
         * 获取服务器版本 - 辅助方法
         */
        private String getServerVersion() {
            return Bukkit.getServer().getClass().getPackage().getName().split("\\.")[3];
        }

        /**
         * 获取NBT标签复合类 - 辅助方法
         */
        private Class<?> getNBTTagCompoundClass() throws ClassNotFoundException {
            return Class.forName("net.minecraft.server." + getServerVersion() + ".NBTTagCompound");
        }
        /**
         * 保存物品NBT数据 - 新增方法
         */
        private void saveItemNBTData(ItemStack item, int slot) {
            try {
                String nbtData = extractNBTData(item);
                if (nbtData != null) {
                    // 将NBT数据保存到配置中
                    ConfigurationSection bundleConfig = plugin.itemsConfig.getConfigurationSection("items." + shopItem.getId() + ".bundle-items");
                    if (bundleConfig != null) {
                        ConfigurationSection itemSection = bundleConfig.createSection("item_" + slot);
                        itemSection.set("nbt-data", nbtData);
                        plugin.itemsConfig.save(plugin.itemsFile);
                    }
                }
            } catch (Exception e) {
                plugin.getLogger().warning("保存NBT数据失败: " + e.getMessage());
            }
        }
        private void returnItemToPlayer(ItemStack item) {
            HashMap<Integer, ItemStack> leftOver = player.getInventory().addItem(item);
            if (!leftOver.isEmpty()) {
                player.getWorld().dropItem(player.getLocation(), item);
                player.sendMessage("§6背包已满，物品已掉落在地面上");
            }
        }

        private void confirmClearAll() {
            if (addedItems.isEmpty()) {
                player.sendMessage("§c当前没有可清除的物品");
                return;
            }

            // 创建确认界面
            Inventory confirmInv = Bukkit.createInventory(null, 27, "§c确认清空所有物品");

            // 确认按钮
            ItemStack confirmButton = new ItemStack(Material.RED_CONCRETE);
            ItemMeta confirmMeta = confirmButton.getItemMeta();
            confirmMeta.setDisplayName("§c确认清空");
            confirmMeta.setLore(Arrays.asList(
                    "§7将清除所有 " + addedItems.size() + " 个物品",
                    "§c此操作不可撤销!"
            ));
            confirmButton.setItemMeta(confirmMeta);
            confirmInv.setItem(11, confirmButton);

            // 取消按钮
            ItemStack cancelButton = new ItemStack(Material.GREEN_CONCRETE);
            ItemMeta cancelMeta = cancelButton.getItemMeta();
            cancelMeta.setDisplayName("§a取消");
            cancelMeta.setLore(Collections.singletonList("§7返回套装管理界面"));
            cancelButton.setItemMeta(cancelMeta);
            confirmInv.setItem(15, cancelButton);

            player.openInventory(confirmInv);
        }

        private void handleSaveBundle() {
            if (addedItems.isEmpty()) {
                player.sendMessage("§c请至少添加一个物品到套装中！");
                return;
            }

            List<ItemStack> collectedItems = new ArrayList<>();
            for (int i = 0; i < TOTAL_PAGES * ITEMS_PER_PAGE; i++) {
                if (addedItems.containsKey(i)) {
                    collectedItems.add(addedItems.get(i).clone());
                }
            }

            // 更新商品配置
            shopItem.setBundle(true);
            shopItem.setBundleItems(collectedItems);
            shopItem.setBundleType("bundle");

            plugin.saveItemData(shopItem);

            player.sendMessage("§a✓ 套装配置已保存！");
            player.sendMessage("§7套装包含 " + collectedItems.size() + " 个物品");
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);

            returnToEditGUI();
        }

        private void returnToEditGUI() {
            player.closeInventory();
            EditGUI editGUI = new EditGUI(player, shopItem);
            player.openInventory(editGUI.getInventory());
            plugin.getPlayerEditGUIs().put(player.getUniqueId(), editGUI);
        }

        private void updateHeaderInfo() {
            ItemStack infoItem = inventory.getItem(4);
            if (infoItem != null) {
                ItemMeta meta = infoItem.getItemMeta();
                meta.setLore(Arrays.asList(
                        "§7当前页面: §a" + (currentPage + 1) + "§7/§a" + TOTAL_PAGES,
                        "§7已添加物品: §e" + addedItems.size() + "§7/§690",
                        "§7可用槽位: §a" + (TOTAL_PAGES * ITEMS_PER_PAGE - addedItems.size()),
                        "",
                        "§a操作指南:",
                        "§7• 拖放物品到空白格子添加",
                        "§7• 左击已放置物品移除",
                        "§7• 右击物品复制到背包",
                        "§7• 使用下方按钮翻页",
                        "",
                        "§6套装商品将一次性出售所有添加的物品"
                ));
                infoItem.setItemMeta(meta);
            }
        }

        private String getItemDisplayName(ItemStack item) {
            if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) {
                return item.getItemMeta().getDisplayName();
            }
            return item.getType().name().toLowerCase().replace("_", " ");
        }
    }
    /**
     * 获取玩家BundleAddGUI映射 - 新增方法
     */
    public Map<UUID, BundleAddGUI> getPlayerBundleGUIs() {
        return playerBundleGUIs;
    }
    public Map<UUID, ShopItem> getPlayerDeleteConfirmations() {
        return playerDeleteConfirmations;
    }
    /**
     * 商品编辑GUI界面
     */
    public class EditGUI implements InventoryHolder {
        private final Player player;
        private final Advancedshop.ShopItem shopItem;
        private Inventory inventory;
        private final Advancedshop plugin;

        /**
         * 创建商品信息显示物品 - NBT模式
         */
        private ItemStack createInfoItemNBTMode() {
            ItemStack infoItem = new ItemStack(Material.KNOWLEDGE_BOOK); // 使用知识之书图标
            ItemMeta meta = infoItem.getItemMeta();

            if (meta != null) {
                meta.setDisplayName("§6商品信息（NBT模式）");

                List<String> lore = new ArrayList<>();
                lore.add("§7ID: §b" + shopItem.getId());
                lore.add("§7显示名称: §e" + shopItem.getDisplayName());
                lore.add("§7价格: §6" + shopItem.getPrice() + " " +
                        plugin.getCurrencyDisplayName(shopItem.getCurrency()));
                lore.add("§7库存: " + (shopItem.getStock() == -1 ? "§a无限" : "§e" + shopItem.getStock()));
                lore.add("§7数据模式: §a完整NBT存储");
                lore.add("§7数据完整性: §2✓ 保证一致");

                // 显示NBT数据摘要
                if (shopItem.getNbtData() != null) {
                    String nbtPreview = shopItem.getNbtData().length() > 50 ?
                            shopItem.getNbtData().substring(0, 50) + "..." : shopItem.getNbtData();
                    lore.add("§7NBT摘要: §8" + nbtPreview);
                }

                meta.setLore(lore);
                infoItem.setItemMeta(meta);
            }

            return infoItem;
        }

        /**
         * 打开删除确认界面 - 修复版本（设置正确的InventoryHolder）
         */
        public void openDeleteConfirmation(Player player, ShopItem shopItem) {
            try {
                player.closeInventory();

                // 修复：创建DeleteConfirmationGUI实例作为InventoryHolder
                DeleteConfirmationGUI confirmGUI = new DeleteConfirmationGUI(player, shopItem);
                player.openInventory(confirmGUI.getInventory());

                // 存储删除确认状态
                playerDeleteConfirmations.put(player.getUniqueId(), shopItem);

            } catch (Exception e) {
                getLogger().warning("打开删除确认界面时发生错误: " + e.getMessage());
                if (player != null) {
                    player.sendMessage("§c打开删除确认界面失败！");
                }
            }
        }

        /**
         * 处理编辑界面的点击事件 - 完整版本
         */
        public void handleClick(InventoryClickEvent event) {
            event.setCancelled(true);
            int slot = event.getRawSlot();

            if (slot >= inventory.getSize()) {
                return; // 点击了玩家库存
            }

            switch (slot) {
                case 28: // 编辑显示名称
                    openNameEditor();
                    break;
                case 29: // 编辑价格
                    openPriceEditor();
                    break;
                case 30: // 编辑货币类型
                    toggleCurrency();
                    break;
                case 31: // 编辑库存
                    openStockEditor();
                    break;
                case 32: // 编辑位置
                    openPositionEditor();
                    break;
                case 33: // 套装管理按钮
                    openBundleAddGUI();
                    break;
                case 34: // 物品设置按钮（GiftPack方式摆放物品）
                    openItemSetupGUI();
                    break;
                case 48: // 保存修改
                    saveChanges();
                    break;
                case 49: // 重置修改
                    resetChanges();
                    break;
                case 50: // 删除商品
                    openDeleteConfirmation(player, shopItem);
                    break;
                case 45: // 返回商店
                    returnToShop();
                    break;
                case 53: // 刷新预览
                    refreshPreview();
                    break;
                default:
                    // 其他槽位不处理
                    break;
            }
        }


        private void openBundleAddGUI() {
            player.closeInventory();
            BundleAddGUI bundleGUI = new BundleAddGUI(player, shopItem);
            player.openInventory(bundleGUI.getInventory());

            // 存储当前编辑状态 - 修复后的代码
            plugin.getPlayerBundleGUIs().put(player.getUniqueId(), bundleGUI);
        }

        /**
         * 打开物品设置界面 - 与GiftPack相同的物品摆放方式
         */
        private void openItemSetupGUI() {
            player.closeInventory();
            ItemSetupGUI setupGUI = new ItemSetupGUI(player, shopItem);
            player.openInventory(setupGUI.getInventory());

            // 存储界面状态
            plugin.getPlayerItemSetupGUIs().put(player.getUniqueId(), setupGUI);
        }

        /**
         * 保存修改 - 修复版本
         */
        private void saveChanges() {
            try {
                // 修复：使用正确的方法名
                plugin.saveItemData(shopItem);

                player.sendMessage("§a✓ 商品修改已保存！");
                player.playSound(player.getLocation(),
                        org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);

                // 延迟返回商店界面
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    returnToShop();
                }, 20L);

            } catch (Exception e) {
                player.sendMessage("§c✗ 保存失败: " + e.getMessage());
                plugin.getLogger().warning("保存商品数据时发生错误: " + e.getMessage());
            }
        }

        /**
         * 重置修改 - 修复版本
         */
        private void resetChanges() {
            // 修复：使用正确的方法名
            plugin.reloadItemData(shopItem);
            player.sendMessage("§6商品信息已重置为原始值");
            refreshPreview();
        }
        public EditGUI(Player player, Advancedshop.ShopItem shopItem) {
            this.player = player;
            this.shopItem = shopItem;
            this.plugin = Advancedshop.getInstance();
            createInventory();
        }

        private void createInventory() {
            String title = "§6编辑商品: " + shopItem.getDisplayName();
            inventory = Bukkit.createInventory(this, 54, title);
            setupInventory();
        }

        /**
         * 设置编辑界面
         */
        private void setupInventory() {
            inventory.clear();

            // 显示当前商品信息
            displayCurrentItemInfo();

            // 添加编辑选项
            addEditOptions();

            // 添加功能按钮
            addFunctionButtons();
        }

        /**
         * 显示当前商品信息
         */
        private void displayCurrentItemInfo() {
            // 显示商品预览
            ItemStack previewItem = shopItem.createDisplayItem();
            inventory.setItem(13, previewItem);

            // 显示商品详细信息
            ItemStack infoItem = createInfoItem();
            inventory.setItem(22, infoItem);
        }

        /**
         * 创建商品信息显示物品
         */
        private ItemStack createInfoItem() {
            ItemStack infoItem = new ItemStack(Material.BOOK);
            ItemMeta meta = infoItem.getItemMeta();

            if (meta != null) {
                meta.setDisplayName("§6商品信息");

                List<String> lore = new ArrayList<>();
                lore.add("§7ID: §b" + shopItem.getId());
                lore.add("§7显示名称: §e" + shopItem.getDisplayName());
                lore.add("§7价格: §6" + shopItem.getPrice() + " " +
                        plugin.getCurrencyDisplayName(shopItem.getCurrency()));
                lore.add("§7库存: " + (shopItem.getStock() == -1 ? "§a无限" : "§e" + shopItem.getStock()));
                lore.add("§7页面: §b" + (shopItem.getPage() + 1));
                lore.add("§7槽位: §e" + (shopItem.getSlot() % 9 + 1) + "," + (shopItem.getSlot() / 9 + 1));

                meta.setLore(lore);
                infoItem.setItemMeta(meta);
            }

            return infoItem;
        }

        /**
         * 添加编辑选项
         */
        private void addEditOptions() {
            // 编辑显示名称
            ItemStack editName = createEditOption(Material.NAME_TAG, "§e编辑显示名称",
                    Arrays.asList("§7当前: §e" + shopItem.getDisplayName(),
                            "§a点击修改显示名称",
                            "§7支持颜色代码 (&)"));
            inventory.setItem(28, editName);

            // 编辑价格
            ItemStack editPrice = createEditOption(Material.GOLD_INGOT, "§6编辑价格",
                    Arrays.asList("§7当前: §e" + shopItem.getPrice(),
                            "§a点击修改价格",
                            "§7支持小数"));
            inventory.setItem(29, editPrice);

            // 编辑货币类型
            ItemStack editCurrency = createEditOption(Material.EMERALD, "§a编辑货币类型",
                    Arrays.asList("§7当前: §e" + shopItem.getCurrency(),
                            "§a点击切换货币类型",
                            "§7money: 金币, points: 点券"));
            inventory.setItem(30, editCurrency);

            // 编辑库存
            ItemStack editStock = createEditOption(Material.CHEST, "§b编辑库存",
                    Arrays.asList("§7当前: §e" + (shopItem.getStock() == -1 ? "无限" : shopItem.getStock()),
                            "§a点击修改库存",
                            "§7-1 = 无限库存"));
            inventory.setItem(31, editStock);

            // 编辑槽位和页面
            ItemStack editPosition = createEditOption(Material.COMPASS, "§d编辑位置",
                    Arrays.asList("§7页面: §b" + (shopItem.getPage() + 1),
                            "§7槽位: §e" + (shopItem.getSlot() % 9 + 1) + "," + (shopItem.getSlot() / 9 + 1),
                            "§a点击修改位置"));
            inventory.setItem(32, editPosition);
            // 在addEditOptions()方法中添加
            // 套装管理按钮
            ItemStack bundleButton = createEditOption(Material.CHEST, "§6套装管理",
                    Arrays.asList("§7当前: " + (shopItem.isBundle() ? "§a套装商品" : "§e单个商品"),
                            "§a点击管理套装物品",
                            "§7将商品转换为套装出售"));
            inventory.setItem(33, bundleButton); // 新增槽位

            // 物品设置按钮（GiftPack方式摆放物品）
            int setupCount = shopItem.isBundle()
                    ? (shopItem.getBundleItems() == null ? 0 : shopItem.getBundleItems().size())
                    : (shopItem.getNbtData() != null ? 1 : 0);
            ItemStack setupButton = createEditOption(Material.WRITABLE_BOOK, "§b物品设置",
                    Arrays.asList(
                            "§7当前模式: " + (shopItem.isBundle()
                                    ? "§a套装商品(" + setupCount + "件)" : "§e单个商品"),
                            "",
                            "§a点击打开物品摆放界面",
                            "§7操作方式与礼包插件相同：",
                            "§7把物品拖进格子 → 点击保存",
                            "§8放1件=单个商品, 放多件=自动转套装"));
            inventory.setItem(34, setupButton);
        }

        /**
         * 创建编辑选项物品
         */
        private ItemStack createEditOption(Material material, String name, List<String> lore) {
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();

            if (meta != null) {
                meta.setDisplayName(name);
                meta.setLore(lore);
                item.setItemMeta(meta);
            }

            return item;
        }

        /**
         * 添加功能按钮
         */
        private void addFunctionButtons() {
            // 保存按钮
            ItemStack saveButton = createFunctionButton(Material.LIME_DYE, "§a保存修改",
                    Arrays.asList("§7点击保存所有修改", "§a商品信息将立即更新"));
            inventory.setItem(48, saveButton);

            // 重置按钮
            ItemStack resetButton = createFunctionButton(Material.ORANGE_DYE, "§6重置修改",
                    Arrays.asList("§7点击重置所有修改", "§6恢复为原始值"));
            inventory.setItem(49, resetButton);

            // 删除商品按钮
            ItemStack deleteButton = createFunctionButton(Material.RED_DYE, "§c删除商品",
                    Arrays.asList("§7点击删除此商品", "§c此操作不可撤销！"));
            inventory.setItem(50, deleteButton);

            // 返回商店按钮
            ItemStack backButton = createFunctionButton(Material.ARROW, "§e返回商店",
                    Collections.singletonList("§7点击返回商店界面"));
            inventory.setItem(45, backButton);

            // 刷新预览按钮
            ItemStack refreshButton = createFunctionButton(Material.ENDER_EYE, "§b刷新预览",
                    Collections.singletonList("§7点击刷新商品预览"));
            inventory.setItem(53, refreshButton);
        }

        /**
         * 创建功能按钮
         */
        private ItemStack createFunctionButton(Material material, String name, List<String> lore) {
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();

            if (meta != null) {
                meta.setDisplayName(name);
                meta.setLore(lore);
                item.setItemMeta(meta);
            }

            return item;
        }

        /**
         * 打开名称编辑器
         */
        private void openNameEditor() {
            player.closeInventory();
            player.sendMessage("§6请输入新的显示名称（支持颜色代码 &）：");
            player.sendMessage("§7当前名称: " + shopItem.getDisplayName());
            player.sendMessage("§a在聊天框中输入新名称，或输入 §c取消 §a取消操作");

            // 设置编辑状态
            plugin.setEditMode(player, "name", shopItem);
        }

        /**
         * 打开价格编辑器
         */
        private void openPriceEditor() {
            player.closeInventory();
            player.sendMessage("§6请输入新的价格：");
            player.sendMessage("§7当前价格: " + shopItem.getPrice());
            player.sendMessage("§a在聊天框中输入新价格，或输入 §c取消 §a取消操作");

            setEditMode(player, "price", shopItem);
        }

        /**
         * 切换货币类型
         */
        private void toggleCurrency() {
            String currentCurrency = shopItem.getCurrency();
            String newCurrency = "money".equals(currentCurrency) ? "points" : "money";

            shopItem.setCurrency(newCurrency);
            player.sendMessage("§a货币类型已切换为: " + plugin.getCurrencyDisplayName(newCurrency));
            refreshPreview();
        }

        /**
         * 打开库存编辑器
         */
        private void openStockEditor() {
            player.closeInventory();
            player.sendMessage("§6请输入新的库存（-1 = 无限）：");
            player.sendMessage("§7当前库存: " + (shopItem.getStock() == -1 ? "无限" : shopItem.getStock()));
            player.sendMessage("§a在聊天框中输入新库存，或输入 §c取消 §a取消操作");

            setEditMode(player, "stock", shopItem);
        }
        /**
         * 打开位置编辑器 - 修复版本
         */
        private void openPositionEditor() {
            player.closeInventory();
            player.sendMessage("§6===== 商品位置编辑 =====");
            player.sendMessage("§7当前商品: §e" + shopItem.getDisplayName());
            player.sendMessage("§7当前位置: 第" + (shopItem.getPage() + 1) + "页, 槽位" + (shopItem.getSlot() % 9 + 1) + "," + (shopItem.getSlot() / 9 + 1));
            player.sendMessage("");
            player.sendMessage("§a请输入新的位置坐标：");
            player.sendMessage("§e格式1: §b页面,行,列 §7(示例: 1,2,3 - 第1页第2行第3列)");
            player.sendMessage("§e格式2: §b槽位编号 §7(示例: 10 - 第10个槽位)");
            player.sendMessage("§e格式3: §b自动 §7(自动寻找可用位置)");
            player.sendMessage("");
            player.sendMessage("§c注意: §7页面从1开始，行和列从1开始");
            player.sendMessage("§c有效槽位范围: 第2-" + (shopRows - 1) + "行，第2-8列");
            player.sendMessage("");
            player.sendMessage("§a在聊天框中输入新位置，或输入 §c取消 §a取消操作");

            // 设置编辑状态
            plugin.setEditMode(player, "position", shopItem);
        }
        /**
         * 打开位置选择器 - 新增方法
         */
        private void openPositionSelector(ShopItem shopItem) {
            try {
                player.closeInventory();
                player.sendMessage("§6请选择新的位置：");
                player.sendMessage("§7当前位置: 第" + (shopItem.getPage() + 1) + "页, 槽位" + (shopItem.getSlot() % 9 + 1) + "," + (shopItem.getSlot() / 9 + 1));
                player.sendMessage("§a在聊天框中输入新位置（格式: 页面,行,列 或 槽位编号）");
                player.sendMessage("§a示例: §e1,2,3 §7(第1页第2行第3列)");
                player.sendMessage("§a示例: §e10 §7(槽位10)");
                player.sendMessage("§a或输入 §c取消 §a取消操作");

                // 修复：添加缺失的第三个参数
                setEditMode(player, "position", shopItem);
            } catch (Exception e) {
                getLogger().warning("打开位置选择器时发生错误: " + e.getMessage());
            }
        }
        /**
         * 确认删除
         */
        private void confirmDelete() {
            // 打开确认界面
            openDeleteConfirmation(player, shopItem);
        }

        /**
         * 返回商店界面
         */
        private void returnToShop() {
            player.closeInventory();
            // 重新打开商店界面
            ShopGUI shopGUI = new ShopGUI(player);
            plugin.getPlayerGUIs().put(player.getUniqueId(), shopGUI);
            shopGUI.open();
        }

        /**
         * 刷新预览
         */
        private void refreshPreview() {
            setupInventory();
            player.updateInventory();
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    /**
     * 物品设置界面 - 与GiftPack相同的物品摆放方式
     * 把背包物品拖进中间格子后点保存：
     * 放1件 = 单个商品；放多件 = 自动转换为套装商品
     */
    public class ItemSetupGUI implements InventoryHolder {
        private final Player player;
        private final Advancedshop.ShopItem shopItem;
        private final Advancedshop plugin;
        private Inventory inventory;

        // 物品摆放区：第2-4行、第2-8列（共21格），与GiftPack编辑界面一致
        private final int[] itemSlots = {
                10, 11, 12, 13, 14, 15, 16,
                19, 20, 21, 22, 23, 24, 25,
                28, 29, 30, 31, 32, 33, 34
        };

        public ItemSetupGUI(Player player, Advancedshop.ShopItem shopItem) {
            this.player = player;
            this.shopItem = shopItem;
            this.plugin = Advancedshop.getInstance();
            String title = "§6物品设置: " + shopItem.getDisplayName();
            inventory = Bukkit.createInventory(this, 54, title);
            setupInventory();
        }

        private void setupInventory() {
            inventory.clear();

            // 边框（与GiftPack编辑界面一致）
            ItemStack border = new ItemStack(Material.GRAY_STAINED_GLASS_PANE, 1);
            ItemMeta bm = border.getItemMeta();
            if (bm != null) {
                bm.setDisplayName(" ");
                border.setItemMeta(bm);
            }
            for (int i = 0; i < 54; i++) {
                if (i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8) {
                    inventory.setItem(i, border);
                }
            }

            // 顶部信息
            String mode = shopItem.isBundle()
                    ? "§a套装商品(" + (shopItem.getBundleItems() == null ? 0 : shopItem.getBundleItems().size()) + "件)"
                    : "§e单个商品";
            ItemStack info = new ItemStack(Material.BOOK);
            ItemMeta im = info.getItemMeta();
            if (im != null) {
                im.setDisplayName("§b商品物品设置");
                im.setLore(Arrays.asList(
                        "§7商品ID: §b" + shopItem.getId(),
                        "§7显示名称: §e" + shopItem.getDisplayName(),
                        "§7当前模式: " + mode,
                        "",
                        "§e操作说明:",
                        "§71. 把背包里的物品拖进中间格子",
                        "§72. 放 §b1件 §7= 单个商品",
                        "§73. 放 §b多件 §7= 自动转为套装",
                        "§74. 点击 §a保存物品设置 §7立即生效"));
                info.setItemMeta(im);
            }
            inventory.setItem(4, info);

            // 预填当前商品物品（套装或单个）
            int idx = 0;
            if (shopItem.isBundle() && shopItem.getBundleItems() != null) {
                for (ItemStack it : shopItem.getBundleItems()) {
                    if (it != null && it.getType() != Material.AIR && idx < itemSlots.length) {
                        inventory.setItem(itemSlots[idx++], it.clone());
                    }
                }
            } else if (shopItem.getNbtData() != null) {
                ItemStack current = ItemNBTCodec.decode(shopItem.getNbtData(), plugin.getLogger());
                if (current != null && current.getType() != Material.AIR && idx < itemSlots.length) {
                    inventory.setItem(itemSlots[idx++], current);
                }
            }

            // 功能按钮（与GiftPack相同的布局）
            inventory.setItem(45, makeButton(Material.ARROW, "§e返回编辑界面",
                    Collections.singletonList("§7点击返回商品编辑界面")));
            inventory.setItem(48, makeButton(Material.RED_DYE, "§c清空物品",
                    Arrays.asList("§7清空所有已摆放的物品", "§7物品会退回你的背包")));
            inventory.setItem(49, makeButton(Material.LIME_DYE, "§a保存物品设置",
                    Arrays.asList("§7点击保存所有修改",
                            "§c注意: 会覆盖商品当前的物品数据!")));
        }

        private ItemStack makeButton(Material material, String name, List<String> lore) {
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(name);
                meta.setLore(lore);
                item.setItemMeta(meta);
            }
            return item;
        }

        private boolean isItemSlot(int slot) {
            for (int s : itemSlots) {
                if (s == slot) {
                    return true;
                }
            }
            return false;
        }

        /**
         * 点击处理：物品摆放区放行原版拖放（与GiftPack一致），按钮与边框拦截
         */
        public void handleClick(InventoryClickEvent event) {
            int slot = event.getRawSlot();

            // 点击玩家自己的背包：放行原版行为（拿取物品用于摆放）
            if (slot >= inventory.getSize()) {
                return;
            }

            if (slot == 45) { // 返回编辑界面
                event.setCancelled(true);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    player.closeInventory();
                    EditGUI editGUI = new EditGUI(player, shopItem);
                    player.openInventory(editGUI.getInventory());
                    plugin.getPlayerEditGUIs().put(player.getUniqueId(), editGUI);
                });
                return;
            }

            if (slot == 48) { // 清空物品（退回背包）
                event.setCancelled(true);
                boolean had = false;
                for (int s : itemSlots) {
                    ItemStack it = inventory.getItem(s);
                    if (it != null && it.getType() != Material.AIR) {
                        HashMap<Integer, ItemStack> left = player.getInventory().addItem(it);
                        for (ItemStack rest : left.values()) {
                            player.getWorld().dropItem(player.getLocation(), rest);
                        }
                        inventory.setItem(s, null);
                        had = true;
                    }
                }
                player.sendMessage(had ? "§6已清空所有摆放的物品（已退回背包）" : "§7摆放区本来就是空的");
                return;
            }

            if (slot == 49) { // 保存
                event.setCancelled(true);
                saveSetup();
                return;
            }

            // 边框与信息槽：禁止移动
            if (!isItemSlot(slot)) {
                event.setCancelled(true);
            }
            // 物品摆放区：不取消事件 → 原版拿取/放置/拖动，与GiftPack一致
        }

        /**
         * 保存物品设置
         */
        private void saveSetup() {
            List<ItemStack> collected = new ArrayList<>();
            for (int s : itemSlots) {
                ItemStack it = inventory.getItem(s);
                if (it != null && it.getType() != Material.AIR) {
                    collected.add(it.clone());
                }
            }

            if (collected.isEmpty()) {
                player.sendMessage("§c请先从背包把物品放进中间的格子里！");
                return;
            }

            try {
                if (collected.size() == 1) {
                    // 单个商品模式
                    ItemStack single = collected.get(0);
                    String nbtData = extractNBTData(single);
                    if (nbtData == null) {
                        player.sendMessage("§c✗ 物品序列化失败，请重试");
                        return;
                    }
                    shopItem.setNbtData(nbtData);
                    shopItem.setBundle(false);
                    shopItem.setBundleItems(new ArrayList<>());
                    shopItem.setBundleType("single");
                    plugin.saveItemData(shopItem);
                    player.sendMessage("§a✓ 已保存为单个商品: " + single.getType() + " x" + single.getAmount());
                    getLogger().info("商品 " + shopItem.getId() + " 物品设置已保存(单个): " + single.getType());
                } else {
                    // 套装商品模式
                    shopItem.setBundle(true);
                    shopItem.setBundleItems(collected);
                    shopItem.setBundleType("bundle");
                    plugin.saveItemData(shopItem);
                    player.sendMessage("§a✓ 已保存为套装商品，共 " + collected.size() + " 件物品");
                    getLogger().info("商品 " + shopItem.getId() + " 物品设置已保存(套装): " + collected.size() + "件");
                }

                player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);

                // 已入库，清空摆放区防止关闭界面时重复退回背包
                for (int s : itemSlots) {
                    inventory.setItem(s, null);
                }

                // 延迟返回编辑界面刷新预览
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    player.closeInventory();
                    EditGUI editGUI = new EditGUI(player, shopItem);
                    player.openInventory(editGUI.getInventory());
                    plugin.getPlayerEditGUIs().put(player.getUniqueId(), editGUI);
                }, 10L);
            } catch (Exception e) {
                player.sendMessage("§c✗ 保存失败: " + e.getMessage());
                getLogger().warning("物品设置保存失败: " + e.getMessage());
            }
        }

        /**
         * 关闭界面时把未保存的摆放物品退回背包（防丢失）
         */
        public void returnItemsOnClose() {
            for (int s : itemSlots) {
                ItemStack it = inventory.getItem(s);
                if (it != null && it.getType() != Material.AIR) {
                    HashMap<Integer, ItemStack> left = player.getInventory().addItem(it);
                    for (ItemStack rest : left.values()) {
                        player.getWorld().dropItem(player.getLocation(), rest);
                    }
                    inventory.setItem(s, null);
                }
            }
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
    /**
     * 新增物品界面 - 从主商店界面“新增物品”按钮进入
     * 与GiftPack编辑界面相同的摆放方式：拖入物品 → 保存 → 商品直接上架首页
     */
    public class AddItemGUI implements InventoryHolder {
        private final Player player;
        private final Advancedshop plugin;
        private Inventory inventory;

        // 物品摆放区：第2-4行、第2-8列（共21格），与GiftPack/物品设置界面一致
        private final int[] itemSlots = {
                10, 11, 12, 13, 14, 15, 16,
                19, 20, 21, 22, 23, 24, 25,
                28, 29, 30, 31, 32, 33, 34
        };

        public AddItemGUI(Player player) {
            this.player = player;
            this.plugin = Advancedshop.getInstance();
            inventory = Bukkit.createInventory(this, 54, "§a新增商品");
            setupInventory();
        }

        private void setupInventory() {
            inventory.clear();

            // 边框（与GiftPack编辑界面一致）
            ItemStack border = new ItemStack(Material.GRAY_STAINED_GLASS_PANE, 1);
            ItemMeta bm = border.getItemMeta();
            if (bm != null) {
                bm.setDisplayName(" ");
                border.setItemMeta(bm);
            }
            for (int i = 0; i < 54; i++) {
                if (i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8) {
                    inventory.setItem(i, border);
                }
            }

            // 顶部信息
            ItemStack info = new ItemStack(Material.BOOK);
            ItemMeta im = info.getItemMeta();
            if (im != null) {
                im.setDisplayName("§b上架新商品");
                im.setLore(Arrays.asList(
                        "§7把要上架的物品放进中间格子",
                        "",
                        "§e上架默认设置:",
                        "§7价格: §e100 金币 §7| §7库存: §a无限",
                        "§7位置: §b首页自动分配空格",
                        "",
                        "§e操作说明:",
                        "§71. 把背包里的物品拖进中间格子",
                        "§72. 放 §b1件 §7= 单个商品",
                        "§73. 放 §b多件 §7= 自动转为套装",
                        "§74. 点击 §a保存并上架 §7立即上架",
                        "§75. 上架后可在编辑模式改价格/货币"));
                info.setItemMeta(im);
            }
            inventory.setItem(4, info);

            // 功能按钮（与GiftPack相同的布局）
            inventory.setItem(45, makeButton(Material.ARROW, "§e返回商店",
                    Collections.singletonList("§7点击返回商店首页")));
            inventory.setItem(48, makeButton(Material.RED_DYE, "§c清空物品",
                    Arrays.asList("§7清空所有已摆放的物品", "§7物品会退回你的背包")));
            inventory.setItem(49, makeButton(Material.LIME_DYE, "§a保存并上架",
                    Arrays.asList("§7点击保存并上架到商店首页",
                            "§e放1件=单个商品 §7| §e放多件=套装")));
        }

        private ItemStack makeButton(Material material, String name, List<String> lore) {
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(name);
                meta.setLore(lore);
                item.setItemMeta(meta);
            }
            return item;
        }

        private boolean isItemSlot(int slot) {
            for (int s : itemSlots) {
                if (s == slot) {
                    return true;
                }
            }
            return false;
        }

        /**
         * 点击处理：物品摆放区放行原版拖放（与GiftPack一致），按钮与边框拦截
         */
        public void handleClick(InventoryClickEvent event) {
            int slot = event.getRawSlot();

            // 点击玩家自己的背包：放行原版行为（拿取物品用于摆放）
            if (slot >= inventory.getSize()) {
                return;
            }

            if (slot == 45) { // 返回商店
                event.setCancelled(true);
                Bukkit.getScheduler().runTask(plugin, () -> {
                    player.closeInventory();
                    handleShopCommand(player);
                });
                return;
            }

            if (slot == 48) { // 清空物品（退回背包）
                event.setCancelled(true);
                boolean had = false;
                for (int s : itemSlots) {
                    ItemStack it = inventory.getItem(s);
                    if (it != null && it.getType() != Material.AIR) {
                        HashMap<Integer, ItemStack> left = player.getInventory().addItem(it);
                        for (ItemStack rest : left.values()) {
                            player.getWorld().dropItem(player.getLocation(), rest);
                        }
                        inventory.setItem(s, null);
                        had = true;
                    }
                }
                player.sendMessage(had ? "§6已清空所有摆放的物品（已退回背包）" : "§7摆放区本来就是空的");
                return;
            }

            if (slot == 49) { // 保存并上架
                event.setCancelled(true);
                saveNewItem();
                return;
            }

            // 边框与信息槽：禁止移动
            if (!isItemSlot(slot)) {
                event.setCancelled(true);
            }
            // 物品摆放区：不取消事件 → 原版拿取/放置/拖动，与GiftPack一致
        }

        /**
         * 生成不冲突的商品ID
         */
        private String generateItemId() {
            String base = "gui_" + Long.toString(System.currentTimeMillis() % 1000000000L);
            String id = base;
            int i = 1;
            while (getShopItem(id) != null) {
                id = base + "_" + i++;
            }
            return id;
        }

        /**
         * 保存并上架新商品
         */
        private void saveNewItem() {
            List<ItemStack> collected = new ArrayList<>();
            for (int s : itemSlots) {
                ItemStack it = inventory.getItem(s);
                if (it != null && it.getType() != Material.AIR) {
                    collected.add(it.clone());
                }
            }

            if (collected.isEmpty()) {
                player.sendMessage("§c请先从背包把物品放进中间的格子里！");
                return;
            }

            int slot = findAvailableSlot();
            if (slot < 0) {
                player.sendMessage("§c商店首页所有格子已满，无法上架新商品！请先用编辑模式整理商品。");
                return;
            }

            String itemId = generateItemId();

            try {
                // 预写基本信息（构造ShopItem时必须有nbt-data，否则会触发备用物品逻辑）
                ConfigurationSection sec = itemsConfig.createSection("items." + itemId);
                ItemStack first = collected.get(0);
                String firstNbt = extractNBTData(first);
                if (firstNbt == null) {
                    itemsConfig.set("items." + itemId, null);
                    player.sendMessage("§c✗ 物品序列化失败，请重试");
                    return;
                }
                sec.set("nbt-data", firstNbt);
                sec.set("reward-type", "item");
                sec.set("price", 100.0);
                sec.set("currency", "money");
                sec.set("stock", -1);
                sec.set("slot", slot);
                sec.set("page", 0);

                // 显示名称：优先物品自定义名，否则用材质名
                String name;
                if (first.hasItemMeta() && first.getItemMeta().hasDisplayName()) {
                    name = org.bukkit.ChatColor.stripColor(first.getItemMeta().getDisplayName());
                } else {
                    name = first.getType().name();
                }
                if (collected.size() > 1) {
                    name = name + " 套装";
                }
                sec.set("display-name", name);

                // 创建商品对象并注册
                ShopItem newItem = new ShopItem(itemId, sec);
                if (collected.size() > 1) {
                    // 多件 → 套装商品
                    newItem.setBundle(true);
                    newItem.setBundleItems(collected);
                    newItem.setBundleType("bundle");
                } else {
                    newItem.setBundle(false);
                    newItem.setBundleItems(new ArrayList<>());
                    newItem.setBundleType("single");
                }
                shopItems.put(itemId, newItem);

                // 持久化到 items.yml
                saveItemData(newItem);

                player.sendMessage("§a✓ 商品已上架: §e" + name + " §7(ID: " + itemId + ")");
                player.sendMessage("§7价格 §e100金币 §7| §7库存 §a无限 §7| §7位置 §b首页第" + (slot + 1) + "格");
                player.sendMessage("§7可在 §e编辑模式 §7中右键该商品修改价格/货币/位置");
                player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
                getLogger().info("新增商品上架: " + itemId + " (" + name + "), 槽位=" + slot
                        + ", 模式=" + (collected.size() > 1 ? "套装x" + collected.size() : "单个"));

                // 已入库，清空摆放区防止关闭界面时重复退回背包
                for (int s : itemSlots) {
                    inventory.setItem(s, null);
                }

                // 延迟返回商店首页，刷新展示新商品
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    player.closeInventory();
                    handleShopCommand(player);
                }, 10L);
            } catch (Exception e) {
                // 出错时清理半成品配置，避免留下脏数据
                itemsConfig.set("items." + itemId, null);
                shopItems.remove(itemId);
                player.sendMessage("§c✗ 上架失败: " + e.getMessage());
                getLogger().warning("新增商品上架失败: " + e.getMessage());
            }
        }

        /**
         * 关闭界面时把未保存的摆放物品退回背包（防丢失）
         */
        public void returnItemsOnClose() {
            for (int s : itemSlots) {
                ItemStack it = inventory.getItem(s);
                if (it != null && it.getType() != Material.AIR) {
                    HashMap<Integer, ItemStack> left = player.getInventory().addItem(it);
                    for (ItemStack rest : left.values()) {
                        player.getWorld().dropItem(player.getLocation(), rest);
                    }
                    inventory.setItem(s, null);
                }
            }
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    /**
     * 点券兑换金币界面（普通玩家）
     * 点券需充值获得，只允许 点券→金币 单向兑换；点击预设额度即完成兑换
     */
    public class ExchangeGUI implements InventoryHolder {
        private final Player player;
        private final Advancedshop plugin;
        private Inventory inventory;

        // 预设兑换额度（点券）——全部操作通过GUI完成
        private final double[] presetAmounts = {100, 500, 1000, 5000, 10000, 50000};

        public ExchangeGUI(Player player) {
            this.player = player;
            this.plugin = Advancedshop.getInstance();
            inventory = Bukkit.createInventory(this, 27, "§6点券兑换金币");
            setupInventory();
        }

        private void setupInventory() {
            inventory.clear();

            // 边框
            ItemStack border = new ItemStack(Material.GRAY_STAINED_GLASS_PANE, 1);
            ItemMeta bm = border.getItemMeta();
            if (bm != null) {
                bm.setDisplayName(" ");
                border.setItemMeta(bm);
            }
            for (int i = 0; i < 27; i++) {
                if (i < 9 || i >= 18 || i % 9 == 0 || i % 9 == 8) {
                    inventory.setItem(i, border);
                }
            }

            // 顶部信息
            inventory.setItem(4, buildInfoItem());

            // 预设额度按钮（过滤掉超过最大兑换限制的档位，槽位10-15）
            int slot = 10;
            boolean placed = false;
            for (double amount : presetAmounts) {
                if (amount > maxExchange) {
                    continue;
                }
                if (slot > 15) {
                    break;
                }
                inventory.setItem(slot, buildAmountButton(amount));
                slot++;
                placed = true;
            }
            if (!placed) {
                // 配置的最大额度低于最小预设时，只给一个最大额度档
                inventory.setItem(12, buildAmountButton(maxExchange));
            }

            // 返回商店
            inventory.setItem(22, makeButton(Material.ARROW, "§e返回商店",
                    Collections.singletonList("§7点击返回商店首页")));
        }

        private ItemStack buildInfoItem() {
            ItemStack info = new ItemStack(Material.BOOK);
            ItemMeta im = info.getItemMeta();
            if (im != null) {
                im.setDisplayName("§b点券兑换金币");
                im.setLore(Arrays.asList(
                        "§7汇率: §e1 点券 = " + exchangeRate + " 金币",
                        "§a无手续费，点券×汇率=金币",
                        "§7单次限额: §e" + minExchange + " ~ " + maxExchange + " 点券",
                        "",
                        "§7你的点券: §b" + getBalance(player, "points"),
                        "§7你的金币: §6" + getBalance(player, "money"),
                        "",
                        "§c点券需充值获得，金币不能兑换点券",
                        "§e点击下方额度按钮立即兑换"));
                info.setItemMeta(im);
            }
            return info;
        }

        private ItemStack buildAmountButton(double amount) {
            double got = amount * exchangeRate;
            return makeButton(Material.SUNFLOWER, "§e" + formatAmount(amount) + " 点券",
                    Arrays.asList(
                            "§7可兑换: §a" + formatAmount(got) + " 金币",
                            "§a无手续费，所见即所得",
                            "",
                            "§a点击立即兑换"));
        }

        private String formatAmount(double v) {
            if (v == Math.floor(v) && !Double.isInfinite(v)) {
                return String.valueOf((long) v);
            }
            return String.format("%.2f", v);
        }

        private ItemStack makeButton(Material material, String name, List<String> lore) {
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(name);
                meta.setLore(lore);
                item.setItemMeta(meta);
            }
            return item;
        }

        /**
         * 点击处理：全部取消移动，按钮执行兑换/返回
         */
        public void handleClick(InventoryClickEvent event) {
            event.setCancelled(true);
            int slot = event.getRawSlot();
            if (slot < 0 || slot >= inventory.getSize()) {
                return;
            }

            if (slot == 22) { // 返回商店
                Bukkit.getScheduler().runTask(plugin, () -> {
                    player.closeInventory();
                    handleShopCommand(player);
                });
                return;
            }

            if (slot >= 10 && slot <= 15) {
                ItemStack btn = inventory.getItem(slot);
                if (btn == null || btn.getType() == Material.GRAY_STAINED_GLASS_PANE) {
                    return;
                }
                // 从按钮标题解析额度（避免额外状态映射）
                String name = org.bukkit.ChatColor.stripColor(
                        btn.getItemMeta() != null ? btn.getItemMeta().getDisplayName() : "");
                try {
                    double amount = Double.parseDouble(name.replace(" 点券", "").replace(",", ""));
                    Bukkit.getScheduler().runTask(plugin, () -> doPointsToMoneyExchange(player, amount));
                } catch (NumberFormatException e) {
                    player.sendMessage("§c兑换额度解析失败，请重试");
                }
            }
        }

        /**
         * 兑换后刷新余额与汇率显示
         */
        public void refresh() {
            inventory.setItem(4, buildInfoItem());
            // 刷新各额度按钮的可得金币显示
            int slot = 10;
            for (double amount : presetAmounts) {
                if (amount > maxExchange || slot > 15) {
                    break;
                }
                inventory.setItem(slot++, buildAmountButton(amount));
            }
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    /**
     * 汇率编辑界面（编辑模式中管理员右键"兑换货币"按钮进入）
     * 按钮加减调整"1点券=X金币"汇率，保存写入 config.yml
     */
    public class ExchangeRateEditGUI implements InventoryHolder {
        private final Player player;
        private final Advancedshop plugin;
        private Inventory inventory;

        public ExchangeRateEditGUI(Player player) {
            this.player = player;
            this.plugin = Advancedshop.getInstance();
            inventory = Bukkit.createInventory(this, 27, "§c调整汇率(管理员)");
            setupInventory();
        }

        private void setupInventory() {
            inventory.clear();

            // 边框
            ItemStack border = new ItemStack(Material.GRAY_STAINED_GLASS_PANE, 1);
            ItemMeta bm = border.getItemMeta();
            if (bm != null) {
                bm.setDisplayName(" ");
                border.setItemMeta(bm);
            }
            for (int i = 0; i < 27; i++) {
                if (i < 9 || i >= 18 || i % 9 == 0 || i % 9 == 8) {
                    inventory.setItem(i, border);
                }
            }

            // 汇率信息
            inventory.setItem(4, buildInfoItem());

            // 加减按钮
            inventory.setItem(10, makeButton(Material.RED_DYE, "§c-100",
                    Collections.singletonList("§7汇率减少 100")));
            inventory.setItem(11, makeButton(Material.RED_DYE, "§c-10",
                    Collections.singletonList("§7汇率减少 10")));
            inventory.setItem(12, makeButton(Material.RED_DYE, "§c-1",
                    Collections.singletonList("§7汇率减少 1")));
            inventory.setItem(13, makeButton(Material.LIME_DYE, "§a+1",
                    Collections.singletonList("§7汇率增加 1")));
            inventory.setItem(14, makeButton(Material.LIME_DYE, "§a+10",
                    Collections.singletonList("§7汇率增加 10")));
            inventory.setItem(15, makeButton(Material.LIME_DYE, "§a+100",
                    Collections.singletonList("§7汇率增加 100")));

            // 保存与返回
            inventory.setItem(16, makeButton(Material.WRITABLE_BOOK, "§a保存汇率",
                    Arrays.asList("§7把当前汇率保存到配置文件",
                            "§7重启后依然生效",
                            "§c未点保存时调整只在本服运行期间有效")));
            inventory.setItem(22, makeButton(Material.ARROW, "§e返回商店",
                    Collections.singletonList("§7点击返回商店首页")));
        }

        private ItemStack buildInfoItem() {
            double example = 100 * exchangeRate;
            ItemStack info = new ItemStack(Material.GOLD_INGOT);
            ItemMeta im = info.getItemMeta();
            if (im != null) {
                im.setDisplayName("§b当前汇率");
                im.setLore(Arrays.asList(
                        "§e1 点券 = §a" + exchangeRate + " 金币",
                        "§a无手续费，玩家兑换所见即所得",
                        "",
                        "§7示例: 100点券 → §a" + formatAmount(example) + " 金币",
                        "",
                        "§e点击左右按钮调整汇率",
                        "§7调整范围: 0.01 ~ 1000000"));
                info.setItemMeta(im);
            }
            return info;
        }

        private String formatAmount(double v) {
            if (v == Math.floor(v) && !Double.isInfinite(v)) {
                return String.valueOf((long) v);
            }
            return String.format("%.2f", v);
        }

        private ItemStack makeButton(Material material, String name, List<String> lore) {
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(name);
                meta.setLore(lore);
                item.setItemMeta(meta);
            }
            return item;
        }

        /**
         * 点击处理：全部取消移动，按钮执行加减/保存/返回
         */
        public void handleClick(InventoryClickEvent event) {
            event.setCancelled(true);
            int slot = event.getRawSlot();
            if (slot < 0 || slot >= inventory.getSize()) {
                return;
            }

            switch (slot) {
                case 10:
                    adjustRate(-100);
                    break;
                case 11:
                    adjustRate(-10);
                    break;
                case 12:
                    adjustRate(-1);
                    break;
                case 13:
                    adjustRate(1);
                    break;
                case 14:
                    adjustRate(10);
                    break;
                case 15:
                    adjustRate(100);
                    break;
                case 16: // 保存
                    saveRate();
                    break;
                case 22: // 返回商店
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        player.closeInventory();
                        handleShopCommand(player);
                    });
                    break;
                default:
                    break;
            }
        }

        private void adjustRate(double delta) {
            double newRate = Math.round((exchangeRate + delta) * 100) / 100.0;
            if (newRate < 0.01) {
                newRate = 0.01;
            }
            if (newRate > 1000000) {
                newRate = 1000000;
            }
            exchangeRate = newRate;
            inventory.setItem(4, buildInfoItem());
            try {
                player.playSound(player.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 1.0f,
                        delta > 0 ? 1.3f : 0.7f);
            } catch (Exception ignored) {
            }
        }

        private void saveRate() {
            try {
                config.set("economy.exchange-rate", exchangeRate);
                saveConfig();
                player.sendMessage("§a✓ 汇率已保存: §e1点券=" + exchangeRate + "金币§7，重启后依然生效");
                getLogger().info("玩家 " + player.getName() + " 调整并保存兑换汇率: " + exchangeRate);
                try {
                    player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
                } catch (Exception ignored) {
                }
            } catch (Exception e) {
                player.sendMessage("§c✗ 汇率保存失败: " + e.getMessage());
                getLogger().warning("保存兑换汇率失败: " + e.getMessage());
            }
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    /**
     * 保存单个商品数据 - 新增方法
     */
    public void saveItemData(ShopItem shopItem) {
        try {
            // 更新内存配置
            ConfigurationSection itemSection = itemsConfig.getConfigurationSection("items." + shopItem.getId());
            if (itemSection != null) {
                // 保存所有属性到配置
                shopItem.saveToConfig(itemSection);

                // 保存到文件
                itemsConfig.save(itemsFile);
                getLogger().info("商品数据已保存: " + shopItem.getId());
            } else {
                getLogger().warning("商品配置节不存在: " + shopItem.getId());
            }
        } catch (Exception e) {
            getLogger().severe("保存商品数据时发生错误: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 重新加载单个商品数据 - 新增方法
     */
    public void reloadItemData(ShopItem shopItem) {
        try {
            ConfigurationSection itemSection = itemsConfig.getConfigurationSection("items." + shopItem.getId());
            if (itemSection != null) {
                // 从配置重新加载数据
                shopItem.loadFromConfig(itemSection);
                getLogger().info("商品数据已重新加载: " + shopItem.getId());
            } else {
                getLogger().warning("商品配置节不存在，无法重新加载: " + shopItem.getId());
            }
        } catch (Exception e) {
            getLogger().severe("重新加载商品数据时发生错误: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 创建删除确认按钮 - 辅助方法
     */
    private ItemStack createDeleteButton(String name, ShopItem shopItem) {
        ItemStack button = new ItemStack(Material.RED_WOOL);
        ItemMeta meta = button.getItemMeta();

        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(Arrays.asList(
                    "§7商品: " + shopItem.getDisplayName(),
                    "§7ID: " + shopItem.getId(),
                    "",
                    "§c此操作不可撤销！",
                    "§c点击确认删除"
            ));
            button.setItemMeta(meta);
        }

        return button;
    }

    /**
     * 创建取消按钮 - 辅助方法
     */
    private ItemStack createCancelButton() {
        ItemStack button = new ItemStack(Material.GREEN_WOOL);
        ItemMeta meta = button.getItemMeta();

        if (meta != null) {
            meta.setDisplayName("§a取消操作");
            meta.setLore(Collections.singletonList("§7点击取消删除"));
            button.setItemMeta(meta);
        }

        return button;
    }

    /**
     * 获取玩家GUI映射 - 修复版本
     */
    public Map<UUID, ShopGUI> getPlayerGUIs() {
        // 确保返回非空映射
        if (playerGUIs == null) {
            return new HashMap<>();
        }
        return playerGUIs;
    }
    /**
     * 获取玩家编辑GUI映射 - 新增方法（修复拼写错误）
     */
    public Map<UUID, EditGUI> getPlayerEditGUIs() {
        return playerEditGUIs;
    }

    /**
     * 获取玩家物品设置GUI映射 - 新增方法
     */
    public Map<UUID, ItemSetupGUI> getPlayerItemSetupGUIs() {
        return playerItemSetupGUIs;
    }

    /**
     * 获取玩家新增商品GUI映射
     */
    public Map<UUID, AddItemGUI> getPlayerAddItemGUIs() {
        return playerAddItemGUIs;
    }

    /**
     * 获取玩家点券兑换GUI映射
     */
    public Map<UUID, ExchangeGUI> getPlayerExchangeGUIs() {
        return playerExchangeGUIs;
    }

    /**
     * 获取玩家汇率编辑GUI映射
     */
    public Map<UUID, ExchangeRateEditGUI> getPlayerExchangeRateGUIs() {
        return playerExchangeRateGUIs;
    }

    /**
     * 设置玩家编辑模式 - 修复版本
     */
    public void setEditMode(Player player, String editType, ShopItem item) {
        // 设置所有必要的状态
        playerEditModes.put(player.getUniqueId(), editType);

        // 修复：使用正确的参数类型
        setEditState(player, true); // 传入Player对象而不是UUID

        if (item != null) {
            playerEditingItems.put(player.getUniqueId(), item);
            getLogger().info("编辑模式设置: " + player.getName() + " -> " + editType + " (" + item.getId() + ")");
        }
    }

    /**
     * 获取玩家编辑模式
     */
    public String getEditMode(Player player) {
        return playerEditModes.get(player.getUniqueId());
    }
    /**
     * 设置玩家编辑状态（Boolean版本）
     */
    public void setEditState(Player player, boolean enabled) {
        playerEditStates.put(player.getUniqueId(), enabled);
    }

    /**
     * 检查玩家是否处于编辑模式
     */
    public boolean isPlayerInEditMode(UUID playerId) {
        return playerEditStates.getOrDefault(playerId, false);
    }
    /**
     * 清除玩家编辑模式
     */
    public void clearEditMode(Player player) {
        playerEditModes.remove(player.getUniqueId());
        playerEditingItems.remove(player.getUniqueId());
    }

    /**
     * 处理聊天输入（用于编辑商品信息）
     */
    @EventHandler
    public void onPlayerChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        String editMode = getEditMode(player);

        if (editMode != null) {
            event.setCancelled(true);
            String message = event.getMessage();

            // 在同步线程中处理编辑逻辑
            Bukkit.getScheduler().runTask(this, () -> {
                handleEditInput(player, editMode, message);
            });
        }
    }

    /**
     * 处理编辑输入
     */
    private void handleEditInput(Player player, String editMode, String input) {
        ShopItem editingItem = playerEditingItems.get(player.getUniqueId());

        if (editingItem == null) {
            player.sendMessage("§c编辑会话已过期，请重新打开编辑界面");
            getLogger().warning("编辑商品为空: " + player.getName());
            clearEditMode(player);
            return;
        }

        if ("取消".equalsIgnoreCase(input) || "cancel".equalsIgnoreCase(input)) {
            player.sendMessage("§6编辑操作已取消");
            clearEditMode(player);
            // 重新打开编辑界面
            openEditGUI(player, editingItem);
            return;
        }

        try {
            switch (editMode) {
                case "name":
                    // 处理名称编辑
                    editingItem.setDisplayName(input);
                    player.sendMessage("§a显示名称已更新为: " + input);
                    break;

                case "price":
                    // 处理价格编辑
                    double newPrice = Double.parseDouble(input);
                    if (newPrice < 0) {
                        player.sendMessage("§c价格不能为负数！");
                        return;
                    }
                    editingItem.setPrice(newPrice);
                    player.sendMessage("§a价格已更新为: " + newPrice);
                    break;

                case "stock":
                    // 处理库存编辑
                    int newStock = Integer.parseInt(input);
                    if (newStock < -1) {
                        player.sendMessage("§c库存不能小于-1！");
                        return;
                    }
                    editingItem.setStock(newStock);
                    player.sendMessage("§a库存已更新为: " + (newStock == -1 ? "无限" : newStock));
                    break;
                case "position": // 新增：位置编辑处理
                    handlePositionEdit(player, editingItem, input);
                    return; // 直接返回，避免重复保存和打开界面
                default:
                    player.sendMessage("§c未知的编辑模式: " + editMode);
                    return;
            }

            // 保存修改
            saveItemData(editingItem);
            player.sendMessage("§a修改已自动保存！");

            // 重新打开编辑界面
            openEditGUI(player, editingItem);

        } catch (NumberFormatException e) {
            player.sendMessage("§c请输入有效的数字！");
        } catch (Exception e) {
            player.sendMessage("§c编辑过程中发生错误: " + e.getMessage());
            getLogger().warning("处理编辑输入时发生错误: " + e.getMessage());
        } finally {
            clearEditMode(player);
        }
    }
    /**
     * 处理位置编辑 - 新增方法
     */
    private void handlePositionEdit(Player player, ShopItem shopItem, String input) {
        try {
            // 转换为小写处理
            String lowerInput = input.toLowerCase().trim();

            if ("auto".equals(lowerInput) || "自动".equals(lowerInput)) {
                // 自动寻找可用位置
                int autoSlot = findAvailableSlot();
                if (autoSlot == -1) {
                    player.sendMessage("§c未找到可用槽位！商店已满。");
                    returnToEditGUI(player, shopItem);
                    return;
                }

                shopItem.setSlot(autoSlot);
                shopItem.setPage(0); // 默认放在第1页
                player.sendMessage("§a已自动分配位置: 第1页, 槽位" + (autoSlot % 9 + 1) + "," + (autoSlot / 9 + 1));

            } else if (input.contains(",")) {
                // 格式: 页面,行,列
                handlePageRowColFormat(player, shopItem, input);
            } else {
                // 格式: 槽位编号
                handleSlotNumberFormat(player, shopItem, input);
            }

            // 保存修改到配置文件
            saveItemDataToConfig(shopItem);

            // 重载配置
            reloadShopConfig();

            player.sendMessage("§a✓ 商品位置已更新并重载配置！");

            // 返回编辑界面
            returnToEditGUI(player, shopItem);

        } catch (Exception e) {
            player.sendMessage("§c位置编辑失败: " + e.getMessage());
            getLogger().warning("处理位置编辑时发生错误: " + e.getMessage());
            returnToEditGUI(player, shopItem);
        } finally {
            clearEditMode(player);
        }
    }

    /**
     * 处理页面,行,列格式 - 新增方法
     */
    private void handlePageRowColFormat(Player player, ShopItem shopItem, String input) {
        String[] parts = input.split(",");
        if (parts.length != 3) {
            throw new IllegalArgumentException("位置格式错误！请使用: 页面,行,列");
        }

        int page = Integer.parseInt(parts[0].trim()) - 1; // 页面从0开始存储
        int row = Integer.parseInt(parts[1].trim()) - 1;   // 行从0开始计算
        int col = Integer.parseInt(parts[2].trim()) - 1;   // 列从0开始计算

        // 验证输入范围
        if (page < 0 || page >= 10) { // 假设最多10页
            throw new IllegalArgumentException("页面范围错误！有效范围: 1-10");
        }

        if (row < 1 || row >= shopRows - 1) { // 第2行到倒数第2行
            throw new IllegalArgumentException("行范围错误！有效范围: 2-" + (shopRows - 1));
        }

        if (col < 1 || col >= 8) { // 第2列到第8列
            throw new IllegalArgumentException("列范围错误！有效范围: 2-8");
        }

        int slot = row * 9 + col;

        // 检查槽位是否被占用
        if (isSlotOccupied(slot, page, shopItem.getId())) {
            throw new IllegalArgumentException("该位置已被其他商品占用！");
        }

        // 更新商品位置
        shopItem.setSlot(slot);
        shopItem.setPage(page);

        player.sendMessage("§a位置已更新: 第" + (page + 1) + "页, 第" + (row + 1) + "行, 第" + (col + 1) + "列");
    }

    /**
     * 处理槽位编号格式 - 新增方法
     */
    private void handleSlotNumberFormat(Player player, ShopItem shopItem, String input) {
        int slot = Integer.parseInt(input.trim());
        int page = 0; // 默认第1页

        // 如果槽位超过一页容量，计算实际页面
        int itemsPerPage = shopRows * 9;
        if (slot >= itemsPerPage) {
            page = slot / itemsPerPage;
            slot = slot % itemsPerPage;
        }

        // 验证槽位有效性
        if (slot < 0 || slot >= itemsPerPage) {
            throw new IllegalArgumentException("槽位编号无效！有效范围: 0-" + (itemsPerPage - 1));
        }

        // 检查是否在商品区域（避开边框）
        int row = slot / 9;
        int col = slot % 9;

        if (row < 1 || row >= shopRows - 1 || col < 1 || col >= 8) {
            throw new IllegalArgumentException("槽位不在商品区域！有效区域: 第2-" + (shopRows - 1) + "行, 第2-8列");
        }

        // 检查槽位是否被占用
        if (isSlotOccupied(slot, page, shopItem.getId())) {
            throw new IllegalArgumentException("该槽位已被其他商品占用！");
        }

        // 更新商品位置
        shopItem.setSlot(slot);
        shopItem.setPage(page);

        player.sendMessage("§a位置已更新: 第" + (page + 1) + "页, 槽位" + slot +
                " (第" + (row + 1) + "行, 第" + (col + 1) + "列)");
    }

    /**
     * 检查槽位是否被占用 - 新增方法
     */
    private boolean isSlotOccupied(int slot, int page, String currentItemId) {
        for (ShopItem item : shopItems.values()) {
            if (!item.getId().equals(currentItemId) &&
                    item.getSlot() == slot && item.getPage() == page) {
                return true;
            }
        }
        return false;
    }
    /**
     * 保存商品数据到配置文件 - 增强版本
     */
    private void saveItemDataToConfig(ShopItem shopItem) {
        try {
            // 更新内存中的商品数据
            shopItems.put(shopItem.getId(), shopItem);

            // 更新配置文件
            ConfigurationSection itemsSection = itemsConfig.getConfigurationSection("items");
            if (itemsSection != null) {
                ConfigurationSection itemSection = itemsSection.getConfigurationSection(shopItem.getId());
                if (itemSection != null) {
                    // 保存位置信息
                    itemSection.set("slot", shopItem.getSlot());
                    itemSection.set("page", shopItem.getPage());

                    // 保存到文件
                    itemsConfig.save(itemsFile);
                    getLogger().info("商品位置已保存: " + shopItem.getId() +
                            " -> 页面" + shopItem.getPage() + ", 槽位" + shopItem.getSlot());
                }
            }
        } catch (Exception e) {
            getLogger().severe("保存商品数据到配置时发生错误: " + e.getMessage());
            throw new RuntimeException("保存配置失败", e);
        }
    }

    /**
     * 重载商店配置 - 新增方法
     */
    private void reloadShopConfig() {
        try {
            // 重新加载商品数据
            loadItems();

            // 重新加载GUI
            reloadShopGUI();

            getLogger().info("商店配置已重载");
        } catch (Exception e) {
            getLogger().severe("重载商店配置时发生错误: " + e.getMessage());
            throw new RuntimeException("重载配置失败", e);
        }
    }

    /**
     * 返回编辑界面 - 新增方法
     */
    private void returnToEditGUI(Player player, ShopItem shopItem) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            openEditGUI(player, shopItem);
        }, 10L); // 延迟10ticks确保界面正确打开
    }
    /**
     * 查找可用槽位 - 修复版本
     */
    private int findAvailableSlot() {
        // 获取所有已使用的槽位 - 使用 this 引用实例字段
        Set<Integer> usedSlots = new HashSet<>();
        for (ShopItem item : this.shopItems.values()) {
            if (item.getSlot() >= 0 && item.getPage() == 0) {
                usedSlots.add(item.getSlot());
            }
        }

        // 定义可用的商品槽位范围 - 使用 this 引用实例字段
        int startRow = 1;
        int endRow = this.shopRows - 2;
        int startCol = 1;
        int endCol = 7;

        // 按行优先顺序查找可用槽位
        for (int row = startRow; row <= endRow; row++) {
            for (int col = startCol; col <= endCol; col++) {
                int slot = row * 9 + col;
                if (!usedSlots.contains(slot) && slot < this.shopRows * 9) {
                    return slot;
                }
            }
        }

        return -1;
    }

    private String extractFullNBTData(ItemStack item) {
        // 统一标准：失败返回 null，不再写入石头占位数据
        return ItemNBTCodec.encode(item, getLogger());
    }

    /**
     * 使用序列化方法提取NBT数据
     */
    private String extractNBTViaSerialization(ItemStack item) {
        try {
            // 将ItemStack转换为Base64编码的字符串
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            BukkitObjectOutputStream dataOutput = new BukkitObjectOutputStream(outputStream);

            // 写入物品数据
            dataOutput.writeObject(item.serialize());
            dataOutput.close();

            return Base64.getEncoder().encodeToString(outputStream.toByteArray());

        } catch (Exception e) {
            throw new RuntimeException("序列化失败", e);
        }
    }

    /**
     * 验证NBT数据完整性 - 基础版本
     */
    public boolean validateNBTData(String nbtData) {
        if (nbtData == null || nbtData.trim().isEmpty()) {
            getLogger().warning("NBT数据为空或null");
            return false;
        }

        try {
            // 尝试从NBT数据还原物品
            ItemStack testItem = createItemFromNBTData(nbtData);

            if (testItem == null || testItem.getType() == Material.AIR) {
                getLogger().warning("NBT数据还原物品失败：结果为null或空气");
                return false;
            }

            // 验证物品基本属性
            if (testItem.getAmount() <= 0) {
                getLogger().warning("NBT数据验证失败：物品数量无效: " + testItem.getAmount());
                return false;
            }

            // 验证附魔数据（对于附魔物品特别重要）
            if (testItem.hasItemMeta()) {
                ItemMeta meta = testItem.getItemMeta();
                if (meta != null && meta.hasEnchants()) {
                    Map<org.bukkit.enchantments.Enchantment, Integer> enchants = meta.getEnchants();
                    for (Map.Entry<org.bukkit.enchantments.Enchantment, Integer> entry : enchants.entrySet()) {
                        if (entry.getValue() <= 0) {
                            getLogger().warning("NBT数据验证失败：附魔等级无效: " + entry.getValue());
                            return false;
                        }
                    }
                }
            }
            getLogger().info("NBT数据验证通过");
            return true;

        } catch (Exception e) {
            getLogger().warning("NBT数据验证过程中发生异常: " + e.getMessage());
            return false;
        }
    }

    /**
     * 修复单个损坏的商品
     */
    private boolean repairDamagedItem(ShopItem item) {
        try {
            // 创建新的基础物品
            ItemStack newItem = new ItemStack(Material.DIAMOND_SWORD); // 默认物品

            // 尝试从奖励数据恢复附魔信息
            if (item.getRewardData() != null && item.getRewardData().contains("enchantments")) {
                ConfigurationSection enchantSection = item.getRewardData().getConfigurationSection("enchantments");
                if (enchantSection != null) {
                    ItemMeta meta = newItem.getItemMeta();
                    for (String enchantKey : enchantSection.getKeys(false)) {
                        org.bukkit.enchantments.Enchantment enchantment =
                                org.bukkit.enchantments.Enchantment.getByKey(
                                        org.bukkit.NamespacedKey.minecraft(enchantKey));
                        if (enchantment != null) {
                            int level = enchantSection.getInt(enchantKey, 1);
                            meta.addEnchant(enchantment, level, true);
                        }
                    }
                    newItem.setItemMeta(meta);
                }
            }

            // 重新提取NBT数据
            String newNbtData = extractFullNBTData(newItem);
            if (newNbtData != null && validateNBTData(newNbtData)) {
                item.setNbtData(newNbtData);
                return true;
            }

        } catch (Exception e) {
            getLogger().warning("修复商品 " + item.getId() + " 失败: " + e.getMessage());
        }

        return false;
    }

    /**
     * 打开编辑GUI - 修复版本
     */
    public void openEditGUI(Player player, ShopItem shopItem) {
        try {
            EditGUI editGUI = new EditGUI(player, shopItem);
            Inventory inventory = editGUI.getInventory();
            player.openInventory(inventory);

            // 存储编辑GUI引用
            getPlayerEditGUIs().put(player.getUniqueId(), editGUI);

        } catch (Exception e) {
            getLogger().warning("打开编辑GUI失败: " + e.getMessage());
            player.sendMessage("§c打开编辑界面失败！");
        }
    }
    public static class ShopItem {
        private final String id;
        private String displayName;
        private double price;
        private String currency;
        private int stock;
        private int cooldown;
        private String rewardType;
        private ConfigurationSection rewardData;
        private int slot;
        private int page;
        private List<UUID> buyers = new ArrayList<>();
        private int originalStock;
        // 新增：套装物品支持
        private boolean isBundle = false; // 是否为套装
        private List<ItemStack> bundleItems = new ArrayList<>(); // 套装物品列表
        private String bundleType = "single"; // 出售方式：single-单个, bundle-整套
        private String nbtData; // 新增：存储物品的完整NBT数据

        private static Advancedshop getPluginInstance() {
            return Advancedshop.getInstance();
        }
        public ShopItem(String id, ConfigurationSection config) {
            this.id = id;
            loadFromConfig(config);
            // 记录原始库存
            this.originalStock = this.stock;
        }
        // 添加静态方法获取 Logger
        private static java.util.logging.Logger getStaticLogger() {
            return Advancedshop.getInstance().getLogger();
        }

        // 或者直接使用插件实例的静态引用
        private static Advancedshop getPlugin() {
            return Advancedshop.getInstance();
        }



        /**
         * 创建备用NBT数据 - 改为静态方法
         */
        private static String createFallbackNBTData() {
            try {
                // 创建基础的石头物品作为备用
                ItemStack fallbackItem = new ItemStack(Material.STONE);
                ItemMeta meta = fallbackItem.getItemMeta();
                if (meta != null) {
                    meta.setDisplayName("§c无效商品");
                    meta.setLore(Arrays.asList("§7NBT数据丢失", "§7请重新设置此商品"));
                    fallbackItem.setItemMeta(meta);
                }
                return extractNBTDataStatic(fallbackItem); // ✅ 修复：调用静态方法
            } catch (Exception e) {
                getPluginInstance().getLogger().warning("创建备用NBT数据失败: " + e.getMessage());
                return null;
            }
        }
        /**
         * 提取NBT数据 - 改为静态方法
         */
        private static String extractNBTDataStatic(ItemStack item) {
            try {
                // 使用YAML序列化方法（避免版本兼容性问题）
                YamlConfiguration config = new YamlConfiguration();
                config.set("item", item);
                return config.saveToString();
            } catch (Exception e) {
                // 修复：使用正确的Logger调用方式 - 通过插件实例
                Advancedshop.getInstance().getLogger().warning("提取NBT数据失败: " + e.getMessage());
                return null;
            }
        }
        /**
         * 从配置加载商品数据 - 纯NBT模式版本
         */
        public void loadFromConfig(ConfigurationSection config) {
            this.displayName = config.getString("display-name", "未命名商品");
            this.nbtData = config.getString("nbt-data", null); // 必须存在NBT数据

            // 必须要有NBT数据，否则商品无效
            if (this.nbtData == null) {
                getPluginInstance().getLogger().warning("商品 " + this.id + " 缺少NBT数据，使用备用物品");
                this.nbtData = createFallbackNBTData();
            }

            this.price = config.getDouble("price", 0.0);
            this.currency = config.getString("currency", "money");
            this.stock = config.getInt("stock", -1);
            this.originalStock = this.stock;
            this.rewardType = config.getString("reward-type", "item");
            this.rewardData = config.getConfigurationSection("reward-data");
            this.slot = config.getInt("slot", -1);
            this.page = config.getInt("page", 0);

            // 套装配置
            this.isBundle = config.getBoolean("is-bundle", false);
            this.bundleType = config.getString("bundle-type", "single");

            if (this.isBundle && config.contains("bundle-items")) {
                loadBundleItemsFromNBT(config.getConfigurationSection("bundle-items"));
            }

            // 验证NBT数据完整性
            if (!validateNBTData(this.nbtData)) {
                getPluginInstance().getLogger().warning("商品 " + this.id + " 的NBT数据损坏");
            }
        }

        /**
         * 将商品数据保存到配置 - NBT模式
         */
        public void saveToConfig(ConfigurationSection config) {
            config.set("display-name", this.displayName);
            config.set("nbt-data", this.nbtData); // 保存完整NBT数据
            config.set("price", this.price);
            config.set("currency", this.currency);
            config.set("stock", this.stock);
            config.set("reward-type", this.rewardType);
            config.set("slot", this.slot);
            config.set("page", this.page);
            config.set("is-bundle", this.isBundle);
            config.set("bundle-type", this.bundleType);

            // 保存套装物品的NBT数据
            if (this.isBundle && !this.bundleItems.isEmpty()) {
                ConfigurationSection bundleSection = config.createSection("bundle-items");
                saveBundleItemsAsNBT(bundleSection);
            } else {
                // 非套装（或空套装）时清除残留的 bundle-items 节，避免旧套装数据复活
                config.set("bundle-items", null);
            }
        }
        // 在 ShopItem 类中添加以下方法
        private String convertLegacyMaterialToNBT(String materialName) {
            try {
                Material material = Material.getMaterial(materialName);
                if (material == null) {
                    material = Material.STONE;
                }

                // 创建基础物品并提取NBT
                ItemStack item = new ItemStack(material);
                return extractNBTData(item);

            } catch (Exception e) {
                Advancedshop.getInstance().getLogger().warning("转换旧材料到NBT失败: " + e.getMessage());
                return null;
            }
        }

        private void loadBundleItemsFromNBT(ConfigurationSection bundleSection) {
            bundleItems.clear();

            for (String key : bundleSection.getKeys(false)) {
                ConfigurationSection itemSection = bundleSection.getConfigurationSection(key);
                if (itemSection != null) {
                    String nbtData = itemSection.getString("nbt-data");
                    if (nbtData != null && !nbtData.isEmpty()) {
                        ItemStack item = createItemFromNBT(nbtData);
                        if (item != null) {
                            bundleItems.add(item);
                        }
                    }
                }
            }
        }

        private void saveBundleItemsAsNBT(ConfigurationSection bundleSection) {
            for (int i = 0; i < bundleItems.size(); i++) {
                ItemStack item = bundleItems.get(i);
                if (item != null) {
                    ConfigurationSection itemSection = bundleSection.createSection("item_" + i);
                    String nbtData = extractNBTData(item);
                    if (nbtData != null) {
                        itemSection.set("nbt-data", nbtData);
                    }
                }
            }
        }

        private ItemStack createFallbackItem() {
            // 创建备用物品（当NBT数据无效时使用）
            ItemStack item = new ItemStack(Material.STONE);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName("§c无效物品");
                meta.setLore(Arrays.asList("§7NBT数据损坏或丢失", "§7请重新设置此商品"));
                item.setItemMeta(meta);
            }
            return item;
        }
        /**
         * 保存套装物品列表 - 新增方法
         */
        private void saveBundleItems(ConfigurationSection bundleSection) {
            for (int i = 0; i < bundleItems.size(); i++) {
                ItemStack item = bundleItems.get(i);
                if (item != null) {
                    ConfigurationSection itemSection = bundleSection.createSection("item_" + i);
                    saveItemToConfig(itemSection, item);
                }
            }
        }

        /**
         * 保存单个物品到配置 - 新增方法
         */
        private void saveItemToConfig(ConfigurationSection itemSection, ItemStack item) {
            itemSection.set("material", item.getType().name());
            itemSection.set("amount", item.getAmount());

            if (item.hasItemMeta()) {
                ItemMeta meta = item.getItemMeta();
                if (meta.hasDisplayName()) {
                    itemSection.set("display-name", meta.getDisplayName());
                }
                if (meta.hasLore()) {
                    itemSection.set("lore", meta.getLore());
                }
                if (meta.hasEnchants()) {
                    ConfigurationSection enchantSection = itemSection.createSection("enchantments");
                    for (Map.Entry<org.bukkit.enchantments.Enchantment, Integer> entry :
                            meta.getEnchants().entrySet()) {
                        enchantSection.set(entry.getKey().getKey().getKey(), entry.getValue());
                    }
                }
            }
        }


        /**
         * 加载套装物品列表 - 新增方法
         */
        private void loadBundleItems(ConfigurationSection bundleSection) {
            bundleItems.clear();

            for (String key : bundleSection.getKeys(false)) {
                ConfigurationSection itemSection = bundleSection.getConfigurationSection(key);
                if (itemSection != null) {
                    ItemStack item = loadItemFromConfig(itemSection);
                    if (item != null) {
                        bundleItems.add(item);
                    }
                }
            }
        }

        /**
         * 从配置加载单个物品 - 新增方法
         */
        private ItemStack loadItemFromConfig(ConfigurationSection itemSection) {
            try {
                String materialStr = itemSection.getString("material", "STONE");
                Material material = Material.getMaterial(materialStr);
                if (material == null) material = Material.STONE;

                int amount = itemSection.getInt("amount", 1);
                ItemStack item = new ItemStack(material, amount);
                ItemMeta meta = item.getItemMeta();

                if (meta != null) {
                    // 设置显示名称
                    if (itemSection.contains("display-name")) {
                        meta.setDisplayName(ChatColor.translateAlternateColorCodes('&',
                                itemSection.getString("display-name")));
                    }

                    // 设置Lore
                    if (itemSection.contains("lore")) {
                        List<String> lore = itemSection.getStringList("lore");
                        List<String> coloredLore = new ArrayList<>();
                        for (String line : lore) {
                            coloredLore.add(ChatColor.translateAlternateColorCodes('&', line));
                        }
                        meta.setLore(coloredLore);
                    }

                    // 设置附魔
                    if (itemSection.contains("enchantments")) {
                        ConfigurationSection enchantSection = itemSection.getConfigurationSection("enchantments");
                        for (String enchantKey : enchantSection.getKeys(false)) {
                            org.bukkit.enchantments.Enchantment enchantment =
                                    org.bukkit.enchantments.Enchantment.getByKey(
                                            org.bukkit.NamespacedKey.minecraft(enchantKey));
                            if (enchantment != null) {
                                int level = enchantSection.getInt(enchantKey, 1);
                                meta.addEnchant(enchantment, level, true);
                            }
                        }
                    }

                    item.setItemMeta(meta);
                }

                return item;

            } catch (Exception e) {
                Advancedshop.getInstance().getLogger().warning("加载套装物品失败: " + e.getMessage());
                return null;
            }
        }

        /**
         * 创建显示物品 - 增强版本（支持套装特殊显示）
         */
        public ItemStack createDisplayItem() {
            try {
                // 如果是套装商品，使用特殊显示
                if (this.isBundle && !this.bundleItems.isEmpty()) {
                    return createBundleDisplayItem();
                }

                // 单个商品的原有逻辑
                if (this.nbtData != null && validateNBTData(this.nbtData)) {
                    ItemStack item = createItemFromNBT(this.nbtData);
                    if (item != null) {
                        return addShopInfoToItem(item);
                    }
                }

                return createFallbackDisplayItem();

            } catch (Exception e) {
                getPluginInstance().getLogger().warning("创建显示物品失败: " + e.getMessage());
                return createFallbackItem();
            }
        }
        /**
         * 创建套装商品的特殊显示物品
         */
        private ItemStack createBundleDisplayItem() {
            try {
                // 使用箱子作为套装商品的图标
                ItemStack bundleItem = new ItemStack(Material.CHEST);
                ItemMeta meta = bundleItem.getItemMeta();

                if (meta != null) {
                    // 设置显示名称（添加套装标识）
                    meta.setDisplayName("§6§l" + this.displayName + " §e(套装)");

                    // 创建详细的Lore信息
                    List<String> lore = new ArrayList<>();

                    // 基础信息
                    lore.add("§7价格: §e" + this.price + " " +
                            Advancedshop.getInstance().getCurrencyDisplayName(this.currency));
                    lore.add("§7库存: " + (this.stock == -1 ? "§a无限" : "§e" + this.stock));
                    lore.add("§7类型: §b套装商品");
                    lore.add("§7包含物品: §a" + this.bundleItems.size() + " 件");
                    lore.add("");

                    // 套装物品列表（最多显示8个）
                    lore.add("§6===== 套装内容 =====");
                    int displayLimit = Math.min(8, this.bundleItems.size());
                    int displayedCount = 0;

                    for (int i = 0; i < displayLimit; i++) {
                        ItemStack itemInBundle = this.bundleItems.get(i);
                        if (itemInBundle != null) {
                            String itemName = getItemDisplayName(itemInBundle);
                            int amount = itemInBundle.getAmount();

                            // 格式化显示：物品名 x数量
                            String itemLine = String.format("§7• §f%s §7x§e%d",
                                    shortenItemName(itemName, 15), amount);
                            lore.add(itemLine);
                            displayedCount++;
                        }
                    }

                    // 如果还有更多物品未显示
                    if (this.bundleItems.size() > displayLimit) {
                        int remaining = this.bundleItems.size() - displayLimit;
                        lore.add("§7... 还有 " + remaining + " 件物品");
                    }

                    lore.add("");

                    // 套装特性说明
                    lore.add("§a套装特性:");
                    lore.add("§7• 一次性获得所有物品");
                    lore.add("§7• 物品保持原有属性和附魔");
                    lore.add("§7• 背包空间不足时会掉落");

                    lore.add("");
                    lore.add("§e点击购买此套装");

                    meta.setLore(lore);
                    bundleItem.setItemMeta(meta);
                }

                return bundleItem;

            } catch (Exception e) {
                getPluginInstance().getLogger().warning("创建套装显示物品失败: " + e.getMessage());
                return createFallbackBundleItem();
            }
        }
        /**
         * 缩短物品名称用于显示
         */
        private String shortenItemName(String fullName, int maxLength) {
            if (fullName.length() <= maxLength) {
                return fullName;
            }
            return fullName.substring(0, maxLength - 3) + "...";
        }

        /**
         * 创建套装备用显示物品
         */
        private ItemStack createFallbackBundleItem() {
            ItemStack fallback = new ItemStack(Material.CHEST);
            ItemMeta meta = fallback.getItemMeta();

            if (meta != null) {
                meta.setDisplayName("§6" + this.displayName + " §e(套装)");

                List<String> lore = Arrays.asList(
                        "§7套装商品",
                        "§7包含 " + (this.bundleItems != null ? this.bundleItems.size() : 0) + " 件物品",
                        "§c⚠ 数据加载异常",
                        "",
                        "§e点击查看详情"
                );

                meta.setLore(lore);
                fallback.setItemMeta(meta);
            }
            return fallback;
        }
        /**
         * 获取套装物品的详细信息（用于GUI显示）
         */
        public List<String> getBundleItemDetails() {
            List<String> details = new ArrayList<>();

            if (!this.isBundle || this.bundleItems.isEmpty()) {
                details.add("§7无套装物品");
                return details;
            }

            // 按类型分组统计
            Map<String, Integer> itemCounts = new HashMap<>();
            Map<String, String> itemDisplayNames = new HashMap<>();

            for (ItemStack item : this.bundleItems) {
                if (item != null) {
                    String materialName = item.getType().name();
                    String displayName = getItemDisplayName(item);
                    int amount = item.getAmount();

                    // 统计同类型物品数量
                    itemCounts.put(materialName, itemCounts.getOrDefault(materialName, 0) + amount);
                    itemDisplayNames.put(materialName, displayName);
                }
            }

            // 生成统计信息
            for (Map.Entry<String, Integer> entry : itemCounts.entrySet()) {
                String materialName = entry.getKey();
                int totalAmount = entry.getValue();
                String displayName = itemDisplayNames.get(materialName);

                details.add(String.format("§7• §f%s §7x§e%d", displayName, totalAmount));
            }

            return details;
        }

        /**
         * 获取套装摘要信息（用于简洁显示）
         */
        public List<String> getBundleSummary() {
            List<String> summary = new ArrayList<>();

            if (!this.isBundle || this.bundleItems.isEmpty()) {
                summary.add("§7空套装");
                return summary;
            }

            // 统计不同类型物品数量
            int uniqueItems = (int) this.bundleItems.stream()
                    .filter(Objects::nonNull)
                    .map(item -> item.getType())
                    .distinct()
                    .count();

            int totalItems = this.bundleItems.stream()
                    .filter(Objects::nonNull)
                    .mapToInt(ItemStack::getAmount)
                    .sum();

            summary.add("§7包含: §e" + uniqueItems + "§7种物品");
            summary.add("§7总计: §e" + totalItems + "§7件");

            return summary;
        }
        /**
         * 创建奖励物品（购买时发放）- NBT模式修复版本
         */
        public ItemStack createRewardItem() {
            try {
                // 直接从NBT数据还原完全相同的物品
                if (this.nbtData != null && validateNBTData(this.nbtData)) {
                    ItemStack item = createItemFromNBT(this.nbtData);
                    if (item != null) {
                        return item;
                    }
                }

                // 备用方案：使用传统方式创建物品
                return createLegacyRewardItem();
            } catch (Exception e) {
                getPluginInstance().getLogger().warning("创建奖励物品失败: " + e.getMessage());
                return createFallbackItem();
            }
        }
        /**
         * 创建备用显示物品 - 纯NBT模式版本
         */
        private ItemStack createFallbackDisplayItem() {
            try {
                // 不再从配置获取Material，直接使用默认物品
                ItemStack item = new ItemStack(Material.STONE, 1);
                ItemMeta meta = item.getItemMeta();

                if (meta != null) {
                    // 设置显示名称
                    meta.setDisplayName(this.displayName);

                    // 创建Lore信息
                    List<String> lore = new ArrayList<>();
                    lore.add("§7价格: §e" + this.price + " " +
                            Advancedshop.getInstance().getCurrencyDisplayName(this.currency));
                    lore.add("§7库存: " + (this.stock == -1 ? "§a无限" : "§e" + this.stock));
                    lore.add("");
                    lore.add("§a点击购买");

                    // 添加NBT模式提示
                    lore.add("§c⚠ NBT数据模式");
                    lore.add("§7使用完整物品数据存储");

                    meta.setLore(lore);
                    item.setItemMeta(meta);
                }

                return item;

            } catch (Exception e) {
                getPluginInstance().getLogger().warning("创建备用显示物品失败: " + e.getMessage());
                return createEmergencyFallbackItem();
            }
        }

        /**
         * 创建传统奖励物品 - 纯NBT备用版本
         */
        private ItemStack createLegacyRewardItem() {
            try {
                // 不再从配置获取Material，使用默认物品
                ItemStack item = new ItemStack(Material.STONE, 1); // 默认数量为1
                ItemMeta meta = item.getItemMeta();

                if (meta != null) {
                    // 设置显示名称
                    if (this.displayName != null && !this.displayName.isEmpty()) {
                        meta.setDisplayName(this.displayName);
                    }

                    item.setItemMeta(meta);
                }

                return item;

            } catch (Exception e) {
                getPluginInstance().getLogger().warning("创建备用奖励物品失败: " + e.getMessage());
                return createEmergencyFallbackItem();
            }
        }

        /**
         * 创建紧急备用物品 - 极端情况使用
         */
        private ItemStack createEmergencyFallbackItem() {
            ItemStack item = new ItemStack(Material.BARRIER);
            ItemMeta meta = item.getItemMeta();

            if (meta != null) {
                meta.setDisplayName("§c错误物品");
                meta.setLore(Arrays.asList(
                        "§7商品ID: " + this.id,
                        "§7显示名称: " + this.displayName,
                        "",
                        "§c物品数据加载失败",
                        "§c请联系管理员修复"
                ));
                item.setItemMeta(meta);
            }

            return item;
        }
        /**
         * 为物品添加商店信息
         */
        private ItemStack addShopInfoToItem(ItemStack item) {
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                List<String> lore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();

                // 添加商店信息
                lore.add("");
                lore.add("§7价格: §e" + this.price + " " +
                        Advancedshop.getInstance().getCurrencyDisplayName(this.currency));
                lore.add("§7库存: " + (this.stock == -1 ? "§a无限" : "§e" + this.stock));
                lore.add("");
                lore.add("§a点击购买");

                meta.setLore(lore);
                item.setItemMeta(meta);
            }
            return item;
        }

        /**
         * 获取物品显示名称 - 新增辅助方法
         */
        private String getItemDisplayName(ItemStack item) {
            if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) {
                return item.getItemMeta().getDisplayName();
            }
            return formatMaterialName(item.getType());
        }
        /**
         * 格式化材料名称（静态版本）- 修复版本
         */
        private static String formatMaterialName(Material material) {
            String name = material.name().toLowerCase().replace("_", " ");
            String[] words = name.split(" ");
            StringBuilder result = new StringBuilder();

            for (String word : words) {
                if (!word.isEmpty()) {
                    result.append(Character.toUpperCase(word.charAt(0)))
                            .append(word.substring(1)).append(" ");
                }
            }

            return result.toString().trim();
        }

        private ItemStack createItemFromNBT(String nbtData) {
            try {
                // 优先尝试Base64反序列化
                ItemStack item = NBTManager.itemStackFromBase64(nbtData);
                if (item != null && item.getType() != Material.AIR) {
                    return item;
                }

                // 备用方案：YAML解析
                try {
                    YamlConfiguration config = new YamlConfiguration();
                    config.loadFromString(nbtData);
                    return config.getItemStack("item");
                } catch (Exception e2) {
                    getPluginInstance().getLogger().warning("YAML解析也失败: " + e2.getMessage());
                }

                return createFallbackItem();
            } catch (Exception e) {
                getPluginInstance().getLogger().warning("从NBT创建物品失败: " + e.getMessage());
                return createFallbackItem();
            }
        }

        /**
         * 验证NBT数据完整性
         */
        public boolean validateNBTData(String nbtData) {
            if (nbtData == null || nbtData.trim().isEmpty()) {
                return false;
            }

            try {
                // 尝试从NBT数据还原物品
                ItemStack testItem = createItemFromNBTData(nbtData);

                if (testItem == null || testItem.getType() == Material.AIR) {
                    return false;
                }

                // 验证物品基本属性
                if (testItem.getAmount() <= 0) {
                    return false;
                }

                // 验证附魔数据（对于附魔物品特别重要）
                if (testItem.hasItemMeta() && testItem.getItemMeta().hasEnchants()) {
                    // ✅ 修复后的代码
                    if (testItem.hasItemMeta()) {
                        ItemMeta meta = testItem.getItemMeta();
                        if (meta.hasEnchants()) {
                            Map<org.bukkit.enchantments.Enchantment, Integer> enchants = meta.getEnchants();
                            for (Map.Entry<org.bukkit.enchantments.Enchantment, Integer> entry : enchants.entrySet()) {
                                if (entry.getValue() <= 0) {
                                    return false;
                                }
                            }
                        }
                    }
                }

                return true;

            } catch (Exception e) {
                getStaticLogger().warning("NBT数据验证失败: " + e.getMessage());
                return false;
            }
        }

        /**
         * 从NBT数据创建物品 - 统一使用NBTManager版本
         */
        public ItemStack createItemFromNBTData(String nbtData) {
            // 统一标准：ItemNBTCodec 兼容全部历史格式；无法识别时保留原有 createFallbackItem 行为
            ItemStack item = ItemNBTCodec.decode(nbtData, getStaticLogger());
            return item != null ? item : createFallbackItem();
        }

        /**
         * 从序列化数据创建物品 - 新增方法
         */
        private ItemStack createItemFromSerialization(String serializedData) {
            try {
                // Base64 解码
                byte[] data = Base64.getDecoder().decode(serializedData);
                ByteArrayInputStream inputStream = new ByteArrayInputStream(data);
                BukkitObjectInputStream dataInput = new BukkitObjectInputStream(inputStream);

                // 读取序列化的物品数据
                @SuppressWarnings("unchecked")
                Map<String, Object> itemMap = (Map<String, Object>) dataInput.readObject();
                dataInput.close();

                // 从映射创建物品
                return ItemStack.deserialize(itemMap);

            } catch (Exception e) {
                getStaticLogger().warning("从序列化数据创建物品失败: " + e.getMessage());
                return createFallbackItem();
            }
        }

        /**
         * 从YAML数据创建物品 - 新增方法
         */
        private ItemStack createItemFromYAML(String yamlData) {
            try {
                YamlConfiguration config = new YamlConfiguration();
                config.loadFromString(yamlData);

                // 从YAML配置获取物品
                if (config.contains("item")) {
                    return config.getItemStack("item");
                }

                // 备用方案：尝试从配置节创建
                ConfigurationSection itemSection = config.getConfigurationSection("item");
                if (itemSection != null) {
                    return createItemFromConfigSection(itemSection);
                }

                // 最后尝试：使用传统方式解析
                return createItemFromLegacyYAML(config);

            } catch (Exception e) {
                getStaticLogger().warning("从YAML数据创建物品失败: " + e.getMessage());
                return createFallbackItem();
            }
        }

        /**
         * 从配置节创建物品 - 辅助方法
         */
        private ItemStack createItemFromConfigSection(ConfigurationSection section) {
            try {
                String typeStr = section.getString("type", "STONE");
                Material material = Material.getMaterial(typeStr);
                if (material == null) {
                    material = Material.STONE;
                }

                int amount = section.getInt("amount", 1);
                ItemStack item = new ItemStack(material, amount);

                // 设置物品元数据
                if (section.contains("meta")) {
                    ConfigurationSection metaSection = section.getConfigurationSection("meta");
                    ItemMeta meta = item.getItemMeta();

                    if (meta != null) {
                        // 设置显示名称
                        if (metaSection.contains("display-name")) {
                            meta.setDisplayName(metaSection.getString("display-name"));
                        }

                        // 设置描述文本
                        if (metaSection.contains("lore")) {
                            meta.setLore(metaSection.getStringList("lore"));
                        }

                        // 设置附魔
                        if (metaSection.contains("enchants")) {
                            ConfigurationSection enchantSection = metaSection.getConfigurationSection("enchants");
                            for (String enchantKey : enchantSection.getKeys(false)) {
                                org.bukkit.enchantments.Enchantment enchantment =
                                        org.bukkit.enchantments.Enchantment.getByKey(
                                                org.bukkit.NamespacedKey.minecraft(enchantKey));
                                if (enchantment != null) {
                                    int level = enchantSection.getInt(enchantKey, 1);
                                    meta.addEnchant(enchantment, level, true);
                                }
                            }
                        }

                        item.setItemMeta(meta);
                    }
                }

                return item;

            } catch (Exception e) {
                getStaticLogger().warning("从配置节创建物品失败: " + e.getMessage());
                return new ItemStack(Material.STONE);
            }
        }

        /**
         * 从传统YAML格式创建物品 - 兼容性方法
         */
        private ItemStack createItemFromLegacyYAML(YamlConfiguration config) {
            try {
                // 尝试解析传统格式
                String typeStr = config.getString("type", "STONE");
                Material material = Material.getMaterial(typeStr);
                if (material == null) {
                    material = Material.STONE;
                }

                int amount = config.getInt("amount", 1);
                return new ItemStack(material, amount);

            } catch (Exception e) {
                getStaticLogger().warning("从传统YAML创建物品失败: " + e.getMessage());
                return new ItemStack(Material.STONE);
            }
        }
        // NBT相关反射方法
        private Class<?> getCraftItemStackClass() throws ClassNotFoundException {
            return Class.forName("org.bukkit.craftbukkit." + getServerVersion() + ".inventory.CraftItemStack");
        }

        private Class<?> getItemStackClass() throws ClassNotFoundException {
            return Class.forName("net.minecraft.server." + getServerVersion() + ".ItemStack");
        }

        private Class<?> getNBTTagCompoundClass() throws ClassNotFoundException {
            return Class.forName("net.minecraft.server." + getServerVersion() + ".NBTTagCompound");
        }

        private String getServerVersion() {
            return Bukkit.getServer().getClass().getPackage().getName().split("\\.")[3];
        }
        /**
         * 获取商品的NBT数据
         */
        public String getNbtData() {
            return nbtData;
        }

        /**
         * 设置商品的NBT数据
         */
        public void setNbtData(String nbtData) {
            this.nbtData = nbtData;
        }
        // 添加缺失的getter方法
        public int getOriginalStock() {
            return originalStock;
        }

        // 新增getter和setter方法
        public boolean isBundle() { return isBundle; }
        public void setBundle(boolean bundle) { this.isBundle = bundle; }
        public List<ItemStack> getBundleItems() { return bundleItems; }
        public void setBundleItems(List<ItemStack> bundleItems) { this.bundleItems = bundleItems; }
        public String getBundleType() { return bundleType; }
        public void setBundleType(String bundleType) { this.bundleType = bundleType; }
        // Getter和Setter方法保持不变
        public String getId() { return id; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }
        public double getPrice() { return price; }
        public void setPrice(double price) { this.price = price; }
        public String getCurrency() { return currency; }
        public void setCurrency(String currency) { this.currency = currency; }
        public int getStock() { return stock; }
        public void setStock(int stock) { this.stock = stock; }
        public String getRewardType() { return rewardType; }
        public void setRewardType(String rewardType) { this.rewardType = rewardType; }
        public ConfigurationSection getRewardData() { return rewardData; }
        public void setRewardData(ConfigurationSection rewardData) { this.rewardData = rewardData; }
        public int getSlot() { return slot; }
        public void setSlot(int slot) { this.slot = slot; }
        public int getPage() { return page; }
        public void setPage(int page) { this.page = page; }
        public List<UUID> getBuyers() { return buyers; }
    }
    // 其他管理命令的具体实现方法

    /**
     * 处理添加商品命令 - 增强版本（支持NBT和中文名称）
     */
    private boolean handleAddCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("§c该命令只能由玩家执行！");
            return true;
        }

        Player player = (Player) sender;

        if (args.length < 3) {
            sender.sendMessage("§e/shopadmin add <ID> <价格> [货币] [库存] §7- 添加商品（手持物品）");
            player.sendMessage("§6示例: /shopadmin add 钻石剑 1000 money 64");
            player.sendMessage("§6货币类型: money(金币), points(点券) - 默认为money");
            player.sendMessage("§6库存: 数字，-1表示无限库存 - 默认为" + defaultStock);
            player.sendMessage("§a新增功能: 自动提取中文物品名，完整保存NBT数据");
            return true;
        }

        String itemId = args[1];
        double price;
        String currencyType = args.length > 3 ? args[3].toLowerCase() : "money";
        int stock = args.length > 4 ? parseInt(args[4], defaultStock) : defaultStock;

        // 验证商品ID格式
        if (!isValidItemId(itemId)) {
            player.sendMessage("§c商品ID只能包含字母、数字和下划线！");
            return true;
        }

        // 检查商品是否已存在
        if (shopItems.containsKey(itemId)) {
            player.sendMessage("§c商品ID已存在，请使用其他ID！");
            return true;
        }

        // 验证价格
        try {
            price = Double.parseDouble(args[2]);
            if (price < 0) {
                player.sendMessage("§c价格不能为负数！");
                return true;
            }
        } catch (NumberFormatException e) {
            player.sendMessage("§c无效的价格格式！请输入有效的数字。");
            return true;
        }

        // 获取玩家手持物品
        ItemStack handItem = player.getInventory().getItemInMainHand();
        if (handItem == null || handItem.getType() == Material.AIR) {
            player.sendMessage("§c请手持要添加的物品！");
            return true;
        }

        // 自动提取中文名称
        String displayName = extractChineseDisplayName(handItem, itemId);

        // 创建新商品（NBT模式）
        if (createShopItemWithNBT(player, itemId, price, currencyType, stock, handItem, displayName)) {
            player.sendMessage("§a✓ 商品添加成功！（NBT模式）");
            player.sendMessage("§7商品ID: " + itemId);
            player.sendMessage("§7显示名称: " + displayName);
            player.sendMessage("§7价格: " + price + " " + getCurrencyDisplayName(currencyType));
            player.sendMessage("§7库存: " + (stock == -1 ? "无限" : stock));
            player.sendMessage("§7物品: " + getItemDisplayName(handItem));
            player.sendMessage("§a已完整保存物品NBT数据（附魔、耐久、描述等）");

            // 重新加载GUI显示
            reloadShopGUI();
        } else {
            player.sendMessage("§c✗ 商品添加失败！");
        }

        return true;
    }

    /**
     * 提取中文显示名称 - 新增方法
     */
    private String extractChineseDisplayName(ItemStack item, String defaultName) {
        if (item.hasItemMeta()) {
            ItemMeta meta = item.getItemMeta();
            if (meta.hasDisplayName()) {
                // 直接返回完整的显示名称
                return meta.getDisplayName();
            }
        }
        // 如果没有自定义名称，再使用格式化材料名
        return ShopItem.formatMaterialName(item.getType());
    }
    /**
     * 提取中文字符 - 新增方法
     */

    /**
     * 创建带NBT数据的商店商品 - 新增方法
     */
    private boolean createShopItemWithNBT(Player player, String itemId, double price,
                                          String currencyType, int stock, ItemStack handItem,
                                          String displayName) {
        try {
            // 创建商品配置
            ConfigurationSection itemConfig = itemsConfig.createSection("items." + itemId);

            // 设置商品基本信息
            itemConfig.set("display-name", displayName);
            itemConfig.set("material", handItem.getType().name());
            itemConfig.set("price", price);
            itemConfig.set("currency", currencyType);
            itemConfig.set("stock", stock);
            itemConfig.set("reward-type", "item");

            // 自动分配槽位
            int slot = findAvailableSlot();
            itemConfig.set("slot", slot);
            itemConfig.set("page", 0);

            // 保存完整NBT数据
            String nbtData = extractNBTData(handItem);
            if (nbtData != null) {
                itemConfig.set("nbt-data", nbtData);
            }

            // 设置奖励数据（包含完整物品信息）
            ConfigurationSection rewardData = itemConfig.createSection("reward-data");
            rewardData.set("item-type", handItem.getType().name());
            rewardData.set("amount", handItem.getAmount());
            rewardData.set("display-name", displayName);

            // 保存附魔信息
            if (handItem.hasItemMeta() && handItem.getItemMeta().hasEnchants()) {
                Map<String, Integer> enchantments = new HashMap<>();
                for (Map.Entry<org.bukkit.enchantments.Enchantment, Integer> entry :
                        handItem.getEnchantments().entrySet()) {
                    enchantments.put(entry.getKey().getKey().getKey(), entry.getValue());
                }
                rewardData.set("enchantments", enchantments);
            }

            // 保存Lore信息
            if (handItem.hasItemMeta() && handItem.getItemMeta().hasLore()) {
                rewardData.set("lore", handItem.getItemMeta().getLore());
            }

            // 保存耐久度信息（如果适用）
            if (handItem.getType().getMaxDurability() > 0) {
                rewardData.set("durability", handItem.getDurability());
            }

            // 保存物品配置
            itemsConfig.save(itemsFile);

            // 创建ShopItem对象并添加到内存
            ShopItem shopItem = new ShopItem(itemId, itemConfig);
            shopItems.put(itemId, shopItem);

            return true;

        } catch (Exception e) {
            getLogger().severe("创建商品时发生错误: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }

    /**
     * 安全解析整数
     */
    private int parseInt(String str, int defaultValue) {
        try {
            return Integer.parseInt(str);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * 验证商品ID格式
     */
    private boolean isValidItemId(String itemId) {
        return itemId.matches("[a-zA-Z0-9_]+");
    }

    /**
     * 重新加载商店GUI
     */
    private void reloadShopGUI() {
        // 关闭所有打开的商店GUI
        for (Map.Entry<UUID, ShopGUI> entry : playerGUIs.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player != null && player.getOpenInventory().getTopInventory().getHolder() instanceof ShopGUI) {
                player.closeInventory();
            }
        }
        playerGUIs.clear();

        getLogger().info("商店GUI已重新加载");
    }

    private boolean handleRemoveCommand(CommandSender sender, String[] args) { /* 实现移除商品逻辑 */ return true; }

    /**
     * 处理列出商品命令 - 显示ID信息版本
     */
    private boolean handleListCommand(CommandSender sender) {
        if (!sender.hasPermission("advancedshop.admin")) {
            sender.sendMessage(getMessage("no-permission"));
            return true;
        }

        if (shopItems.isEmpty()) {
            sender.sendMessage("§e当前没有任何商品。");
            return true;
        }

        // 发送商品列表头部信息
        sender.sendMessage("§6===== 商店商品列表 (" + shopItems.size() + " 个) =====");

        // 按页面和槽位排序显示
        List<ShopItem> sortedItems = new ArrayList<>(shopItems.values());
        sortedItems.sort((item1, item2) -> {
            int pageCompare = Integer.compare(item1.getPage(), item2.getPage());
            if (pageCompare != 0) return pageCompare;
            return Integer.compare(item1.getSlot(), item2.getSlot());
        });

        int currentPage = -1;

        for (ShopItem item : sortedItems) {
            // 显示页面分隔
            if (item.getPage() != currentPage) {
                currentPage = item.getPage();
                sender.sendMessage("§a--- 第 " + (currentPage + 1) + " 页 ---");
            }

            // 显示商品详细信息（包含ID）
            displayItemInfoWithID(sender, item);
        }

        sender.sendMessage("§6使用 §e/shopadmin add <ID> <价格> [货币] [库存] §6来添加新商品");
        sender.sendMessage("§6使用 §e/shopadmin remove <ID> §6来移除商品");

        return true;
    }

    /**
     * 显示单个商品的详细信息 - NBT模式版本
     */
    private void displayItemInfoWithID(CommandSender sender, ShopItem item) {
        // 计算槽位坐标（行和列）
        int slot = item.getSlot();
        int row = slot / 9 + 1;
        int column = slot % 9 + 1;

        // 第一行：突出显示商品ID
        String idLine = String.format(
                "§7- §b[%s] §e%s",
                item.getId(),  // 商品ID突出显示
                item.getDisplayName()
        );
        sender.sendMessage(idLine);

        // 第二行：价格和货币信息
        String priceLine = String.format(
                "  §7价格: §6%.1f %s §8| 库存: §a%s",
                item.getPrice(),
                getCurrencyDisplayName(item.getCurrency()),
                item.getStock() == -1 ? "无限" : String.valueOf(item.getStock())
        );
        sender.sendMessage(priceLine);

        // 第三行：位置信息（移除冷却时间部分）
        String positionLine = String.format(
                "§7  位置: §e第%d页 §8(§e%d,%d§8)",
                item.getPage() + 1,
                column, row
        );
        sender.sendMessage(positionLine);

        // 第四行：NBT数据模式信息（替换原来的材料信息）
        String nbtModeLine = String.format(
                "  §7数据模式: §a%s §8| 完整性: §2%s",
                getNBTModeDisplay(item),
                getNBTDataIntegrityStatus(item)
        );
        sender.sendMessage(nbtModeLine);

        // 第五行：NBT数据摘要（如果存在）
        if (item.getNbtData() != null && !item.getNbtData().isEmpty()) {
            String nbtPreview = getNBTDataPreview(item.getNbtData());
            String previewLine = String.format(
                    "  §7NBT摘要: §8%s",
                    nbtPreview
            );
            sender.sendMessage(previewLine);
        }

        // 空行分隔
        sender.sendMessage("");
    }

    /**
     * 获取NBT模式显示信息 - 新增辅助方法
     */
    private String getNBTModeDisplay(ShopItem item) {
        if (item.getNbtData() != null && !item.getNbtData().isEmpty()) {
            return "完整NBT存储";
        } else {
            return "基础材料模式";
        }
    }

    /**
     * 获取NBT数据完整性状态 - 新增辅助方法
     */
    private String getNBTDataIntegrityStatus(ShopItem item) {
        if (item.getNbtData() != null && !item.getNbtData().isEmpty()) {
            return "✓ 保证一致";
        } else {
            return "⚠ 可能偏差";
        }
    }

    /**
     * 获取NBT数据预览摘要 - 新增辅助方法
     */
    private String getNBTDataPreview(String nbtData) {
        if (nbtData == null || nbtData.isEmpty()) {
            return "无NBT数据";
        }

        // 限制预览长度，避免信息过长
        int maxPreviewLength = 40;
        if (nbtData.length() <= maxPreviewLength) {
            return nbtData;
        } else {
            return nbtData.substring(0, maxPreviewLength) + "...";
        }
    }

    /**
     * 处理简洁的商品ID列表命令
     */
    private boolean handleSimpleIDListCommand(CommandSender sender) {
        if (!sender.hasPermission("advancedshop.admin")) {
            sender.sendMessage(getMessage("no-permission"));
            return true;
        }

        if (shopItems.isEmpty()) {
            sender.sendMessage("§e当前没有任何商品。");
            return true;
        }

        sender.sendMessage("§6===== 商品ID列表 (" + shopItems.size() + " 个) =====");

        // 按字母顺序排序显示ID
        List<String> itemIds = new ArrayList<>(shopItems.keySet());
        Collections.sort(itemIds);

        int itemsPerLine = 3; // 每行显示3个ID
        StringBuilder line = new StringBuilder("§7");

        for (int i = 0; i < itemIds.size(); i++) {
            if (i > 0 && i % itemsPerLine == 0) {
                sender.sendMessage(line.toString());
                line = new StringBuilder("§7");
            }

            String itemId = itemIds.get(i);
            ShopItem item = shopItems.get(itemId);

            // 格式化显示：ID (显示名称)
            line.append("§b").append(itemId).append("§7");
            if (item != null) {
                // 简化显示名称（移除颜色代码以便清晰显示）
                String simpleName = item.getDisplayName().replaceAll("§.", "");
                if (simpleName.length() > 8) {
                    simpleName = simpleName.substring(0, 8) + "...";
                }
                line.append("(").append(simpleName).append(")");
            }

            if (i < itemIds.size() - 1 && (i + 1) % itemsPerLine != 0) {
                line.append("  ");
            }
        }

        if (line.length() > 0) {
            sender.sendMessage(line.toString());
        }

        sender.sendMessage("§6使用 §e/shopadmin list detail §6查看详细信息");
        sender.sendMessage("§6使用 §e/shopadmin add <ID> <价格> [货币] [库存] §6添加新商品");

        return true;
    }
    private boolean handleReloadCommand(CommandSender sender) { /* 实现重载逻辑 */ return true; }
    private boolean handleGiveCommand(CommandSender sender, String[] args) { /* 实现给予商品逻辑 */ return true; }
}