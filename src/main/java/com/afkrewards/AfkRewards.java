package com.afkrewards;

import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.plugin.Plugin;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * @pluginName AfkRewards
 * @author ScriptIrc Engine
 * @version 1.1.0
 * @description 挂机奖励插件，支持区域检测、多类型奖励、每日每周上限、GUI管理
 * [command]afkrewards|挂机奖励主命令[/command]
 * [Permission]afkrewards.admin|管理权限[/Permission]
 */
public class AfkRewards extends JavaPlugin implements Listener, CommandExecutor {

    //=================== 核心成员变量 ===================//
    private final Map<UUID, PlayerAfkData> playerDataMap = new ConcurrentHashMap<>();
    private final Map<String, AfkRegion> regions = new ConcurrentHashMap<>();
    private final List<Reward> rewards = new ArrayList<>();
    private final Map<UUID, BukkitRunnable> playerCheckTasks = new ConcurrentHashMap<>();
    private final Map<UUID, GUIState> playerGUIStates = new ConcurrentHashMap<>();
    // 在现有成员变量后添加
    private final Map<UUID, RegionCreationSession> regionCreationSessions = new ConcurrentHashMap<>();
    private static final int REGION_CREATION_GUI_SIZE = 27;
    private FileConfiguration config;
    private File dataFile;
    private FileConfiguration dataConfig;

    private Object vaultEconomy = null;
    private boolean hasPlayerPoints = false;
    // 配置常量
    private double dailyLimit;
    private double weeklyLimit;
    // 添加tick变量声明
    private int checkIntervalTicks;  // 检查间隔（tick）
    private int rewardIntervalTicks; // 奖励间隔（tick）
    public int totalAfkTicks = 0; // 总累计tick
    // GUI相关常量
    private static final int REGION_GUI_SIZE = 54;
    private static final int ITEMS_PER_PAGE = 28;
    private static final int[] CONTENT_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43};
    //=================== 性能优化成员变量 ===================//
    private final Map<String, Set<UUID>> worldPlayerMap = new ConcurrentHashMap<>(); // 地图-玩家映射
    private final Map<String, Boolean> worldMonitoringState = new ConcurrentHashMap<>(); // 地图监测状态
    private BukkitRunnable globalMonitorTask; // 全局监测任务
    private boolean debugMode = false; // 调试模式开关


    //=================== 性能优化：地图玩家跟踪 ===================//

    /**
     * 玩家加入服务器 - 添加到地图跟踪
     */
    @EventHandler
    public void onPlayerJoin(org.bukkit.event.player.PlayerJoinEvent event) {
        Player player = event.getPlayer();
        String worldName = player.getWorld().getName();

        // 添加玩家到地图跟踪
        worldPlayerMap.computeIfAbsent(worldName, k -> ConcurrentHashMap.newKeySet())
                .add(player.getUniqueId());

        // 如果该地图有挂机区域且之前没有玩家，启动监测
        checkAndStartWorldMonitoring(worldName);

        if (debugMode) {
            getLogger().info("[DEBUG] 玩家 " + player.getName() + " 加入世界 " + worldName +
                    ", 当前玩家数: " + worldPlayerMap.get(worldName).size());
        }
    }

    /**
     * 玩家退出服务器 - 从地图跟踪移除
     */
    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        String worldName = player.getWorld().getName();

        // 从地图跟踪中移除玩家
        Set<UUID> playersInWorld = worldPlayerMap.get(worldName);
        if (playersInWorld != null) {
            playersInWorld.remove(player.getUniqueId());

            // 如果该地图没有玩家了，停止监测
            if (playersInWorld.isEmpty()) {
                stopWorldMonitoring(worldName);
            }
        }

        if (debugMode) {
            getLogger().info("[DEBUG] 玩家 " + player.getName() + " 退出世界 " + worldName +
                    ", 剩余玩家数: " + (playersInWorld != null ? playersInWorld.size() : 0));
        }

        // 原有的退出处理逻辑
        stopPlayerRewardTimer(player);
        sendActionBar(player, "");
    }

    /**
     * 玩家切换世界 - 更新地图跟踪
     */
    @EventHandler
    public void onPlayerChangeWorld(org.bukkit.event.player.PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        String fromWorld = event.getFrom().getName();
        String toWorld = player.getWorld().getName();

        // 从原地图移除
        Set<UUID> fromWorldPlayers = worldPlayerMap.get(fromWorld);
        if (fromWorldPlayers != null) {
            fromWorldPlayers.remove(player.getUniqueId());
            if (fromWorldPlayers.isEmpty()) {
                stopWorldMonitoring(fromWorld);
            }
        }

        // 添加到新地图
        worldPlayerMap.computeIfAbsent(toWorld, k -> ConcurrentHashMap.newKeySet())
                .add(player.getUniqueId());
        checkAndStartWorldMonitoring(toWorld);

        if (debugMode) {
            getLogger().info("[DEBUG] 玩家 " + player.getName() + " 从世界 " + fromWorld +
                    " 切换到 " + toWorld);
        }
    }

    /**
     * 检查并启动地图监测
     */
    private void checkAndStartWorldMonitoring(String worldName) {
        // 检查该地图是否有启用的挂机区域
        boolean hasRegionsInWorld = regions.values().stream()
                .anyMatch(region -> region.world.equalsIgnoreCase(worldName) && region.enabled);

        boolean currentlyMonitoring = worldMonitoringState.getOrDefault(worldName, false);

        if (hasRegionsInWorld && !currentlyMonitoring) {
            startWorldMonitoring(worldName);
            if (debugMode) {
                getLogger().info("[DEBUG] 启动地图监测: " + worldName);
            }
        }
    }

    /**
     * 启动特定地图的监测
     */
    private void startWorldMonitoring(String worldName) {
        worldMonitoringState.put(worldName, true);

        // 如果全局监测任务未运行，启动它
        if (globalMonitorTask == null || globalMonitorTask.isCancelled()) {
            startGlobalCheckTask();
        }
    }

    /**
     * 停止特定地图的监测
     */
    private void stopWorldMonitoring(String worldName) {
        worldMonitoringState.put(worldName, false);

        // 停止该地图所有玩家的挂机计时器
        Set<UUID> playersInWorld = worldPlayerMap.get(worldName);
        if (playersInWorld != null) {
            for (UUID playerId : playersInWorld) {
                Player player = Bukkit.getPlayer(playerId);
                if (player != null) {
                    stopPlayerRewardTimer(player);
                    sendActionBar(player, "");
                }
            }
        }

        // 检查是否所有地图都没有玩家，如果是则停止全局任务
        boolean anyWorldMonitoring = worldMonitoringState.values().stream().anyMatch(state -> state);
        if (!anyWorldMonitoring && globalMonitorTask != null) {
            globalMonitorTask.cancel();
            globalMonitorTask = null;
            if (debugMode) {
                getLogger().info("[DEBUG] 所有地图均无玩家，停止全局监测任务");
            }
        }

        if (debugMode) {
            getLogger().info("[DEBUG] 停止地图监测: " + worldName);
        }
    }

    //=================== 数据结构定义 ===================//

    /** GUI状态管理 */
    private static class GUIState {
        public String currentGUI;
        public int currentPage;
        public String selectedRegion;

        public GUIState(String currentGUI, int currentPage) {
            this.currentGUI = currentGUI;
            this.currentPage = currentPage;
        }
    }

    /** 挂机区域定义 */
    private static class AfkRegion {
        public final String id;
        public final String world;
        public final int minX, minY, minZ;
        public final int maxX, maxY, maxZ;
        public boolean enabled;
        public List<String> rewardIds;

        public AfkRegion(String id, String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean enabled) {
            this.id = id;
            this.world = world;

            // 确保Y坐标在1.20.1的有效范围内(-64-319)
            this.minY = Math.max(-64, Math.min(minY, maxY));
            this.maxY = Math.min(319, Math.max(minY, maxY));

            // X和Z坐标正常处理
            this.minX = Math.min(minX, maxX);
            this.minZ = Math.min(minZ, maxZ);
            this.maxX = Math.max(minX, maxX);
            this.maxZ = Math.max(minZ, maxZ);

            this.enabled = enabled;
            this.rewardIds = new ArrayList<>();
            addDefaultRewards();
        }
        // 添加默认奖励的方法
        private void addDefaultRewards() {
            // 添加一些基本奖励作为默认
            rewardIds.add("default_money");
            rewardIds.add("default_points");
        }
        public boolean isInRegion(Player player) {
            if (!enabled) return false;
            Location loc = player.getLocation();
            if (!loc.getWorld().getName().equalsIgnoreCase(world)) return false;

            int x = loc.getBlockX(), y = loc.getBlockY(), z = loc.getBlockZ();
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        public String getLocationString() {
            return world + " (" + minX + "," + minY + "," + minZ + ") 到 (" + maxX + "," + maxY + "," + maxZ + ")";
        }
    }

    /** 区域创建会话 */
    private static class RegionCreationSession {
        public String regionId;
        public String world;
        public Location pos1;
        public Location pos2;
        public boolean enabled = true;
        public int step = 0; // 0: 输入ID, 1: 选择世界, 2: 设置坐标1, 3: 设置坐标2, 4: 确认创建

        public RegionCreationSession(String regionId) {
            this.regionId = regionId;
        }
    }

    /**
     * 消费经济（如果需要付费进入挂机区域等功能）
     */
    private boolean consumeEconomy(Player player, double amount, String ecoType) {
        if ("vault".equalsIgnoreCase(ecoType)) {
            if (vaultEconomy == null) {
                player.sendMessage(ChatColor.RED + "Vault经济不可用!");
                return false;
            }
            try {
                double bal = (double) vaultEconomy.getClass().getMethod("getBalance", OfflinePlayer.class)
                        .invoke(vaultEconomy, player);
                if (bal < amount) {
                    player.sendMessage(ChatColor.RED + "余额不足！（需要: " + amount + "）");
                    return false;
                }
                vaultEconomy.getClass().getMethod("withdrawPlayer", OfflinePlayer.class, double.class)
                        .invoke(vaultEconomy, player, amount);
                return true;
            } catch (Exception e) {
                player.sendMessage(ChatColor.RED + "经济系统错误!");
                getLogger().warning("经济消费失败: " + e.getMessage());
                return false;
            }
        } else if ("points".equalsIgnoreCase(ecoType)) {
            if (!hasPlayerPoints) {
                player.sendMessage(ChatColor.RED + "PlayerPoints不可用!");
                return false;
            }
            try {
                Plugin pp = getServer().getPluginManager().getPlugin("PlayerPoints");
                if (pp == null) {
                    player.sendMessage(ChatColor.RED + "PlayerPoints插件未加载!");
                    return false;
                }
                Object api = pp.getClass().getMethod("getAPI").invoke(pp);
                java.lang.reflect.Method look = api.getClass().getMethod("look", UUID.class);
                java.lang.reflect.Method take = api.getClass().getMethod("take", UUID.class, int.class);

                UUID uuid = player.getUniqueId();
                int bal = (Integer) look.invoke(api, uuid);
                if (bal < (int) amount) {
                    player.sendMessage(ChatColor.RED + "点券不足!");
                    return false;
                }
                Object result = take.invoke(api, uuid, (int) Math.round(amount));
                if (result instanceof Boolean && !(Boolean) result) {
                    player.sendMessage(ChatColor.RED + "扣除点券失败!");
                    return false;
                }
                return true;
            } catch (Exception e) {
                player.sendMessage(ChatColor.RED + "点券系统错误!");
                getLogger().warning("点券消费失败: " + e.getMessage());
                return false;
            }
        }
        return false;
    }


    /** 奖励定义 */
    private static class Reward {
        public final String type; // MONEY, POINTS, COMMAND, ITEM
        public final double amount;
        public final String command;
        public final Material item;
        public final int itemAmount;
        public final double chance;
        public final String displayName;

        public Reward(String type, double amount, String command, Material item, int itemAmount, double chance, String displayName) {
            this.type = type;
            this.amount = amount;
            this.command = command;
            this.item = item;
            this.itemAmount = itemAmount;
            this.chance = chance;
            this.displayName = displayName;
        }

        public String getDisplayName() {
            if (displayName != null && !displayName.isEmpty()) {
                return ChatColor.YELLOW + displayName;
            }
            switch (type) {
                case "MONEY": return ChatColor.YELLOW + "[金钱] " + amount;
                case "POINTS": return ChatColor.AQUA + "[点券] " + amount;
                case "COMMAND": return ChatColor.GREEN + "[命令] " + (command.length() > 20 ? command.substring(0, 20) + "..." : command);
                case "ITEM": return ChatColor.BLUE + "[物品] " + item + "×" + itemAmount;
                default: return ChatColor.GRAY + "未知奖励";
            }
        }

        public List<String> getLore() {
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "类型: " + type);
            lore.add(ChatColor.GRAY + "几率: " + chance + "%");
            if (amount > 0) {
                lore.add(ChatColor.GRAY + "数量: " + amount);
            }
            if (command != null && !command.isEmpty()) {
                lore.add(ChatColor.GRAY + "命令: " + command);
            }
            if (item != null) {
                lore.add(ChatColor.GRAY + "物品: " + item.toString());
            }
            return lore;
        }
    }

    /** 玩家挂机数据 */
    /** 玩家挂机数据 */
    private static class PlayerAfkData {
        public double dailyEarnings = 0;
        public double weeklyEarnings = 0;
        public double totalPoints = 0;
        public long lastAfkStart = 0;
        public long totalAfkTime = 0;
        public int lastResetDay = -1;
        public int lastResetWeek = -1;
        public int totalAfkTicks = 0; // 总累计tick

        // 添加缺失的变量声明
        public int rewardCount = 0;        // 本次会话奖励次数
        public String currentRegion = null; // 当前所在区域

        // 新增：累计时间管理
        public Map<String, Long> regionAccumulatedTimes = new HashMap<>(); // 各区域累计时间
        public Map<String, Long> regionEnterTimes = new HashMap<>();       // 各区域进入时间
        public int dailyRewardCount = 0;   // 当日总奖励次数

        public void addEarnings(double amount) {
            checkReset();
            this.dailyEarnings += amount;
            this.weeklyEarnings += amount;
        }

        public void addPoints(double points) {
            this.totalPoints += points;
        }

        // 在 PlayerAfkData 类中修改 canReceiveReward 方法
        public boolean canReceiveReward(double dailyLimit, double weeklyLimit, int dailyRewardLimit) {
            checkReset();
            return dailyEarnings < dailyLimit && weeklyEarnings < weeklyLimit &&
                    dailyRewardCount < dailyRewardLimit;
        }

        private void checkReset() {
            Calendar cal = Calendar.getInstance();
            int currentDay = cal.get(Calendar.DAY_OF_YEAR);
            int currentWeek = cal.get(Calendar.WEEK_OF_YEAR);

            if (currentDay != lastResetDay) {
                dailyEarnings = 0;
                dailyRewardCount = 0;
                regionAccumulatedTimes.clear();
                regionEnterTimes.clear();
                lastResetDay = currentDay;
            }
            if (currentWeek != lastResetWeek) {
                weeklyEarnings = 0;
                lastResetWeek = currentWeek;
            }
        }

        public double getRemainingDaily(double dailyLimit) {
            return Math.max(0, dailyLimit - dailyEarnings);
        }

        public double getRemainingWeekly(double weeklyLimit) {
            return Math.max(0, weeklyLimit - weeklyEarnings);
        }

        /**
         * 进入区域
         */
        public void enterRegion(String regionId) {
            this.currentRegion = regionId;
            this.lastAfkStart = System.currentTimeMillis();
            regionEnterTimes.put(regionId, System.currentTimeMillis());
        }
        /**
         * 离开区域
         */
        public void leaveRegion() {
            if (currentRegion != null && lastAfkStart > 0) {
                long timeInRegion = System.currentTimeMillis() - lastAfkStart;
                totalAfkTime += timeInRegion;

                // 保存该区域的累计时间
                String regionId = currentRegion;
                long accumulated = regionAccumulatedTimes.getOrDefault(regionId, 0L) + timeInRegion;
                regionAccumulatedTimes.put(regionId, accumulated);
            }

            this.currentRegion = null;
            this.lastAfkStart = 0;
        }
        // 新增方法：增加tick计数
        public void addAfkTicks(int ticks) {
            this.totalAfkTicks += ticks;
        }
    }

    //=================== 插件生命周期 ===================//

    // 修改 onEnable 方法，添加版本检查
    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadConfig();
        validateConfig();
        setupEconomy();
        loadData();

        Bukkit.getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("afkrewards")).setExecutor(this);
        startGlobalCheckTask();
        initializeWorldPlayerTracking();

        getLogger().info("挂机奖励插件已启用！版本 1.1.0 - 性能优化版");
        // 检查服务器版本
        String version = Bukkit.getServer().getClass().getPackage().getName().split("\\.")[3];
        getLogger().info("服务器版本: " + version);

        getLogger().info("经济系统: " + (vaultEconomy != null ? "Vault" : "未启用") +
                ", PlayerPoints: " + (hasPlayerPoints ? "已启用" : "未启用"));
    }

    @Override
    public void onDisable() {
        // 停止所有任务
        if (globalMonitorTask != null) {
            globalMonitorTask.cancel();
        }

        playerCheckTasks.values().forEach(task -> task.cancel());
        playerCheckTasks.clear();

        // 保存数据
        saveData();

        getLogger().info("挂机奖励插件已禁用！");
    }
    //=================== 配置和数据管理 ===================//

    private void loadConfig() {
        try {
            // 重新加载配置以确保最新内容
            reloadConfig();
            this.config = getConfig();

            // 加载基础设置（将秒转换为tick）
            this.checkIntervalTicks = config.getInt("settings.check-interval", 5) * 20;
            this.rewardIntervalTicks = config.getInt("settings.reward-interval", 20) * 20;
            this.dailyLimit = config.getDouble("settings.daily-limit", 1000.0);
            this.weeklyLimit = config.getDouble("settings.weekly-limit", 5000.0);

            // 添加经济类型配置
            String defaultEcoType = config.getString("settings.economy-type", "vault");
            getLogger().info("奖励间隔: " + (rewardIntervalTicks / 20) + "秒 (" + rewardIntervalTicks + "tick)");
            // 加载区域配置
            // 修复后的区域加载逻辑
            regions.clear();
            if (config.contains("regions") && config.getConfigurationSection("regions") != null) {
                Set<String> regionKeys = config.getConfigurationSection("regions").getKeys(false);
                getLogger().info("找到 " + regionKeys.size() + " 个区域配置");

                for (String regionId : regionKeys) {
                    try {
                        String path = "regions." + regionId + ".";
                        // 添加更严格的空值检查
                        if (config.contains(path + "world")) {
                            String world = config.getString(path + "world", "world");
                            int minX = config.getInt(path + "minX", -10);
                            int minY = config.getInt(path + "minY", -64);
                            int minZ = config.getInt(path + "minZ", -10);
                            int maxX = config.getInt(path + "maxX", 10);
                            int maxY = config.getInt(path + "maxY", 319);
                            int maxZ = config.getInt(path + "maxZ", 10);
                            boolean enabled = config.getBoolean(path + "enabled", true);

                            regions.put(regionId, new AfkRegion(regionId, world, minX, minY, minZ, maxX, maxY, maxZ, enabled));
                            getLogger().info("加载区域: " + regionId + " - " + world);
                        }
                    } catch (Exception e) {
                        getLogger().warning("加载区域 " + regionId + " 时出错: " + e.getMessage());
                    }
                }
            } else {
                getLogger().warning("配置文件中未找到 'regions' 部分或格式错误");
            }
            // 确保存在默认奖励配置
            if (!config.contains("rewards.default_money")) {
                config.set("rewards.default_money.type", "MONEY");
                config.set("rewards.default_money.amount", 5.0);
                config.set("rewards.default_money.chance", 80.0);
                config.set("rewards.default_money.display-name", "基础金钱奖励");

                config.set("rewards.default_points.type", "POINTS");
                config.set("rewards.default_points.amount", 3.0);
                config.set("rewards.default_points.chance", 60.0);
                config.set("rewards.default_points.display-name", "基础点券奖励");

                config.set("rewards.default_item.type", "ITEM");
                config.set("rewards.default_item.item", "STONE");
                config.set("rewards.default_item.itemAmount", 1);
                config.set("rewards.default_item.chance", 30.0);
                config.set("rewards.default_item.display-name", "基础物品奖励");

                saveConfig();
                getLogger().info("已创建默认奖励配置");
            }
            // 加载奖励配置
            rewards.clear();
            if (config.contains("rewards")) {
                Set<String> rewardKeys = config.getConfigurationSection("rewards").getKeys(false);
                getLogger().info("找到 " + rewardKeys.size() + " 个奖励配置");

                for (String rewardId : rewardKeys) {
                    try {
                        String path = "rewards." + rewardId + ".";
                        String type = config.getString(path + "type", "MONEY").toUpperCase();
                        double amount = config.getDouble(path + "amount", 10.0);
                        String command = config.getString(path + "command", "");
                        Material item = Material.matchMaterial(config.getString(path + "item", "STONE"));
                        int itemAmount = config.getInt(path + "itemAmount", 1);
                        double chance = config.getDouble(path + "chance", 100.0);
                        String displayName = config.getString(path + "display-name", "");

                        rewards.add(new Reward(type, amount, command, item, itemAmount, chance, displayName));
                    } catch (Exception e) {
                        getLogger().warning("加载奖励 " + rewardId + " 时出错: " + e.getMessage());
                    }
                }
            } else {
                getLogger().warning("配置文件中未找到 'rewards' 部分");
            }

            getLogger().info("配置加载完成: " + regions.size() + " 个区域, " + rewards.size() + " 个奖励");

        } catch (Exception e) {
            getLogger().severe("加载配置时发生严重错误: " + e.getMessage());
            e.printStackTrace();
        }
    }

    /**
     * 发送动作栏消息（兼容版本）
     */
    private void sendActionBar(Player player, String message) {
        try {
            // 尝试使用新版本API（1.8.8+）
            player.spigot().sendMessage(ChatMessageType.ACTION_BAR,
                    new TextComponent(ChatColor.translateAlternateColorCodes('&', message)));
        } catch (Exception e1) {
            try {
                // 使用反射方法（兼容旧版本）
                Object chatComponent = getNMSClass("IChatBaseComponent").getDeclaredClasses()[0]
                        .getMethod("a", String.class).invoke(null, "{\"text\":\"" + message + "\"}");

                Object packet = getNMSClass("PacketPlayOutChat").getConstructor(
                                getNMSClass("IChatBaseComponent"), byte.class)
                        .newInstance(chatComponent, (byte) 2);

                Object playerHandle = player.getClass().getMethod("getHandle").invoke(player);
                Object playerConnection = playerHandle.getClass().getField("playerConnection").get(playerHandle);
                playerConnection.getClass().getMethod("sendPacket", getNMSClass("Packet"))
                        .invoke(playerConnection, packet);
            } catch (Exception e2) {
                // 如果都失败，使用普通消息作为备选
                player.sendMessage("[ActionBar] " + message);
            }
        }
    }

    /**
     * 发送标题消息
     */
    private void sendTitle(Player player, String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        try {
            // 使用1.8+的标题API
            player.sendTitle(
                    title != null ? ChatColor.translateAlternateColorCodes('&', title) : "",
                    subtitle != null ? ChatColor.translateAlternateColorCodes('&', subtitle) : "",
                    fadeIn, stay, fadeOut
            );
        } catch (Exception e) {
            // 备选方案：使用普通消息
            if (title != null) player.sendMessage(title);
            if (subtitle != null) player.sendMessage(subtitle);
        }
    }

    /**
     * 获取NMS类（用于反射）
     */
    private Class<?> getNMSClass(String className) {
        try {
            String version = Bukkit.getServer().getClass().getPackage().getName().split("\\.")[3];
            return Class.forName("net.minecraft.server." + version + "." + className);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 格式化奖励提示消息
     */
    private String formatRewardMessage(Reward reward) {
        switch (reward.type) {
            case "MONEY":
                return ChatColor.GREEN + "💰 金钱 +" + reward.amount;
            case "POINTS":
                return ChatColor.AQUA + "🎫 点券 +" + reward.amount;
            case "ITEM":
                return ChatColor.BLUE + "📦 " + getItemDisplayName(reward.item) + " ×" + reward.itemAmount;
            case "COMMAND":
                return ChatColor.YELLOW + "⚡ 命令奖励";
            default:
                return ChatColor.WHITE + "🎁 未知奖励";
        }
    }

    /**
     * 获取物品显示名称（本地化显示）
     */
    private String getItemDisplayName(Material material) {
        // 物品名称映射表
        Map<Material, String> displayNames = new HashMap<>();
        displayNames.put(Material.DIAMOND, "钻石");
        displayNames.put(Material.GOLD_INGOT, "金锭");
        displayNames.put(Material.IRON_INGOT, "铁锭");
        displayNames.put(Material.EMERALD, "绿宝石");
        displayNames.put(Material.EXPERIENCE_BOTTLE, "经验瓶");
        displayNames.put(Material.COAL, "煤炭");
        displayNames.put(Material.REDSTONE, "红石");
        displayNames.put(Material.LAPIS_LAZULI, "青金石");
        displayNames.put(Material.QUARTZ, "下界石英");
        displayNames.put(Material.GLOWSTONE_DUST, "荧石粉");
        displayNames.put(Material.BLAZE_ROD, "烈焰棒");
        displayNames.put(Material.ENDER_PEARL, "末影珍珠");
        displayNames.put(Material.GHAST_TEAR, "恶魂之泪");
        displayNames.put(Material.SLIME_BALL, "粘液球");
        displayNames.put(Material.MAGMA_CREAM, "岩浆膏");
        displayNames.put(Material.PHANTOM_MEMBRANE, "幻翼膜");
        displayNames.put(Material.NAUTILUS_SHELL, "鹦鹉螺壳");
        displayNames.put(Material.HEART_OF_THE_SEA, "海洋之心");
        displayNames.put(Material.TOTEM_OF_UNDYING, "不死图腾");
        displayNames.put(Material.SHULKER_SHELL, "潜影壳");

        return displayNames.getOrDefault(material,
                material.toString().toLowerCase().replace("_", " "));
    }



    //=================== GUI管理功能 ===================//

    /**
     * 打开挂机池列表GUI
     */
    private void openRegionListGUI(Player player, int page) {
        List<AfkRegion> regionList = new ArrayList<>(regions.values());
        int totalPages = (int) Math.ceil((double) regionList.size() / ITEMS_PER_PAGE);

        if (page < 0) page = 0;
        if (page >= totalPages && totalPages > 0) page = totalPages - 1;

        Inventory gui = Bukkit.createInventory(null, REGION_GUI_SIZE,
                ChatColor.DARK_BLUE + "挂机池列表 - 第" + (page + 1) + "页/" + totalPages);

        // 添加区域物品
        int startIndex = page * ITEMS_PER_PAGE;
        int endIndex = Math.min(startIndex + ITEMS_PER_PAGE, regionList.size());

        for (int i = startIndex; i < endIndex; i++) {
            AfkRegion region = regionList.get(i);
            int slot = CONTENT_SLOTS[i - startIndex];

            ItemStack item = createRegionInfoItem(region);
            gui.setItem(slot, item);
        }

        // 添加上一页按钮
        if (page > 0) {
            ItemStack prevBtn = new ItemStack(Material.ARROW);
            ItemMeta prevMeta = prevBtn.getItemMeta();
            prevMeta.setDisplayName(ChatColor.YELLOW + "上一页");
            prevBtn.setItemMeta(prevMeta);
            gui.setItem(45, prevBtn);
        }

        // 添加下一页按钮
        if (page < totalPages - 1) {
            ItemStack nextBtn = new ItemStack(Material.ARROW);
            ItemMeta nextMeta = nextBtn.getItemMeta();
            nextMeta.setDisplayName(ChatColor.YELLOW + "下一页");
            nextBtn.setItemMeta(nextMeta);
            gui.setItem(53, nextBtn);
        }

        // 添加返回按钮
        ItemStack backBtn = new ItemStack(Material.BARRIER);
        ItemMeta backMeta = backBtn.getItemMeta();
        backMeta.setDisplayName(ChatColor.RED + "返回主菜单");
        backBtn.setItemMeta(backMeta);
        gui.setItem(49, backBtn);

        // 添加信息说明
        ItemStack infoBtn = new ItemStack(Material.BOOK);
        ItemMeta infoMeta = infoBtn.getItemMeta();
        infoMeta.setDisplayName(ChatColor.AQUA + "挂机池信息");
        infoMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "总挂机池数量: " + regions.size(),
                ChatColor.GRAY + "已启用: " + getEnabledRegionCount(),
                ChatColor.GRAY + "已禁用: " + (regions.size() - getEnabledRegionCount())
        ));
        infoBtn.setItemMeta(infoMeta);
        gui.setItem(4, infoBtn);

        player.openInventory(gui);
        playerGUIStates.put(player.getUniqueId(), new GUIState("region_list", page));
    }

    /**
     * 创建区域信息物品
     */
    private ItemStack createRegionInfoItem(AfkRegion region) {
        Material material = region.enabled ? Material.GREEN_STAINED_GLASS : Material.RED_STAINED_GLASS;
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();

        String status = region.enabled ? ChatColor.GREEN + "已启用" : ChatColor.RED + "已禁用";
        meta.setDisplayName(ChatColor.GOLD + region.id);

        List<String> lore = new ArrayList<>();
        lore.add(ChatColor.GRAY + "状态: " + status);
        lore.add(ChatColor.GRAY + "位置: " + region.getLocationString());
        lore.add(ChatColor.GRAY + "奖励间隔: " + (rewardIntervalTicks / 20) + "秒");
        lore.add(ChatColor.GRAY + "每日上限: " + dailyLimit);
        lore.add(ChatColor.GRAY + "每周上限: " + weeklyLimit);
        lore.add("");
        lore.add(ChatColor.YELLOW + "奖励内容:");

        // 显示前3个奖励
        int rewardCount = Math.min(rewards.size(), 3);
        for (int i = 0; i < rewardCount; i++) {
            Reward reward = rewards.get(i);
            lore.add(ChatColor.WHITE + "• " + reward.getDisplayName());
        }

        if (rewards.size() > 3) {
            lore.add(ChatColor.GRAY + "... 还有 " + (rewards.size() - 3) + " 个奖励");
        }

        lore.add("");
        lore.add(ChatColor.YELLOW + "点击查看详情");

        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }

    /**
     * 打开区域详情GUI
     */
    private void openRegionDetailGUI(Player player, String regionId) {
        AfkRegion region = regions.get(regionId);
        if (region == null) return;

        Inventory gui = Bukkit.createInventory(null, 54, ChatColor.DARK_BLUE + "挂机池详情 - " + regionId);

        // 区域基本信息
        ItemStack regionInfo = new ItemStack(Material.MAP);
        ItemMeta regionMeta = regionInfo.getItemMeta();
        regionMeta.setDisplayName(ChatColor.GOLD + regionId);

        List<String> regionLore = new ArrayList<>();
        regionLore.add(ChatColor.GRAY + "世界: " + region.world);
        regionLore.add(ChatColor.GRAY + "最小坐标: " + region.minX + "," + region.minY + "," + region.minZ);
        regionLore.add(ChatColor.GRAY + "最大坐标: " + region.maxX + "," + region.maxY + "," + region.maxZ);
        regionLore.add(ChatColor.GRAY + "状态: " + (region.enabled ? ChatColor.GREEN + "已启用" : ChatColor.RED + "已禁用"));
        regionLore.add("");
        regionLore.add(ChatColor.YELLOW + "=== 奖励设置 ===");
        regionLore.add(ChatColor.GRAY + "检查间隔: " + checkIntervalTicks + "秒");
        regionLore.add(ChatColor.GRAY + "奖励间隔: " + (rewardIntervalTicks / 20) + "秒");
        regionLore.add(ChatColor.GRAY + "每日上限: " + dailyLimit);
        regionLore.add(ChatColor.GRAY + "每周上限: " + weeklyLimit);
        regionLore.add(ChatColor.GRAY + "每日奖励次数上限: " + getDailyRewardLimit());
        regionMeta.setLore(regionLore);
        regionInfo.setItemMeta(regionMeta);
        gui.setItem(4, regionInfo);

        // 奖励列表
        for (int i = 0; i < rewards.size() && i < 28; i++) {
            Reward reward = rewards.get(i);
            ItemStack rewardItem = createRewardDisplayItem(reward);
            gui.setItem(i + 10, rewardItem);
        }

        // 返回按钮
        ItemStack backBtn = new ItemStack(Material.ARROW);
        ItemMeta backMeta = backBtn.getItemMeta();
        backMeta.setDisplayName(ChatColor.YELLOW + "返回列表");
        backBtn.setItemMeta(backMeta);
        gui.setItem(48, backBtn);

        // 切换状态按钮
        ItemStack toggleBtn = new ItemStack(region.enabled ? Material.REDSTONE_BLOCK : Material.EMERALD_BLOCK);
        ItemMeta toggleMeta = toggleBtn.getItemMeta();
        toggleMeta.setDisplayName(region.enabled ? ChatColor.RED + "禁用此区域" : ChatColor.GREEN + "启用此区域");
        toggleBtn.setItemMeta(toggleMeta);
        gui.setItem(50, toggleBtn);

        player.openInventory(gui);
        playerGUIStates.put(player.getUniqueId(), new GUIState("region_detail", 0));
        GUIState state = playerGUIStates.get(player.getUniqueId());
        if (state != null) {
            state.selectedRegion = regionId;
        }
    }

    /**
     * 创建奖励显示物品
     */
    /**
     * 创建奖励显示物品（包含频率和上限信息）
     */
    private ItemStack createRewardDisplayItem(Reward reward) {
        // 确定材质
        Material material;
        switch (reward.type) {
            case "MONEY":
                material = Material.GOLD_INGOT;
                break;
            case "POINTS":
                material = Material.EMERALD;
                break;
            case "ITEM":
                material = reward.item != null ? reward.item : Material.CHEST;
                break;
            case "COMMAND":
                material = Material.COMMAND_BLOCK;
                break;
            default:
                material = Material.STONE;
        }

        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();

        // 设置显示名称
        String displayName = reward.displayName != null && !reward.displayName.isEmpty() ?
                ChatColor.YELLOW + reward.displayName : reward.getDisplayName();
        meta.setDisplayName(displayName);

        // 创建Lore列表
        List<String> lore = new ArrayList<>();

        // 基础信息
        lore.add(ChatColor.GRAY + "类型: " + reward.type);
        lore.add(ChatColor.GRAY + "触发几率: " + reward.chance + "%");

        // 根据奖励类型添加特定信息
        switch (reward.type) {
            case "MONEY":
                lore.add(ChatColor.GRAY + "金额: " + reward.amount);
                break;
            case "POINTS":
                lore.add(ChatColor.GRAY + "点数: " + reward.amount);
                break;
            case "ITEM":
                if (reward.item != null) {
                    lore.add(ChatColor.GRAY + "物品: " + getItemDisplayName(reward.item));
                    lore.add(ChatColor.GRAY + "数量: " + reward.itemAmount);
                }
                break;
            case "COMMAND":
                if (reward.command != null && !reward.command.isEmpty()) {
                    String cmdDisplay = reward.command.length() > 25 ?
                            reward.command.substring(0, 25) + "..." : reward.command;
                    lore.add(ChatColor.GRAY + "命令: " + cmdDisplay);
                }
                break;
        }

        // 分隔线
        lore.add("");
        lore.add(ChatColor.YELLOW + "=== 奖励设置 ===");

        // 频率和上限信息
        lore.add(ChatColor.GREEN + "✓ 奖励间隔: " + (rewardIntervalTicks / 20) + "秒");
        lore.add(ChatColor.GREEN + "✓ 每日上限: " + dailyLimit);
        lore.add(ChatColor.GREEN + "✓ 每周上限: " + weeklyLimit);
        lore.add(ChatColor.GREEN + "✓ 每日次数上限: " + getDailyRewardLimit() + "次");

        // 状态信息（模拟数据）
        lore.add("");
        lore.add(ChatColor.GRAY + "当前状态: " + ChatColor.GREEN + "正常发放");
        lore.add(ChatColor.GRAY + "平均发放间隔: " + (rewardIntervalTicks / 20) * (100 / reward.chance) + "秒");

        // 添加提示信息
        lore.add("");
        lore.add(ChatColor.DARK_GRAY + "----------------");
        lore.add(ChatColor.AQUA + "ℹ️ 提示: 保持在线即可自动获得奖励");

        meta.setLore(lore);
        item.setItemMeta(meta);

        return item;
    }



    /**
     * 获取每日奖励次数上限（可以从配置中读取）
     */
    private int getDailyRewardLimit() {
        return config.getInt("settings.daily-reward-limit", 100);
    }



    /**
     * 获取启用的区域数量
     */
    private int getEnabledRegionCount() {
        int count = 0;
        for (AfkRegion region : regions.values()) {
            if (region.enabled) count++;
        }
        return count;
    }

    //=================== GUI事件处理 ===================//

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;

        Player player = (Player) event.getWhoClicked();
        String title = event.getView().getTitle();
        ItemStack clickedItem = event.getCurrentItem();

        if (clickedItem == null || !clickedItem.hasItemMeta()) return;

        // 处理挂机池列表GUI点击
        if (title.startsWith(ChatColor.DARK_BLUE + "挂机池列表")) {
            event.setCancelled(true);
            handleRegionListClick(player, title, clickedItem, event.getSlot());
        }
        // 处理区域详情GUI点击
        else if (title.startsWith(ChatColor.DARK_BLUE + "挂机池详情")) {
            event.setCancelled(true);
            handleRegionDetailClick(player, title, clickedItem, event.getSlot());
        }
        // 处理管理GUI点击
        else if (title.equals(ChatColor.DARK_PURPLE + "挂机奖励管理")) {
            event.setCancelled(true);
            handleAdminGUIClick(player, clickedItem, event.getSlot());
        }
        // 在现有的GUI判断条件后添加
// 处理区域添加GUI点击
        else if (title.equals(ChatColor.DARK_BLUE + "添加挂机区域")) {
            event.setCancelled(true);
            handleRegionAddClick(player, clickedItem, event.getSlot());
        }
// 处理区域创建步骤GUI点击
        else if (title.startsWith(ChatColor.DARK_BLUE + "创建区域 - 步骤")) {
            event.setCancelled(true);
            handleRegionCreationClick(player, title, clickedItem, event.getSlot());
        }
    }

    /**
     * 处理玩家点击方块事件（用于设置坐标）
     */
    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        RegionCreationSession session = regionCreationSessions.get(player.getUniqueId());

        if (session == null) return;

        if (event.getAction() == Action.LEFT_CLICK_BLOCK &&
                event.getItem() != null &&
                event.getItem().getType() == Material.STICK) {

            event.setCancelled(true);
            Location clickedLoc = event.getClickedBlock().getLocation();

            if (session.step == 2) { // 设置坐标1
                session.pos1 = clickedLoc;
                session.step = 3;
                player.sendMessage(ChatColor.GREEN + "✓ 坐标1设置: " + formatLocation(clickedLoc));
                player.sendMessage(ChatColor.YELLOW + "请点击方块设置坐标2");
            } else if (session.step == 3) { // 设置坐标2
                session.pos2 = clickedLoc;
                session.step = 4;
                player.sendMessage(ChatColor.GREEN + "✓ 坐标2设置: " + formatLocation(clickedLoc));
                player.sendMessage(ChatColor.YELLOW + "坐标设置完成，打开确认界面...");

                // 打开确认GUI
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    openRegionCreationGUI(player, session);
                }, 10L);
            }
        }
    }

    /**
     * 处理区域添加GUI点击
     */
    private void handleRegionAddClick(Player player, ItemStack clickedItem, int slot) {
        String displayName = clickedItem.getItemMeta().getDisplayName();

        if (displayName.equals(ChatColor.GREEN + "开始创建区域")) {
            // 开始手动创建流程
            startManualRegionCreation(player);
        } else if (displayName.equals(ChatColor.YELLOW + "快捷创建（当前位置）")) {
            // 快捷创建
            quickCreateRegion(player);
        } else if (displayName.equals(ChatColor.RED + "命令行添加")) {
            // 显示命令行帮助
            showMainHelp(player);
        }
    }

    /**
     * 开始手动区域创建
     */
    /**
     * 开始手动区域创建
     */
    private void startManualRegionCreation(Player player) {
        player.sendMessage(ChatColor.YELLOW + "══════ 区域创建向导 ════════");
        player.sendMessage(ChatColor.GREEN + "✦ 请在聊天栏输入区域名称");
        player.sendMessage(ChatColor.GRAY + "提示: 区域名称应该简洁明了，如: 主城挂机区");
        player.sendMessage(ChatColor.GRAY + "取消创建请输入: " + ChatColor.RED + "取消");
        player.closeInventory();

        // 创建新的会话
        RegionCreationSession session = new RegionCreationSession("");
        session.step = 0;
        regionCreationSessions.put(player.getUniqueId(), session);
    }

    /**
     * 快捷创建区域
     */
    private void quickCreateRegion(Player player) {
        Location loc = player.getLocation();
        String world = loc.getWorld().getName();
        int x = loc.getBlockX();
        int y = loc.getBlockY();
        int z = loc.getBlockZ();

        // 生成唯一ID
        String regionId = "region_" + System.currentTimeMillis();

        // 创建以玩家为中心的区域，确保坐标在1.20.1范围内(-64-319)
        int minY = Math.max(-64, y - 2);   // 确保不低于-64
        int maxY = Math.min(319, y + 4);  // 确保不高于319

        AfkRegion region = new AfkRegion(regionId, world,
                x-5, minY, z-5,
                x+5, maxY, z+5, true);

        regions.put(regionId, region);
        saveRegionToConfig(region);

        player.sendMessage(ChatColor.GREEN + "✓ 区域创建成功: " + regionId);
        player.sendMessage(ChatColor.GRAY + "位置: " + world + " (" + (x-5) + "," + minY + "," + (z-5) + ") 到 (" + (x+5) + "," + maxY + "," + (z+5) + ")");
        player.sendMessage(ChatColor.GRAY + "坐标范围已适配1.20.1版本(-64-319)");

        // 重新打开区域列表
        Bukkit.getScheduler().runTaskLater(this, () -> {
            openRegionListGUI(player, 0);
        }, 10L);
    }

    // 在现有的 @EventHandler 方法旁边添加
    @EventHandler
    public void onPlayerChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        RegionCreationSession session = regionCreationSessions.get(player.getUniqueId());

        if (session == null) return;

        event.setCancelled(true); // 取消原始聊天消息

        String message = event.getMessage().trim();

        // 处理取消命令
        if (message.equalsIgnoreCase("取消")) {
            regionCreationSessions.remove(player.getUniqueId());
            player.sendMessage(ChatColor.YELLOW + "区域创建已取消");
            return;
        }

        // 根据步骤处理输入
        switch (session.step) {
            case 0: // 输入区域ID
                handleRegionIdInput(player, session, message);
                break;
            default:
                player.sendMessage(ChatColor.RED + "无效的输入步骤");
                break;
        }
    }

    /**
     * 处理区域ID输入
     */
    private void handleRegionIdInput(Player player, RegionCreationSession session, String input) {
        // 验证区域ID格式
        if (input.isEmpty() || input.length() > 16) {
            // 在 handleRegionIdInput 方法的世界选择部分后添加：
            player.sendMessage(ChatColor.YELLOW + "请从GUI中选择世界，或输入世界名称：");
            player.sendMessage(ChatColor.GRAY + "可用世界: " +
                    Bukkit.getWorlds().stream()
                            .map(World::getName)
                            .collect(Collectors.joining(", ")));
            return;
        }

        // 检查是否已存在
        if (regions.containsKey(input)) {
            player.sendMessage(ChatColor.RED + "区域ID已存在，请使用其他名称！");
            player.sendMessage(ChatColor.YELLOW + "请重新输入区域名称（输入'取消'退出创建）：");
            return;
        }

        // 验证ID格式（只允许字母、数字、下划线）
        if (!input.matches("^[a-zA-Z0-9_]+$")) {
            player.sendMessage(ChatColor.RED + "区域ID只能包含字母、数字和下划线！");
            player.sendMessage(ChatColor.YELLOW + "请重新输入区域名称（输入'取消'退出创建）：");
            return;
        }

        // 设置区域ID并进入下一步
        session.regionId = input;
        session.step = 1;

        player.sendMessage(ChatColor.GREEN + "✓ 区域名称设置: " + input);
        player.sendMessage(ChatColor.YELLOW + "══════ 下一步：选择世界 ════════");

        // 打开世界选择GUI
        Bukkit.getScheduler().runTask(this, () -> {
            openRegionCreationGUI(player, session);
        });
    }
    /**
     * 处理区域创建步骤GUI点击
     */
    private void handleRegionCreationClick(Player player, String title, ItemStack clickedItem, int slot) {
        String displayName = clickedItem.getItemMeta().getDisplayName();
        RegionCreationSession session = regionCreationSessions.get(player.getUniqueId());

        if (session == null) {
            player.sendMessage(ChatColor.RED + "创建会话已过期，请重新开始");
            player.closeInventory();
            return;
        }

        if (displayName.equals(ChatColor.YELLOW + "上一步")) {
            handlePreviousStep(player, session);
        } else if (displayName.equals(ChatColor.RED + "取消创建")) {
            cancelRegionCreation(player);
        } else {
            handleCurrentStep(player, session, displayName, slot);
        }
    }

    /**
     * 处理上一步
     */
    private void handlePreviousStep(Player player, RegionCreationSession session) {
        if (session.step > 0) {
            session.step--;
            openRegionCreationGUI(player, session);
        } else {
            openRegionAddGUI(player);
        }
    }

    /**
     * 取消区域创建
     */
    private void cancelRegionCreation(Player player) {
        regionCreationSessions.remove(player.getUniqueId());
        player.sendMessage(ChatColor.YELLOW + "区域创建已取消");
        openRegionAddGUI(player);
    }

    /**
     * 处理当前步骤
     */
    private void handleCurrentStep(Player player, RegionCreationSession session, String displayName, int slot) {
        switch (session.step) {
            case 1: // 世界选择
                handleWorldSelection(player, session, displayName, slot);
                break;
            case 4: // 确认创建
                handleConfirmation(player, session, displayName);
                break;
            default:
                player.sendMessage(ChatColor.YELLOW + "请按照提示完成当前步骤");
                break;
        }
    }

    /**
     * 处理世界选择
     */
    private void handleWorldSelection(Player player, RegionCreationSession session, String displayName, int slot) {
        if (slot >= 10 && slot <= 17) {
            int worldIndex = slot - 10;
            List<World> worlds = Bukkit.getWorlds();
            if (worldIndex < worlds.size()) {
                World selectedWorld = worlds.get(worldIndex);
                session.world = selectedWorld.getName();
                session.step = 2;
                player.sendMessage(ChatColor.GREEN + "✓ 世界选择: " + selectedWorld.getName());
                player.sendMessage(ChatColor.YELLOW + "请手持木棍点击方块设置坐标1");
                player.closeInventory();

                // 给玩家木棍
                giveSelectionTool(player);
            }
        }
    }

    /**
     * 处理确认创建
     */
    private void handleConfirmation(Player player, RegionCreationSession session, String displayName) {
        if (displayName.equals(ChatColor.GREEN + "确认创建")) {
            createFinalRegion(player, session);
        } else if (displayName.contains("启用状态") || displayName.contains("禁用状态")) {
            session.enabled = !session.enabled;
            openRegionCreationGUI(player, session);
        }
    }

    // 在createFinalRegion方法中添加提示
    private void createFinalRegion(Player player, RegionCreationSession session) {
        if (session.pos1 == null || session.pos2 == null) {
            player.sendMessage(ChatColor.RED + "坐标未设置完整");
            return;
        }

        if (regions.containsKey(session.regionId)) {
            player.sendMessage(ChatColor.RED + "区域ID已存在: " + session.regionId);
            return;
        }

        // 创建区域（构造函数会自动处理坐标范围）
        AfkRegion region = new AfkRegion(session.regionId, session.world,
                session.pos1.getBlockX(), session.pos1.getBlockY(), session.pos1.getBlockZ(),
                session.pos2.getBlockX(), session.pos2.getBlockY(), session.pos2.getBlockZ(),
                session.enabled);

        regions.put(session.regionId, region);
        saveRegionToConfig(region);

        player.sendMessage(ChatColor.GREEN + "✓ 区域创建成功: " + session.regionId);
        player.sendMessage(ChatColor.GRAY + "位置: " + region.getLocationString());
        player.sendMessage(ChatColor.GRAY + "坐标范围已自动适配1.20.1版本(-64-319)");

        // 清理会话
        regionCreationSessions.remove(player.getUniqueId());

        // 返回区域列表
        Bukkit.getScheduler().runTaskLater(this, () -> {
            openRegionListGUI(player, 0);
        }, 20L);
    }

    /**
     * 给玩家选择工具
     */
    private void giveSelectionTool(Player player) {
        ItemStack stick = new ItemStack(Material.STICK);
        ItemMeta meta = stick.getItemMeta();
        meta.setDisplayName(ChatColor.GOLD + "区域选择工具");
        meta.setLore(Arrays.asList(
                ChatColor.GRAY + "用于设置挂机区域坐标",
                ChatColor.YELLOW + "左键点击方块设置坐标"
        ));
        stick.setItemMeta(meta);

        player.getInventory().addItem(stick);
        player.sendMessage(ChatColor.YELLOW + "已获得区域选择工具，请点击方块设置坐标");
    }

    private void handleRegionListClick(Player player, String title, ItemStack clickedItem, int slot) {
        String displayName = clickedItem.getItemMeta().getDisplayName();
        GUIState state = playerGUIStates.get(player.getUniqueId());
        int currentPage = state != null ? state.currentPage : 0;

        if (displayName.equals(ChatColor.YELLOW + "上一页")) {
            openRegionListGUI(player, currentPage - 1);
        } else if (displayName.equals(ChatColor.YELLOW + "下一页")) {
            openRegionListGUI(player, currentPage + 1);
        } else if (displayName.equals(ChatColor.RED + "返回主菜单")) {
            openAdminGUI(player);
        } else if (slot >= 10 && slot <= 43 && Arrays.stream(CONTENT_SLOTS).anyMatch(s -> s == slot)) {
            // 点击区域物品，打开详情
            String regionName = ChatColor.stripColor(displayName);
            openRegionDetailGUI(player, regionName);
        }
    }

    private void handleRegionDetailClick(Player player, String title, ItemStack clickedItem, int slot) {
        String displayName = clickedItem.getItemMeta().getDisplayName();
        GUIState state = playerGUIStates.get(player.getUniqueId());
        String regionId = state != null ? state.selectedRegion : null;

        if (displayName.equals(ChatColor.YELLOW + "返回列表")) {
            openRegionListGUI(player, 0);
        } else if (displayName.contains("启用") || displayName.contains("禁用")) {
            if (regionId != null) {
                toggleRegionStatus(player, regionId);
                openRegionDetailGUI(player, regionId);
            }
        }
    }

    private void handleAdminGUIClick(Player player, ItemStack clickedItem, int slot) {
        String displayName = clickedItem.getItemMeta().getDisplayName();
        if (displayName.equals(ChatColor.GREEN + "挂机池管理")) {
            openRegionListGUI(player, 0);
        } else if (displayName.equals(ChatColor.GOLD + "奖励配置")) {
            player.sendMessage(ChatColor.YELLOW + "奖励配置功能开发中...");
        } else if (displayName.equals(ChatColor.AQUA + "全局统计")) {
            showGlobalStats(player);
        } else if (displayName.equals(ChatColor.YELLOW + "重载配置")) {
            reloadCommand(player);
        }
    }

    /**
     * 切换区域状态
     */
    private void toggleRegionStatus(Player player, String regionId) {
        AfkRegion region = regions.get(regionId);
        if (region != null) {
            region.enabled = !region.enabled;
            saveRegionConfig();
            player.sendMessage(ChatColor.GREEN + "区域 " + regionId + " 已" + (region.enabled ? "启用" : "禁用"));
        }
    }

    /**
     * 保存区域配置
     */
    private void saveRegionConfig() {
        for (Map.Entry<String, AfkRegion> entry : regions.entrySet()) {
            String path = "regions." + entry.getKey() + ".";
            config.set(path + "enabled", entry.getValue().enabled);
        }
        saveConfig();
    }

    /**
     * 显示全局统计
     */
    private void showGlobalStats(Player player) {
        player.sendMessage(ChatColor.GOLD + "=== 全局统计 ===");
        player.sendMessage(ChatColor.YELLOW + "总挂机池数量: " + regions.size());
        player.sendMessage(ChatColor.YELLOW + "已启用区域: " + getEnabledRegionCount());
        player.sendMessage(ChatColor.YELLOW + "奖励数量: " + rewards.size());
        player.sendMessage(ChatColor.YELLOW + "在线玩家: " + Bukkit.getOnlinePlayers().size());
    }

    //=================== 更新管理GUI ===================//

    private void openAdminGUI(Player player) {
        Inventory inv = Bukkit.createInventory(null, 27, ChatColor.DARK_PURPLE + "挂机奖励管理");

        // 区域管理按钮 - 更新为显示挂机池信息
        ItemStack regionBtn = new ItemStack(Material.MAP, 1);
        ItemMeta regionMeta = regionBtn.getItemMeta();
        regionMeta.setDisplayName(ChatColor.GREEN + "挂机池管理");
        regionMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "查看和管理所有挂机区域",
                ChatColor.GRAY + "当前区域数: " + regions.size(),
                ChatColor.GRAY + "已启用: " + getEnabledRegionCount(),
                ChatColor.GRAY + "点击打开挂机池列表"
        ));
        regionBtn.setItemMeta(regionMeta);
        inv.setItem(10, regionBtn);

        // 奖励配置按钮
        ItemStack rewardBtn = new ItemStack(Material.CHEST, 1);
        ItemMeta rewardMeta = rewardBtn.getItemMeta();
        rewardMeta.setDisplayName(ChatColor.GOLD + "奖励配置");
        rewardMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "管理挂机奖励",
                ChatColor.GRAY + "当前奖励数: " + rewards.size()
        ));
        rewardBtn.setItemMeta(rewardMeta);
        inv.setItem(12, rewardBtn);

        // 统计信息按钮
        ItemStack statsBtn = new ItemStack(Material.BOOK, 1);
        ItemMeta statsMeta = statsBtn.getItemMeta();
        statsMeta.setDisplayName(ChatColor.AQUA + "全局统计");
        statsMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "查看插件使用情况",
                ChatColor.GRAY + "在线玩家: " + Bukkit.getOnlinePlayers().size()
        ));
        statsBtn.setItemMeta(statsMeta);
        inv.setItem(14, statsBtn);

        // 重载配置按钮
        ItemStack reloadBtn = new ItemStack(Material.REDSTONE_TORCH, 1);
        ItemMeta reloadMeta = reloadBtn.getItemMeta();
        reloadMeta.setDisplayName(ChatColor.YELLOW + "重载配置");
        reloadMeta.setLore(Collections.singletonList(ChatColor.GRAY + "重新加载插件配置"));
        reloadBtn.setItemMeta(reloadMeta);
        inv.setItem(16, reloadBtn);

        player.openInventory(inv);
    }

    /**
     * 打开区域添加GUI
     */
    private void openRegionAddGUI(Player player) {
        Inventory gui = Bukkit.createInventory(null, REGION_CREATION_GUI_SIZE,
                ChatColor.DARK_BLUE + "添加挂机区域");

        // 信息说明
        ItemStack infoItem = new ItemStack(Material.BOOK);
        ItemMeta infoMeta = infoItem.getItemMeta();
        infoMeta.setDisplayName(ChatColor.AQUA + "添加新挂机区域");
        infoMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "通过以下方式添加区域:",
                ChatColor.WHITE + "1. 输入区域ID",
                ChatColor.WHITE + "2. 选择世界",
                ChatColor.WHITE + "3. 设置两个对角坐标",
                ChatColor.WHITE + "4. 确认创建",
                "",
                ChatColor.YELLOW + "点击开始创建"
        ));
        infoItem.setItemMeta(infoMeta);
        gui.setItem(4, infoItem);

        // 开始创建按钮
        ItemStack startBtn = new ItemStack(Material.GREEN_WOOL);
        ItemMeta startMeta = startBtn.getItemMeta();
        startMeta.setDisplayName(ChatColor.GREEN + "开始创建区域");
        startBtn.setItemMeta(startMeta);
        gui.setItem(11, startBtn);

        // 快捷创建按钮（以当前位置）
        ItemStack quickBtn = new ItemStack(Material.YELLOW_WOOL);
        ItemMeta quickMeta = quickBtn.getItemMeta();
        quickMeta.setDisplayName(ChatColor.YELLOW + "快捷创建（当前位置）");
        quickMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "以当前位置为中心",
                ChatColor.GRAY + "创建10x6x10的区域",
                "",
                ChatColor.YELLOW + "点击快速创建"
        ));
        quickBtn.setItemMeta(quickMeta);
        gui.setItem(13, quickBtn);

        // 命令帮助按钮
        ItemStack helpBtn = new ItemStack(Material.RED_WOOL);
        ItemMeta helpMeta = helpBtn.getItemMeta();
        helpMeta.setDisplayName(ChatColor.RED + "命令行添加");
        helpMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "查看命令行添加方式",
                "",
                ChatColor.YELLOW + "点击查看帮助"
        ));
        helpBtn.setItemMeta(helpMeta);
        gui.setItem(15, quickBtn);

        player.openInventory(gui);
    }

    /**
     * 打开区域创建步骤GUI
     */
    private void openRegionCreationGUI(Player player, RegionCreationSession session) {
        Inventory gui = Bukkit.createInventory(null, REGION_CREATION_GUI_SIZE,
                ChatColor.DARK_BLUE + "创建区域 - 步骤 " + (session.step + 1) + "/5");

        // 当前步骤显示
        ItemStack stepItem = new ItemStack(Material.MAP);
        ItemMeta stepMeta = stepItem.getItemMeta();
        stepMeta.setDisplayName(ChatColor.GOLD + "区域: " + session.regionId);

        List<String> stepLore = new ArrayList<>();
        stepLore.add(ChatColor.GRAY + "当前进度: " + (session.step + 1) + "/5");
        stepLore.add("");

        switch (session.step) {
            case 0:
                stepLore.add(ChatColor.YELLOW + "▶ 输入区域ID");
                stepLore.add(ChatColor.GRAY + "◉ 选择世界");
                stepLore.add(ChatColor.GRAY + "◉ 设置坐标1");
                stepLore.add(ChatColor.GRAY + "◉ 设置坐标2");
                stepLore.add(ChatColor.GRAY + "◉ 确认创建");
                stepLore.add("");
                stepLore.add(ChatColor.WHITE + "请在聊天栏输入区域ID");
                break;
            case 1:
                stepLore.add(ChatColor.GREEN + "◉ 区域ID: " + session.regionId);
                stepLore.add(ChatColor.YELLOW + "▶ 选择世界");
                stepLore.add(ChatColor.GRAY + "◉ 设置坐标1");
                stepLore.add(ChatColor.GRAY + "◉ 设置坐标2");
                stepLore.add(ChatColor.GRAY + "◉ 确认创建");
                stepLore.add("");
                stepLore.add(ChatColor.WHITE + "请选择世界");
                addWorldSelectionItems(gui, session);
                break;
            case 2:
                stepLore.add(ChatColor.GREEN + "◉ 区域ID: " + session.regionId);
                stepLore.add(ChatColor.GREEN + "◉ 世界: " + session.world);
                stepLore.add(ChatColor.YELLOW + "▶ 设置坐标1");
                stepLore.add(ChatColor.GRAY + "◉ 设置坐标2");
                stepLore.add(ChatColor.GRAY + "◉ 确认创建");
                stepLore.add("");
                stepLore.add(ChatColor.WHITE + "请手持木棍点击方块设置坐标1");
                break;
            case 3:
                stepLore.add(ChatColor.GREEN + "◉ 区域ID: " + session.regionId);
                stepLore.add(ChatColor.GREEN + "◉ 世界: " + session.world);
                stepLore.add(ChatColor.GREEN + "◉ 坐标1: " + formatLocation(session.pos1));
                stepLore.add(ChatColor.YELLOW + "▶ 设置坐标2");
                stepLore.add(ChatColor.GRAY + "◉ 确认创建");
                stepLore.add("");
                stepLore.add(ChatColor.WHITE + "请手持木棍点击方块设置坐标2");
                break;
            case 4:
                stepLore.add(ChatColor.GREEN + "◉ 区域ID: " + session.regionId);
                stepLore.add(ChatColor.GREEN + "◉ 世界: " + session.world);
                stepLore.add(ChatColor.GREEN + "◉ 坐标1: " + formatLocation(session.pos1));
                stepLore.add(ChatColor.GREEN + "◉ 坐标2: " + formatLocation(session.pos2));
                stepLore.add(ChatColor.YELLOW + "▶ 确认创建");
                stepLore.add("");
                stepLore.add(ChatColor.WHITE + "请确认区域信息并创建");
                addConfirmationItems(gui, session);
                break;
            default:
                // 对于其他步骤，添加继续按钮
                if (session.step == 2 || session.step == 3) {
                    addContinueButton(gui);
                }
                break;
        }

        stepMeta.setLore(stepLore);
        stepItem.setItemMeta(stepMeta);
        gui.setItem(4, stepItem);

        // 根据步骤显示不同内容
        switch (session.step) {
            case 1: // 世界选择
                addWorldSelectionItems(gui, session);
                break;
            case 4: // 确认创建
                addConfirmationItems(gui, session);
                break;
        }

        // 返回按钮
        ItemStack backBtn = new ItemStack(Material.ARROW);
        ItemMeta backMeta = backBtn.getItemMeta();
        backMeta.setDisplayName(ChatColor.YELLOW + "上一步");
        backBtn.setItemMeta(backMeta);
        gui.setItem(18, backBtn);

        // 取消按钮
        ItemStack cancelBtn = new ItemStack(Material.BARRIER);
        ItemMeta cancelMeta = cancelBtn.getItemMeta();
        cancelMeta.setDisplayName(ChatColor.RED + "取消创建");
        cancelBtn.setItemMeta(cancelMeta);
        gui.setItem(26, cancelBtn);

        player.openInventory(gui);
    }
    /**
     * 添加继续按钮（用于坐标设置步骤）
     */
    private void addContinueButton(Inventory gui) {
        ItemStack continueBtn = new ItemStack(Material.LIME_DYE);
        ItemMeta meta = continueBtn.getItemMeta();
        meta.setDisplayName(ChatColor.GREEN + "继续设置坐标");
        meta.setLore(Arrays.asList(
                ChatColor.GRAY + "点击继续坐标设置流程",
                ChatColor.GRAY + "或使用木棍点击方块设置坐标"
        ));
        continueBtn.setItemMeta(meta);
        gui.setItem(13, continueBtn);
    }
    private void addWorldSelectionItems(Inventory gui, RegionCreationSession session) {
        int slot = 10;
        for (World world : Bukkit.getWorlds()) {
            if (slot >= 17) break;

            ItemStack worldItem = new ItemStack(Material.GRASS_BLOCK);
            ItemMeta meta = worldItem.getItemMeta();
            meta.setDisplayName(ChatColor.GREEN + world.getName());
            meta.setLore(Arrays.asList(
                    ChatColor.GRAY + "环境: " + world.getEnvironment().name(),
                    ChatColor.GRAY + "种子: " + world.getSeed(),
                    "",
                    ChatColor.YELLOW + "点击选择此世界"
            ));
            worldItem.setItemMeta(meta);
            gui.setItem(slot, worldItem);
            slot++;
        }
    }

    private void addConfirmationItems(Inventory gui, RegionCreationSession session) {
        // 区域信息
        ItemStack infoItem = new ItemStack(Material.OAK_SIGN);
        ItemMeta infoMeta = infoItem.getItemMeta();
        infoMeta.setDisplayName(ChatColor.GOLD + "区域信息");

        List<String> infoLore = new ArrayList<>();
        infoLore.add(ChatColor.GRAY + "ID: " + session.regionId);
        infoLore.add(ChatColor.GRAY + "世界: " + session.world);
        infoLore.add(ChatColor.GRAY + "坐标1: " + formatLocation(session.pos1));
        infoLore.add(ChatColor.GRAY + "坐标2: " + formatLocation(session.pos2));
        infoLore.add(ChatColor.GRAY + "状态: " + (session.enabled ? "启用" : "禁用"));

        // 计算区域大小
        int sizeX = Math.abs(session.pos2.getBlockX() - session.pos1.getBlockX()) + 1;
        int sizeY = Math.abs(session.pos2.getBlockY() - session.pos1.getBlockY()) + 1;
        int sizeZ = Math.abs(session.pos2.getBlockZ() - session.pos1.getBlockZ()) + 1;
        infoLore.add(ChatColor.GRAY + "大小: " + sizeX + "×" + sizeY + "×" + sizeZ);

        infoMeta.setLore(infoLore);
        infoItem.setItemMeta(infoMeta);
        gui.setItem(13, infoItem);

        // 确认创建按钮
        ItemStack confirmBtn = new ItemStack(Material.GREEN_CONCRETE);
        ItemMeta confirmMeta = confirmBtn.getItemMeta();
        confirmMeta.setDisplayName(ChatColor.GREEN + "确认创建");
        confirmBtn.setItemMeta(confirmMeta);
        gui.setItem(11, confirmBtn);

        // 启用状态切换
        ItemStack toggleBtn = new ItemStack(session.enabled ? Material.LIME_DYE : Material.GRAY_DYE);
        ItemMeta toggleMeta = toggleBtn.getItemMeta();
        toggleMeta.setDisplayName(session.enabled ? ChatColor.GREEN + "启用状态" : ChatColor.RED + "禁用状态");
        toggleMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "创建后区域状态",
                "",
                ChatColor.YELLOW + "点击切换"
        ));
        toggleBtn.setItemMeta(toggleMeta);
        gui.setItem(15, toggleBtn);
    }

    /**
     * 格式化位置信息
     */
    private String formatLocation(Location loc) {
        if (loc == null) return "未设置";
        return loc.getBlockX() + "," + loc.getBlockY() + "," + loc.getBlockZ();
    }

    private void loadData() {
        dataFile = new File(getDataFolder(), "playerdata.yml");
        if (!dataFile.exists()) {
            try {
                dataFile.createNewFile();
            } catch (IOException e) {
                getLogger().warning("创建数据文件失败: " + e.getMessage());
            }
        }
        dataConfig = YamlConfiguration.loadConfiguration(dataFile);

        // 加载玩家数据
        playerDataMap.clear();
        for (String uuidStr : dataConfig.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(uuidStr);
                PlayerAfkData data = new PlayerAfkData();
                String path = uuidStr + ".";

                data.dailyEarnings = dataConfig.getDouble(path + "dailyEarnings", 0);
                data.weeklyEarnings = dataConfig.getDouble(path + "weeklyEarnings", 0);
                data.totalPoints = dataConfig.getDouble(path + "totalPoints", 0);
                data.totalAfkTime = dataConfig.getLong(path + "totalAfkTime", 0);
                data.lastResetDay = dataConfig.getInt(path + "lastResetDay", -1);
                data.lastResetWeek = dataConfig.getInt(path + "lastResetWeek", -1);

                // 修复：添加这两个字段的加载
                data.rewardCount = dataConfig.getInt(path + "rewardCount", 0);

                playerDataMap.put(uuid, data);
            } catch (IllegalArgumentException e) {
                getLogger().warning("无效的UUID格式: " + uuidStr);
            }
        }
    }

    private void saveData() {
        if (dataConfig == null) return;

        // 清空现有数据
        for (String key : dataConfig.getKeys(false)) {
            dataConfig.set(key, null);
        }

        // 保存玩家数据
        for (Map.Entry<UUID, PlayerAfkData> entry : playerDataMap.entrySet()) {
            String uuid = entry.getKey().toString();
            PlayerAfkData data = entry.getValue();
            String path = uuid + ".";

            dataConfig.set(path + "dailyEarnings", data.dailyEarnings);
            dataConfig.set(path + "weeklyEarnings", data.weeklyEarnings);
            dataConfig.set(path + "totalPoints", data.totalPoints);
            dataConfig.set(path + "totalAfkTime", data.totalAfkTime);
            dataConfig.set(path + "lastResetDay", data.lastResetDay);
            dataConfig.set(path + "lastResetWeek", data.lastResetWeek);
            dataConfig.set(path + "totalAfkTicks", data.totalAfkTicks);
            // 修复：添加这两个字段的保存
            dataConfig.set(path + "rewardCount", data.rewardCount);
        }

        try {
            dataConfig.save(dataFile);
        } catch (IOException e) {
            getLogger().warning("保存数据失败: " + e.getMessage());
        }
    }

    //=================== 经济系统 ===================//

    private void setupEconomy() {
        try {
            // Vault 经济设置
            Plugin eco = getServer().getPluginManager().getPlugin("Vault");
            if (eco != null) {
                try {
                    vaultEconomy = Bukkit.getServer().getServicesManager().getRegistration(
                            Class.forName("net.milkbowl.vault.economy.Economy")).getProvider();
                    getLogger().info("已连接Vault经济系统");
                } catch (Exception e) {
                    vaultEconomy = null;
                    getLogger().warning("连接Vault经济系统失败: " + e.getMessage());
                }
            }

            // PlayerPoints 检查
            Plugin points = getServer().getPluginManager().getPlugin("PlayerPoints");
            hasPlayerPoints = points != null;
            if (hasPlayerPoints) {
                getLogger().info("已检测到PlayerPoints插件");
            }

        } catch (Exception e) {
            getLogger().severe("经济系统初始化失败: " + e.getMessage());
        }
    }

    //=================== 核心挂机检测逻辑 ===================//

    private void startGlobalCheckTask() {
        if (globalMonitorTask != null && !globalMonitorTask.isCancelled()) {
            globalMonitorTask.cancel();
        }

        globalMonitorTask = new BukkitRunnable() {
            @Override
            public void run() {
                // 只检查需要监测的地图
                for (Map.Entry<String, Boolean> entry : worldMonitoringState.entrySet()) {
                    if (entry.getValue()) { // 地图正在监测中
                        String worldName = entry.getKey();
                        Set<UUID> playersInWorld = worldPlayerMap.get(worldName);

                        if (playersInWorld != null && !playersInWorld.isEmpty()) {
                            for (UUID playerId : playersInWorld) {
                                Player player = Bukkit.getPlayer(playerId);
                                if (player != null && player.isOnline()) {
                                    checkPlayerAfkStatus(player);
                                }
                            }
                        }
                    }
                }

                // 检查是否所有地图都没有玩家，如果是则停止全局任务
                boolean anyWorldMonitoring = worldMonitoringState.values().stream().anyMatch(state -> state);
                if (!anyWorldMonitoring) {
                    if (debugMode) {
                        getLogger().info("[DEBUG] 所有地图均无玩家，停止全局监测任务");
                    }
                    this.cancel();
                    globalMonitorTask = null;
                }
            }
        };

        globalMonitorTask.runTaskTimer(this, 0L, checkIntervalTicks);

        if (debugMode) {
            getLogger().info("[DEBUG] 启动优化版全局监测任务，检查间隔: " + checkIntervalTicks + "tick");
        }
    }

    /**
     * 初始化世界玩家跟踪
     */
    private void initializeWorldPlayerTracking() {
        // 清空现有数据
        worldPlayerMap.clear();
        worldMonitoringState.clear();

        // 初始化在线玩家
        for (Player player : Bukkit.getOnlinePlayers()) {
            String worldName = player.getWorld().getName();
            worldPlayerMap.computeIfAbsent(worldName, k -> ConcurrentHashMap.newKeySet())
                    .add(player.getUniqueId());
        }

        // 初始化地图监测状态
        for (String worldName : worldPlayerMap.keySet()) {
            checkAndStartWorldMonitoring(worldName);
        }

        getLogger().info("世界玩家跟踪初始化完成，监测地图: " +
                worldMonitoringState.entrySet().stream()
                        .filter(entry -> entry.getValue())
                        .map(Map.Entry::getKey)
                        .collect(Collectors.joining(", ")));
    }

    /**
     * 修改检查玩家状态的方法，简化逻辑
     */
    private void checkPlayerAfkStatus(Player player) {
        UUID uuid = player.getUniqueId();
        PlayerAfkData data = playerDataMap.computeIfAbsent(uuid, k -> new PlayerAfkData());

        // 检查是否在挂机区域
        String inRegion = checkPlayerInRegion(player);

        if (inRegion != null) {
            // 玩家在挂机区域
            if (data.currentRegion == null) {
                // 新进入挂机区域
                data.enterRegion(inRegion);
                startPlayerRewardTimer(player, data);
            }
            // 已经在区域中，计时器会自动更新动作栏
        } else {
            // 玩家不在挂机区域
            if (data.currentRegion != null) {
                // 刚离开挂机区域
                data.leaveRegion();
                stopPlayerRewardTimer(player);
                sendActionBar(player, ""); // 清除动作栏
            }
        }
    }

    /**
     * 启动玩家挂机区域计时器（持续显示动作栏）
     */
// 在奖励检查中直接使用tick计算
    private void startPlayerRewardTimer(Player player, PlayerAfkData data) {
        stopPlayerRewardTimer(player);

        BukkitRunnable task = new BukkitRunnable() {
            private int ticksSinceLastReward = 0;
            @Override
            public void run() {
                if (!player.isOnline() || data.currentRegion == null) {
                    cancel();
                    playerCheckTasks.remove(player.getUniqueId());
                    return;
                }

                // 更新动作栏
                updateActionBar(player, data);

                // 使用tick计数（更准确）
                ticksSinceLastReward++;
                data.addAfkTicks(1);

                if (ticksSinceLastReward >= rewardIntervalTicks) {
                    giveAfkRewards(player, data);
                    ticksSinceLastReward = 0; // 重置计数AfkRewards
                }
            }

            private void updateActionBar(Player player, PlayerAfkData data) {
                if (!config.getBoolean("settings.enable-action-bar", true)) {
                    return;
                }

                StringBuilder actionBar = new StringBuilder();

                // 当前区域信息
                if (data.currentRegion != null) {
                    actionBar.append(ChatColor.GREEN).append("📍 ").append(data.currentRegion);
                    actionBar.append(ChatColor.WHITE).append(" | ");
                }

                // 奖励统计
                int dailyLimit = getDailyRewardLimit();
                actionBar.append(ChatColor.YELLOW).append("🎯 ").append(data.dailyRewardCount)
                        .append("/").append(dailyLimit).append("次");
                actionBar.append(ChatColor.WHITE).append(" | ");

                // 今日收益
                double dailyLimitAmount = config.getDouble("settings.daily-limit", 1000.0);
                actionBar.append(ChatColor.AQUA).append("💰 ").append(String.format("%.1f", data.dailyEarnings))
                        .append("/").append(String.format("%.1f", dailyLimitAmount));
                actionBar.append(ChatColor.WHITE).append(" | ");

                // 使用tick计算倒计时（更准确）
                int remainingTicks = Math.max(0, rewardIntervalTicks - ticksSinceLastReward);
                int remainingSeconds = remainingTicks / 20;

                actionBar.append(ChatColor.GREEN).append("⏱ ");
                if (remainingSeconds > 0) {
                    long minutes = remainingSeconds / 60;
                    long seconds = remainingSeconds % 60;
                    actionBar.append(String.format("%d:%02d", minutes, seconds));
                } else {
                    actionBar.append("✓ 就绪");
                }

                // 发送动作栏
                sendActionBar(player, actionBar.toString());
            }
        };

        // 每秒更新一次动作栏（20 tick = 1秒）
        task.runTaskTimer(this, 0L, 1L); // 每tick执行一次
        playerCheckTasks.put(player.getUniqueId(), task);
    }

    private void stopPlayerRewardTimer(Player player) {
        BukkitRunnable task = playerCheckTasks.remove(player.getUniqueId());
        if (task != null) {
            task.cancel();
        }
    }

    private void giveAfkRewards(Player player, PlayerAfkData data) {
        getLogger().info("=== 奖励发放检查 ===");
        getLogger().info("玩家: " + player.getName());
        getLogger().info("当前区域: " + data.currentRegion);
        getLogger().info("累计时间: " + (data.totalAfkTicks / 20) + "秒");//还没写好
        getLogger().info("所需时间: " + (rewardIntervalTicks / 20) + "秒");

        // 检查奖励上限
        if (!data.canReceiveReward(dailyLimit, weeklyLimit, getDailyRewardLimit())) {
            if (data.dailyRewardCount >= getDailyRewardLimit()) {
                player.sendMessage(ChatColor.RED + "今日奖励次数已达上限 (" + getDailyRewardLimit() + "次)！");
            } else {
                player.sendMessage(ChatColor.RED + "已达到今日或本周奖励上限！");
            }
            return;
        }

        // 检查奖励上限
        if (!data.canReceiveReward(dailyLimit, weeklyLimit, getDailyRewardLimit())) {
            getLogger().info("已达到奖励上限，跳过奖励");
            return;
        }

        // 获取当前区域的奖励
        AfkRegion currentRegion = regions.get(data.currentRegion);
        List<Reward> regionRewards = getRewardsForRegion(currentRegion);

        // 发放每个奖励
        boolean receivedAny = false;
        List<String> rewardMessages = new ArrayList<>();

        for (Reward reward : regionRewards) {
            if (Math.random() * 100 <= reward.chance) {
                if (giveSingleReward(player, reward, data)) {
                    // 为每个奖励创建聊天消息
                    String rewardMsg = formatRewardChatMessage(reward);
                    rewardMessages.add(rewardMsg);
                    receivedAny = true;
                }
            }
        }

        if (receivedAny) {
            // 增加奖励计数
            data.rewardCount++;
            data.dailyRewardCount++;

            // 在聊天框显示所有获得的奖励
            sendRewardChatMessages(player, rewardMessages, data.dailyRewardCount, getDailyRewardLimit());

            // 播放音效
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.0f);

            // 记录日志
            getLogger().info("玩家 " + player.getName() + " 在区域 " + data.currentRegion +
                    " 获得奖励, 累计时间: " + (data.totalAfkTicks / 20) +
                    "秒, 当日次数: " + data.dailyRewardCount);
        }
    }

    /**
     * 格式化奖励聊天消息
     */
    private String formatRewardChatMessage(Reward reward) {
        switch (reward.type) {
            case "MONEY":
                return ChatColor.GREEN + "💰 +" + reward.amount + "金币";
            case "POINTS":
                return ChatColor.AQUA + "🎫 +" + reward.amount + "点券";
            case "ITEM":
                String itemName = getItemDisplayName(reward.item);
                return ChatColor.BLUE + "📦 " + itemName + " ×" + reward.itemAmount;
            case "COMMAND":
                return ChatColor.YELLOW + "⚡ 特殊奖励";
            default:
                return ChatColor.WHITE + "🎁 未知奖励";
        }
    }

    /**
     * 发送奖励聊天消息
     */
    private void sendRewardChatMessages(Player player, List<String> rewardMessages, int dailyCount, int dailyLimit) {
        if (rewardMessages.isEmpty()) return;

        // 发送分隔线
        player.sendMessage(ChatColor.GOLD + "══════ 挂机奖励 ══════════");

        // 发送每个奖励消息
        for (String rewardMsg : rewardMessages) {
            player.sendMessage(rewardMsg);
        }

        // 发送统计信息
        player.sendMessage(ChatColor.GRAY + "今日进度: " + ChatColor.YELLOW + dailyCount +
                ChatColor.GRAY + "/" + ChatColor.RED + dailyLimit + ChatColor.GRAY + " 次");

        // 播放音效
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
    }
    // 新增方法：获取区域对应的奖励
    private List<Reward> getRewardsForRegion(AfkRegion region) {
        List<Reward> regionRewards = new ArrayList<>();

        if (region != null && !region.rewardIds.isEmpty()) {
            // 使用区域特定的奖励
            for (String rewardId : region.rewardIds) {
                Reward reward = getRewardById(rewardId);
                if (reward != null) {
                    regionRewards.add(reward);
                }
            }
        }

        // 如果没有区域特定奖励，使用全局默认奖励
        if (regionRewards.isEmpty()) {
            regionRewards.addAll(getDefaultRewards());
        }

        return regionRewards;
    }

    // 新增方法：根据ID获取奖励
    private Reward getRewardById(String rewardId) {
        String path = "rewards." + rewardId + ".";
        if (config.contains(path + "type")) {
            try {
                String type = config.getString(path + "type", "MONEY").toUpperCase();
                double amount = config.getDouble(path + "amount", 10.0);
                String command = config.getString(path + "command", "");
                Material item = Material.matchMaterial(config.getString(path + "item", "STONE"));
                int itemAmount = config.getInt(path + "itemAmount", 1);
                double chance = config.getDouble(path + "chance", 100.0);
                String displayName = config.getString(path + "display-name", "");

                return new Reward(type, amount, command, item, itemAmount, chance, displayName);
            } catch (Exception e) {
                getLogger().warning("加载奖励 " + rewardId + " 时出错: " + e.getMessage());
            }
        }
        return null;
    }

    // 新增方法：获取默认奖励
    private List<Reward> getDefaultRewards() {
        List<Reward> defaultRewards = new ArrayList<>();

        // 添加一些基本的默认奖励
        defaultRewards.add(new Reward("MONEY", 5.0, "", null, 0, 80.0, "基础金钱奖励"));
        defaultRewards.add(new Reward("POINTS", 3.0, "", null, 0, 60.0, "基础点券奖励"));

        return defaultRewards;
    }

    private boolean giveSingleReward(Player player, Reward reward, PlayerAfkData data) {
        switch (reward.type) {
            case "MONEY":
                if (vaultEconomy != null) {
                    try {
                        //   相同的方式调用 Vault
                        double bal = (double) vaultEconomy.getClass().getMethod("getBalance", OfflinePlayer.class)
                                .invoke(vaultEconomy, player);
                        vaultEconomy.getClass().getMethod("depositPlayer", OfflinePlayer.class, double.class)
                                .invoke(vaultEconomy, player, reward.amount);
                        data.addEarnings(reward.amount);
                        return true;
                    } catch (Exception e) {
                        player.sendMessage(ChatColor.RED + "金钱奖励发放失败！");
                        getLogger().warning("发放金钱奖励失败: " + e.getMessage());
                        return false;
                    }
                } else {
                    player.sendMessage(ChatColor.RED + "经济系统未就绪！");
                    return false;
                }

            case "POINTS":
                if (hasPlayerPoints) {
                    try {
                        Plugin pp = getServer().getPluginManager().getPlugin("PlayerPoints");
                        if (pp == null) {
                            player.sendMessage(ChatColor.RED + "PlayerPoints插件未加载!");
                            return false;
                        }
                        //   相同的 PlayerPoints API 调用方式
                        Object api = pp.getClass().getMethod("getAPI").invoke(pp);
                        java.lang.reflect.Method give = api.getClass().getMethod("give", UUID.class, int.class);
                        Object result = give.invoke(api, player.getUniqueId(), (int) Math.round(reward.amount));

                        if (result instanceof Boolean && !(Boolean) result) {
                            player.sendMessage(ChatColor.RED + "点券发放失败!");
                            return false;
                        }
                        data.addPoints(reward.amount);
                        return true;
                    } catch (Exception e) {
                        player.sendMessage(ChatColor.RED + "点券奖励发放失败！");
                        getLogger().warning("发放点券奖励失败: " + e.getMessage());
                        return false;
                    }
                } else {
                    // 如果没有 PlayerPoints，使用内置点数系统
                    data.addPoints(reward.amount);
                    return true;
                }

            case "COMMAND":
                if (reward.command != null && !reward.command.isEmpty()) {
                    String formattedCmd = reward.command.replace("{player}", player.getName());
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), formattedCmd);
                    return true;
                }
                break;

            case "ITEM":
                if (reward.item != null) {
                    ItemStack item = new ItemStack(reward.item, reward.itemAmount);
                    HashMap<Integer, ItemStack> leftOver = player.getInventory().addItem(item);
                    if (leftOver.isEmpty()) {
                        return true;
                    } else {
                        player.sendMessage(ChatColor.RED + "背包空间不足，物品奖励发放失败！");
                        return false;
                    }
                }
                break;
        }
        return false;
    }

    //=================== 区域检测 ===================//

    private String checkPlayerInRegion(Player player) {
        for (AfkRegion region : regions.values()) {
            if (region.isInRegion(player)) {
                return region.id;
            }
        }
        return null;
    }

    //=================== 命令处理 ===================//

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("afkrewards")) return false;

        if (args.length == 0) {
            showMainHelp(sender);
            return true;
        }

        String subCmd = args[0].toLowerCase();
        switch (subCmd) {
            case "reload":
                return reloadCommand(sender);
            case "check":
                return checkCommand(sender);
            case "stats":
                return statsCommand(sender);
            case "region":
                return regionCommand(sender, args);
            case "admin":
                return adminCommand(sender);
            // 在 onCommand 方法的 switch 语句中添加
            case "debug":
                if (args.length > 1 && args[1].equalsIgnoreCase("toggle")) {
                    return toggleDebugCommand(sender);
                }
                return debugCommand(sender);
// 添加调试方法
            default:
                showMainHelp(sender);
                return true;
        }
    }
    // 添加调试模式切换方法
    private boolean toggleDebugCommand(CommandSender sender) {
        if (!sender.hasPermission("afkrewards.admin")) {
            sender.sendMessage(ChatColor.RED + "无权限！");
            return true;
        }

        debugMode = !debugMode;
        sender.sendMessage(ChatColor.YELLOW + "调试模式: " + (debugMode ? ChatColor.GREEN + "开启" : ChatColor.RED + "关闭"));

        if (debugMode) {
            getLogger().info("调试模式已开启 - " + sender.getName());
        }
        return true;
    }
    /**
     * 增强的调试命令 - 显示详细运行状态
     */
    private boolean debugCommand(CommandSender sender) {
        sender.sendMessage(ChatColor.GOLD + "=== 挂机插件调试信息 ===");

        // 基础信息
        sender.sendMessage(ChatColor.YELLOW + "配置文件路径: " + getDataFolder().getAbsolutePath());
        sender.sendMessage(ChatColor.YELLOW + "配置文件存在: " + new File(getDataFolder(), "config.yml").exists());

        // 内存状态
        sender.sendMessage(ChatColor.YELLOW + "内存中的区域数量: " + regions.size());
        sender.sendMessage(ChatColor.YELLOW + "内存中的奖励数量: " + rewards.size());
        sender.sendMessage(ChatColor.YELLOW + "在线玩家数据: " + playerDataMap.size());

        // 性能优化状态
        sender.sendMessage(ChatColor.YELLOW + "监测中的地图数量: " +
                worldMonitoringState.values().stream().filter(state -> state).count());
        sender.sendMessage(ChatColor.YELLOW + "全局监测任务状态: " +
                (globalMonitorTask != null && !globalMonitorTask.isCancelled() ? "运行中" : "已停止"));
        sender.sendMessage(ChatColor.YELLOW + "调试模式: " + (debugMode ? "开启" : "关闭"));

        // 地图监测详情
        sender.sendMessage(ChatColor.GOLD + "=== 地图监测详情 ===");
        for (Map.Entry<String, Boolean> entry : worldMonitoringState.entrySet()) {
            String worldName = entry.getKey();
            boolean isMonitoring = entry.getValue();
            Set<UUID> players = worldPlayerMap.getOrDefault(worldName, Collections.emptySet());
            int regionCount = (int) regions.values().stream()
                    .filter(region -> region.world.equalsIgnoreCase(worldName) && region.enabled)
                    .count();

            String status = isMonitoring ? ChatColor.GREEN + "监测中" : ChatColor.RED + "已停止";
            sender.sendMessage(ChatColor.WHITE + "• " + worldName + ": " + status +
                    ChatColor.GRAY + " (玩家:" + players.size() + ", 区域:" + regionCount + ")");
        }

        // 挂机区域状态
        sender.sendMessage(ChatColor.GOLD + "=== 挂机区域状态 ===");
        for (AfkRegion region : regions.values()) {
            String status = region.enabled ? ChatColor.GREEN + "启用" : ChatColor.RED + "禁用";
            int playersInRegion = getPlayersInRegion(region);
            sender.sendMessage(ChatColor.WHITE + "• " + region.id + ": " + status +
                    ChatColor.GRAY + " (玩家:" + playersInRegion + ", 世界:" + region.world + ")");
        }

        // 任务状态
        sender.sendMessage(ChatColor.GOLD + "=== 任务状态 ===");
        sender.sendMessage(ChatColor.YELLOW + "玩家检查任务: " + playerCheckTasks.size());
        sender.sendMessage(ChatColor.YELLOW + "检查间隔: " + (checkIntervalTicks / 20) + "秒");
        sender.sendMessage(ChatColor.YELLOW + "奖励间隔: " + (rewardIntervalTicks / 20) + "秒");

        // 经济系统状态
        sender.sendMessage(ChatColor.GOLD + "=== 经济系统状态 ===");
        sender.sendMessage(ChatColor.YELLOW + "Vault经济: " + (vaultEconomy != null ? "已连接" : "未连接"));
        sender.sendMessage(ChatColor.YELLOW + "PlayerPoints: " + (hasPlayerPoints ? "已检测" : "未检测"));

        // 在线玩家统计
        sender.sendMessage(ChatColor.GOLD + "=== 在线玩家统计 ===");
        sender.sendMessage(ChatColor.YELLOW + "总在线玩家: " + Bukkit.getOnlinePlayers().size());
        for (World world : Bukkit.getWorlds()) {
            int worldPlayerCount = world.getPlayers().size();
            if (worldPlayerCount > 0) {
                sender.sendMessage(ChatColor.WHITE + "• " + world.getName() + ": " +
                        ChatColor.GREEN + worldPlayerCount + " 玩家");
            }
        }

        return true;
    }

    /**
     * 获取区域内的玩家数量
     */
    private int getPlayersInRegion(AfkRegion region) {
        int count = 0;
        Set<UUID> playersInWorld = worldPlayerMap.get(region.world);
        if (playersInWorld != null) {
            for (UUID playerId : playersInWorld) {
                Player player = Bukkit.getPlayer(playerId);
                if (player != null && region.isInRegion(player)) {
                    count++;
                }
            }
        }
        return count;
    }

    private boolean reloadCommand(CommandSender sender) {
        if (!sender.hasPermission("afkrewards.admin")) {
            sender.sendMessage(ChatColor.RED + "无权限！");
            return true;
        }

        loadConfig();
        sender.sendMessage(ChatColor.GREEN + "配置已重载！");
        return true;
    }

    private boolean checkCommand(CommandSender sender) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + "只能玩家使用此命令！");
            return true;
        }

        Player player = (Player) sender;
        String inRegion = checkPlayerInRegion(player);

        if (inRegion != null) {
            player.sendMessage(ChatColor.GREEN + "你当前在挂机区域: " + inRegion);
        } else {
            player.sendMessage(ChatColor.RED + "你不在任何挂机区域内");
        }
        return true;
    }

    private boolean statsCommand(CommandSender sender) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + "只能玩家使用此命令！");
            return true;
        }

        Player player = (Player) sender;
        PlayerAfkData data = playerDataMap.get(player.getUniqueId());
        if (data == null) data = new PlayerAfkData();

        player.sendMessage(ChatColor.GOLD + "=== 你的挂机统计 ===");
        player.sendMessage(ChatColor.YELLOW + "今日收益: " + data.dailyEarnings + "/" + dailyLimit);
        player.sendMessage(ChatColor.YELLOW + "本周收益: " + data.weeklyEarnings + "/" + weeklyLimit);
        player.sendMessage(ChatColor.AQUA + "总点券: " + data.totalPoints);
        player.sendMessage(ChatColor.GREEN + "总挂机时间: " + formatTime(data.totalAfkTime));
        player.sendMessage(ChatColor.GREEN + "当日奖励次数: " + data.dailyRewardCount + "/" + getDailyRewardLimit());

        if (data.currentRegion != null) {
            player.sendMessage(ChatColor.GREEN + "当前区域: " + data.currentRegion);
            player.sendMessage(ChatColor.GREEN + "累计时间: "+(data.totalAfkTicks / 20)+"秒");
        } else {
            player.sendMessage(ChatColor.GRAY + "当前区域: 无");
        }

        return true;
    }

    private boolean regionCommand(CommandSender sender, String[] args) {
        if (args.length < 2) {
            sender.sendMessage(ChatColor.YELLOW + "用法: /afkrewards region <list|info|add>");
            return true;
        }

        String subCommand = args[1].toLowerCase();
        switch (subCommand) {
            case "list":
                return handleRegionList(sender);
            case "info":
                return handleRegionInfo(sender, args);
            case "add":
                return handleRegionAdd(sender, args);
            default:
                sender.sendMessage(ChatColor.RED + "未知子命令: " + subCommand);
                return true;
        }
    }

    private boolean handleRegionAdd(CommandSender sender, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + "只能玩家使用此命令！");
            return true;
        }

        if (!sender.hasPermission("afkrewards.admin")) {
            sender.sendMessage(ChatColor.RED + "无权限！");
            return true;
        }

        Player player = (Player) sender;

        if (args.length < 3) {
            // 打开GUI添加界面
            openRegionAddGUI(player);
            return true;
        }

        // 命令行添加区域
        String regionId = args[2];

        if (regions.containsKey(regionId)) {
            player.sendMessage(ChatColor.RED + "区域ID已存在: " + regionId);
            return true;
        }

        if (args.length == 10) {
            // 完整参数: /afkrewards region add <id> <world> <x1> <y1> <z1> <x2> <y2> <z2>
            try {
                String world = args[3];
                int x1 = Integer.parseInt(args[4]);
                int y1 = Integer.parseInt(args[5]);
                int z1 = Integer.parseInt(args[6]);
                int x2 = Integer.parseInt(args[7]);
                int y2 = Integer.parseInt(args[8]);
                int z2 = Integer.parseInt(args[9]);

                AfkRegion region = new AfkRegion(regionId, world, x1, y1, z1, x2, y2, z2, true);
                regions.put(regionId, region);
                saveRegionToConfig(region);

                player.sendMessage(ChatColor.GREEN + "区域添加成功: " + regionId);
                player.sendMessage(ChatColor.GRAY + "位置: " + region.getLocationString());

            } catch (NumberFormatException e) {
                player.sendMessage(ChatColor.RED + "坐标参数必须是数字！");
                player.sendMessage(ChatColor.YELLOW + "用法: /afkrewards region add <id> <world> <x1> <y1> <z1> <x2> <y2> <z2>");
            }
        } else if (args.length == 4 && args[3].equalsIgnoreCase("here")) {
            // 快捷方式: /afkrewards region add <id> here
            Location loc = player.getLocation();
            String world = loc.getWorld().getName();
            int x = loc.getBlockX();
            int y = loc.getBlockY();
            int z = loc.getBlockZ();

            // 创建以玩家为中心的小区域
            AfkRegion region = new AfkRegion(regionId, world, x-5, y-2, z-5, x+5, y+4, z+5, true);
            regions.put(regionId, region);
            saveRegionToConfig(region);

            player.sendMessage(ChatColor.GREEN + "区域添加成功: " + regionId);
            player.sendMessage(ChatColor.GRAY + "以当前位置为中心创建了10x6x10的区域");
        } else {
            player.sendMessage(ChatColor.YELLOW + "用法:");
            player.sendMessage(ChatColor.WHITE + "/afkrewards region add <id> - 打开GUI添加界面");
            player.sendMessage(ChatColor.WHITE + "/afkrewards region add <id> here - 以当前位置创建区域");
            player.sendMessage(ChatColor.WHITE + "/afkrewards region add <id> <world> <x1> <y1> <z1> <x2> <y2> <z2> - 完整参数");
        }

        return true;
    }

    private boolean handleRegionInfo(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage(ChatColor.YELLOW + "用法: /afkrewards region info <区域名>");
            return true;
        }

        String regionId = args[2];
        AfkRegion region = regions.get(regionId);

        if (region == null) {
            sender.sendMessage(ChatColor.RED + "区域不存在: " + regionId);
            sender.sendMessage(ChatColor.YELLOW + "可用区域: " + String.join(", ", regions.keySet()));
            return true;
        }

        // 显示区域详细信息
        sender.sendMessage(ChatColor.GOLD + "=== 区域信息: " + regionId + " ===");
        sender.sendMessage(ChatColor.YELLOW + "世界: " + region.world);
        sender.sendMessage(ChatColor.YELLOW + "最小坐标: " + region.minX + "," + region.minY + "," + region.minZ);
        sender.sendMessage(ChatColor.YELLOW + "最大坐标: " + region.maxX + "," + region.maxY + "," + region.maxZ);
        sender.sendMessage(ChatColor.YELLOW + "状态: " + (region.enabled ? ChatColor.GREEN + "已启用" : ChatColor.RED + "已禁用"));
        sender.sendMessage(ChatColor.YELLOW + "范围: " + region.getLocationString());

        // 显示该区域的奖励信息
        sender.sendMessage(ChatColor.GOLD + "奖励配置:");
        if (rewards.isEmpty()) {
            sender.sendMessage(ChatColor.GRAY + "  暂无奖励配置");
        } else {
            for (int i = 0; i < rewards.size(); i++) {
                Reward reward = rewards.get(i);
                sender.sendMessage(ChatColor.WHITE + "  " + (i + 1) + ". " + reward.getDisplayName());
            }
        }

        return true;
    }

    private boolean handleRegionList(CommandSender sender) {
        getLogger().info("处理区域列表命令，当前区域数量: " + regions.size());

        if (regions.isEmpty()) {
            sender.sendMessage(ChatColor.RED + "❌ 没有已配置的挂机区域！");
            sender.sendMessage(ChatColor.YELLOW + "请检查 config.yml 文件中的 regions 配置段");
            return true;
        }

        if (sender instanceof Player) {
            openRegionListGUI((Player) sender, 0);
        } else {
            // 控制台显示
            sender.sendMessage(ChatColor.GOLD + "=== 已配置的挂机区域 ===");
            for (String regionId : regions.keySet()) {
                AfkRegion region = regions.get(regionId);
                String status = region.enabled ? ChatColor.GREEN + "启用" : ChatColor.RED + "禁用";
                sender.sendMessage(ChatColor.YELLOW + "- " + regionId + " " + status);
                sender.sendMessage(ChatColor.GRAY + "  位置: " + region.getLocationString());
            }
        }
        return true;
    }

    private boolean adminCommand(CommandSender sender) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + "只能玩家使用此命令！");
            return true;
        }

        if (!sender.hasPermission("afkrewards.admin")) {
            sender.sendMessage(ChatColor.RED + "无权限！");
            return true;
        }

        Player player = (Player) sender;
        openAdminGUI(player);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> completions = new ArrayList<>();

        if (args.length == 1) {
            // 第一级命令补全
            completions.addAll(Arrays.asList("reload", "check", "stats", "region", "admin", "help", "debug"));
            if (sender.hasPermission("afkrewards.admin")) {
                completions.addAll(Arrays.asList("region", "admin", "reload"));
            }
        } else if (args.length == 2) {
            // 第二级命令补全（region子命令）
            if (args[0].equalsIgnoreCase("region")) {
                completions.addAll(Arrays.asList("list", "info", "add", "delete", "toggle"));
                if (!sender.hasPermission("afkrewards.admin")) {
                    completions.remove("add");
                    completions.remove("delete");
                    completions.remove("toggle");
                }
            }
        } else if (args.length == 3) {
            // 第三级参数补全
            if (args[0].equalsIgnoreCase("region")) {
                if (args[1].equalsIgnoreCase("info") || args[1].equalsIgnoreCase("delete") || args[1].equalsIgnoreCase("toggle")) {
                    // 为info、delete、toggle命令补全区域名称
                    completions.addAll(regions.keySet());
                } else if (args[1].equalsIgnoreCase("add")) {
                    // 为add命令提供建议ID
                    completions.add("spawn");
                    completions.add("mine");
                    completions.add("farm");
                    completions.add("shop");
                    completions.add("pvp");
                    completions.add("new_region");
                }
            }
        } else if (args.length == 4 && args[0].equalsIgnoreCase("region") && args[1].equalsIgnoreCase("add")) {
            // 第四级参数补全（region add命令的第四个参数）
            completions.add("here");
            // 添加世界名称补全
            for (World world : Bukkit.getWorlds()) {
                completions.add(world.getName());
            }
        } else if (args.length >= 5 && args.length <= 9 && args[0].equalsIgnoreCase("region") && args[1].equalsIgnoreCase("add")) {
            // 为坐标参数提供提示
            if (sender instanceof Player) {
                Player player = (Player) sender;
                Location loc = player.getLocation();
                switch (args.length) {
                    case 5: // x1
                        completions.add(String.valueOf(loc.getBlockX()));
                        break;
                    case 6: // y1
                        completions.add(String.valueOf(loc.getBlockY()));
                        completions.add(String.valueOf(Math.max(-64, loc.getBlockY()))); // 确保不低于-64
                        break;
                    case 7: // z1
                        completions.add(String.valueOf(loc.getBlockZ()));
                        break;
                    case 8: // x2
                        completions.add(String.valueOf(loc.getBlockX() + 10));
                        break;
                    case 9: // y2
                        completions.add(String.valueOf(loc.getBlockY() + 5));
                        completions.add(String.valueOf(Math.min(319, loc.getBlockY() + 5)));
                        break;
                    case 10: // z2
                        completions.add(String.valueOf(loc.getBlockZ() + 10));
                        break;
                }
            }
        }

        // 过滤补全列表（只显示以当前输入开头的选项）
        if (!args[args.length - 1].isEmpty()) {
            completions.removeIf(s -> !s.toLowerCase().startsWith(args[args.length - 1].toLowerCase()));
        }

        return completions;
    }

    //=================== 事件处理 ===================//

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        // 只在坐标改变时处理（忽略视角转动）
        if (event.getFrom().getBlockX() == event.getTo().getBlockX() &&
                event.getFrom().getBlockY() == event.getTo().getBlockY() &&
                event.getFrom().getBlockZ() == event.getTo().getBlockZ()) {
            return;
        }

        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        PlayerAfkData data = playerDataMap.computeIfAbsent(uuid, k -> new PlayerAfkData());

        // 检查区域变化
        String inRegion = checkPlayerInRegion(player);

        if (inRegion != null) {
            // 玩家在挂机区域
            if (data.currentRegion == null) {
                // 新进入挂机区域
                data.enterRegion(inRegion);
                startPlayerRewardTimer(player, data);

                // 发送进入提示
                sendTitle(player,
                        ChatColor.GREEN + "🎯 已进入挂机区域",
                        ChatColor.YELLOW + "区域: " + inRegion,
                        10, 60, 10
                );
                player.playSound(player.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1.0f, 1.0f);
            }
        } else {
            // 玩家不在挂机区域
            if (data.currentRegion != null) {
                // 刚离开挂机区域
                String previousRegion = data.currentRegion;
                data.leaveRegion();
                stopPlayerRewardTimer(player);

                // 清除动作栏
                sendActionBar(player, "");

                // 发送离开提示
                sendTitle(player,
                        ChatColor.YELLOW + "👋 已离开挂机区域",
                        ChatColor.GRAY + "挂机奖励已暂停",
                        10, 60, 10
                );
            }
        }
    }


    //=================== 工具方法 ===================//

    /**
     * 格式化时间（毫秒转为可读格式）
     */
    private String formatTime(long milliseconds) {
        long seconds = milliseconds / 1000;
        long minutes = seconds / 60;
        long hours = minutes / 60;

        if (hours > 0) {
            return hours + "小时" + (minutes % 60) + "分钟";
        } else if (minutes > 0) {
            return minutes + "分钟" + (seconds % 60) + "秒";
        } else {
            return seconds + "秒";
        }
    }

    private void showMainHelp(CommandSender sender) {
        sender.sendMessage(ChatColor.GOLD + "=== 挂机奖励系统帮助 ===");
        sender.sendMessage(ChatColor.YELLOW + "/afkrewards check" + ChatColor.WHITE + " - 检查是否在挂机区域");
        sender.sendMessage(ChatColor.YELLOW + "/afkrewards stats" + ChatColor.WHITE + " - 查看个人统计");
        sender.sendMessage(ChatColor.YELLOW + "/afkrewards region list" + ChatColor.WHITE + " - 列出所有区域");
        sender.sendMessage(ChatColor.YELLOW + "/afkrewards region info <区域>" + ChatColor.WHITE + " - 查看区域信息");
        sender.sendMessage(ChatColor.YELLOW + "/afkrewards region add <id> here");
        sender.sendMessage(ChatColor.GRAY + "  - 以当前位置创建10x6x10区域");
        if (sender.hasPermission("afkrewards.admin")) {
            sender.sendMessage(ChatColor.YELLOW + "/afkrewards admin" + ChatColor.WHITE + " - 管理界面");
            sender.sendMessage(ChatColor.YELLOW + "/afkrewards reload" + ChatColor.WHITE + " - 重载配置");
        }
    }
    //=================== 配置文件生成 ===================//

    @Override
    public void saveDefaultConfig() {
        if (!getDataFolder().exists()) {
            getDataFolder().mkdirs();
        }

        File configFile = new File(getDataFolder(), "config.yml");
        if (!configFile.exists()) {
            getLogger().info("创建默认配置文件...");
            try {
                // 确保文件正确创建
                if (configFile.createNewFile()) {
                    try (PrintWriter writer = new PrintWriter(new FileWriter(configFile, StandardCharsets.UTF_8))) {
                        writer.println("# 挂机奖励插件配置");
                        writer.println();
                        writer.println("settings:");
                        writer.println("  check-interval: 5");
                        writer.println("  reward-interval: 20");//改为20秒
                        writer.println("  daily-limit: 1000.0");
                        writer.println("  weekly-limit: 5000.0");
                        writer.println("  daily-reward-limit: 100");
                        writer.println("  enable-action-bar: true");
                        writer.println("  enable-title-messages: true");
                        writer.println();
                        writer.println("# 挂机区域定义 - 1.20.1版本坐标范围(-64-319)");
                        writer.println("regions:");
                        writer.println("  spawn:");
                        writer.println("    world: world");
                        writer.println("    minX: -10");
                        writer.println("    minY: -64");    // 修改为1.20.1最低坐标
                        writer.println("    minZ: -10");
                        writer.println("    maxX: 10");
                        writer.println("    maxY: 319");   // 修改为1.20.1最高坐标
                        writer.println("    maxZ: 10");
                        writer.println("    enabled: true");
                        writer.println();
                        writer.println("# 奖励配置");
                        writer.println("rewards:");
                        writer.println("  money_reward:");
                        writer.println("    type: MONEY");
                        writer.println("    amount: 10.0");
                        writer.println("    chance: 100.0");
                        writer.println("    display-name: 基础金钱奖励");
                        writer.println();
                        writer.println("  points_reward:");
                        writer.println("    type: POINTS");
                        writer.println("    amount: 5.0");
                        writer.println("    chance: 50.0");
                        writer.println("    display-name: 点券奖励");

                        getLogger().info("默认配置文件创建成功！");
                    }
                }
            } catch (IOException e) {
                getLogger().severe("创建配置文件失败: " + e.getMessage());
                e.printStackTrace();
            }
        } else {
            getLogger().info("配置文件已存在，跳过创建");
        }
    }
    /**
     * 验证配置完整性
     */
    private void validateConfig() {
        // 检查奖励间隔是否合理
        if ((rewardIntervalTicks / 20) < 10) {
            getLogger().warning("奖励间隔 " + (rewardIntervalTicks / 20) + " 秒过短，建议至少10秒");
            rewardIntervalTicks = 400; // 设置为默认20秒
        }
        if ((rewardIntervalTicks / 20) > 3600) {
            getLogger().warning("奖励间隔 " + (rewardIntervalTicks / 20) + " 秒过长，建议最多3600秒(1小时)");
            rewardIntervalTicks = 6000; // 设置为默认5分钟
        }
        getLogger().info("最终奖励间隔: " + rewardIntervalTicks + "秒");

        // 检查必要配置项
        if (!config.contains("regions") || config.getConfigurationSection("regions") == null) {
            getLogger().warning("配置文件中缺少有效的regions部分，将创建示例区域");

            // 自动创建示例区域（使用1.20.1坐标范围）
            AfkRegion exampleRegion = new AfkRegion("example", "world", -10, -64, -10, 10, 319, 10, true);
            regions.put("example", exampleRegion);
            saveRegionToConfig(exampleRegion);

            getLogger().info("已创建示例区域: example");
        }

        // 检查奖励配置
        if (!config.contains("rewards") || config.getConfigurationSection("rewards") == null) {
            getLogger().warning("配置文件中缺少有效的rewards部分");
        }
    }
    private void saveRegionToConfig(AfkRegion region) {
        String path = "regions." + region.id + ".";
        config.set(path + "world", region.world);
        config.set(path + "minX", region.minX);
        config.set(path + "minY", region.minY);
        config.set(path + "minZ", region.minZ);
        config.set(path + "maxX", region.maxX);
        config.set(path + "maxY", region.maxY);
        config.set(path + "maxZ", region.maxZ);
        config.set(path + "enabled", region.enabled);

        // 保存区域奖励配置
        if (!region.rewardIds.isEmpty()) {
            config.set(path + "rewards", region.rewardIds);
        }
        saveConfig();
    }
}