package com.itembinder;

import com.common.ItemNBTCodec;
import org.bukkit.*;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.ShulkerBox;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ChestedHorse;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.StorageMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.logging.Level;

/**
 * @pluginName ItemBinder
 * @author ScriptircEngine
 * @version 1.9.4
 * @description 彻底修复找回时所有容器(箱子、潜影盒、末影箱、实体等)均能清理绑定物，保证找回不会被刷，包括实体容器如矿车/带箱马，提升物品同步检测
 * [command]itembinder|打开主菜单[/command]
 * [Permission]itembinder.admin|插件管理权限[/Permission]
 */
public class ItemBinder extends JavaPlugin implements Listener, TabCompleter {
    private static final String BIND_LORE_PREFIX = "§b§l[绑定ID]§7: ";
    private static final String OWNER_LORE_PREFIX = "§a§l[Owner]§7: ";
    private File dbFile;
    private static final int PAGE_SIZE = 21;
    private static final int MAIN_GUI_SIZE = 54;
    //经济系统
    private Object vaultEconomy = null;
    private boolean hasPlayerPoints = false;
    private static double BIND_COST = 100.0D; // 默认绑定消耗
    private static String ecoType = "money"; // 经济类型：money/points
    // 新增：绑定ID计数器
    private int bindCounter = 0;
    private static final String BIND_ID_PREFIX = "BIND";
    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        this.getCommand("itembinder").setTabCompleter(this);
        initDatabase();
        setupEconomy();
        loadConfigFromDB();

        // 记录经济系统状态
        getLogger().info("经济系统: " + ecoType + ", 绑定消耗: " + BIND_COST);
        getLogger().info("Vault经济: " + (vaultEconomy != null ? "已就绪" : "未就绪"));
        getLogger().info("PlayerPoints: " + (hasPlayerPoints ? "已就绪" : "未就绪"));
        getLogger().info("ItemBinder 1.9.4 已启用!");
    }
    @Override
    public void onDisable() {
        getLogger().info("ItemBinder 插件已关闭。");
    }

    // 经济系统初始化方法（参考 RandReward 的 setupEco）
    private void setupEconomy() {
        // Vault 经济支持
        Plugin eco = getServer().getPluginManager().getPlugin("Vault");
        if (eco != null) {
            try {
                vaultEconomy = Bukkit.getServer().getServicesManager().getRegistration(
                        Class.forName("net.milkbowl.vault.economy.Economy")).getProvider();
            } catch (Exception e) {
                vaultEconomy = null;
                getLogger().warning("Vault 经济系统初始化失败: " + e.getMessage());
            }
        }

        // PlayerPoints 支持
        Plugin points = getServer().getPluginManager().getPlugin("PlayerPoints");
        hasPlayerPoints = points != null;
        if (hasPlayerPoints) {
            getLogger().info("已检测到 PlayerPoints 点券系统");
        }
    }
    // 设置经济类型方法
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
        }
        return false;
    }
    /**
     * 保存经济配置到数据库
     */
    private void saveEcoConfigToDB(String type) {
        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(
                     "INSERT OR REPLACE INTO bind_settings (setting_key, setting_value) VALUES (?, ?)")) {

            stmt.setString(1, "economy_type");
            stmt.setString(2, type);
            stmt.executeUpdate();

        } catch (Exception e) {
            getLogger().warning("保存经济配置失败: " + e.getMessage());
        }
    }

    /**
     * 保存绑定消耗金额到数据库
     */
    private void saveBindCostToDB(double cost) {
        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(
                     "INSERT OR REPLACE INTO bind_settings (setting_key, setting_value) VALUES (?, ?)")) {

            stmt.setString(1, "bind_cost");
            stmt.setString(2, String.valueOf(cost));
            stmt.executeUpdate();

        } catch (Exception e) {
            getLogger().warning("保存绑定消耗失败: " + e.getMessage());
        }
    }

    /**
     * 从数据库加载配置
     */
    private void loadConfigFromDB() {
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT * FROM bind_settings")) {

            while (rs.next()) {
                String key = rs.getString("setting_key");
                String value = rs.getString("setting_value");

                switch (key) {
                    case "economy_type":
                        ecoType = value;
                        break;
                    case "bind_cost":
                        BIND_COST = Double.parseDouble(value);
                        break;
                }
            }
        } catch (Exception e) {
            getLogger().warning("加载配置失败: " + e.getMessage());
        }
    }
    /**
     * 经济消耗验证和扣款（参考 RandReward 的 consumeEco 方法）
     */
    private boolean consumeBindCost(Player player) {
        if (BIND_COST <= 0) {
            return true; // 免费绑定
        }

        if ("money".equals(ecoType)) {
            return consumeMoney(player, BIND_COST);
        } else if ("points".equals(ecoType)) {
            return consumePoints(player, (int) Math.round(BIND_COST));
        }

        player.sendMessage("§c经济系统配置错误！");
        return false;
    }

    /**
     * 修复版：安全的经济系统调用
     */
    private boolean consumeMoney(Player player, double amount) {
        if (vaultEconomy == null) {
            player.sendMessage("§c金币经济系统未就绪！");
            return false;
        }

        try {
            // 1. 安全获取余额（处理不同类型返回值）
            Object balanceObj = vaultEconomy.getClass()
                    .getMethod("getBalance", OfflinePlayer.class)
                    .invoke(vaultEconomy, player);

            double balance = convertToDouble(balanceObj);

            if (balance < amount) {
                player.sendMessage("§c金币不足！当前余额: §e" + balance + "§c, 需要: §e" + amount);
                return false;
            }

            // 2. 安全扣款
            Object result = vaultEconomy.getClass()
                    .getMethod("withdrawPlayer", OfflinePlayer.class, double.class)
                    .invoke(vaultEconomy, player, amount);

            boolean success = convertToBoolean(result);

            if (success) {
                player.sendMessage("§a- §e" + amount + "§a金币");
                return true;
            } else {
                player.sendMessage("§c金币扣款失败！经济系统返回失败状态。");
                return false;
            }

        } catch (Exception e) {
            // 详细的异常诊断
            diagnoseEconomyException(player, amount, e);
            return false;
        }
    }

    /**
     * 类型安全转换
     */
    private double convertToDouble(Object obj) {
        if (obj instanceof Double) return (Double) obj;
        if (obj instanceof Integer) return ((Integer) obj).doubleValue();
        if (obj instanceof Float) return ((Float) obj).doubleValue();
        return 0.0;
    }

    private boolean convertToBoolean(Object obj) {
        if (obj instanceof Boolean) return (Boolean) obj;
        // 有些经济插件可能返回其他类型，默认认为成功
        return true;
    }

    /**
     * 详细的异常诊断
     */
    private void diagnoseEconomyException(Player player, double amount, Exception e) {
        getLogger().warning("经济系统异常详情: " + e.getClass().getName() + ": " + e.getMessage());

        // 记录堆栈信息用于调试
        e.printStackTrace();

        // 尝试退款
        try {
            vaultEconomy.getClass()
                    .getMethod("depositPlayer", OfflinePlayer.class, double.class)
                    .invoke(vaultEconomy, player, amount);
            player.sendMessage("§a检测到扣款异常，已自动退款 " + amount + " 金币");
        } catch (Exception refundEx) {
            player.sendMessage("§c扣款异常且退款失败，请联系管理员！");
        }

        player.sendMessage("§c经济系统操作异常，绑定失败！");
    }
    /**
     * 消耗点券（PlayerPoints）
     */
    private boolean consumePoints(Player player, int amount) {
        if (!hasPlayerPoints) {
            player.sendMessage("§c点券系统未就绪！");
            return false;
        }

        try {
            Plugin pp = getServer().getPluginManager().getPlugin("PlayerPoints");
            if (pp == null) {
                player.sendMessage("§cPlayerPoints 插件未加载！");
                return false;
            }

            // PlayerPoints API 调用
            Object api = pp.getClass().getMethod("getAPI").invoke(pp);
            java.lang.reflect.Method look = api.getClass().getMethod("look", UUID.class);
            java.lang.reflect.Method take = api.getClass().getMethod("take", UUID.class, int.class);

            UUID uuid = player.getUniqueId();
            int balance = (Integer) look.invoke(api, uuid);

            if (balance < amount) {
                player.sendMessage("§c点券不足！当前余额: §e" + balance + "§c, 需要: §e" + amount);
                return false;
            }

            Object result = take.invoke(api, uuid, amount);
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
    private void reloadAll() {
        initDatabase();
    }
    private void initDatabase() {
        try {
            File folder = getDataFolder();
            if (!folder.exists()) folder.mkdirs();
            dbFile = new File(folder, "itembinder.db");
            Class.forName("org.sqlite.JDBC");
            try (Connection conn = getConnection();
                 Statement st = conn.createStatement()) {

                // 创建计数器表（原有）
                st.execute("CREATE TABLE IF NOT EXISTS bind_counter (" +
                        "counter_name TEXT PRIMARY KEY, " +
                        "current_value INTEGER DEFAULT 0" +
                        ")");

                // 创建设置表（新增）
                st.execute("CREATE TABLE IF NOT EXISTS bind_settings (" +
                        "setting_key TEXT PRIMARY KEY, " +
                        "setting_value TEXT, " +
                        "update_time INTEGER" +
                        ")");

                // 初始化计数器（原有）
                st.execute("INSERT OR IGNORE INTO bind_counter (counter_name, current_value) VALUES ('bind_id', 0)");

                // 创建绑定物品表（原有）
                st.execute("CREATE TABLE IF NOT EXISTS bound_items (" +
                        "id TEXT PRIMARY KEY, " +
                        "player_uuid TEXT, " +
                        "player_name TEXT, " +
                        "material TEXT, " +
                        "item_base64 TEXT, " +
                        "bind_time INTEGER, " +
                        "nbt_hash TEXT" +
                        ")");

                // 迁移：老版本建的 bound_items 表缺少列时自动补列
                try (ResultSet rs = st.executeQuery("PRAGMA table_info(bound_items)")) {
                    java.util.Set<String> cols = new java.util.HashSet<>();
                    while (rs.next()) {
                        cols.add(rs.getString("name").toLowerCase());
                    }
                    String[][] needed = {
                            {"player_uuid", "TEXT"},
                            {"player_name", "TEXT"},
                            {"material", "TEXT"},
                            {"item_base64", "TEXT"},
                            {"bind_time", "INTEGER"},
                            {"nbt_hash", "TEXT"}
                    };
                    for (String[] c : needed) {
                        if (!cols.contains(c[0])) {
                            st.execute("ALTER TABLE bound_items ADD COLUMN " + c[0] + " " + c[1]);
                            getLogger().info("已为 bound_items 表补充缺失列: " + c[0]);
                        }
                    }
                } catch (java.sql.SQLException me) {
                    getLogger().warning("数据库结构迁移失败: " + me.getMessage());
                }
            }
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "数据库初始化出错", e);
        }
    }
    /**
     * 生成不重复的数字序列绑定ID
     */
    private synchronized String generateBindId() {
        try (Connection conn = getConnection()) {
            // 从数据库获取当前值
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery("SELECT current_value FROM bind_counter WHERE counter_name='bind_id'")) {

                int currentValue = 0;
                if (rs.next()) {
                    currentValue = rs.getInt("current_value");
                }

                // 增加并更新
                int newValue = currentValue + 1;
                try (PreparedStatement updateStmt = conn.prepareStatement(
                        "UPDATE bind_counter SET current_value = ? WHERE counter_name='bind_id'")) {
                    updateStmt.setInt(1, newValue);
                    updateStmt.executeUpdate();
                }

                // 生成格式：BIND00000001
                return String.format(BIND_ID_PREFIX + "%08d", newValue);
            }
        } catch (Exception e) {
            getLogger().warning("生成绑定ID失败: " + e.getMessage());
            // 回退到短UUID
            return "BIND" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        }
    }
    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> res = new ArrayList<>();
        if (a.length == 1) {
            // 更新命令补全列表，移除旧的命令，添加新的命令
            res = Arrays.asList("open", "bind", "unbind", "reload", "help", "seteco", "setcost", "status", "migrateids");
        }
        if (a.length == 2) {
            switch (a[0].toLowerCase()) {
                case "seteco":
                    res = Arrays.asList("money", "points");
                    break;
                case "setcost":
                    res = Arrays.asList("<金额>");
                    break;
                case "bind":
                case "unbind":
                    // 可以为这些命令添加参数补全
                    break;
            }
        }
        return res;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!cmd.getName().equalsIgnoreCase("itembinder")) return false;
        if (args.length == 0 || "open".equalsIgnoreCase(args[0])) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("只能由玩家执行。");
                return true;
            }
            openMainGui((Player)sender);
            return true;
        }
        if ("help".equalsIgnoreCase(args[0])) {
            sender.sendMessage("§e════ ItemBinder 帮助 ════");
            sender.sendMessage("§b/itembinder open §7- 打开主界面");
            sender.sendMessage("§b/itembinder bind §7- 绑定手中物品");
            sender.sendMessage("§b/itembinder unbind §7- 解绑手中物品");
            sender.sendMessage("§b/itembinder seteco <money|points> §7- 设置经济系统类型");
            sender.sendMessage("§b/itembinder setcost <金额> §7- 设置绑定消耗金额");
            sender.sendMessage("§b/itembinder status §7- 查看当前系统状态");
            sender.sendMessage("§b/itembinder reload §7- 重载插件配置");
            sender.sendMessage("§b/itembinder migrateids §7- 迁移绑定ID格式");
            sender.sendMessage("§6当前设置: §e" + BIND_COST + "§6" + (ecoType.equals("money") ? "金币" : "点券"));
            sender.sendMessage("§6经济系统: §e" + ecoType);
            return true;
        }
        if ("reload".equalsIgnoreCase(args[0])) {
            if (!sender.hasPermission("itembinder.admin")) {
                sender.sendMessage("§c你没有权限执行该操作。");
                return true;
            }
            reloadAll();
            sender.sendMessage("§aItemBinder插件已经重载。");
            return true;
        }
        if ("seteco".equalsIgnoreCase(args[0])) {
            if (!sender.hasPermission("itembinder.admin")) {
                sender.sendMessage("§c需要管理员权限！");
                return true;
            }

            if (args.length < 2) {
                sender.sendMessage("§e用法: /itembinder seteco <money|points>");
                sender.sendMessage("§6money §7- 使用金币经济系统 (Vault)");
                sender.sendMessage("§6points §7- 使用点券经济系统 (PlayerPoints)");
                return true;
            }

            String type = args[1].toLowerCase();
            if (setEconomyType(type)) {
                String typeName = type.equals("points") ? "点券" : "金币";
                sender.sendMessage("§a已设置经济系统为: " + typeName);

                // 保存配置到数据库
                saveEcoConfigToDB(type);
            } else {
                sender.sendMessage("§c经济系统设置失败！请检查相关插件是否安装。");
            }
            return true;
        }
        // 设置绑定消耗金额命令
        if ("setcost".equalsIgnoreCase(args[0])) {
            if (!sender.hasPermission("itembinder.admin")) {
                sender.sendMessage("§c需要管理员权限！");
                return true;
            }

            if (args.length < 2) {
                sender.sendMessage("§e用法: /itembinder setcost <金额>");
                sender.sendMessage("§6示例: /itembinder setcost 500 §7- 设置绑定消耗为500");
                return true;
            }

            try {
                double newCost = Double.parseDouble(args[1]);
                if (newCost < 0) {
                    sender.sendMessage("§c金额不能为负数！");
                    return true;
                }

                BIND_COST = newCost;
                saveBindCostToDB(newCost);

                String currencyName = ecoType.equals("money") ? "金币" : "点券";
                sender.sendMessage("§a成功设置绑定消耗为: " + newCost + currencyName);

            } catch (NumberFormatException e) {
                sender.sendMessage("§c金额格式错误！请输入有效的数字。");
            }
            return true;
        }
        // 在现有的命令判断之后添加 money 命令处理
        if ("bind".equalsIgnoreCase(args[0])) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("§c只能由玩家操作。");
                return true;
            }
            handleBindRequest((Player)sender);
            return true;
        }
        if ("unbind".equalsIgnoreCase(args[0])) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("§c只能由玩家操作。");
                return true;
            }
            handleUnbind((Player)sender);
            return true;
        }
        // 在onCommand方法中添加
        if ("migrateids".equalsIgnoreCase(args[0])) {
            if (!sender.hasPermission("itembinder.admin")) {
                sender.sendMessage("§c需要管理员权限");
                return true;
            }
            migrateBindIds(sender);
            return true;
        }
        sender.sendMessage("§c未知命令，用 /itembinder help 查看帮助。");
        return true;
    }

    /**
     * 更新绑定消耗金额到数据库
     */
    private boolean updateBindCost(double newCost, String currencyType) {
        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(
                     "INSERT OR REPLACE INTO bind_settings (setting_key, setting_value, update_time) VALUES (?, ?, ?)")) {

            stmt.setString(1, "bind_cost_" + currencyType);
            stmt.setString(2, String.valueOf(newCost));
            stmt.setLong(3, System.currentTimeMillis());

            return stmt.executeUpdate() > 0;
        } catch (Exception e) {
            getLogger().log(Level.WARNING, "更新绑定消耗金额失败", e);
            return false;
        }
    }

    /**
     * 迁移现有的UUID绑定ID为数字序列
     */
    private void migrateBindIds(CommandSender sender) {
        int migrated = 0;
        int total = 0;

        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT id, player_uuid, player_name FROM bound_items")) {

            while (rs.next()) {
                total++;
                String oldId = rs.getString("id");
                String playerUuid = rs.getString("player_uuid");
                String playerName = rs.getString("player_name");

                // 生成新的数字ID
                String newId = generateBindId();

                // 更新数据库
                try (PreparedStatement updateStmt = conn.prepareStatement(
                        "UPDATE bound_items SET id = ? WHERE id = ?")) {
                    updateStmt.setString(1, newId);
                    updateStmt.setString(2, oldId);
                    updateStmt.executeUpdate();
                    migrated++;
                }
            }

            sender.sendMessage("§aID迁移完成: §e总计" + total + "§a个, §a成功迁移" + migrated + "§a个");

        } catch (Exception e) {
            sender.sendMessage("§c迁移过程出错: " + e.getMessage());
        }
    }
    // ========= 主菜单 & GUI ========= //
    private void openMainGui(Player player) {
        Inventory gui = Bukkit.createInventory(null, MAIN_GUI_SIZE, "§b物品绑定系统 主界面");

        // 动态获取经济类型显示名称
        String economyDisplayName = getEconomyDisplayName();

        gui.setItem(20, makeItem(Material.ANVIL, 1, "§a绑定手中物品",
                Arrays.asList("§7消耗" + economyDisplayName + ": " + BIND_COST)));

        gui.setItem(22, makeItem(Material.BOOK, 1, "§e查询(分页)绑定物品",
                Arrays.asList("§7查看/找回已绑定物品")));

        gui.setItem(24, makeItem(Material.BARRIER, 1, "§c解除手中物品绑定",
                Arrays.asList("§7移除手中物品绑定")));

        player.openInventory(gui);
    }

    /**
     * 获取经济类型显示名称
     */
    private String getEconomyDisplayName() {
        if ("money".equals(ecoType)) {
            return "金币";
        } else if ("points".equals(ecoType)) {
            return "点券";
        } else {
            return "货币"; // 默认显示
        }
    }

    private void showBoundItemsGui(Player player, int page) {
        List<BoundItem> ls = getPlayerBoundItems(player.getUniqueId().toString());
        int maxPage = (ls.size() + PAGE_SIZE-1)/PAGE_SIZE;
        page = Math.max(1, Math.min(page, maxPage == 0 ? 1 : maxPage));
        int start = (page-1)*PAGE_SIZE;
        int end = Math.min(ls.size(), start+PAGE_SIZE);
        Inventory gui = Bukkit.createInventory(null, 54, "§b绑定物品 §7第"+page+"页/"+maxPage);

        int pos = 0;
        for(int i = start; i < end; ++i) {
            BoundItem b = ls.get(i);
            ItemStack item = b.deserialize();

            if (item == null) {
                item = makeItem(Material.BARRIER, 1, "§c物品数据损坏",
                        Arrays.asList("§7绑定ID: " + b.getBindId(), "§7所有者: " + b.getPlayerName(), "§7请联系管理员"));
            } else {
                ItemMeta meta = item.getItemMeta();
                if(meta != null) {
                    // 修复1: 正确处理空Lore情况
                    List<String> originalLore = meta.hasLore() ? new ArrayList<>(meta.getLore()) : new ArrayList<>();

                    // 修复2: 完整的过滤条件
                    originalLore.removeIf(line ->
                            line.contains("绑定物品") ||
                                    line.contains("绑定ID") ||
                                    line.contains("所有者") ||      // 中文过滤
                                    line.contains("Owner") ||       // 英文过滤
                                    line.contains("[点击找回此物品]") ||
                                    line.startsWith(BIND_LORE_PREFIX) ||  // 使用常量前缀
                                    line.startsWith(OWNER_LORE_PREFIX)    // 使用常量前缀
                    );

                    // 设置显示名称
                    meta.setDisplayName("§f" + b.getBindId() + " §7(" + b.getMaterial() + ")");

                    // 修复3: 避免双重添加，只添加必要的GUI信息
                    List<String> newLore = new ArrayList<>();
                    newLore.add("§6§l绑定物品");
                    newLore.add(BIND_LORE_PREFIX + b.getBindId());
                    newLore.add(OWNER_LORE_PREFIX + b.getPlayerName());
                    newLore.add("§8[点击找回此物品]");

                    // 添加过滤后的原始Lore（如果有）
                    if (!originalLore.isEmpty()) {
                        newLore.addAll(originalLore);
                    }

                    meta.setLore(newLore);
                    item.setItemMeta(meta);
                }
            }
            gui.setItem(pos++, item);
        }

        // 分页按钮逻辑保持不变...
        gui.setItem(45, makeItem(Material.ARROW, 1, "§a上一页", Arrays.asList("§7点击翻到上一页")));
        gui.setItem(49, makeItem(Material.OAK_DOOR, 1, "§6返回主界面",
                Arrays.asList("§7点击返回物品绑定系统主界面", "§a方便继续绑定其他物品")));
        gui.setItem(53, makeItem(Material.ARROW, 1, "§a下一页", Arrays.asList("§7点击翻到下一页")));

        player.openInventory(gui);
    }

    private ItemStack makeItem(Material mat, int amt, String name, List<String> lore) {
        ItemStack is = new ItemStack(mat, amt);
        ItemMeta im = is.getItemMeta();
        if (im != null) {
            im.setDisplayName(name);
            if (lore != null) im.setLore(lore);
            im.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            is.setItemMeta(im);
        }
        return is;
    }

    // ============ GUI事件 ============= //
    @EventHandler
    public void onInvClick(InventoryClickEvent e) {
        Inventory inv = e.getView().getTopInventory();
        if (inv==null) return;
        String title = e.getView().getTitle();
        if (title.startsWith("§b物品绑定系统")) {
            e.setCancelled(true);
            Player player = (Player) e.getWhoClicked();
            int slot = e.getRawSlot();
            if(slot==20) {
                handleBindRequest(player);
                player.closeInventory();
            } else if(slot==22) {
                showBoundItemsGui(player,1);
            } else if(slot==24) {
                handleUnbind(player);
                player.closeInventory();
            }
        } else if(title.startsWith("§b绑定物品")) {
            e.setCancelled(true);
            Player player = (Player)e.getWhoClicked();
            int slot = e.getRawSlot();
            int curPage = 1, maxPage = 1;
            try {
                String[] arr = title.replace('页','/').replace("§b绑定物品 §7第","{}").split("/");
                curPage = Integer.parseInt(arr[0]);
                maxPage = Integer.parseInt(arr[1].replace("§"," ").replace(" ",""));
            }catch(Exception ignore){}
            if (slot==45 && curPage>1) {
                showBoundItemsGui(player, curPage-1);
            }// 新增：返回主界面按钮处理
            else if (slot == 49) {
                openMainGui(player); // 直接打开主界面
            }
            else if(slot==53 && curPage < maxPage) {
                showBoundItemsGui(player, curPage+1);
            } else if(slot >=0 && slot < PAGE_SIZE) {
                List<BoundItem> ls = getPlayerBoundItems(player.getUniqueId().toString());
                int itemIdx = (curPage-1)*PAGE_SIZE + slot;
                if(itemIdx < ls.size()) {
                    BoundItem b = ls.get(itemIdx);
                    ItemStack toRestore = b.deserialize();
                    if (toRestore == null) {
                        player.sendMessage("§c此物品数据损坏，无法找回。如有疑问请联系管理员。绑定ID："+b.getBindId());
                        return;
                    }
                    findAndRemoveAllInServer(b.getBindId(), b.getMaterial());
                    removeItemEntitiesWithBindId(b.getBindId());
                    removeItemInAllContainers(b.getBindId(), b.getMaterial());
                    restoreItemToPlayer(player, b);
                    player.sendMessage("§a已找回物品，绑定ID: " + b.getBindId());
                    player.closeInventory();
                }
            }
        }else {
            // 检查所有背包物品是否合法（防爆漏）
            Player player = (Player) e.getWhoClicked();
            Bukkit.getScheduler().runTaskLater(this, () -> checkAndRemoveForeignBinds(player), 1L);
            Bukkit.getScheduler().runTaskLater(this, () -> checkAndSyncAllBinds(player), 1L);
        }
    }

    /**
     * 找回时删除世界中的所有绑定掉落物
     */
    private void removeItemEntitiesWithBindId(String bindId) {
        Bukkit.getWorlds().forEach(world -> {
            world.getEntities().stream()
                    .filter(entity -> entity instanceof org.bukkit.entity.Item)
                    .map(entity -> (org.bukkit.entity.Item)entity)
                    .forEach(itemEntity -> {
                        ItemStack stack = itemEntity.getItemStack();
                        if (isItemBound(stack)) {
                            String id = getBoundIdFromItem(stack);
                            if (bindId.equals(id)) {
                                itemEntity.remove();
                            }
                        }
                    });
        });
    }

    /**
     * 优化版：找回时清理所有世界可访问容器
     * 修复性能问题和逻辑缺陷，支持所有容器类型
     */
    private void removeItemInAllContainers(String bindId, String mat) {
        long startTime = System.currentTimeMillis();
        int removedCount = 0;

        // 1. 优化方块容器处理 - 使用统一的InventoryHolder接口
        for (World world : Bukkit.getWorlds()) {
            // 使用getLoadedChunks()避免加载未加载的区块
            Chunk[] loadedChunks = world.getLoadedChunks();

            for (Chunk chunk : loadedChunks) {
                // 批量处理区块内的所有方块实体
                BlockState[] tileEntities = chunk.getTileEntities();
                for (BlockState state : tileEntities) {
                    if (state instanceof InventoryHolder) {
                        InventoryHolder holder = (InventoryHolder) state;
                        Inventory inv = holder.getInventory();
                        if (inv != null) {
                            boolean updated = removeItemFromInventory(inv, bindId, mat);
                            if (updated) {
                                removedCount++;
                                // 只有方块容器需要更新状态
                                if (state instanceof BlockState) {
                                    ((BlockState) state).update();
                                }
                            }
                        }
                    }
                }
            }

            // 2. 优化实体容器处理 - 使用类型过滤提高效率
            removedCount += processEntityContainers(world, bindId, mat);
        }

        // 3. 优化玩家容器处理
        removedCount += processPlayerContainers(bindId, mat);

        // 4. 处理插件自定义容器
        removedCount += processPluginCustomContainers(bindId, mat);

        // 性能监控日志（可选）
        if (removedCount > 0) {
            long duration = System.currentTimeMillis() - startTime;
            getLogger().info("清理绑定物品 " + bindId + "，移除 " + removedCount + " 个物品，耗时 " + duration + "ms");
        }
    }

    /**
     * 优化版：处理实体容器
     */
    private int processEntityContainers(World world, String bindId, String mat) {
        int removedCount = 0;

        // 使用精确的类型过滤，避免大量instanceof检查
        // 修复：使用 Collection<Entity> 而不是 List<Entity>
        Collection<Entity> containerEntities = world.getEntitiesByClasses(
                StorageMinecart.class,
                ChestedHorse.class,
                org.bukkit.entity.ChestBoat.class,
                org.bukkit.entity.ItemFrame.class,
                org.bukkit.entity.ArmorStand.class
        );

        for (Entity entity : containerEntities) {
            if (entity instanceof StorageMinecart) {
                // 储物矿车
                StorageMinecart cart = (StorageMinecart) entity;
                if (removeItemFromInventory(cart.getInventory(), bindId, mat)) {
                    removedCount++;
                }
            }
            else if (entity instanceof ChestedHorse) {
                // 驮箱动物
                ChestedHorse horse = (ChestedHorse) entity;
                if (horse.isCarryingChest() && horse.getInventory() != null) {
                    if (removeItemFromInventory(horse.getInventory(), bindId, mat)) {
                        removedCount++;
                    }
                }
            }
            else if (entity instanceof org.bukkit.entity.ChestBoat) {
                // 带箱子船（1.19+）
                try {
                    org.bukkit.entity.ChestBoat boat = (org.bukkit.entity.ChestBoat) entity;
                    if (removeItemFromInventory(boat.getInventory(), bindId, mat)) {
                        removedCount++;
                    }
                } catch (Exception e) {
                    // 版本兼容处理
                }
            }
            else if (entity instanceof org.bukkit.entity.ItemFrame) {
                // 物品展示框
                org.bukkit.entity.ItemFrame frame = (org.bukkit.entity.ItemFrame) entity;
                ItemStack item = frame.getItem();
                if (item != null && item.getType().name().equals(mat) && isItemBound(item)) {
                    String id = getBoundIdFromItem(item);
                    if (bindId.equals(id)) {
                        frame.setItem(null);
                        removedCount++;
                    }
                }
            }
            else if (entity instanceof org.bukkit.entity.ArmorStand) {
                // 盔甲架
                org.bukkit.entity.ArmorStand stand = (org.bukkit.entity.ArmorStand) entity;
                if (checkAndRemoveFromArmorStand(stand, bindId, mat)) {
                    removedCount++;
                }
            }
        }

        return removedCount;
    }

    /**
     * 优化版：处理玩家相关容器
     */
    private int processPlayerContainers(String bindId, String mat) {
        int removedCount = 0;

        for (Player player : Bukkit.getOnlinePlayers()) {
            // 末影箱
            Inventory ender = player.getEnderChest();
            if (removeItemFromInventory(ender, bindId, mat)) {
                removedCount++;
            }

            // 玩家背包
            Inventory playerInv = player.getInventory();
            if (removeItemFromInventory(playerInv, bindId, mat)) {
                removedCount++;
                player.updateInventory(); // 只在有变更时更新
            }

            // 光标物品
            ItemStack cursor = player.getItemOnCursor();
            if (cursor != null && cursor.getType().name().equals(mat) && isItemBound(cursor)) {
                String id = getBoundIdFromItem(cursor);
                if (bindId.equals(id)) {
                    player.setItemOnCursor(null);
                    removedCount++;
                    player.updateInventory();
                }
            }
        }

        return removedCount;
    }

    /**
     * 修正版：处理插件自定义容器（修复类型错误）
     */
    private int processPluginCustomContainers(String bindId, String mat) {
        int removedCount = 0;

        // 方法1：通过世界中的方块实体查找自定义容器
        for (World world : Bukkit.getWorlds()) {
            for (Chunk chunk : world.getLoadedChunks()) {
                for (BlockState state : chunk.getTileEntities()) {
                    // 检查是否为InventoryHolder且不是标准容器（避免重复处理）
                    if (state instanceof InventoryHolder && !(state instanceof Container)) {
                        Inventory inv = ((InventoryHolder) state).getInventory();
                        if (inv != null && removeItemFromInventory(inv, bindId, mat)) {
                            removedCount++;
                        }
                    }
                }
            }
        }

        // 方法2：特定插件支持
        removedCount += supportSpecificPluginContainers(bindId, mat);

        return removedCount;
    }

    /**
     * 优化版：检查盔甲架上的所有装备槽位
     * @return 是否移除了物品
     */
    private boolean checkAndRemoveFromArmorStand(org.bukkit.entity.ArmorStand stand, String bindId, String mat) {
        boolean removed = false;

        // 检查所有可能的装备槽位
        ItemStack[] equipment = {
                stand.getHelmet(),
                stand.getChestplate(),
                stand.getLeggings(),
                stand.getBoots(),
                stand.getItemInHand()
        };

        for (int i = 0; i < equipment.length; i++) {
            ItemStack item = equipment[i];
            if (item != null && item.getType().name().equals(mat) && isItemBound(item)) {
                String id = getBoundIdFromItem(item);
                if (bindId.equals(id)) {
                    switch (i) {
                        case 0: stand.setHelmet(null); break;
                        case 1: stand.setChestplate(null); break;
                        case 2: stand.setLeggings(null); break;
                        case 3: stand.setBoots(null); break;
                        case 4: stand.setItemInHand(null); break;
                    }
                    removed = true;
                }
            }
        }

        return removed;
    }

    /**
     * 修复版：容器物品移除（放宽NBT验证）
     */
    private boolean removeItemFromInventory(Inventory inv, String bindId, String mat) {
        if (inv == null) return false;
        boolean updated = false;
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack item = inv.getItem(i);
            if (item != null && item.getType().name().equals(mat)) {
                // 优化：先快速验证，再严格验证
                if (isItemBound(item) && validateItemNBT(item)) {
                    String id = getBoundIdFromItem(item);
                    if (bindId.equals(id)) {
                        inv.setItem(i, null);
                    }
                }
            }
        }
        return updated;
    }

    /**
     * 优化版：特定插件容器支持
     */
    private int supportSpecificPluginContainers(String bindId, String mat) {
        int removedCount = 0;

        // ChestShop 支持
        Plugin chestShop = Bukkit.getPluginManager().getPlugin("ChestShop");
        if (chestShop != null && chestShop.isEnabled()) {
            // ChestShop 的商店容器处理逻辑
            removedCount += processChestShopContainers(bindId, mat);
        }

        // Shopkeepers 支持
        Plugin shopkeepers = Bukkit.getPluginManager().getPlugin("Shopkeepers");
        if (shopkeepers != null && shopkeepers.isEnabled()) {
            // Shopkeepers 商店处理逻辑
            removedCount += processShopkeepersContainers(bindId, mat);
        }

        // 可扩展其他插件支持...

        return removedCount;
    }

    /**
     * ChestShop 容器处理（示例）
     */
    private int processChestShopContainers(String bindId, String mat) {
        int removedCount = 0;
        // 实现 ChestShop 特定的容器扫描逻辑
        // 这里需要根据 ChestShop 的API来实现
        return removedCount;
    }

    /**
     * Shopkeepers 容器处理（示例）
     */
    private int processShopkeepersContainers(String bindId, String mat) {
        int removedCount = 0;
        // 实现 Shopkeepers 特定的容器扫描逻辑
        // 这里需要根据 Shopkeepers 的API来实现
        return removedCount;
    }

    // 新增：根据数据库和背包当前状态同步，只保留等量绑定物品
    private void syncPlayerBindItemCount(Player player, String bindId, String materialName) {
        int dbCount = getBindItemStoredCount(bindId); // 获取数据库中绑定ID对应的item数量
        if (dbCount <= 0) return;
        ItemStack[] contents = player.getInventory().getContents();
        int foundCount = 0;
        List<Integer> matchedSlots = new ArrayList<>();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it != null && it.getType().name().equals(materialName) && isItemBound(it)) {
                String id = getBoundIdFromItem(it);
                if (bindId.equals(id)) {
                    foundCount += it.getAmount();
                    matchedSlots.add(i);
                }
            }
        }
        int toRemove = foundCount - dbCount;
        if (toRemove > 0) {
            // 从背包末尾->前原则清除多余
            for (int i = matchedSlots.size() - 1; i >= 0 && toRemove > 0; i--) {
                int slot = matchedSlots.get(i);
                ItemStack stack = contents[slot];
                int amt = stack.getAmount();
                if (amt <= toRemove) {
                    toRemove -= amt;
                    contents[slot] = null;
                } else {
                    stack.setAmount(amt - toRemove);
                    toRemove = 0;
                }
            }
            player.getInventory().setContents(contents);
            player.updateInventory();
            player.sendMessage("§e已自动清理多余的绑定物品，仅保留数据库存储数量，避免刷物品。");
        }
    }

    // 获取数据库存储的该绑定ID物品数量（通常为1，这里为扩展多样性做判断）
    private int getBindItemStoredCount(String bindId) {
        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement("SELECT item_base64 FROM bound_items WHERE id=?")) {
            stmt.setString(1, bindId);
            ResultSet rs = stmt.executeQuery();
            if(rs.next()) {
                String base64 = rs.getString("item_base64");
                ItemStack item = base64ToItem(base64);
                return item == null ? 0 : item.getAmount();
            }
        }catch(Exception ignore){}
        return 0;
    }

    // --- 新增：每当玩家拾取/获得绑定物品，都检测&同步数量，避免超过数据库数量 ---
    @EventHandler
    public void onPlayerPickupItem(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player)) return;
        Player player = (Player) event.getEntity();
        ItemStack item = event.getItem().getItemStack();
        if (isItemBound(item)) {
            String id = getBoundIdFromItem(item);
            String owner = getOwnerFromItem(item);
            int dbCount = getBindItemStoredCount(id);
            int realCount = countPlayerItemCount(player, id, item.getType().name());
            // 拾取后预期背包绑定物总数
            if (!player.getUniqueId().toString().equals(owner)) {
                event.setCancelled(true);
                Bukkit.getScheduler().runTask(this, () -> event.getItem().remove());
                player.sendMessage("§c你无法拾取属于别人的绑定物品!");
                return;
            }
            if (realCount >= dbCount) {
                // 已达或超过最大允许数量
                event.setCancelled(true);
                Bukkit.getScheduler().runTask(this, () -> event.getItem().remove());
                player.sendMessage("§e你背包内已有此绑定物品，且已达或超数据库存储数量，无法再获取。如遇异常请联系管理员。");
                // 可选: 直接清理多余
                syncPlayerBindItemCount(player, id, item.getType().name());
                return;
            }
            // 否则允许拾取，拾取后异步1tick同步
            Bukkit.getScheduler().runTaskLater(this, () -> {
                syncPlayerBindItemCount(player, id, item.getType().name());
            }, 2L);
        }
    }
    // 用于检测各种途径获取时(比如其他插件/服务端插件等)
    @EventHandler
    public void onInventoryChanged(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> checkAndSyncAllBinds(player), 2L);
    }
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> checkAndSyncAllBinds(p), 10L);
    }
    // 遍历全部绑定物 每有绑定物都做同步
    private void checkAndSyncAllBinds(Player player) {
        // 统计背包所有绑定物ID及数量
        Map<String, Integer> bindCounts = new HashMap<>();
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it != null && isItemBound(it)) {
                String id = getBoundIdFromItem(it);
                if (id != null) {
                    bindCounts.put(id, bindCounts.getOrDefault(id, 0) + it.getAmount());
                }
            }
        }
        for (Map.Entry<String, Integer> entry : bindCounts.entrySet()) {
            String id = entry.getKey();
            String mat = "";
            for (int i = 0; i < contents.length; i++) {
                ItemStack it = contents[i];
                if (it != null && isItemBound(it) && id.equals(getBoundIdFromItem(it))) {
                    mat = it.getType().name();
                    break;
                }
            }
            syncPlayerBindItemCount(player, id, mat);
        }
    }
    // 统计玩家背包特定绑定ID数量
    private int countPlayerItemCount(Player player, String bindId, String materialName) {
        ItemStack[] contents = player.getInventory().getContents();
        int total = 0;
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it != null && it.getType().name().equals(materialName) && isItemBound(it)) {
                String id = getBoundIdFromItem(it);
                if (bindId.equals(id)) {
                    total += it.getAmount();
                }
            }
        }
        return total;
    }
    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> checkAndRemoveForeignBinds(p), 10L);
    }
    @EventHandler
    public void onItemHeld(PlayerItemHeldEvent event) {
        Player p = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> checkAndRemoveForeignBinds(p), 2L);
    }

    /**
     * 修正版: 延迟一tick同步绑定物品耐久，保证与游戏内一致。损坏/消失时直接移除数据库绑定记录并清除绑定lore。
     */
    @EventHandler
    public void onItemDamage(PlayerItemDamageEvent event) {
        final Player player = event.getPlayer();
        final ItemStack before = event.getItem();

        if (!isItemBound(before)) return;
        final String bindId = getBoundIdFromItem(before);

        // 延迟一tick等待耐久度实际更新
        Bukkit.getScheduler().runTask(this, () -> {
            // 修复：遍历整个背包查找物品，而不是依赖Slot
            ItemStack updatedItem = findBoundItemInInventory(player, bindId);
            if (updatedItem == null) {
                // 物品可能已从背包移除
                handleItemBroken(player, bindId);
                return;
            }

            // 修复：正确的耐久度计算
            short maxDurability = updatedItem.getType().getMaxDurability();
            if (maxDurability > 0) {
                short currentDamage = updatedItem.getDurability(); // 已消耗的耐久度
                int remainingDurability = maxDurability - currentDamage; // 剩余耐久度

                // 修复：准确的耐久度状态判断
                if (remainingDurability <= 0) {
                    // 物品真正损坏
                    handleItemBroken(player, bindId);
                    removeBoundItem(bindId);
                    player.sendMessage("§c你的绑定物品已完全损坏并解绑!");
                } else {
                    // 正常耐久度消耗，同步到数据库
                    updateDbItemById(bindId, updatedItem);

                    // 修复：更合理的预警提示
                    if (remainingDurability <= 10) {
                        player.sendMessage("§6⚠ 绑定物品耐久度警告: 剩余 " + remainingDurability + " 点耐久");
                    }
                }
            } else {
                // 非耐久物品，直接同步
                updateDbItemById(bindId, updatedItem);
            }
        });
    }
    /**
     * 修复：在玩家背包中准确查找绑定物品
     */
    private ItemStack findBoundItemInInventory(Player player, String bindId) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && isItemBound(item)) {
                String itemBindId = getBoundIdFromItem(item);
                if (bindId.equals(itemBindId)) {
                    return item;
                }
            }
        }
        return null;
    }
    /**
     * 修复：处理物品真正损坏的情况
     */
    private void handleItemBroken(Player player, String bindId) {
        // 从数据库移除绑定记录
        removeBoundItem(bindId);

        // 从玩家背包移除损坏的物品
        removeBoundItemFromInventory(player, bindId);

        player.sendMessage("§c你的绑定物品已完全损坏，绑定关系已解除");
    }

    /**
     * 修复：从背包移除损坏的绑定物品
     */
    private void removeBoundItemFromInventory(Player player, String bindId) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item != null && isItemBound(item)) {
                String itemBindId = getBoundIdFromItem(item);
                if (bindId.equals(itemBindId)) {
                    contents[i] = null;
                    break; // 找到一个就退出，避免重复处理
                }
            }
        }
        player.getInventory().setContents(contents);
        player.updateInventory();
    }

    /**
     * 修复：增强数据库更新方法，添加重试机制
     */
    private void updateDbItemById(String id, ItemStack stack) {
        int retryCount = 0;
        final int MAX_RETRY = 3;

        while (retryCount < MAX_RETRY) {
            try (Connection conn = getConnection();
                 PreparedStatement stmt = conn.prepareStatement("UPDATE bound_items SET item_base64=? WHERE id=?")) {

                String base64 = itemToBase64WithNBT(stack);
                stmt.setString(1, base64);
                stmt.setString(2, id);

                int updated = stmt.executeUpdate();
                if (updated > 0) {
                    return; // 更新成功
                }

            } catch(Exception e) {
                retryCount++;
                if (retryCount >= MAX_RETRY) {
                    getLogger().log(Level.WARNING, "耐久同步失败，已达最大重试次数", e);
                    // 可选：通知玩家同步失败
                    Player player = Bukkit.getPlayer(UUID.fromString(getOwnerFromBoundItem(id)));
                    if (player != null) {
                        player.sendMessage("§c物品耐久度同步失败，请联系管理员");
                    }
                } else {
                    // 重试前等待
                    try {
                        Thread.sleep(100 * retryCount);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
    }
    /**
     * 修复：根据绑定ID获取所有者UUID
     */
    private String getOwnerFromBoundItem(String bindId) {
        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement("SELECT player_uuid FROM bound_items WHERE id=?")) {
            stmt.setString(1, bindId);
            ResultSet rs = stmt.executeQuery();
            if (rs.next()) {
                return rs.getString("player_uuid");
            }
        } catch (Exception e) {
            getLogger().warning("获取绑定物品所有者失败: " + e.getMessage());
        }
        return null;
    }
    private void checkAndRemoveForeignBinds(Player player) {
        ItemStack[] items = player.getInventory().getContents();
        boolean found = false;
        for (int i = 0; i < items.length; ++i) {
            ItemStack it = items[i];
            if(it==null) continue;
            if(isItemBound(it)){
                String real = getOwnerFromItem(it);
                if(!player.getUniqueId().toString().equals(real)) {
                    items[i] = null;
                    found = true;
                }
            }
        }
        if(found) { player.getInventory().setContents(items); player.updateInventory(); player.sendMessage("§c检测到非本人绑定物品已被移除！"); }
    }

    private String getOwnerFromItem(ItemStack item) {
        try {
            // 优先从NBT数据中获取UUID（唯一来源）
            String nbtOwner = getOwnerFromNBT(item);
            if (nbtOwner != null) {
                return nbtOwner;
            }

            return null; // 不再从lore中查找
        } catch(Exception e) {
            getLogger().warning("获取物品所有者信息失败: " + e.getMessage());
            return null;
        }
    }

    /**
     * 从物品的NBT数据中获取所有者信息（主要方法）
     */
    private String getOwnerFromNBT(ItemStack item) {
        try {
            if (item == null || !item.hasItemMeta()) return null;

            ItemMeta meta = item.getItemMeta();
            org.bukkit.persistence.PersistentDataContainer pdc = meta.getPersistentDataContainer();
            org.bukkit.NamespacedKey ownerKey = new org.bukkit.NamespacedKey(this, "owner_uuid");

            if (pdc.has(ownerKey, org.bukkit.persistence.PersistentDataType.STRING)) {
                String uuid = pdc.get(ownerKey, org.bukkit.persistence.PersistentDataType.STRING);
                // 验证UUID格式
                if (uuid != null && uuid.matches("[0-9a-fA-F-]{36}")) {
                    return uuid;
                }
            }
        } catch (Exception e) {
            getLogger().warning("从NBT获取所有者信息失败: " + e.getMessage());
        }
        return null;
    }
    //  绑定/解绑等核心逻辑 ================== //
    private void handleUnbind(Player player) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (!isItemBound(hand)) {
            player.sendMessage("§c该物品没有绑定，无需解绑！");
            return;
        }
        String id = getBoundIdFromItem(hand);
        if (removeBoundItem(id)) {
            removeBindMark(hand);
            player.updateInventory();
            player.sendMessage("§a解绑成功！");
        } else {
            player.sendMessage("§c解绑失败！");
        }
    }
    private Connection getConnection() throws SQLException {
        String url = "jdbc:sqlite:" + dbFile.getAbsolutePath();
        return DriverManager.getConnection(url);
    }
    // 为现有绑定物品添加nbt_hash字段
    private void migrateExistingItems() {
        try (Connection conn = getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT id, item_base64 FROM bound_items WHERE nbt_hash IS NULL")) {

            while (rs.next()) {
                String id = rs.getString("id");
                String base64 = rs.getString("item_base64");
                ItemStack item = base64ToItemWithNBT(base64);
                if (item != null) {
                    String nbtHash = calculateNbtHash(item);
                    // 更新记录
                    try (PreparedStatement updateStmt = conn.prepareStatement(
                            "UPDATE bound_items SET nbt_hash = ? WHERE id = ?")) {
                        updateStmt.setString(1, nbtHash);
                        updateStmt.setString(2, id);
                        updateStmt.executeUpdate();
                    }
                }
            }
        } catch (Exception e) {
            getLogger().warning("数据迁移失败: " + e.getMessage());
        }
    }
    /**
     * 统一版绑定方法：替换原有的bindItemRaw，集成NBT完整存储功能
     */
    private boolean bindItemRaw(Player player, ItemStack item, String bindId) {
        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(
                     "INSERT INTO bound_items (id, player_uuid, player_name, material, item_base64, bind_time, nbt_hash) VALUES (?,?,?,?,?,?,?)")) {

            String base64 = itemToBase64WithNBT(item);
            String nbtHash = calculateNbtHash(item);

            stmt.setString(1, bindId);
            stmt.setString(2, player.getUniqueId().toString());
            stmt.setString(3, player.getName()); // 存储玩家真实名称
            stmt.setString(4, item.getType().name());
            stmt.setString(5, base64);
            stmt.setLong(6, System.currentTimeMillis());
            stmt.setString(7, nbtHash);

            int res = stmt.executeUpdate();
            return (res > 0);
        } catch(Exception e) {
            getLogger().log(Level.WARNING, "绑定写库异常", e);
        }
        return false;
    }
    /**
     * 修复版：统一的物品序列化方法
     */
    private String itemToBase64WithNBT(ItemStack item) throws IOException {
        // 统一标准：主路径 Bukkit 二进制 + URL安全Base64（内含YAML兜底），与全工程格式互通；
        // 旧格式（YAML-Base64）数据仍可被统一解码端读取
        return ItemNBTCodec.encode(item, getLogger());
    }

    /**
     * 备用序列化方法（当NBT序列化失败时使用）
     */
    private String itemToBase64Fallback(ItemStack item) {
        try {
            // 简化版序列化，只保存基本属性
            if (item == null) return null;

            YamlConfiguration config = new YamlConfiguration();
            Map<String, Object> simpleData = new HashMap<>();
            simpleData.put("type", item.getType().name());
            simpleData.put("amount", item.getAmount());

            if (item.hasItemMeta()) {
                ItemMeta meta = item.getItemMeta();
                if (meta.hasDisplayName()) {
                    simpleData.put("display-name", meta.getDisplayName());
                }
                if (meta.hasLore()) {
                    simpleData.put("lore", meta.getLore());
                }
            }

            config.set("item", simpleData);
            String yamlString = config.saveToString();
            return Base64.getEncoder().encodeToString(yamlString.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            getLogger().warning("备用序列化失败: " + e.getMessage());
            return null;
        }
    }

    /**
     * 基础物品反序列化方法
     */
    private ItemStack base64ToItem(String base64) {
        try {
            if (base64 == null || base64.isEmpty()) return null;

            String yaml = new String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8);
            YamlConfiguration config = new YamlConfiguration();
            config.loadFromString(yaml);
            return config.getItemStack("item");
        } catch (Exception e) {
            getLogger().warning("物品反序列化失败: " + e.getMessage());
            return null;
        }
    }

    /**
     * 修复版：统一的反序列化方法
     */
    private ItemStack base64ToItemWithNBT(String base64) {
        // 统一标准：兼容二进制/YAML/basic 全部历史格式，失败返回 null
        return ItemNBTCodec.decode(base64, getLogger());
    }

    /**
     * 处理绑定请求（集成经济消耗）
     */
    private void handleBindRequest(Player player) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        if (hand == null || hand.getType() == Material.AIR) {
            player.sendMessage("§c请手持需要绑定的物品！");
            return;
        }

        if (hand.getAmount() != 1) {
            player.sendMessage("§c仅能绑定单个非堆叠物品！");
            return;
        }

        if (isItemBound(hand)) {
            player.sendMessage("§e该物品已经被绑定，无需重复绑定！");
            return;
        }

        // 经济消耗验证
        if (!consumeBindCost(player)) {
            return; // 余额不足或扣款失败
        }

        // 生成绑定ID并执行绑定
        String bindId = generateBindId();
        ItemStack toBind = hand.clone();
        addBindMarkWithNBT(toBind, bindId, player.getUniqueId().toString(), player.getName());

        if (bindItemRaw(player, toBind, bindId)) {
            player.getInventory().setItemInMainHand(toBind);
            player.updateInventory();

            String currencyName = ecoType.equals("money") ? "金币" : "点券";
            player.sendMessage("§a绑定成功！消耗: §e" + BIND_COST + currencyName);
            player.sendMessage("§a绑定ID: §e" + bindId);
        } else {
            // 绑定失败，退款
            refundPlayer(player, BIND_COST);
            player.sendMessage("§c绑定失败！金额已退回。");
        }
    }

    /**
     * 退款处理
     */
    private void refundPlayer(Player player, double amount) {
        try {
            if ("money".equals(ecoType) && vaultEconomy != null) {
                vaultEconomy.getClass()
                        .getMethod("depositPlayer", OfflinePlayer.class, double.class)
                        .invoke(vaultEconomy, player, amount);
            } else if ("points".equals(ecoType) && hasPlayerPoints) {
                Plugin pp = getServer().getPluginManager().getPlugin("PlayerPoints");
                Object api = pp.getClass().getMethod("getAPI").invoke(pp);
                java.lang.reflect.Method give = api.getClass().getMethod("give", UUID.class, int.class);
                give.invoke(api, player.getUniqueId(), (int) Math.round(amount));
            }
            player.sendMessage("§a已退还 §e" + amount + "§a" + (ecoType.equals("money") ? "金币" : "点券"));
        } catch (Exception e) {
            getLogger().warning("退款处理失败: " + e.getMessage());
        }
    }
    /**
     * 修改版：添加绑定标记（显示数字ID和玩家名称）
     */
    private void addBindMarkWithNBT(ItemStack item, String bindId, String ownerUUID, String ownerName) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            List<String> lore = meta.hasLore() ? meta.getLore() : new ArrayList<>();

            // 清理旧的绑定信息（只保留非绑定相关的lore）
            lore.removeIf(line -> line.contains("绑定物品") ||
                    line.contains("绑定ID") ||
                    line.contains("所有者") ||
                    line.contains("Owner") ||
                    line.startsWith(BIND_LORE_PREFIX) ||
                    line.startsWith(OWNER_LORE_PREFIX));

            // lore只作为显示用途，不包含逻辑信息
            lore.add("§6§l绑定物品");
            lore.add(BIND_LORE_PREFIX + bindId);
            lore.add(OWNER_LORE_PREFIX + ownerName); // 显示玩家名称，便于识别

            // 在NBT中存储完整的逻辑信息
            try {
                org.bukkit.persistence.PersistentDataContainer pdc = meta.getPersistentDataContainer();
                org.bukkit.NamespacedKey bindKey = new org.bukkit.NamespacedKey(this, "bind_id");
                org.bukkit.NamespacedKey ownerKey = new org.bukkit.NamespacedKey(this, "owner_uuid");
                org.bukkit.NamespacedKey ownerNameKey = new org.bukkit.NamespacedKey(this, "owner_name");

                pdc.set(bindKey, org.bukkit.persistence.PersistentDataType.STRING, bindId);
                pdc.set(ownerKey, org.bukkit.persistence.PersistentDataType.STRING, ownerUUID);
                pdc.set(ownerNameKey, org.bukkit.persistence.PersistentDataType.STRING, ownerName);

            } catch (Exception e) {
                getLogger().warning("NBT标记存储失败: " + e.getMessage());
            }

            meta.setLore(lore);
            item.setItemMeta(meta);
        }
    }
    /**
     * 计算物品NBT哈希值（用于快速验证）
     */
    private String calculateNbtHash(ItemStack item) {
        // 统一标准：对规范编码结果做 SHA-256（取代不稳定的 item.toString().hashCode()）
        String encoded = ItemNBTCodec.encode(item, getLogger());
        if (encoded == null) return "unknown";
        String hash = ItemNBTCodec.sha256(encoded);
        return hash != null ? hash : "unknown";
    }

    /**
     * 修复版：找回物品到玩家（完整恢复NBT）
     */
    private void restoreItemToPlayer(Player player, BoundItem bi) {
        // 先同步数量
        syncPlayerBindItemCount(player, bi.getBindId(), bi.getMaterial());

        // 使用增强的反序列化恢复完整NBT
        ItemStack item = base64ToItemWithNBT(bi.getItemBase64());
        if (item != null) {
            // 修复：使用BoundItem中的玩家名称
            player.getInventory().addItem(item);
            player.updateInventory();
            player.sendMessage("§a物品已完整恢复，绑定ID: §e" + bi.getBindId());
        } else {
            player.sendMessage("§c物品恢复失败，NBT数据可能损坏。绑定ID: " + bi.getBindId());
        }
    }
    /**
     * 根据玩家UUID获取玩家名称
     */
    private String getPlayerNameFromUUID(String playerUuid) {
        try {
            // 首先尝试从在线玩家获取
            Player onlinePlayer = Bukkit.getPlayer(UUID.fromString(playerUuid));
            if (onlinePlayer != null) {
                return onlinePlayer.getName();
            }

            // 如果不在线，从数据库绑定记录中获取
            try (Connection conn = getConnection();
                 PreparedStatement stmt = conn.prepareStatement(
                         "SELECT player_name FROM bound_items WHERE player_uuid = ? LIMIT 1")) {
                stmt.setString(1, playerUuid);
                ResultSet rs = stmt.executeQuery();
                if (rs.next()) {
                    return rs.getString("player_name");
                }
            }
        } catch (Exception e) {
            getLogger().warning("获取玩家名称失败: " + e.getMessage());
        }
        return null;
    }

    private class BoundItem {
        private final String bindId;
        private final String playerUuid;
        private final String playerName;  // 新增：存储玩家名称
        private final String material;
        private final String itemBase64;
        private final String nbtHash;

        // 修改构造函数，添加playerName参数
        BoundItem(String bindId, String playerUuid, String playerName, String material, String itemBase64) {
            this.bindId = bindId;
            this.playerUuid = playerUuid;
            this.playerName = playerName != null ? playerName : "未知玩家";
            this.material = material;
            this.itemBase64 = itemBase64;
            // 统一标准：直接对存储的编码串做 SHA-256，构造时不再做全量反序列化
            this.nbtHash = ItemNBTCodec.sha256(itemBase64 != null ? itemBase64 : "");
        }

        // NBT完整性验证：按物品内容比对（isSimilar），不再依赖跨次构造的哈希一致性
        public boolean isNbtIntegrityValid() {
            ItemStack currentItem = this.deserialize();
            if (currentItem == null) return false;
            ItemStack stored = ItemNBTCodec.decode(this.itemBase64, getLogger());
            return stored != null && currentItem.isSimilar(stored);
        }

        public String getBindId() { return bindId; }
        public String getPlayerUuid() { return playerUuid; }
        public String getPlayerName() { return playerName; }  // 新增getter方法
        public String getMaterial() { return material; }
        public String getItemBase64() { return itemBase64; }

        public ItemStack deserialize() {
            try {
                // 优先使用增强版反序列化
                ItemStack item = base64ToItemWithNBT(this.itemBase64);
                if (item == null) {
                    // 如果增强版失败，尝试旧版反序列化
                    getLogger().warning("NBT反序列化失败，尝试旧版方法: " + this.bindId);
                    item = base64ToItem(this.itemBase64);
                }
                return item;
            } catch (Exception e) {
                getLogger().severe("BoundItem反序列化完全失败: " + e.getMessage());
                return null;
            }
        }
    }

    private void addBindMark(ItemStack item, String bindId, String ownerUUID) {
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            List<String> lore = meta.hasLore() ? meta.getLore() : new ArrayList<>();
            lore.add(BIND_LORE_PREFIX + bindId);
            lore.add(OWNER_LORE_PREFIX + ownerUUID);
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
    }

    private String getBoundIdFromItem(ItemStack item) {
        try {
            if (item == null || !item.hasItemMeta()) return null;

            ItemMeta meta = item.getItemMeta();
            org.bukkit.persistence.PersistentDataContainer pdc = meta.getPersistentDataContainer();
            org.bukkit.NamespacedKey bindKey = new org.bukkit.NamespacedKey(this, "bind_id");

            if (pdc.has(bindKey, org.bukkit.persistence.PersistentDataType.STRING)) {
                return pdc.get(bindKey, org.bukkit.persistence.PersistentDataType.STRING);
            }
        } catch(Exception e) {
            getLogger().warning("从NBT获取绑定ID失败: " + e.getMessage());
        }
        return null;
    }

    private List<BoundItem> getPlayerBoundItems(String uuid) {
        List<BoundItem> ls = new ArrayList<>();
        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(
                     "SELECT id, player_uuid, player_name, material, item_base64 FROM bound_items WHERE player_uuid=?")) {
            stmt.setString(1, uuid);
            ResultSet rs = stmt.executeQuery();
            while(rs.next()) {
                // 修改：传递player_name参数
                ls.add(new BoundItem(
                        rs.getString("id"),
                        rs.getString("player_uuid"),
                        rs.getString("player_name"),  // 新增
                        rs.getString("material"),
                        rs.getString("item_base64")
                ));
            }
        } catch(Exception ignore){}
        return ls;
    }

    private boolean removeBoundItem(String bindId) {
        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement("DELETE FROM bound_items WHERE id=?")) {
            stmt.setString(1, bindId);
            int ret = stmt.executeUpdate();
            return ret>0;
        }catch(Exception e) {return false;}
    }

    /**
     * 修复版：完全清除所有绑定相关的lore内容
     */
    private void removeBindMark(ItemStack item) {
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return;

        // 清理lore中的绑定信息
        if (meta.hasLore()) {
            List<String> lore = meta.getLore();
            if (lore != null && !lore.isEmpty()) {
                // 增强过滤条件，清除所有绑定相关的文本
                List<String> newLore = new ArrayList<>();

                for (String line : lore) {
                    if (line != null && !shouldRemoveBindLine(line)) {
                        newLore.add(line); // 保留非绑定相关的行
                    }
                }

                // 如果清理后lore为空，则设置为null
                if (newLore.isEmpty()) {
                    meta.setLore(null);
                } else {
                    meta.setLore(newLore);
                }
            }
        }

        // 清理NBT中的绑定信息（原有代码保持不变）
        try {
            org.bukkit.persistence.PersistentDataContainer pdc = meta.getPersistentDataContainer();
            org.bukkit.NamespacedKey bindKey = new org.bukkit.NamespacedKey(this, "bind_id");
            org.bukkit.NamespacedKey ownerKey = new org.bukkit.NamespacedKey(this, "owner_uuid");
            org.bukkit.NamespacedKey ownerNameKey = new org.bukkit.NamespacedKey(this, "owner_name");

            pdc.remove(bindKey);
            pdc.remove(ownerKey);
            pdc.remove(ownerNameKey);

        } catch (Exception e) {
            getLogger().warning("清理NBT绑定标记失败: " + e.getMessage());
        }

        item.setItemMeta(meta);
    }
    /**
     * 判断是否应该移除该lore行（绑定相关检测）
     */
    private boolean shouldRemoveBindLine(String line) {
        if (line == null || line.trim().isEmpty()) {
            return false;
        }

        // 移除颜色代码，进行纯文本匹配
        String cleanLine = ChatColor.stripColor(line).trim();

        // 匹配所有可能的绑定相关文本模式
        return cleanLine.startsWith("[绑定ID]") ||
                cleanLine.startsWith("[Owner]") ||
                cleanLine.startsWith("绑定ID:") ||
                cleanLine.startsWith("Owner:") ||
                cleanLine.startsWith("绑定物品") ||
                cleanLine.equals("绑定物品") ||
                line.startsWith(BIND_LORE_PREFIX) ||  // 使用常量前缀
                line.startsWith(OWNER_LORE_PREFIX); // 使用常量前缀
    }
    /**
     * 统一的NBT验证方法，支持不同严格级别
     */
    private boolean validateItemNBT(ItemStack item, boolean strict) {
        try {
            if (item == null || !item.hasItemMeta()) return false;

            ItemMeta meta = item.getItemMeta();
            PersistentDataContainer pdc = meta.getPersistentDataContainer();

            NamespacedKey bindKey = new NamespacedKey(this, "bind_id");
            NamespacedKey ownerKey = new NamespacedKey(this, "owner_uuid");

            // 基础验证（两个方法共同的部分）
            boolean hasBindId = pdc.has(bindKey, PersistentDataType.STRING);
            boolean hasOwner = pdc.has(ownerKey, PersistentDataType.STRING);

            if (!hasBindId || !hasOwner) return false;

            String bindId = pdc.get(bindKey, PersistentDataType.STRING);
            String owner = pdc.get(ownerKey, PersistentDataType.STRING);

            // 基础格式验证
            boolean basicValid = bindId != null && !bindId.isEmpty() &&
                    owner != null && owner.matches("[0-9a-fA-F-]{36}");

            if (!strict) {
                return basicValid; // 快速模式
            }

            // 严格模式：额外验证
            NamespacedKey ownerNameKey = new NamespacedKey(this, "owner_name");
            boolean hasOwnerName = pdc.has(ownerNameKey, PersistentDataType.STRING);

            return basicValid &&
                    bindId.startsWith("BIND") &&
                    (hasOwnerName ? pdc.get(ownerNameKey, PersistentDataType.STRING) != null : true);

        } catch (Exception e) {
            getLogger().warning("NBT验证失败: " + e.getMessage());
            return false;
        }
    }

    // 保持向后兼容的快捷方法
    private boolean isItemBound(ItemStack item) {
        return validateItemNBT(item, false); // 快速模式
    }

    private boolean validateItemNBT(ItemStack item) {
        return validateItemNBT(item, true); // 严格模式
    }

    private void findAndRemoveAllInServer(String bindId, String mat) {
        for(Player p : Bukkit.getOnlinePlayers()) {
            ItemStack[] invContent = p.getInventory().getContents();
            for (int i = 0; i < invContent.length; i++) {
                ItemStack it = invContent[i];
                if (it!=null && it.getType().name().equals(mat) && isItemBound(it)) {
                    String b = getBoundIdFromItem(it);
                    if(b!=null && b.equals(bindId)) {
                        p.getInventory().setItem(i, null);
                    }
                }
            }
        }
    }
}

