package com.giftpack;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

import com.common.ItemNBTCodec;

import java.io.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @pluginName GiftPack
 * @author Scriptirc Engine
 * @version 2.2
 * @description 新手礼包插件，分页显示奖励、显示在线时长。支持金钱、物品和命令奖励，支持Vault与自定义YML，性能优化无高频事件，管理员可重置玩家天数和奖励。
 * [command]giftpack|礼包主命令（如/open、/reload、/help)[/command]
 * [Permission]giftpack.user|允许玩家领取或查看新手礼包[/Permission]
 * [Permission]giftpack.admin|允许管理员管理并reload礼包、设置登录天数[/Permission]
 */
public class GiftPack extends JavaPlugin implements Listener {
    // 修改布局常量
    private static final int REWARD_GRID_START_ROW = 2; // 从第3行开始（0-based索引）- 保持不变
    private static final int REWARD_GRID_START_COL = 2; // 从第3列开始（原来是1，改为2）
    private static final int REWARD_SLOTS_PER_ROW = 5;  // 每行最多5个位置（原来是7，改为5）
    private static final int MAX_ROWS = 2;              // 最多2行显示 - 保持不变
    // 奖励详情界面常量
    private static final int DETAIL_GRID_START_ROW = 1; // 详情界面内容开始行
    private static final int DETAIL_GRID_MAX_ROWS = 4;   // 详情界面最大行数
    private static final int DETAIL_SLOTS_PER_ROW = 7;   // 详情界面每行格子数
    // 在类变量中添加
    private final Map<UUID, Integer> playerCurrentPage = new ConcurrentHashMap<>();
    // 新增：详情界面分页记录
    private final Map<UUID, Integer> detailPageMap = new ConcurrentHashMap<>();

    // Vault接口
    public interface Economy {
        boolean depositPlayer(OfflinePlayer player, double amount);
    }

    private static class VaultEconomy implements Economy {
        private final Object econ;
        private final java.lang.reflect.Method depositPlayerMethod;

        public VaultEconomy(Object econ) throws Exception {
            this.econ = econ;
            this.depositPlayerMethod = econ.getClass().getMethod("depositPlayer", OfflinePlayer.class, double.class);
        }

        public boolean depositPlayer(OfflinePlayer player, double amount) {
            try {
                depositPlayerMethod.invoke(econ, player, amount);
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }

    private File configFile;
    private FileConfiguration config;
    private Connection conn;
    private Economy economy;
    private final String databaseName = "giftpack.db";
    private final String mainPerm = "giftpack.user";
    private final String adminPerm = "giftpack.admin";
    private final Map<UUID, Long> sessionJoinTime = new ConcurrentHashMap<>();
    private boolean haspoints = false;
    // 新增：聊天监听器映射
    private final Map<UUID, Listener> chatListeners = new ConcurrentHashMap<>();
    @Override
    public void onEnable() {
        saveDefaultConfigYML();
        loadYamlConfig();
        initEnhancedDatabase();
        setupEconomy();
        haspoints = getServer().getPluginManager().getPlugin("points") != null;
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("GiftPack插件已启动");
    }

    private boolean canReceiveItems(Player p, List<ItemStack> items) {
        // 计算总需求槽位
        Map<Material, Integer> materialNeeds = new HashMap<>();
        for (ItemStack item : items) {
            materialNeeds.merge(item.getType(), item.getAmount(), Integer::sum);
        }

        // 模拟检查每个物品类型的空间
        for (Map.Entry<Material, Integer> entry : materialNeeds.entrySet()) {
            if (!hasEnoughSpaceForMaterial(p, entry.getKey(), entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    private boolean hasEnoughSpaceForMaterial(Player p, Material material, int totalAmount) {
        int maxStackSize = material.getMaxStackSize();
        int remainingAmount = totalAmount;

        // 先检查现有堆叠空间
        for (ItemStack item : p.getInventory().getStorageContents()) {
            if (item != null && item.getType() == material && item.getAmount() < maxStackSize) {
                int availableSpace = maxStackSize - item.getAmount();
                int canAdd = Math.min(availableSpace, remainingAmount);
                remainingAmount -= canAdd;
                if (remainingAmount <= 0) return true;
            }
        }

        // 再检查需要的新槽位
        int neededSlots = (int) Math.ceil((double) remainingAmount / maxStackSize);
        int emptySlots = countEmptySlots(p);

        return emptySlots >= neededSlots;
    }

    private int countEmptySlots(Player p) {
        int empty = 0;
        for (ItemStack item : p.getInventory().getStorageContents()) {
            if (item == null || item.getType() == Material.AIR) {
                empty++;
            }
        }
        return empty;
    }


    // 在GiftPack类中添加NBT管理器（基于AdvancedShop插件的稳健实现）
    // 修改NBTManager类，移除静态修饰符并添加Logger参数
    /**
     * 增强版NBT管理器 - 基于ItemBinder插件的稳健实现
     */
    public class EnhancedNBTManager {
        private final java.util.logging.Logger logger;

        public EnhancedNBTManager(GiftPack plugin) {
            this.logger = plugin.getLogger();
        }

        /**
         * 统一标准序列化 - 委托 ItemNBTCodec（主路径 Bukkit二进制 + URL安全Base64，内含YAML兜底）
         */
        public String itemStackToBase64(ItemStack item) {
            return ItemNBTCodec.encode(item, logger);
        }

        /**
         * 统一标准反序列化 - 兼容二进制/YAML/basic 全部历史格式，失败返回 null（不再伪造石头）
         */
        public ItemStack itemStackFromBase64(String data) {
            return ItemNBTCodec.decode(data, logger);
        }

        /**
         * 统一标准验证 - 入库前完整还原校验（取代旧版仅查Base64长度的弱验证）
         */
        public boolean validateNBTData(String nbtData) {
            return ItemNBTCodec.validate(nbtData, logger);
        }
    }

    /**
     * 生成数据校验哈希 - 用于数据完整性验证
     */
    private String generateDataHash(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) {
            return "empty_item";
        }
        String encoded = ItemNBTCodec.encode(item, getLogger());
        if (encoded == null) {
            return "error_hash";
        }
        String hash = ItemNBTCodec.sha256(encoded);
        return hash != null ? hash : "error_hash";
    }
    /**
     * 修复版：统一的物品序列化方法
     */
    private String itemStackToBase64(ItemStack item) {
        EnhancedNBTManager nbtManager = new EnhancedNBTManager(this);
        return nbtManager.itemStackToBase64(item);
    }

    /**
     * 修复版：统一的反序列化方法
     */
    private ItemStack itemStackFromBase64(String data) {
        EnhancedNBTManager nbtManager = new EnhancedNBTManager(this);
        return nbtManager.itemStackFromBase64(data);
    }

    private void saveDefaultConfigYML() {
        configFile = new File(getDataFolder(), "giftpack.yml");
        if (!configFile.exists()) {
            getDataFolder().mkdirs();
            try {
                // 确保文件创建成功
                if (configFile.createNewFile()) {
                    getLogger().info("创建默认配置文件: " + configFile.getAbsolutePath());
                }

                YamlConfiguration yml = new YamlConfiguration();
                // 确保使用正确的配置结构
                yml.set("rewards.1.desc", "第1天奖励：石头x10和100金币");
                yml.set("rewards.1.items", Arrays.asList("STONE:10"));
                yml.set("rewards.1.money", 100);
                yml.set("rewards.1.costType", "money");
                yml.set("rewards.1.permission", "");
                yml.set("rewards.1.commands", Arrays.asList("say %player% 获得了第1天命令奖励"));

                yml.set("rewards.2.desc", "第2天奖励：铁锭x5和150点券");
                yml.set("rewards.2.items", Arrays.asList("IRON_INGOT:5"));
                yml.set("rewards.2.money", 150);
                yml.set("rewards.2.costType", "points");
                yml.set("rewards.2.permission", "");
                yml.set("rewards.2.commands", Arrays.asList("say %player% 获得了第2天命令奖励"));
                yml.save(configFile);
                getLogger().info("默认配置文件保存成功");
            } catch (Exception e) {
                getLogger().severe("创建默认配置文件失败: " + e.getMessage());
                e.printStackTrace();
            }
        } else {
            getLogger().info("配置文件已存在: " + configFile.getAbsolutePath());
        }
    }

    private void loadYamlConfig() {
        try {
            config = YamlConfiguration.loadConfiguration(configFile);
            getLogger().info("配置文件加载成功，路径: " + configFile.getAbsolutePath());

            // 调试：检查活动描述配置
            if (config.contains("timed_events")) {
                for (String eventId : config.getConfigurationSection("timed_events").getKeys(false)) {
                    String desc = config.getString("timed_events." + eventId + ".desc", "未设置");
                    getLogger().info("活动 " + eventId + " 描述: " + desc);
                }
            }
        } catch (Exception e) {
            getLogger().severe("加载配置文件失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    // 在 initDatabase 方法中修改表结构
    private void initEnhancedDatabase() {
        try {
            File dbFile = new File(getDataFolder(), databaseName);
            getDataFolder().mkdirs();
            conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
            Statement st = conn.createStatement();

            // 增强版礼包物品表
            st.executeUpdate("CREATE TABLE IF NOT EXISTS giftpack_items (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "day INTEGER NOT NULL, " +
                    "material TEXT NOT NULL, " +
                    "amount INTEGER DEFAULT 1, " +
                    "display_name TEXT, " +
                    "lore TEXT, " +
                    "nbt_data TEXT, " +                    // 完整NBT数据
                    "nbt_version INTEGER DEFAULT 1, " +    // NBT版本控制
                    "data_hash TEXT, " +                   // 数据完整性校验
                    "created_time DATETIME DEFAULT CURRENT_TIMESTAMP, " +
                    "updated_time DATETIME DEFAULT CURRENT_TIMESTAMP)");

            // 新增：玩家数据表（缺失的表）
            st.executeUpdate("CREATE TABLE IF NOT EXISTS player_giftpack (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "uuid TEXT NOT NULL UNIQUE, " +
                    "first_join_time BIGINT NOT NULL, " +
                    "total_play_seconds INTEGER DEFAULT 0, " +
                    "login_days INTEGER DEFAULT 0, " +
                    "rewarded INTEGER DEFAULT 0, " +        // 使用位运算记录已领取的天数
                    "created_time DATETIME DEFAULT CURRENT_TIMESTAMP, " +
                    "updated_time DATETIME DEFAULT CURRENT_TIMESTAMP)");

            // 迁移：老版本建的 giftpack_items 表缺少 NBT 相关列时自动补列
            // （CREATE TABLE IF NOT EXISTS 对已存在的表不生效，必须 ALTER TABLE）
            try {
                java.util.Set<String> cols = new java.util.HashSet<>();
                try (java.sql.ResultSet rs = st.executeQuery("PRAGMA table_info(giftpack_items)")) {
                    while (rs.next()) {
                        cols.add(rs.getString("name").toLowerCase());
                    }
                }
                String[][] needed = {
                        {"display_name", "TEXT"},
                        {"lore", "TEXT"},
                        {"nbt_data", "TEXT"},
                        {"nbt_version", "INTEGER DEFAULT 1"},
                        {"data_hash", "TEXT"},
                        {"created_time", "DATETIME DEFAULT CURRENT_TIMESTAMP"},
                        {"updated_time", "DATETIME DEFAULT CURRENT_TIMESTAMP"}
                };
                boolean migrated = false;
                for (String[] c : needed) {
                    if (!cols.contains(c[0])) {
                        st.executeUpdate("ALTER TABLE giftpack_items ADD COLUMN " + c[0] + " " + c[1]);
                        getLogger().info("已为 giftpack_items 表补充缺失列: " + c[0]);
                        migrated = true;
                    }
                }
                if (migrated) {
                    getLogger().info("旧版数据库结构迁移完成，原有物品数据保持不变");
                }
            } catch (Exception me) {
                getLogger().warning("数据库结构迁移失败: " + me.getMessage());
            }

            st.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }


    // 添加BukkitObjectInputStream和BukkitObjectOutputStream类
    class BukkitObjectInputStream extends ObjectInputStream {
        public BukkitObjectInputStream(InputStream input) throws IOException {
            super(input);
        }

        @Override
        protected ObjectStreamClass readClassDescriptor() throws IOException, ClassNotFoundException {
            ObjectStreamClass resultClassDescriptor = super.readClassDescriptor();
            if (resultClassDescriptor.getName().equals("org.bukkit.inventory.ItemStack")) {
                try {
                    resultClassDescriptor = ObjectStreamClass.lookup(Class.forName("org.bukkit.craftbukkit." +
                            Bukkit.getServer().getClass().getPackage().getName().split("\\.")[3] + ".inventory.CraftItemStack"));
                } catch (Exception e) {
                    throw new IOException("Failed to find CraftItemStack class", e);
                }
            }
            return resultClassDescriptor;
        }
    }

    class BukkitObjectOutputStream extends ObjectOutputStream {
        public BukkitObjectOutputStream(OutputStream output) throws IOException {
            super(output);
        }

        @Override
        protected void writeClassDescriptor(ObjectStreamClass desc) throws IOException {
            if (desc.getName().equals("org.bukkit.inventory.ItemStack")) {
                try {
                    desc = ObjectStreamClass.lookup(Class.forName("org.bukkit.craftbukkit." +
                            Bukkit.getServer().getClass().getPackage().getName().split("\\.")[3] + ".inventory.CraftItemStack"));
                } catch (Exception e) {
                    throw new IOException("Failed to find CraftItemStack class", e);
                }
            }
            super.writeClassDescriptor(desc);
        }
    }
    private boolean setupEconomy() {
        try {
            if (getServer().getPluginManager().getPlugin("Vault") == null) {
                getLogger().warning("未检测到Vault，金币奖励功能无法使用！");
                return false;
            }
            RegisteredServiceProvider<?> rsp = getServer().getServicesManager().getRegistration(Class.forName("net.milkbowl.vault.economy.Economy"));
            if (rsp == null) {
                getLogger().warning("Vault经济服务未找到！");
                return false;
            }
            Object econ = rsp.getProvider();
            this.economy = new VaultEconomy(econ);
            return true;
        } catch (Exception e) {
            getLogger().warning("Vault兼容失败: " + e.getMessage());
            return false;
        }
    }

    private void refreshPlayerData(Player p) {
        try {
            String uuid = p.getUniqueId().toString();
            long now = System.currentTimeMillis();
            PreparedStatement getps = conn.prepareStatement("SELECT * FROM player_giftpack WHERE uuid = ?");
            getps.setString(1, uuid);
            ResultSet rs = getps.executeQuery();
            boolean dayAdd = false;
            if (rs.next()) {
                long lastJoin = rs.getLong("first_join_time");
                int loginDays = rs.getInt("login_days");
                if (!isSameDay(lastJoin, now)) {
                    loginDays++;
                    dayAdd = true;
                }
                PreparedStatement up = conn.prepareStatement("UPDATE player_giftpack SET first_join_time=?, login_days=? WHERE uuid = ?");
                up.setLong(1, now);
                up.setInt(2, loginDays);
                up.setString(3, uuid);
                up.executeUpdate();
                up.close();
            } else {
                PreparedStatement ins = conn.prepareStatement("INSERT INTO player_giftpack (uuid, first_join_time, total_play_seconds, login_days, rewarded) VALUES (?, ?, ?, ?, ?)");
                ins.setString(1, uuid);
                ins.setLong(2, now);
                ins.setInt(3, 0);
                ins.setInt(4, 1);
                ins.setInt(5, 0);
                ins.executeUpdate();
                ins.close();
                dayAdd = true;
            }
            rs.close();
            getps.close();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        final Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> refreshPlayerData(p));
        sessionJoinTime.put(p.getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        final Player p = e.getPlayer();
        final UUID uid = p.getUniqueId();
        final long quit = System.currentTimeMillis();
        final Long join = sessionJoinTime.get(uid);
        if (join != null) {
            final long sess = (quit - join) / 1000L;
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> accumulatePlayTime(uid, sess));
            sessionJoinTime.remove(uid);
        }
    }

    private void accumulatePlayTime(UUID uid, long sessionSec) {
        try {
            PreparedStatement ps = conn.prepareStatement("UPDATE player_giftpack SET total_play_seconds = total_play_seconds + ? WHERE uuid = ?");
            ps.setLong(1, sessionSec);
            ps.setString(2, uid.toString());
            ps.executeUpdate();
            ps.close();
        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    private boolean isSameDay(long t1, long t2) {
        Calendar c1 = Calendar.getInstance();
        c1.setTimeInMillis(t1);
        Calendar c2 = Calendar.getInstance();
        c2.setTimeInMillis(t2);
        return (c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR)) && (c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        List<String> result = new ArrayList<>();
        // 主命令自动补全
        if (args.length == 1) {
            result.addAll(Arrays.asList("open", "reload", "help", "day", "set", "get"));
        }
        // /giftpack set [day/points/money]
        else if (args.length == 2 && "set".equalsIgnoreCase(args[0])) {
            result.addAll(Arrays.asList("day", "points", "money"));
        }
        // /giftpack set day 玩家名 补全玩家名（在线玩家）
        else if (args.length == 3 && "set".equalsIgnoreCase(args[0]) && "day".equalsIgnoreCase(args[1])) {
            for (Player online : Bukkit.getOnlinePlayers()) result.add(online.getName());
        }
        // /giftpack set day 玩家名 天数补全（建议1-30）
        else if (args.length == 4 && "set".equalsIgnoreCase(args[0]) && "day".equalsIgnoreCase(args[1])) {
            for (int i = 1; i <= 30; i++) result.add(String.valueOf(i));
            result.add("0"); // 允许重置
        }
        // /giftpack set points/money 礼包id变量或天数
        else if (args.length == 3 && "set".equalsIgnoreCase(args[0]) &&
                ("points".equalsIgnoreCase(args[1]) || "money".equalsIgnoreCase(args[1]))) {
            Map<Integer, Reward> rewards = parseRewardList();
            Set<String> ids = new HashSet<>();
            for (Map.Entry<Integer, Reward> entry : rewards.entrySet()) {
                result.add(String.valueOf(entry.getKey())); // 天数
                if (entry.getValue().id != null && !entry.getValue().id.trim().isEmpty()) {
                    if (!ids.contains(entry.getValue().id)) {
                        result.add(entry.getValue().id.trim());
                        ids.add(entry.getValue().id.trim());
                    }
                }
            }
        }
        // /giftpack get xxx 补全数字天数与礼包id
        else if (args.length == 2 && "get".equalsIgnoreCase(args[0])) {
            Map<Integer, Reward> rewards = parseRewardList();
            Set<String> ids = new HashSet<>();
            for (Map.Entry<Integer, Reward> entry : rewards.entrySet()) {
                result.add(String.valueOf(entry.getKey()));
                if (entry.getValue().id != null && !entry.getValue().id.trim().isEmpty()) {
                    if (!ids.contains(entry.getValue().id)) {
                        result.add(entry.getValue().id.trim());
                        ids.add(entry.getValue().id.trim());
                    }
                }
            }
        }
        // /giftpack get ... op/help 补全
        else if (args.length == 3 && "get".equalsIgnoreCase(args[0])) {
            result.add("op");
        }
        return result;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        // 处理控制台命令
        if (!(sender instanceof Player)) {
            if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
                sender.sendMessage("[GiftPack] 控制台命令帮助:");
                sender.sendMessage("/giftpack reload - 重载配置");
                sender.sendMessage("/giftpack set day <玩家名> <天数> - 设置玩家累计天数");
                sender.sendMessage("/giftpack set money <天数> - 设置礼包奖励类型为金币");
                sender.sendMessage("/giftpack set points <天数> - 设置礼包奖励类型为点券");
                sender.sendMessage("/giftpack get <天数> op - 以管理员身份发放礼包");
                return true;
            }

            if (args[0].equalsIgnoreCase("reload")) {
                loadYamlConfig();
                sender.sendMessage("[GiftPack] 礼包配置已重载");
                return true;
            }

            if (args.length >= 4 && args[0].equalsIgnoreCase("set") && args[1].equalsIgnoreCase("day")) {
                String playerName = args[2];
                int days;
                try {
                    days = Integer.parseInt(args[3]);
                    if (days < 0) throw new Exception();
                } catch (Exception ex) {
                    sender.sendMessage("[GiftPack] 天数参数错误，必须为大于等于0的整数");
                    return true;
                }

                Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                    try {
                        OfflinePlayer target = Bukkit.getOfflinePlayer(playerName);
                        if (target == null || !target.hasPlayedBefore()) {
                            sender.sendMessage("[GiftPack] 玩家名无效或未登录过服务器: " + playerName);
                            return;
                        }
                        String uuidStr = target.getUniqueId().toString();
                        PreparedStatement getps = conn.prepareStatement("SELECT * FROM player_giftpack WHERE uuid = ?");
                        getps.setString(1, uuidStr);
                        ResultSet rs = getps.executeQuery();
                        if (rs.next()) {
                            PreparedStatement ups;
                            if (days == 0) {
                                ups = conn.prepareStatement("UPDATE player_giftpack SET login_days = 0, rewarded = 0 WHERE uuid = ?");
                                ups.setString(1, uuidStr);
                            } else {
                                ups = conn.prepareStatement("UPDATE player_giftpack SET login_days = ? WHERE uuid = ?");
                                ups.setInt(1, days);
                                ups.setString(2, uuidStr);
                            }
                            ups.executeUpdate();
                            ups.close();
                            if (days == 0) {
                                sender.sendMessage("[GiftPack] 玩家" + playerName + "的累计登录天数已重置为0，所有奖励已重置！");
                            } else {
                                sender.sendMessage("[GiftPack] 玩家" + playerName + "的累计登录天数已被设置为: " + days);
                            }
                        } else {
                            PreparedStatement ins = conn.prepareStatement("INSERT INTO player_giftpack (uuid, first_join_time, total_play_seconds, login_days, rewarded) VALUES (?, ?, ?, ?, ?)");
                            ins.setString(1, uuidStr);
                            ins.setLong(2, System.currentTimeMillis());
                            ins.setInt(3, 0);
                            ins.setInt(4, days);
                            ins.setInt(5, 0);
                            ins.executeUpdate();
                            ins.close();
                            if (days == 0) {
                                sender.sendMessage("[GiftPack] 已为玩家" + playerName + "新建礼包数据并重置天数: 0，所有奖励已重置！");
                            } else {
                                sender.sendMessage("[GiftPack] 已为玩家" + playerName + "新建礼包数据并设置天数: " + days);
                            }
                        }
                        rs.close();
                        getps.close();
                    } catch (Exception e) {
                        sender.sendMessage("[GiftPack] 数据库操作失败: " + e.getMessage());
                    }
                });
                return true;
            }

            if (args.length >= 3 && args[0].equalsIgnoreCase("set") &&
                    (args[1].equalsIgnoreCase("money") || args[1].equalsIgnoreCase("points"))) {
                int dayId;
                try {
                    dayId = Integer.parseInt(args[2]);
                    if (dayId <= 0) throw new Exception();
                } catch (Exception e) {
                    sender.sendMessage("[GiftPack] 礼包天数字段必须为正整数");
                    return true;
                }

                String path = "rewards." + dayId + ".costType";
                if (args[1].equalsIgnoreCase("money")) {
                    config.set(path, "money");
                    try { config.save(configFile); } catch (Exception ex) { ex.printStackTrace(); }
                    sender.sendMessage("[GiftPack] 已将第" + dayId + "天礼包经济模式设为Money（金币）！");
                } else if (args[1].equalsIgnoreCase("points")) {
                    config.set(path, "points");
                    try { config.save(configFile); } catch (Exception ex) { ex.printStackTrace(); }
                    sender.sendMessage("[GiftPack] 已将第" + dayId + "天礼包经济模式设为points（点券）！");
                }
                loadYamlConfig();
                return true;
            }
            return false;
        }
        // 以下是原有的玩家命令处理代码（保持不变）
        Player p = (Player) sender;
        if (args.length == 0 || args[0].equalsIgnoreCase("open")) {
            if (p.hasPermission(mainPerm)) {
                openGui(p, 1);
                return true;
            } else {
                p.sendMessage(ChatColor.RED + "你没有权限访问新手礼包！");
                return true;
            }
        } else if (args.length == 1 && args[0].equalsIgnoreCase("get")) {// ------1. 新增分支：输入仅 /giftpack get 时，自动弹出帮助------
            p.sendMessage(ChatColor.YELLOW + "[GiftPack] 命令用法：");
            p.sendMessage(ChatColor.AQUA + "/giftpack get <礼包数字天数或礼包ID> 直接领取对应礼包（普通玩家受权限和每日限制）");
            p.sendMessage(ChatColor.AQUA + "/giftpack get <礼包数字天数或礼包ID> op 管理员可无条件且重复领取奖励！");
            p.sendMessage(ChatColor.AQUA + "/giftpack get 显示本帮助信息。");
            Map<Integer, Reward> rewards = parseRewardList();
            List<String> list = new ArrayList<>();
            for (Map.Entry<Integer, Reward> entry : rewards.entrySet()) {
                list.add(entry.getKey() + "：" + entry.getValue().desc);
            }
            p.sendMessage(ChatColor.YELLOW + "当前可用礼包: " + String.join(", ", list));
            return true;
        } else if (args.length >= 2 && args[0].equalsIgnoreCase("get")) {
            String rewardNameRaw = args[1]; // 礼包名
            boolean isOp = args.length >= 3 && "op".equalsIgnoreCase(args[2]);
            int rewardDay = -1;
            // 支持数字或描述关键词查找
            Map<Integer, Reward> rewards = parseRewardList();
            for (Map.Entry<Integer, Reward> entry : rewards.entrySet()) {
                if (String.valueOf(entry.getKey()).equalsIgnoreCase(rewardNameRaw)
                        || (entry.getValue().id != null && entry.getValue().id.equalsIgnoreCase(rewardNameRaw))) {
                    rewardDay = entry.getKey();
                    break;
                }
            }
            if (rewardDay == -1) {
                p.sendMessage(ChatColor.AQUA + "/giftpack get <数字天数或礼包id> 领取礼包（普通玩家受每日限制）");
                p.sendMessage(ChatColor.AQUA + "/giftpack get <数字天数或礼包id> op 管理员可无条件领取奖励！");
                return true;
            }
            // 普通权限验证
            if (!isOp && !p.hasPermission(mainPerm)) {
                p.sendMessage(ChatColor.RED + "你没有权限领取礼包!");
                return true;
            }
            // 调用 getRewardForDay
            getRewardForDay(p, rewardDay, isOp, isOp);
            return true;
        } else if (args[0].equalsIgnoreCase("get") && args.length >= 2){
            p.sendMessage(ChatColor.YELLOW + "[GiftPack] 命令用法：");
            p.sendMessage(ChatColor.AQUA + "/giftpack get <数字天数或礼包id> 领取礼包（普通玩家受每日限制）");
            p.sendMessage(ChatColor.AQUA + "/giftpack get <数字天数或礼包id> op 管理员可无条件领取奖励！");
            p.sendMessage(ChatColor.AQUA + "/giftpack get  显示本帮助信息。");
            Map<Integer, Reward> rewards = parseRewardList();
            p.sendMessage(ChatColor.YELLOW + "当前可用礼包: " + rewards.keySet());
            return true;
        } else if (args[0].equalsIgnoreCase("day")) {
            // 新增累计在线天数及礼包情况查询
            final Player fp = p; // 声明final变量
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                try {
                    final String uuidStr = fp.getUniqueId().toString();
                    PreparedStatement ps = conn.prepareStatement("SELECT * FROM player_giftpack WHERE uuid = ?");
                    ps.setString(1, uuidStr);
                    ResultSet rs = ps.executeQuery();
                    final int[] login_days = {0};
                    final int[] rewarded = {0};
                    if (rs.next()) {
                        login_days[0] = rs.getInt("login_days");
                        rewarded[0] = rs.getInt("rewarded");
                    }
                    rs.close();
                    ps.close();
                    // 查询奖励情况
                    final Map<Integer, Reward> rewards = parseRewardList();
                    final List<Integer> available = new ArrayList<>();
                    final List<Integer> notGot = new ArrayList<>();
                    for (int day : rewards.keySet()) {
                        if (login_days[0] >= day) {
                            if ((rewarded[0] & (1 << (day - 1))) == 0) notGot.add(day);
                            else available.add(day);
                        }
                    }
                    Bukkit.getScheduler().runTask(this, () -> {
                        fp.sendMessage(ChatColor.YELLOW + "-- 新手礼包信息 --");
                        fp.sendMessage(ChatColor.GREEN + "累计在线天数: " + login_days[0]);
                        if (notGot.isEmpty()) {
                            fp.sendMessage(ChatColor.AQUA + "所有可领取礼包均已领取! 🎉🎉🎉");
                        } else {
                            fp.sendMessage(ChatColor.GOLD + "还有未领取的新手礼包: " + notGot);
                            fp.sendMessage(ChatColor.YELLOW + "请输入 /giftpack open 可立即领取！");
                        }
                    });
                } catch (Exception ex) {
                    Bukkit.getScheduler().runTask(this, () -> {
                        fp.sendMessage(ChatColor.RED + "[GiftPack] 查询数据失败，请重试！");
                    });
                }
            });
            return true;
        } else if (args.length == 4 && args[0].equalsIgnoreCase("set") && args[1].equalsIgnoreCase("day")) {
            if (!p.hasPermission(adminPerm)) {
                p.sendMessage(ChatColor.RED + "你没有管理权限！仅管理员可操作。");
                return true;
            }
            String playerName = args[2];
            int days;
            try {
                days = Integer.parseInt(args[3]);
                if (days < 0) throw new Exception();
            } catch (Exception ex) {
                p.sendMessage(ChatColor.RED + "天数参数错误，必须为大于等于0的整数。例如: /giftpack set day 玩家名 天数");
                return true;
            }
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
                try {
                    OfflinePlayer target = Bukkit.getOfflinePlayer(playerName);
                    if (target == null) {
                        p.sendMessage(ChatColor.RED + "[GiftPack] 玩家名无效: " + playerName);
                        return;
                    }
                    String uuidStr = target.getUniqueId().toString();
                    PreparedStatement getps = conn.prepareStatement("SELECT * FROM player_giftpack WHERE uuid = ?");
                    getps.setString(1, uuidStr);
                    ResultSet rs = getps.executeQuery();
                    if (rs.next()) {
                        PreparedStatement ups;
                        if (days == 0) {
                            ups = conn.prepareStatement("UPDATE player_giftpack SET login_days = 0, rewarded = 0 WHERE uuid = ?");
                            ups.setString(1, uuidStr);
                        } else {
                            ups = conn.prepareStatement("UPDATE player_giftpack SET login_days = ? WHERE uuid = ?");
                            ups.setInt(1, days);
                            ups.setString(2, uuidStr);
                        }
                        ups.executeUpdate();
                        ups.close();
                        if (days == 0) {
                            p.sendMessage(ChatColor.GREEN + "[GiftPack] 玩家" + playerName + "的累计登录天数已重置为0，所有奖励已重置！");
                        } else {
                            p.sendMessage(ChatColor.GREEN + "[GiftPack] 玩家" + playerName + "的累计登录天数已被设置为: " + days);
                        }
                    } else {
                        PreparedStatement ins = conn.prepareStatement("INSERT INTO player_giftpack (uuid, first_join_time, total_play_seconds, login_days, rewarded) VALUES (?, ?, ?, ?, ?)");
                        ins.setString(1, uuidStr);
                        ins.setLong(2, System.currentTimeMillis());
                        ins.setInt(3, 0);
                        ins.setInt(4, days);
                        ins.setInt(5, 0);
                        ins.executeUpdate();
                        ins.close();
                        if (days == 0) {
                            p.sendMessage(ChatColor.GREEN + "[GiftPack] 已为玩家" + playerName + "新建礼包数据并重置天数: 0，所有奖励已重置！");
                        } else {
                            p.sendMessage(ChatColor.GREEN + "[GiftPack] 已为玩家" + playerName + "新建礼包数据并设置天数: " + days);
                        }
                    }
                    rs.close();
                    getps.close();
                } catch (Exception e) {
                    p.sendMessage(ChatColor.RED + "[GiftPack] 数据库操作失败: " + e.getMessage());
                }
            });
            return true;
        } else if (args.length >= 3 && args[0].equalsIgnoreCase("set")
                && (args[1].equalsIgnoreCase("money") || args[1].equalsIgnoreCase("points"))) {
            if (!p.hasPermission(adminPerm)) {
                p.sendMessage(ChatColor.RED + "你没有管理权限！仅管理员可操作。");
                return true;
            }
            int dayId;
            try {
                dayId = Integer.parseInt(args[2]);
                if (dayId <= 0) throw new Exception();
            } catch (Exception e) {
                p.sendMessage(ChatColor.RED + "礼包天数字段必须为正整数。例如: /giftpack set money 2");
                return true;
            }

            String path = "rewards." + dayId + ".costType";
            if (args[1].equalsIgnoreCase("money")) {
                config.set(path, "money");
                try { config.save(configFile); } catch (Exception ex) { ex.printStackTrace(); }
                p.sendMessage(ChatColor.GREEN + "已将第" + dayId + "天礼包经济模式设为Money（金币）！");
            } else if (args[1].equalsIgnoreCase("points")) {
                config.set(path, "points");
                try { config.save(configFile); } catch (Exception ex) { ex.printStackTrace(); }
                p.sendMessage(ChatColor.GREEN + "已将第" + dayId + "天礼包经济模式设为points（点券）！");
            }
            // 立即重载奖励配置以生效
            loadYamlConfig();
            return true;
        } else if (args[0].equalsIgnoreCase("set")) {
            sendHelp(p);
            //用法: /giftpack set day <玩家名> <天数>
            //例如: /giftpack set day Steve 5
            //将玩家Steve的已累计天数设为5 (设为0则重置奖励)
            return true;
        }else if (args[0].equalsIgnoreCase("help")) {
            sendHelp(p);
            return true;
        } else if (args[0].equalsIgnoreCase("reload")) {
            if (p.hasPermission(adminPerm)) {
                loadYamlConfig();
                p.sendMessage(ChatColor.GREEN + "[GiftPack] 礼包配置与奖励YML已重载");
            } else {
                p.sendMessage(ChatColor.RED + "你没有管理权限");
            }
            return true;
        }
        return false;
    }

    // 修改帮助信息，添加控制台命令说明
    private void sendHelp(Player p) {
        p.sendMessage(ChatColor.YELLOW + "-- 新手礼包系统指令帮助 --");
        p.sendMessage(ChatColor.AQUA + "/giftpack open 打开礼包界面");
        p.sendMessage(ChatColor.AQUA + "/giftpack reload [管理员] 重载礼包配置");
        p.sendMessage(ChatColor.AQUA + "/giftpack help 查看帮助文档");
        p.sendMessage(ChatColor.AQUA + "/giftpack day 查看当前累计在线天数及礼包领取情况");
        p.sendMessage(ChatColor.AQUA + "/giftpack set day <玩家名> <天数> [管理员] 设置指定玩家累计天数 (设为0同时重置奖励)");
        p.sendMessage(ChatColor.AQUA + "/giftpack set money <天数或礼包ID> [管理员] 设置礼包奖励类型为金币");
        p.sendMessage(ChatColor.AQUA + "/giftpack set points <天数或礼包ID> [管理员] 设置礼包奖励类型为points点券");
        p.sendMessage(ChatColor.AQUA + "/giftpack get <数字天数或礼包ID> 领取礼包（普通玩家受每日限制）");
        p.sendMessage(ChatColor.AQUA + "/giftpack get <数字天数或礼包ID> op 管理员可无条件领取奖励");

        // 新增控制台命令说明
        if (p.hasPermission(adminPerm)) {
            p.sendMessage(ChatColor.GREEN + "[控制台命令]");
            p.sendMessage(ChatColor.GREEN + "giftpack get <天数> op all - 向所有在线玩家发放礼包");
            p.sendMessage(ChatColor.GREEN + "giftpack get <天数> op <玩家名> - 向指定玩家发放礼包");
        }

        // 新增编辑功能说明
        if (p.hasPermission(adminPerm)) {
            p.sendMessage(ChatColor.GREEN + "[管理员编辑功能]");
            p.sendMessage(ChatColor.GREEN + "1. 在礼包界面右键奖励查看详情");
            p.sendMessage(ChatColor.GREEN + "2. 在详情界面点击编辑按钮");
            p.sendMessage(ChatColor.GREEN + "3. 直接拖入背包物品即可修改奖励");
        }
    }

    public class Reward {
        public int day;
        public String id;
        public String desc;
        // 移除配置相关的items字段，只保留数据库字段
        public double money;
        public String perm;
        public List<String> commands;
        public String costType;

        // 只保留从数据库加载的物品列表
        public List<ItemStack> itemStacks = new ArrayList<>();

        public Reward(int day, String id, String desc, double money,
                      String perm, List<String> commands, String costType) {
            this.day = day;
            this.id = id;
            this.desc = desc;
            this.money = money;
            this.perm = perm;
            this.commands = commands;
            this.costType = costType;
        }
    }

    public Map<Integer, Reward> parseRewardList() {
        Map<Integer, Reward> map = new HashMap<>();
        if (config == null) loadYamlConfig();

        if (config.contains("rewards")) {
            for (String k : config.getConfigurationSection("rewards").getKeys(false)) {
                int day = 0;
                try { day = Integer.parseInt(k); } catch (Exception ignore) { }
                if (day <= 0) continue;

                String id = config.getString("rewards." + k + ".id", String.valueOf(k));
                String desc = config.getString("rewards." + k + ".desc", "奖励");
                // 移除 items 列表的加载
                double money = config.getDouble("rewards." + k + ".money", 0);
                String perm = config.getString("rewards." + k + ".permission", "");
                List<String> commands = config.getStringList("rewards." + k + ".commands");
                String costType = config.getString("rewards." + k + ".costType", "money");

                // 移除 items 参数
                Reward reward = new Reward(day, id, desc, money, perm, commands, costType);

                // 从数据库加载实际物品数据
                loadEnhancedRewardItemsFromDB(reward);

                map.put(day, reward);
            }
        }
        return map;
    }

    /**
     * 修复版：加载奖励物品
     */
    private void loadEnhancedRewardItemsFromDB(Reward reward) {
        EnhancedNBTManager nbtManager = new EnhancedNBTManager(this);

        try {
            PreparedStatement ps = conn.prepareStatement(
                    "SELECT material, amount, nbt_data, nbt_version, display_name, lore FROM giftpack_items WHERE day = ? ORDER BY id");
            ps.setInt(1, reward.day);
            ResultSet rs = ps.executeQuery();

            int nbtLoaded = 0;
            int traditionalLoaded = 0;
            int failedItems = 0;

            while (rs.next()) {
                String nbtData = rs.getString("nbt_data");
                int nbtVersion = rs.getInt("nbt_version");

                ItemStack item = null;

                // 优先尝试NBT反序列化
                if (nbtData != null && nbtVersion == 2) {
                    try {
                        item = nbtManager.itemStackFromBase64(nbtData);
                        if (item != null && item.getType() != Material.AIR) {
                            reward.itemStacks.add(item);
                            nbtLoaded++;
                            continue;
                        }
                    } catch (Exception e) {
                        getLogger().warning("NBT反序列化失败，回退到传统加载: " + e.getMessage());
                    }
                }

                // 传统加载方式
                String materialStr = rs.getString("material");
                int amount = rs.getInt("amount");
                Material material = Material.matchMaterial(materialStr);

                if (material != null) {
                    item = new ItemStack(material, amount);

                    // 恢复显示信息
                    String displayName = rs.getString("display_name");
                    String loreStr = rs.getString("lore");

                    if (displayName != null || loreStr != null) {
                        ItemMeta meta = item.getItemMeta();
                        if (meta != null) {
                            if (displayName != null) {
                                meta.setDisplayName(ChatColor.translateAlternateColorCodes('&', displayName));
                            }
                            if (loreStr != null) {
                                List<String> lore = Arrays.asList(loreStr.split("\\|"));
                                List<String> coloredLore = new ArrayList<>();
                                for (String line : lore) {
                                    coloredLore.add(ChatColor.translateAlternateColorCodes('&', line));
                                }
                                meta.setLore(coloredLore);
                            }
                            item.setItemMeta(meta);
                        }
                    }

                    reward.itemStacks.add(item);
                    traditionalLoaded++;
                } else {
                    failedItems++;
                    getLogger().warning("物品材料无效: " + materialStr);
                }
            }

            rs.close();
            ps.close();

            getLogger().info("第" + reward.day + "天奖励加载完成: " + nbtLoaded + "个(NBT) + " +
                    traditionalLoaded + "个(传统) = " + (nbtLoaded + traditionalLoaded) + "个物品");

        } catch (Exception e) {
            getLogger().severe("加载第" + reward.day + "天物品失败: " + e.getMessage());
        }
    }

    private static final int REWARD_GRID_START = 2 * 9 + 2;
    private static final int REWARD_GRID_END = 5 * 9 + 8;
    private static final int GRID_WIDTH = 7;
    private static final int GRID_HEIGHT = 4;
    private static final int REWARD_PER_PAGE = GRID_WIDTH * GRID_HEIGHT;

    private void openGui(Player p, int page) {
        final GiftPack plugin = this;
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                // 记录玩家当前页数
                playerCurrentPage.put(p.getUniqueId(), page);
                Map<Integer, Reward> rewards = parseRewardList();
                PreparedStatement ps = conn.prepareStatement("SELECT * FROM player_giftpack WHERE uuid = ?");
                ps.setString(1, p.getUniqueId().toString());
                ResultSet rs = ps.executeQuery();
                int total_seconds = 0, login_days = 0, rewarded = 0;
                if (rs.next()) {
                    Long joinTime = sessionJoinTime.get(p.getUniqueId());
                    int realTime = rs.getInt("total_play_seconds");
                    if (joinTime != null) {
                        long now = System.currentTimeMillis();
                        long session = (now - joinTime) / 1000L;
                        realTime += session > 0 ? session : 0;
                    }
                    total_seconds = realTime;
                    login_days = rs.getInt("login_days");
                    rewarded = rs.getInt("rewarded");
                }
                rs.close();
                ps.close();

                final int f_total_seconds = total_seconds;
                final int f_login_days = login_days;
                final int f_rewarded = rewarded;
                final int maxDay = rewards.keySet().stream().max(Integer::compareTo).orElse(0);
                final int totalPages = (int) Math.ceil((double) maxDay / (REWARD_SLOTS_PER_ROW * MAX_ROWS));
                final int pageNow = Math.max(1, Math.min(page, totalPages));

                Bukkit.getScheduler().runTask(plugin, () -> {
                    Inventory inv = Bukkit.createInventory(null, 9 * 6, ChatColor.GOLD + "新手累计登录奖励 - 第" + pageNow + "/" + totalPages + "页");

                    // 设置边框
                    ItemStack border = new ItemStack(Material.GRAY_STAINED_GLASS_PANE, 1);
                    ItemMeta bm = border.getItemMeta();
                    bm.setDisplayName(ChatColor.DARK_GRAY + "——");
                    border.setItemMeta(bm);
                    for (int r = 0; r < 6; r++) {
                        for (int c = 0; c < 9; c++) {
                            if (r == 0 || r == 5 || c == 0 || c == 8) {
                                inv.setItem(r * 9 + c, border);
                            }
                        }
                    }

                    // 设置功能按钮
                    ItemStack dayBtn = makeButton(Material.CLOCK, ChatColor.AQUA + "累计登录天数",
                            Arrays.asList(ChatColor.GRAY + "登录天数: " + f_login_days));
                    inv.setItem(9 * 5 + 4, dayBtn); // 底部中间位置

                    inv.setItem(0, makeButton(Material.BOOK, ChatColor.YELLOW + "帮助",
                            Arrays.asList("§7鼠标右键: 查看奖励说明")));
                    inv.setItem(8, makeButton(Material.REDSTONE, ChatColor.RED + "刷新",
                            Arrays.asList("§7点我刷新界面")));

                    // 计算当前页的礼包范围
                    int startDay = (pageNow - 1) * (REWARD_SLOTS_PER_ROW * MAX_ROWS) + 1;
                    int endDay = Math.min(startDay + (REWARD_SLOTS_PER_ROW * MAX_ROWS) - 1, maxDay);

                    int count = 0;
                    for (int day = startDay; day <= endDay; day++) {
                        Reward rew = rewards.get(day);
                        if (rew == null) continue;

                        boolean got = (f_rewarded & (1 << (day - 1))) != 0;
                        boolean avail = f_login_days >= day;
                        boolean rightPerm = rew.perm == null || rew.perm.isEmpty() || p.hasPermission(rew.perm);

                        Material rewardIconMaterial;
                        String title;
                        List<String> rewardLore = new ArrayList<>();

                        if (got) {
                            rewardIconMaterial = Material.EMERALD_BLOCK;
                            title = ChatColor.GREEN + "已领取: 第" + day + "天";
                            rewardLore.add(ChatColor.GREEN + "✓ 已领取该奖励");
                        } else if (avail && rightPerm) {
                            rewardIconMaterial = Material.CHEST;
                            title = ChatColor.GOLD + "可领取: 第" + day + "天";
                            rewardLore.add(ChatColor.YELLOW + rew.desc);
                            rewardLore.add(ChatColor.GRAY + "左键领取，右键查看详情");
                        } else {
                            rewardIconMaterial = Material.BARRIER;
                            title = ChatColor.GRAY + "未达成: 第" + day + "天";
                            if (!avail) {
                                rewardLore.add(ChatColor.RED + "需要累计登录 " + day + " 天");
                                rewardLore.add(ChatColor.GRAY + "当前天数: " + f_login_days + " 天");
                            }
                        }

                        if (!rightPerm) {
                            rewardLore.add(ChatColor.RED + "需要权限: " + rew.perm);
                        }

                        // 计算礼包按钮位置 - 根据新布局调整
                        int row = count / REWARD_SLOTS_PER_ROW;
                        int col = count % REWARD_SLOTS_PER_ROW;

                        // 如果超过行容量，换到下一行
                        if (row >= MAX_ROWS) {
                            continue;
                        }

                        int slotRow = REWARD_GRID_START_ROW + row;
                        int slotCol = REWARD_GRID_START_COL + col;
                        int slot = slotRow * 9 + slotCol;

                        // 确保槽位在有效范围内
                        if (slot >= 0 && slot < 54) {
                            ItemStack button = makeButton(rewardIconMaterial, title, rewardLore);
                            inv.setItem(slot, button);
                        }

                        count++;
                    }

                    // 翻页按钮
                    if (pageNow > 1) {
                        inv.setItem(45, makeButton(Material.ARROW, ChatColor.YELLOW + "上一页",
                                Arrays.asList("§7前往上一页")));
                    }
                    if (pageNow < totalPages) {
                        inv.setItem(53, makeButton(Material.ARROW, ChatColor.YELLOW + "下一页",
                                Arrays.asList("§7前往下一页")));
                    }

                    p.openInventory(inv);
                });
            } catch (Exception ex) {
                ex.printStackTrace();
            }
        });
    }

    // 打开奖励详情界面
    // 修复礼包详情界面显示命令介绍
    private void openRewardDetailGui(Player p, int day, int page) {
        Map<Integer, Reward> rewards = parseRewardList();
        Reward reward = rewards.get(day);
        if (reward == null) {
            p.sendMessage(ChatColor.RED + "该天礼包奖励不存在!");
            return;
        }

        // 记录当前详情页
        detailPageMap.put(p.getUniqueId(), page);

        Inventory detailInv = Bukkit.createInventory(null, 9 * 6, ChatColor.GOLD + "第" + day + "天奖励详情 - 第" + page + "页");

        // 设置边框
        ItemStack border = new ItemStack(Material.GRAY_STAINED_GLASS_PANE, 1);
        ItemMeta bm = border.getItemMeta();
        bm.setDisplayName(ChatColor.DARK_GRAY + "——");
        border.setItemMeta(bm);
        for (int i = 0; i < 54; i++) {
            if (i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8) {
                detailInv.setItem(i, border);
            }
        }

        // 返回按钮 - 移动到槽位（左下角）
        ItemStack backButton = makeButton(Material.ARROW, ChatColor.YELLOW + "返回主界面",
                Arrays.asList("§7点击返回礼包主界面", "§7返回第 " + page + " 页"));
        detailInv.setItem(51, backButton);

        // 编辑按钮（管理员权限）- 移动到槽位47（左中）
        if (p.hasPermission(adminPerm)) {
            ItemStack editButton = makeButton(Material.ANVIL, ChatColor.GREEN + "编辑奖励",
                    Arrays.asList("§7点击编辑此奖励内容", "§7可以添加/修改物品奖励"));
            detailInv.setItem(47, editButton);
        }

        // 礼包标题
        ItemStack titleItem = makeButton(Material.PAPER, ChatColor.AQUA + "第" + day + "天奖励",
                Arrays.asList(ChatColor.GRAY + reward.desc));
        detailInv.setItem(4, titleItem);

        // 分页显示物品
        int itemsPerPage = 21; // 3行 × 7列
        int totalItems = reward.itemStacks != null ? reward.itemStacks.size() : 0;
        int totalPages = (int) Math.ceil((double) totalItems / itemsPerPage);
        int currentPage = Math.max(1, Math.min(page, totalPages));
        int startIndex = (currentPage - 1) * itemsPerPage;
        int endIndex = Math.min(startIndex + itemsPerPage, totalItems);

        // 显示物品奖励 - 修复后的布局
        if (reward.itemStacks != null && totalItems > 0) {
            // 物品标题
            ItemStack itemsTitle = makeButton(Material.CHEST, ChatColor.GREEN + "物品奖励",
                    Arrays.asList(ChatColor.GRAY + "共 " + totalItems + " 种物品",
                            ChatColor.GRAY + "第 " + currentPage + "/" + totalPages + " 页"));
            detailInv.setItem(10, itemsTitle);

            // 显示当前页的物品
            int itemsDisplayed = 0;

            for (int i = startIndex; i < endIndex && itemsDisplayed < itemsPerPage; i++) {
                ItemStack item = reward.itemStacks.get(i);
                if (item != null) {
                    // 计算行列位置
                    int row = itemsDisplayed / 7; // 0-2行
                    int col = itemsDisplayed % 7; // 0-6列

                    // 计算槽位：第2-4行(1-3)，第2-8列(1-7)
                    int slot = (1 + row) * 9 + (1 + col);

                    if (slot < 35) { // 确保在第4行以内
                        detailInv.setItem(slot, item.clone());
                        itemsDisplayed++;
                    }
                }
            }

            // 翻页按钮 - 移动到槽位51（右中）和53（右下角）
            if (currentPage > 1) {
                ItemStack prevButton = makeButton(Material.ARROW, ChatColor.YELLOW + "上一页",
                        Arrays.asList("§7查看前21个物品"));
                detailInv.setItem(45, prevButton);
            }

            if (currentPage < totalPages) {
                ItemStack nextButton = makeButton(Material.ARROW, ChatColor.YELLOW + "下一页",
                        Arrays.asList("§7查看后" + itemsPerPage + "个物品"));
                detailInv.setItem(53, nextButton);
            }
        }

        // 显示金钱奖励（固定位置）
        if (reward.money > 0) {
            String moneyType = "money".equalsIgnoreCase(reward.costType) ? "金币" : "点券";
            Material moneyIcon = "money".equalsIgnoreCase(reward.costType) ? Material.GOLD_INGOT : Material.EMERALD;

            List<String> moneyLore = new ArrayList<>();
            moneyLore.add(ChatColor.GRAY + "数量: " + reward.money);
            moneyLore.add(ChatColor.GRAY + "类型: " + moneyType);

            ItemStack moneyItem = makeButton(moneyIcon, ChatColor.GOLD + moneyType + "奖励", moneyLore);
            detailInv.setItem(37, moneyItem); // 固定位置
        }

        // 修复：显示命令奖励（固定位置）- 添加详细命令列表
        if (reward.commands != null && !reward.commands.isEmpty()) {
            List<String> commandsLore = new ArrayList<>();
            commandsLore.add(ChatColor.GRAY + "共 " + reward.commands.size() + " 条命令");
            commandsLore.add("");

            // 显示前3条命令作为预览
            for (int i = 0; i < Math.min(3, reward.commands.size()); i++) {
                String cmd = reward.commands.get(i);
                if (cmd.length() > 20) {
                    cmd = cmd.substring(0, 17) + "...";
                }
                commandsLore.add(ChatColor.GRAY + "• " + cmd.replace("%player%", "{玩家}"));
            }

            if (reward.commands.size() > 3) {
                commandsLore.add(ChatColor.GRAY + "... 还有 " + (reward.commands.size() - 3) + " 条命令");
            }

            commandsLore.add("");
            commandsLore.add(ChatColor.YELLOW + "点击查看完整命令列表");

            ItemStack commandsTitle = makeButton(Material.COMMAND_BLOCK, ChatColor.BLUE + "命令奖励", commandsLore);
            detailInv.setItem(39, commandsTitle); // 固定位置
        }

        // 权限要求显示（固定位置）
        if (reward.perm != null && !reward.perm.trim().isEmpty()) {
            ItemStack permItem = makeButton(Material.BOOK, ChatColor.RED + "权限要求",
                    Arrays.asList(ChatColor.GRAY + reward.perm));
            detailInv.setItem(43, permItem); // 固定位置
        }

        // 页码显示
        ItemStack pageInfo = makeButton(Material.BOOK, ChatColor.WHITE + "第" + currentPage + "/" + totalPages + "页",
                Arrays.asList(ChatColor.GRAY + "物品 " + (totalItems > 0 ? (startIndex + 1) + "-" + endIndex : "0") + "/" + totalItems));
        detailInv.setItem(49, pageInfo);

        p.openInventory(detailInv);
    }

    private int getCurrentPageFromTitle(String title) {
        try {
            int idx = title.indexOf("第");
            int idx2 = title.indexOf("/");
            if (idx >= 0 && idx2 > idx) {
                String pstr = title.substring(idx + 1, idx2).replaceAll("[^0-9]", "{}");
                return Integer.parseInt(pstr);
            }
        } catch (Exception ignore) {
        }
        return 1;
    }

    private ItemStack makeButton(Material mat, String title, List<String> lore) {
        ItemStack is = new ItemStack(mat, 1);
        ItemMeta im = is.getItemMeta();
        im.setDisplayName(title);
        im.setLore(lore);
        is.setItemMeta(im);
        return is;
    }

    // 在类开头添加常量
    private static final int EDIT_GRID_START_ROW = 1;
    private static final int EDIT_GRID_MAX_ROWS = 3;
    private static final int EDIT_SLOTS_PER_ROW = 7;

    // 添加编辑相关的方法
    private void openRewardEditGui(Player p, int day, int page) {
        getLogger().info("正在打开第" + day + "天奖励编辑界面...");

        Map<Integer, Reward> rewards = parseRewardList();
        getLogger().info("当前配置中的奖励天数: " + rewards.keySet());

        Reward reward = rewards.get(day);
        if (reward == null) {
            p.sendMessage(ChatColor.RED + "第" + day + "天礼包奖励不存在!");
            getLogger().warning("第" + day + "天奖励不存在，配置中只有: " + rewards.keySet());
            return;
        }

        getLogger().info("成功找到第" + day + "天奖励: " + reward.desc);

        // 记录当前编辑页
        detailPageMap.put(p.getUniqueId(), page);

        // 创建编辑界面
        Inventory editInv = Bukkit.createInventory(null, 9 * 6, ChatColor.GOLD + "编辑第" + day + "天奖励 - 第" + page + "页");

        // 设置边框
        ItemStack border = new ItemStack(Material.GRAY_STAINED_GLASS_PANE, 1);
        ItemMeta bm = border.getItemMeta();
        bm.setDisplayName(" ");
        border.setItemMeta(bm);

        for (int i = 0; i < 54; i++) {
            if (i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8) {
                editInv.setItem(i, border);
            }
        }

        // 返回按钮 - 槽位45（左下角）
        ItemStack backButton = makeButton(Material.ARROW, ChatColor.YELLOW + "返回详情界面",
                Arrays.asList("§7点击返回奖励详情界面"));
        editInv.setItem(45, backButton);

        // 保存按钮 - 槽位49（底部中间）
        ItemStack saveButton = makeButton(Material.LIME_DYE, ChatColor.GREEN + "保存修改",
                Arrays.asList("§7点击保存所有修改", "§c注意：这会覆盖原有奖励配置！"));
        editInv.setItem(49, saveButton);

        // 清空按钮 - 槽位53（右下角）
        ItemStack clearButton = makeButton(Material.RED_DYE, ChatColor.RED + "清空物品",
                Arrays.asList("§7清空当前页所有物品"));
        editInv.setItem(53, clearButton);

        // === 新增：金币/点券奖励类型切换按钮 ===
        String currentCostType = reward.costType != null ? reward.costType : "money";
        String costTypeDisplay = "money".equalsIgnoreCase(currentCostType) ? "金币" : "点券";
        Material costTypeIcon = "money".equalsIgnoreCase(currentCostType) ? Material.GOLD_INGOT : Material.EMERALD;

        List<String> costTypeLore = new ArrayList<>();
        costTypeLore.add(ChatColor.GRAY + "当前类型: " + costTypeDisplay);
        costTypeLore.add(ChatColor.GRAY + "奖励金额: " + reward.money);
        costTypeLore.add("");
        costTypeLore.add(ChatColor.YELLOW + "左键点击: 切换金币/点券类型");
        costTypeLore.add(ChatColor.YELLOW + "右键点击: 设置奖励金额");
        costTypeLore.add("");
        costTypeLore.add(ChatColor.GRAY + "金币: 使用Vault经济系统");
        costTypeLore.add(ChatColor.GRAY + "点券: 使用Points点券系统");

        ItemStack costTypeButton = makeButton(costTypeIcon, ChatColor.GOLD + "经济奖励类型", costTypeLore);
        editInv.setItem(37, costTypeButton);

        // === 新增：命令编辑按钮 ===
        int commandCount = reward.commands != null ? reward.commands.size() : 0;
        List<String> commandLore = new ArrayList<>();
        commandLore.add(ChatColor.GRAY + "当前命令数: " + commandCount + " 条");
        commandLore.add("");

        // 显示前3条命令预览
        if (reward.commands != null && !reward.commands.isEmpty()) {
            commandLore.add(ChatColor.YELLOW + "命令预览:");
            for (int i = 0; i < Math.min(3, reward.commands.size()); i++) {
                String cmd = reward.commands.get(i);
                if (cmd.length() > 20) {
                    cmd = cmd.substring(0, 17) + "...";
                }
                commandLore.add(ChatColor.GRAY + "• " + cmd.replace("%player%", "{玩家}"));
            }
            if (reward.commands.size() > 3) {
                commandLore.add(ChatColor.GRAY + "... 还有 " + (reward.commands.size() - 3) + " 条");
            }
            commandLore.add("");
        }

        commandLore.add(ChatColor.YELLOW + "点击编辑命令奖励");
        commandLore.add(ChatColor.GRAY + "支持多条命令执行");

        ItemStack commandButton = makeButton(Material.COMMAND_BLOCK, ChatColor.DARK_PURPLE + "命令奖励", commandLore);
        editInv.setItem(39, commandButton); // 右侧功能区域

        // 显示当前奖励信息 - 槽位4（顶部中间）
        ItemStack infoItem = makeButton(Material.BOOK, ChatColor.AQUA + "第" + day + "天奖励编辑",
                Arrays.asList(ChatColor.GRAY + "当前描述: " + reward.desc,
                        ChatColor.GRAY + "金币/点券: " + reward.money + " (" + costTypeDisplay + ")",
                        ChatColor.GRAY + "权限: " + (reward.perm.isEmpty() ? "无" : reward.perm),
                        ChatColor.GRAY + "命令数: " + commandCount + " 条",
                        "",
                        ChatColor.YELLOW + "编辑说明:",
                        ChatColor.GRAY + "1. 将背包物品拖入下方格子添加物品奖励",
                        ChatColor.GRAY + "2. 点击经济类型按钮切换金币/点券",
                        ChatColor.GRAY + "3. 点击命令按钮编辑命令奖励",
                        ChatColor.GRAY + "4. 点击保存后立即生效"));
        editInv.setItem(4, infoItem);

        // 分页显示物品
        int itemsPerPage = 21; // 3行 × 7列
        int totalItems = reward.itemStacks != null ? reward.itemStacks.size() : 0;
        int totalPages = (int) Math.ceil((double) totalItems / itemsPerPage);
        int currentPage = Math.max(1, Math.min(page, totalPages == 0 ? 1 : totalPages));
        int startIndex = (currentPage - 1) * itemsPerPage;
        int endIndex = Math.min(startIndex + itemsPerPage, totalItems);

        // 显示页码信息
        ItemStack pageInfo = makeButton(Material.PAPER, ChatColor.WHITE + "第" + currentPage + "/" + (totalPages == 0 ? 1 : totalPages) + "页",
                Arrays.asList(ChatColor.GRAY + "物品 " + (totalItems > 0 ? (startIndex + 1) + "-" + endIndex : "0") + "/" + totalItems,
                        ChatColor.GRAY + "每页最多显示21个物品"));
        editInv.setItem(40, pageInfo);

        // 显示当前页的物品奖励
        if (reward.itemStacks != null && totalItems > 0) {
            int itemsDisplayed = 0;

            for (int i = startIndex; i < endIndex && itemsDisplayed < itemsPerPage; i++) {
                ItemStack item = reward.itemStacks.get(i);
                if (item != null && item.getType() != Material.AIR) {
                    // 计算行列位置
                    int row = itemsDisplayed / 7; // 0-2行
                    int col = itemsDisplayed % 7; // 0-6列

                    // 计算槽位：第2-4行(1-3)，第2-8列(1-7)
                    int slot = (1 + row) * 9 + (1 + col);

                    // 确保槽位在有效范围内
                    if (slot >= 10 && slot < 43) {
                        editInv.setItem(slot, item.clone());
                        itemsDisplayed++;
                        getLogger().info("在槽位 " + slot + " 显示物品: " + item.getType() + " x" + item.getAmount());
                    } else {
                        getLogger().warning("槽位 " + slot + " 超出有效范围，跳过显示");
                    }
                }
            }

            getLogger().info("成功显示 " + itemsDisplayed + " 个物品");
        }

        // 翻页按钮
        if (currentPage > 1) {
            ItemStack prevButton = makeButton(Material.ARROW, ChatColor.YELLOW + "上一页",
                    Arrays.asList("§7查看前" + itemsPerPage + "个物品"));
            editInv.setItem(46, prevButton); // 修改槽位避免冲突
        }

        if (currentPage < totalPages) {
            ItemStack nextButton = makeButton(Material.ARROW, ChatColor.YELLOW + "下一页",
                    Arrays.asList("§7查看后" + itemsPerPage + "个物品"));
            editInv.setItem(52, nextButton); // 修改槽位避免冲突
        }

        p.openInventory(editInv);
        getLogger().info("第" + day + "天奖励编辑界面已成功打开，第" + currentPage + "/" + totalPages + "页");
    }

    // 重载方法，默认打开第一页
    private void openRewardEditGui(Player p, int day) {
        openRewardEditGui(p, day, 1);
    }

    // 在setupCommandEditSession方法中添加page参数
    private void setupCommandEditSession(Player p, int day, int page) {
        // 先发送当前命令状态
        List<String> currentCommands = config.getStringList("rewards." + day + ".commands");
        p.sendMessage(ChatColor.YELLOW + "当前已有 " + currentCommands.size() + " 条命令");

        Listener commandListener = new Listener() {
            @EventHandler
            public void onAsyncPlayerChat(AsyncPlayerChatEvent e) {
                if (!e.getPlayer().equals(p)) return;

                e.setCancelled(true);
                String message = e.getMessage().trim();

                Bukkit.getScheduler().runTask(GiftPack.this, () -> {
                    handleCommandEditInput(p, day, page, message);
                });
            }
        };

        Bukkit.getPluginManager().registerEvents(commandListener, this);
        chatListeners.put(p.getUniqueId(), commandListener);
    }

    private void handleCommandEditInput(Player p, int day, int page, String input) {
        try {
            if (input.equalsIgnoreCase("done")) {
                List<String> commands = config.getStringList("rewards." + day + ".commands");
                p.sendMessage(ChatColor.GREEN + "命令编辑完成！当前共有 " + commands.size() + " 条命令");

                // 修复：正确移除聊天监听器
                removeChatListener(p);
                openRewardEditGui(p, day, page);
                return;
            }

            if (input.equalsIgnoreCase("clear")) {
                config.set("rewards." + day + ".commands", new ArrayList<String>());
                config.save(configFile);
                loadYamlConfig();
                p.sendMessage(ChatColor.GREEN + "已清空所有命令！");
                p.sendMessage(ChatColor.YELLOW + "请继续输入新命令，或输入 'done' 完成编辑");
                return;
            }

            if (input.equalsIgnoreCase("list")) {
                List<String> commands = config.getStringList("rewards." + day + ".commands");
                p.sendMessage(ChatColor.YELLOW + "=== 第" + day + "天命令列表（共" + commands.size() + "条）===");
                if (commands.isEmpty()) {
                    p.sendMessage(ChatColor.GRAY + "暂无命令");
                } else {
                    for (int i = 0; i < commands.size(); i++) {
                        p.sendMessage(ChatColor.GRAY + "" + (i + 1) + ". " + ChatColor.WHITE + commands.get(i).replace("%player%", p.getName()));
                    }
                }
                p.sendMessage(ChatColor.YELLOW + "输入 'done' 完成编辑，或继续添加命令");
                return;
            }

            // 添加新命令
            List<String> commands = new ArrayList<>(config.getStringList("rewards." + day + ".commands"));
            commands.add(input);
            config.set("rewards." + day + ".commands", commands);
            config.save(configFile);
            loadYamlConfig();

            p.sendMessage(ChatColor.GREEN + "✓ 已添加第 " + (commands.size()) + " 条命令");
            p.sendMessage(ChatColor.GRAY + "命令内容: " + input.replace("%player%", p.getName()));
            p.sendMessage(ChatColor.YELLOW + "继续输入下一条命令，或输入 'done' 完成编辑");

        } catch (Exception e) {
            p.sendMessage(ChatColor.RED + "命令编辑失败: " + e.getMessage());
            p.sendMessage(ChatColor.YELLOW + "请重新输入命令或输入 'done' 退出编辑");
        }
    }

    // 保存编辑的奖励
    /**
     * 增强版物品保存 - 确保NBT数据完整性
     */
    private void saveEnhancedRewardEdit(Player p, int day, ItemStack[] editItems) {
        EnhancedNBTManager nbtManager = new EnhancedNBTManager(this);

        try {
            // 清空旧数据
            PreparedStatement deletePs = conn.prepareStatement("DELETE FROM giftpack_items WHERE day = ?");
            deletePs.setInt(1, day);
            deletePs.executeUpdate();
            deletePs.close();

            // 准备插入语句
            PreparedStatement insertPs = conn.prepareStatement(
                    "INSERT INTO giftpack_items (day, material, amount, display_name, lore, nbt_data, nbt_version, data_hash) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?)");

            int savedCount = 0;
            int nbtItems = 0;
            int basicItems = 0;

            for (ItemStack item : editItems) {
                if (item != null && item.getType() != Material.AIR) {
                    // 提取完整NBT数据
                    String nbtData = nbtManager.itemStackToBase64(item);
                    boolean hasValidNBT = nbtManager.validateNBTData(nbtData);

                    // 设置基础信息
                    insertPs.setInt(1, day);
                    insertPs.setString(2, item.getType().name());
                    insertPs.setInt(3, item.getAmount());

                    // 提取显示信息（用于回退）
                    String displayName = null;
                    String lore = null;

                    if (item.hasItemMeta()) {
                        ItemMeta meta = item.getItemMeta();
                        if (meta.hasDisplayName()) {
                            displayName = meta.getDisplayName();
                        }
                        if (meta.hasLore()) {
                            lore = String.join("|", meta.getLore());
                        }
                    }

                    insertPs.setString(4, displayName);
                    insertPs.setString(5, lore);

                    if (hasValidNBT) {
                        insertPs.setString(6, nbtData);
                        insertPs.setInt(7, 2); // NBT版本2
                        nbtItems++;
                    } else {
                        insertPs.setString(6, null);
                        insertPs.setInt(7, 1); // 基础版本
                        basicItems++;
                    }

                    // 数据完整性校验
                    insertPs.setString(8, generateDataHash(item));

                    insertPs.addBatch();
                    savedCount++;
                }
            }

            if (savedCount > 0) {
                insertPs.executeBatch();
                p.sendMessage(ChatColor.GREEN + "✓ 成功保存 " + savedCount + " 个物品");
                p.sendMessage(ChatColor.GRAY + "包含: " + nbtItems + "个完整NBT物品 + " +
                        basicItems + "个基础物品");
            }

            insertPs.close();

        } catch (Exception e) {
            p.sendMessage(ChatColor.RED + "保存失败: " + e.getMessage());
            getLogger().severe("保存物品数据失败: " + e.getMessage());
        }
    }
    /**
     * 处理经济类型切换（左键点击）
     */
    private void handleEconomyTypeToggle(Player p, int day, int currentPage, Reward reward) {
        // 切换经济类型
        String newCostType = "money".equalsIgnoreCase(reward.costType) ? "points" : "money";
        String path = "rewards." + day + ".costType";
        config.set(path, newCostType);

        try {
            config.save(configFile);
            loadYamlConfig(); // 重新加载配置

            String typeDisplay = "money".equalsIgnoreCase(newCostType) ? "金币" : "点券";
            p.sendMessage(ChatColor.GREEN + "已切换为" + typeDisplay + "奖励类型！");

            // 重新打开编辑界面
            openRewardEditGui(p, day, currentPage);

        } catch (Exception ex) {
            p.sendMessage(ChatColor.RED + "切换失败: " + ex.getMessage());
        }
    }
    /**
     * 处理经济金额输入（右键点击）
     */
    private void handleEconomyAmountInput(Player p, int day, int currentPage, Reward reward) {
        p.closeInventory();

        // 设置聊天监听器
        setupEconomyAmountChatListener(p, day, currentPage, reward);

        // 发送输入提示
        String currentType = "money".equalsIgnoreCase(reward.costType) ? "金币" : "点券";
        p.sendMessage(ChatColor.YELLOW + "════════════════════════════");
        p.sendMessage(ChatColor.GREEN + "请输入" + currentType + "奖励金额:");
        p.sendMessage(ChatColor.GRAY + "当前金额: " + reward.money);
        p.sendMessage(ChatColor.GRAY + "支持小数，最大: 100万");
        p.sendMessage(ChatColor.GRAY + "输入 0 表示无金钱奖励");
        p.sendMessage(ChatColor.YELLOW + "════════════════════════════");
    }

    /**
     * 设置金额输入的聊天监听器
     */
    private void setupEconomyAmountChatListener(Player p, int day, int currentPage, Reward reward) {
        // 移除可能存在的旧监听器
        removeChatListener(p);

        Listener chatListener = new Listener() {
            @EventHandler
            public void onAsyncPlayerChat(AsyncPlayerChatEvent event) {
                if (!event.getPlayer().equals(p)) return;

                event.setCancelled(true);
                String input = event.getMessage().trim();

                Bukkit.getScheduler().runTask(GiftPack.this, () -> {
                    handleEconomyAmountInput(p, day, currentPage, reward, input);
                });
            }
        };

        Bukkit.getPluginManager().registerEvents(chatListener, this);
        chatListeners.put(p.getUniqueId(), chatListener);
    }

    /**
     * 处理金额输入
     */
    private void handleEconomyAmountInput(Player p, int day, int currentPage, Reward reward, String input) {
        try {
            // 验证输入
            if (input == null || input.trim().isEmpty()) {
                p.sendMessage(ChatColor.RED + "输入不能为空，请重新输入金额:");
                return;
            }

            double amount;
            try {
                amount = Double.parseDouble(input);
                if (amount < 0 || amount > 1000000) {
                    p.sendMessage(ChatColor.RED + "金额必须在 0-1000000 之间，请重新输入:");
                    return;
                }
            } catch (NumberFormatException e) {
                p.sendMessage(ChatColor.RED + "金额格式错误，请输入有效的数字:");
                return;
            }

            // 保存到配置
            String amountPath = "rewards." + day + ".money";
            config.set(amountPath, amount);
            config.save(configFile);
            loadYamlConfig();

            String typeDisplay = "money".equalsIgnoreCase(reward.costType) ? "金币" : "点券";
            p.sendMessage(ChatColor.GREEN + typeDisplay + "奖励金额已设置为: " + amount);

            // 清理资源
            removeChatListener(p);

            // 重新打开编辑界面
            Bukkit.getScheduler().runTaskLater(this, () -> {
                openRewardEditGui(p, day, currentPage);
            }, 2L);

        } catch (Exception e) {
            p.sendMessage(ChatColor.RED + "保存金额失败: " + e.getMessage());
            // 出错时重新提示输入
            p.sendMessage(ChatColor.YELLOW + "请重新输入金额:");
        }
    }

    /**
     * 移除玩家的聊天监听器
     */
    private void removeChatListener(Player p) {
        Listener listener = chatListeners.remove(p.getUniqueId());
        if (listener != null) {
            HandlerList.unregisterAll(listener);
        }
    }

    /**
     * 修复版：保存奖励编辑
     */
    private void saveRewardEdit(Player p, int day, ItemStack[] editItems) {
        EnhancedNBTManager nbtManager = new EnhancedNBTManager(this);

        try {
            // 清空旧数据
            PreparedStatement deletePs = conn.prepareStatement("DELETE FROM giftpack_items WHERE day = ?");
            deletePs.setInt(1, day);
            deletePs.executeUpdate();
            deletePs.close();

            PreparedStatement insertPs = conn.prepareStatement(
                    "INSERT INTO giftpack_items (day, material, amount, display_name, lore, nbt_data, nbt_version, data_hash) VALUES (?, ?, ?, ?, ?, ?, ?, ?)");

            int savedCount = 0;
            int successfulNBT = 0;

            for (ItemStack item : editItems) {
                if (item != null && item.getType() != Material.AIR) {
                    // 增强的NBT序列化
                    String nbtData = nbtManager.itemStackToBase64(item);
                    boolean nbtValid = nbtManager.validateNBTData(nbtData);

                    insertPs.setInt(1, day);
                    insertPs.setString(2, item.getType().name());
                    insertPs.setInt(3, item.getAmount());

                    // 提取显示信息
                    String displayName = null;
                    String loreStr = null;

                    if (item.hasItemMeta()) {
                        ItemMeta meta = item.getItemMeta();
                        if (meta.hasDisplayName()) {
                            displayName = meta.getDisplayName();
                        }
                        if (meta.hasLore()) {
                            loreStr = String.join("|", meta.getLore());
                        }
                    }

                    insertPs.setString(4, displayName);
                    insertPs.setString(5, loreStr);

                    if (nbtValid) {
                        insertPs.setString(6, nbtData);
                        insertPs.setInt(7, 2);
                        successfulNBT++;
                        getLogger().info("✓ 成功保存完整NBT物品: " + item.getType());
                    } else {
                        // 使用基础信息保存
                        insertPs.setString(6, null);
                        insertPs.setInt(7, 1);
                        getLogger().warning("⚠ 使用基础信息保存物品: " + item.getType());
                    }

                    insertPs.setString(8, generateDataHash(item));
                    insertPs.addBatch();
                    savedCount++;
                }
            }

            if (savedCount > 0) {
                insertPs.executeBatch();
                p.sendMessage(ChatColor.GREEN + "✓ 成功保存 " + savedCount + " 个物品");
                p.sendMessage(ChatColor.GRAY + "完整NBT: " + successfulNBT + "个, 基础信息: " + (savedCount - successfulNBT) + "个");
            }

            insertPs.close();

        } catch (Exception e) {
            p.sendMessage(ChatColor.RED + "保存失败: " + e.getMessage());
            getLogger().severe("保存物品数据失败: " + e.getMessage());
            e.printStackTrace();
        }
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        if (e.getInventory() == null || e.getView().getTitle() == null) return;

        Player p = (Player) e.getWhoClicked();
        String title = e.getView().getTitle();
        int slot = e.getRawSlot();

        // 在 onInventoryClick 方法中处理详情界面的翻页
        if (title.contains("奖励详情")) {
            e.setCancelled(true); // 取消所有点击事件
            int day = -1;
            try {
                String titleText = ChatColor.stripColor(title);
                java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("第(\\d+)天").matcher(titleText);
                if (matcher.find()) {
                    day = Integer.parseInt(matcher.group(1));
                }
            } catch (Exception ex) {
                return;
            }

            if (day == -1) return;

            // 获取当前页码
            int currentPage = 1;
            try {
                java.util.regex.Matcher pageMatcher = java.util.regex.Pattern.compile("第(\\d+)页").matcher(title);
                if (pageMatcher.find()) {
                    currentPage = Integer.parseInt(pageMatcher.group(1));
                }
            } catch (Exception ex) {
                currentPage = detailPageMap.getOrDefault(p.getUniqueId(), 1);
            }

            // 返回按钮
            if (slot == 51) {
                int returnPage = playerCurrentPage.getOrDefault(p.getUniqueId(), 1);
                openGui(p, returnPage);
                return;
            }

            // 上一页按钮
            if (slot == 45) {
                openRewardDetailGui(p, day, Math.max(1, currentPage - 1));
                return;
            }

            // 下一页按钮
            if (slot == 53) {
                Map<Integer, Reward> rewards = parseRewardList();
                Reward reward = rewards.get(day);
                int totalItems = reward != null && reward.itemStacks != null ? reward.itemStacks.size() : 0;
                int totalPages = (int) Math.ceil((double) totalItems / 21);
                openRewardDetailGui(p, day, Math.min(totalPages, currentPage + 1));
                return;
            }

            // 在编辑按钮点击处修改
            if (slot == 47 && p.hasPermission(adminPerm)) {
                // 获取当前详情页
                int currentDetailPage = detailPageMap.getOrDefault(p.getUniqueId(), 1);
                openRewardEditGui(p, day, currentDetailPage);
                return;
            }

            // 新增：点击命令奖励显示完整命令列表
            if (slot == 39) { // 命令奖励槽位
                day = -1;
                try {
                    String titleText = ChatColor.stripColor(title);
                    java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("第(\\d+)天").matcher(titleText);
                    if (matcher.find()) {
                        day = Integer.parseInt(matcher.group(1));
                    }
                } catch (Exception ex) {
                    return;
                }

                if (day == -1) return;

                Map<Integer, Reward> rewards = parseRewardList();
                Reward reward = rewards.get(day);
                if (reward != null && reward.commands != null && !reward.commands.isEmpty()) {
                    Player player = (Player) e.getWhoClicked();
                    player.sendMessage(ChatColor.YELLOW + "=== 第" + day + "天命令奖励列表 ===");
                    for (int i = 0; i < reward.commands.size(); i++) {
                        String cmd = reward.commands.get(i);
                        // 修复：使用String.valueOf将int转换为String
                        player.sendMessage(ChatColor.GRAY + String.valueOf(i + 1) + ". " +
                                ChatColor.WHITE + cmd.replace("%player%", player.getName()));
                    }
                    player.sendMessage(ChatColor.YELLOW + "=========================");
                }
                return;
            }
        }

        // 处理编辑界面的点击
        if (title.contains("编辑第") && title.contains("天奖励")) {
            e.setCancelled(true);
            // 特定行区域：第2行(10-16)、第3行(19-25)、第4行(28-34)
            if ((slot >= 10 && slot <= 16) ||    // 第2行
                    (slot >= 19 && slot <= 25) ||    // 第3行
                    (slot >= 28 && slot <= 34)||    // 第4行
                    (slot < 0 || slot >= 54)) {     // 背包页
                e.setCancelled(false);
                return;
            }
            // 修复天数解析逻辑
            int day = -1;
            try {
                // 从标题 "编辑第1天奖励" 中提取数字
                String cleanTitle = ChatColor.stripColor(title);
                java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("编辑第(\\d+)天奖励");
                java.util.regex.Matcher matcher = pattern.matcher(cleanTitle);

                if (matcher.find()) {
                    day = Integer.parseInt(matcher.group(1));
                    getLogger().info("编辑界面解析出天数: " + day);
                } else {
                    // 备用解析方法
                    String dayStr = cleanTitle.replaceAll("[^0-9]", "");
                    if (!dayStr.isEmpty()) {
                        day = Integer.parseInt(dayStr);
                        getLogger().info("备用方法解析出天数: " + day);
                    }
                }
            } catch (Exception ex) {
                p.sendMessage(ChatColor.RED + "解析天数失败: " + ex.getMessage());
                getLogger().warning("编辑界面天数解析失败: " + ex.getMessage());
                return;
            }

            if (day == -1) {
                p.sendMessage(ChatColor.RED + "无法从界面标题解析天数");
                return;
            }

            // 获取当前页码
            int currentPage = 1;
            try {
                java.util.regex.Matcher pageMatcher = java.util.regex.Pattern.compile("第(\\d+)页").matcher(title);
                if (pageMatcher.find()) {
                    currentPage = Integer.parseInt(pageMatcher.group(1));
                }
            } catch (Exception ex) {
                currentPage = detailPageMap.getOrDefault(p.getUniqueId(), 1);
            }
            // 新增：处理经济类型切换按钮点击
            if (slot == 37) { // 经济类型按钮
                Map<Integer, Reward> rewards = parseRewardList();
                Reward reward = rewards.get(day);
                if (reward != null) {
                    if (e.isLeftClick()) {
                        // 左键：切换金币/点券类型
                        handleEconomyTypeToggle(p, day, currentPage, reward);
                    } else if (e.isRightClick()) {
                        // 右键：输入金额
                        handleEconomyAmountInput(p, day, currentPage, reward);
                    }
                }
                return;
            }
            // 新增：处理命令编辑按钮点击
            if (slot == 39) { // 命令编辑按钮
                if (e.isLeftClick()) {
                    // 左键：进入命令编辑模式
                    p.closeInventory();
                    p.sendMessage(ChatColor.YELLOW + "════════════════════════════");
                    p.sendMessage(ChatColor.GREEN + "请输入命令（每行一条）:");
                    p.sendMessage(ChatColor.GRAY + "支持变量: %player% - 玩家名");
                    p.sendMessage(ChatColor.YELLOW + "输入 'done' 完成编辑");
                    p.sendMessage(ChatColor.YELLOW + "输入 'clear' 清空所有命令");
                    p.sendMessage(ChatColor.YELLOW + "输入 'list' 查看当前命令");
                    p.sendMessage(ChatColor.YELLOW + "════════════════════════════");

                    // 设置命令编辑会话
                    setupCommandEditSession(p, day, currentPage);
                } else if (e.isRightClick()) {
                    // 右键：立即清空所有命令
                    try {
                        config.set("rewards." + day + ".commands", new ArrayList<String>());
                        config.save(configFile);
                        loadYamlConfig();

                        p.sendMessage(ChatColor.GREEN + "已清空第" + day + "天的所有命令奖励！");

                        // 刷新编辑界面
                        openRewardEditGui(p, day, currentPage);
                    } catch (Exception ex) {
                        p.sendMessage(ChatColor.RED + "清空命令失败: " + ex.getMessage());
                    }
                }
                return;
            }
            // 返回按钮
            if (slot == 45) {
                getLogger().info("从编辑界面返回详情界面，天数: " + day);
                // 从Map中获取玩家之前查看的页数
                int returnPage = playerCurrentPage.getOrDefault(p.getUniqueId(), 1);
                openRewardDetailGui(p, day, returnPage);  // 传递正确的页数
                return;
            }

            // 上一页按钮
            if (slot == 45 && e.getCurrentItem() != null &&
                    e.getCurrentItem().getType() == Material.ARROW) {
                openRewardEditGui(p, day, Math.max(1, currentPage - 1));
                return;
            }

            // 下一页按钮
            if (slot == 53 && e.getCurrentItem() != null &&
                    e.getCurrentItem().getType() == Material.ARROW) {
                Map<Integer, Reward> rewards = parseRewardList();
                Reward reward = rewards.get(day);
                int totalItems = reward != null && reward.itemStacks != null ? reward.itemStacks.size() : 0;
                int totalPages = (int) Math.ceil((double) totalItems / 21);
                openRewardEditGui(p, day, Math.min(totalPages, currentPage + 1));
                return;
            }

            // 保存按钮
            if (slot == 49) {
                getLogger().info("开始保存第" + day + "天奖励编辑...");

                // 验证奖励是否存在
                Map<Integer, Reward> rewards = parseRewardList();
                if (!rewards.containsKey(day)) {
                    p.sendMessage(ChatColor.RED + "错误：第" + day + "天奖励在配置中不存在！");
                    getLogger().warning("保存失败：第" + day + "天奖励不存在，可用天数: " + rewards.keySet());
                    return;
                }

                // 收集编辑区域的物品
                List<ItemStack> editItems = new ArrayList<>();
                for (int row = 0; row < 3; row++) { // 3行编辑区域
                    for (int col = 1; col <= 7; col++) { // 每行7个格子
                        int editSlot = (1 + row) * 9 + col; // 第2-4行，第2-8列
                        ItemStack item = e.getInventory().getItem(editSlot);
                        if (item != null && item.getType() != Material.AIR) {
                            editItems.add(item.clone());
                            getLogger().info("找到物品: " + item.getType() + " x" + item.getAmount());
                        }
                    }
                }

                getLogger().info("共收集到 " + editItems.size() + " 个物品");
                saveRewardEdit(p, day, editItems.toArray(new ItemStack[0]));
                return;
            }

            // 清空按钮
            if (slot == 53) {
                // 清空编辑区域
                for (int row = 0; row < 3; row++) {
                    for (int col = 1; col <= 7; col++) {
                        int editSlot = (1 + row) * 9 + col;
                        e.getInventory().setItem(editSlot, null);
                    }
                }
                p.sendMessage(ChatColor.YELLOW + "已清空所有物品槽位");
                return;
            }

            // 允许在编辑区域拖放物品
            int row = slot / 9;
            int col = slot % 9;
            if (row >= 1 && row <= 3 && col >= 1 && col <= 7) {
                e.setCancelled(false); // 允许在编辑区域操作物品
            }
            return;
        }

        // 处理主界面的点击
        if (title.contains("新手累计登录奖励")) {
            e.setCancelled(true);

            // 功能按钮处理
            if (slot == 9 * 5 + 4) { // 累计登录天数按钮
                p.performCommand("giftpack day");
                p.closeInventory();
                return;
            }

            if (slot == 8) { // 刷新按钮
                if (e.isLeftClick()) {
                    int currentPage = getCurrentPageFromTitle(title);
                    openGui(p, currentPage);
                }
                return;
            }

            if (slot == 0) { // 帮助按钮
                if (e.isRightClick()) {
                    sendHelp(p);
                }
                return;
            }

            if (slot == 45) { // 上一页
                int currentPage = getCurrentPageFromTitle(title);
                openGui(p, currentPage - 1);
                return;
            }

            if (slot == 53) { // 下一页
                int currentPage = getCurrentPageFromTitle(title);
                openGui(p, currentPage + 1);
                return;
            }

            // 礼包按钮点击处理
            int row = slot / 9;
            int col = slot % 9;

            // 检查是否在礼包区域内
            if (row >= REWARD_GRID_START_ROW && row < REWARD_GRID_START_ROW + MAX_ROWS &&
                    col >= REWARD_GRID_START_COL && col < REWARD_GRID_START_COL + REWARD_SLOTS_PER_ROW) {

                int relativeRow = row - REWARD_GRID_START_ROW;
                int relativeCol = col - REWARD_GRID_START_COL;
                int index = relativeRow * REWARD_SLOTS_PER_ROW + relativeCol;

                int currentPage = getCurrentPageFromTitle(title);
                int startDay = (currentPage - 1) * (REWARD_SLOTS_PER_ROW * MAX_ROWS) + 1;
                int day = startDay + index;

                // 修复：获取maxDay的值
                Map<Integer, Reward> rewards = parseRewardList();
                final int maxDay = rewards.keySet().stream().max(Integer::compareTo).orElse(0);

                // 移除天数限制，支持更多天数
                if (day > maxDay) return;

                // 替换原来的调用
                if (e.isRightClick()) {
                    // 右键查看奖励详情 - 传递当前页数
                    currentPage = getCurrentPageFromTitle(title);
                    // 确保记录当前页数
                    playerCurrentPage.put(p.getUniqueId(), currentPage);
                    openRewardDetailGui(p, day, currentPage);
                } else if (e.isLeftClick()) {
                    getRewardForDay(p, day);
                }
            }
        }
    }

    // 添加玩家退出事件处理，清理残留的监听器
    @EventHandler
    public void onPlayerQuitForCleanup(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID uid = p.getUniqueId();

        // 清理该玩家的聊天监听器
        Listener listener = chatListeners.remove(uid);
        if (listener != null) {
            HandlerList.unregisterAll(listener);
        }

        // 现有的清理代码...
        final Long join = sessionJoinTime.get(uid);
        if (join != null) {
            final long quit = System.currentTimeMillis();
            final long sess = (quit - join) / 1000L;
            Bukkit.getScheduler().runTaskAsynchronously(this, () -> accumulatePlayTime(uid, sess));
            sessionJoinTime.remove(uid);
        }
    }

    // 添加插件禁用时的清理
    @Override
    public void onDisable() {
        // 清理所有聊天监听器
        for (Listener listener : chatListeners.values()) {
            HandlerList.unregisterAll(listener);
        }
        chatListeners.clear();

        try {
            if (conn != null && !conn.isClosed()) conn.close();
        } catch (Exception ignored) {
        }
    }
    private void getRewardForDay(final Player p, final int day) {
        // 忽略登录天数限制=false, 忽略是否已领取限制=false，普通玩家调用
        getRewardForDay(p, day, false, false);
    }

    private void getRewardForDay(final Player p, final int day, final boolean ignoreLoginDayLimit, final boolean ignoreHasGotLimit) {
        final GiftPack plugin = this;
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                Map<Integer, Reward> rewards = parseRewardList();
                Reward r = rewards.get(day);
                if (r == null) {
                    p.sendMessage(ChatColor.RED + "该天礼包奖励不存在!");
                    return;
                }
                String uuidStr = p.getUniqueId().toString();
                PreparedStatement ps = conn.prepareStatement("SELECT * FROM player_giftpack WHERE uuid = ?");
                ps.setString(1, uuidStr);
                ResultSet rs = ps.executeQuery();
                int login_days = 0, rewarded = 0;
                if (rs.next()) {
                    login_days = rs.getInt("login_days");
                    rewarded = rs.getInt("rewarded");
                }
                rs.close();
                ps.close();
                // 本日领取判断，管理员可跳过条件
                if (!ignoreLoginDayLimit && login_days < day) {
                    p.sendMessage(ChatColor.RED + "累计登录数不足，无法领取第" + day + "天奖励！");
                    return;
                }
                if (!ignoreHasGotLimit && (rewarded & (1 << (day - 1))) != 0) {
                    p.sendMessage(ChatColor.YELLOW + "本日奖励已领取！");
                    return;
                }
                if (r.perm != null && !r.perm.isEmpty() && !p.hasPermission(r.perm)) {
                    p.sendMessage(ChatColor.RED + "无领取权限: " + r.perm);
                    return;
                }
                // 只从数据库发放物品奖励
                if (r.itemStacks != null && !r.itemStacks.isEmpty()) {
                    // ========== 新增：背包空间检查 ==========
                    if (!canReceiveItems(p, r.itemStacks)) {
                        p.sendMessage(ChatColor.RED + "✗ 背包空间不足，无法领取物品奖励！");
                        p.sendMessage(ChatColor.YELLOW + "请清理背包空间后重新尝试领取");
                        return;
                    }

                    // 空间足够，发放物品
                    for (ItemStack item : r.itemStacks) {
                        HashMap<Integer, ItemStack> leftOver = p.getInventory().addItem(item.clone());
                        if (!leftOver.isEmpty()) {
                            p.sendMessage(ChatColor.RED + "部分物品无法放入背包，请检查空间！");
                            break;
                        }
                    }
                    // ========== 背包检查结束 ==========
                }
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (r.money > 0) {
                        if ("money".equalsIgnoreCase(r.costType) && economy != null) {
                            boolean ok = economy.depositPlayer(p, r.money);
                            if (ok) p.sendMessage(ChatColor.GREEN + "已获得金币: " + r.money);
                            else p.sendMessage(ChatColor.RED + "Money支付失败!");
                        } else if ("points".equalsIgnoreCase(r.costType)) {
                            if (!haspoints) {
                                p.sendMessage(ChatColor.RED + "points 未检测到, 无法发放点券奖励!");
                            } else {
                                try {
                                    Plugin pp = getServer().getPluginManager().getPlugin("points");
                                    Object api = pp.getClass().getMethod("getAPI").invoke(pp);
                                    java.lang.reflect.Method give = api.getClass().getMethod("give", UUID.class, int.class);
                                    UUID uuid = p.getUniqueId();
                                    give.invoke(api, uuid, (int) Math.round(r.money));
                                    p.sendMessage(ChatColor.GREEN + "已获得点券: " + r.money);
                                } catch (Exception ex) {
                                    p.sendMessage(ChatColor.RED + "点券发放失败：" + ex.getMessage());
                                }
                            }
                        } else {
                            p.sendMessage(ChatColor.RED + "未知经济类型: " + r.costType);
                        }
                    }
                    if (r.commands != null) {
                        for (String cmd : r.commands) {
                            String realCmd = cmd.replace("%player%", p.getName());
                            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), realCmd);
                        }
                    }
                    Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                        try {
                            PreparedStatement upd = conn.prepareStatement("UPDATE player_giftpack SET rewarded = rewarded | ? WHERE uuid = ?");
                            upd.setInt(1, 1 << (day - 1));
                            upd.setString(2, uuidStr);
                            upd.executeUpdate();
                            upd.close();
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                    });
                    p.sendMessage(ChatColor.AQUA + "恭喜领取第" + day + "天新手奖励！请查看背包和账户");
                    openGui(p, getCurrentPageFromTitle(p.getOpenInventory().getTitle()));
                });
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
    }
}