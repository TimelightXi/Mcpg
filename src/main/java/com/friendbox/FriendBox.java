package com.friendbox;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.*;
import java.util.*;

/**
 * @pluginName FriendBox
 * @author ScriptIrc Engine
 * @version 2.3
 * @description 好友+私信一体化：聊天记录箱子GUI可随时翻看（每条消息一个物品），写信聊天输入即时送达，消息入库；未读提醒、好友申请列表化处理（不弹窗）、黑名单管理、/friend 默认开菜单
 * [command]community|社区中心单入口（别名shequ）:帖子广场+好友私信[/command]
 * [command]friend|主命令:add/remove/msg/stats/help，无参数直接开菜单[/command]
 * [Permission]friend.admin|管理插件所有功能的权限[/Permission]
 */
public class FriendBox extends JavaPlugin implements Listener, TabCompleter {

    private Connection connection;
    private final Map<UUID, Set<UUID>> friendMap = new HashMap<>();
    // v2.3：好友申请不再自动弹窗，改为主界面[好友申请]按钮查看列表逐条处理
    /** 处理某条申请时的目标申请人<玩家, 申请人>（先开界面后登记） */
    private final Map<UUID, UUID> pendingRequestDecision = new HashMap<>();
    private final Map<UUID, Set<UUID>> blacklistMap = new HashMap<>();
    private final String TABLE_FRIENDS = "friends";
    private final String TABLE_BLACKLISTS = "blacklists";
    private final String TABLE_MESSAGES = "messages";
    private final String TABLE_ONLINE = "last_online";
    private final String TABLE_REQUESTS = "friend_requests";
    private final String DB_PATH = "plugins/FriendBox/frienddata.db";
    private final Map<UUID, Long> lastOnlineTime = new HashMap<>();
    /** GUI引导：等待在聊天栏输入要添加的玩家名 */
    private final Set<UUID> addFriendWaitingInput = new HashSet<>();
    /** GUI引导：等待在聊天栏输入私信内容（value=好友UUID） */
    private final Map<UUID, UUID> awaitingMsgInput = new HashMap<>();
    // 临时存储删除、拉黑确认玩家<uuid,相关好友uuid>
    private final Map<UUID, UUID> pendingDelete = new HashMap<>();
    private final Map<UUID, UUID> pendingBlack = new HashMap<>();

    @Override
    public void onEnable() {
        setupDatabase();
        loadAllPlayerFriends();
        loadAllPlayerBlacklists();
        loadAllPlayerLastOnline();
        getServer().getPluginManager().registerEvents(this, this);
        PluginCommand cmd = getCommand("friend");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        PluginCommand ccmd = getCommand("community"); // v2.1 社区中心单入口
        if (ccmd != null) {
            ccmd.setExecutor(this);
            ccmd.setTabCompleter(this);
        }
        getLogger().info("[FriendBox] v2.3 已启用：好友+私信一体化（申请列表化不弹窗/未读提醒/黑名单/删除列表），/friend 直接开菜单");
    }

    @Override
    public void onDisable() {
        try { if (connection != null && !connection.isClosed()) connection.close(); } catch (Exception ignore) {}
        getLogger().info("[FriendBox] 插件已卸载");
    }

    private void setupDatabase() {
        try {
            File dbFolder = new File("plugins/FriendBox");
            if (!dbFolder.exists()) {
                dbFolder.mkdirs();
            }
            String url = "jdbc:sqlite:" + DB_PATH;
            connection = DriverManager.getConnection(url);
            try (Statement stmt = connection.createStatement()) {
                stmt.execute("CREATE TABLE IF NOT EXISTS " + TABLE_FRIENDS + " (player TEXT, friend TEXT, since INTEGER)");
                stmt.execute("CREATE TABLE IF NOT EXISTS " + TABLE_BLACKLISTS + " (player TEXT, black TEXT)");
                stmt.execute("CREATE TABLE IF NOT EXISTS " + TABLE_MESSAGES +
                        " (player TEXT, friend TEXT, sender TEXT, msg TEXT, send_time INTEGER, is_read INTEGER DEFAULT 0)");
                stmt.execute("CREATE TABLE IF NOT EXISTS " + TABLE_ONLINE + " (player TEXT PRIMARY KEY, last_time INTEGER)");
                // v2.1 好友申请持久化：离线申请入库，上线弹窗处理
                stmt.execute("CREATE TABLE IF NOT EXISTS " + TABLE_REQUESTS +
                        " (from_uuid TEXT, from_name TEXT, to_uuid TEXT, time INTEGER)");
            }
            // 旧库迁移：messages 补 is_read 列
            boolean hasIsRead = false;
            try (ResultSet rs = connection.createStatement().executeQuery("PRAGMA table_info(" + TABLE_MESSAGES + ")")) {
                while (rs.next()) {
                    if ("is_read".equalsIgnoreCase(rs.getString("name"))) { hasIsRead = true; break; }
                }
            }
            if (!hasIsRead) {
                connection.createStatement().executeUpdate("ALTER TABLE " + TABLE_MESSAGES + " ADD COLUMN is_read INTEGER DEFAULT 0");
                getLogger().info("已为 messages 表补充 is_read 列（旧消息默认视为已读）");
                // 旧消息统一置为已读，避免上线被旧历史轰炸
                connection.createStatement().executeUpdate("UPDATE " + TABLE_MESSAGES + " SET is_read=1");
            }
        } catch (SQLException e) {
            getLogger().severe("[FriendBox] 数据库连接失败:" + e.getMessage());
        }
    }

    private void loadAllPlayerFriends() {
        friendMap.clear();
        try (Statement stmt = connection.createStatement(); ResultSet rs = stmt.executeQuery("SELECT * FROM " + TABLE_FRIENDS)) {
            while (rs.next()) {
                UUID player = UUID.fromString(rs.getString("player"));
                UUID friend = UUID.fromString(rs.getString("friend"));
                friendMap.computeIfAbsent(player, k -> new HashSet<>()).add(friend);
            }
        } catch (SQLException e) {
            getLogger().warning("加载好友数据失败：" + e.getMessage());
        }
    }
    private void loadAllPlayerBlacklists() {
        blacklistMap.clear();
        try (Statement stmt = connection.createStatement(); ResultSet rs = stmt.executeQuery("SELECT * FROM " + TABLE_BLACKLISTS)) {
            while (rs.next()) {
                UUID player = UUID.fromString(rs.getString("player"));
                UUID black = UUID.fromString(rs.getString("black"));
                blacklistMap.computeIfAbsent(player, k -> new HashSet<>()).add(black);
            }
        } catch (SQLException e) {
            getLogger().warning("加载黑名单数据失败：" + e.getMessage());
        }
    }
    private void loadAllPlayerLastOnline() {
        lastOnlineTime.clear();
        try (Statement stmt = connection.createStatement(); ResultSet rs = stmt.executeQuery("SELECT * FROM " + TABLE_ONLINE)) {
            while (rs.next()) {
                UUID player = UUID.fromString(rs.getString("player"));
                lastOnlineTime.put(player, rs.getLong("last_time"));
            }
        } catch (SQLException e) {
            getLogger().warning("加载上线时间数据失败：" + e.getMessage());
        }
    }

    // 本地时钟（v2.0 起去除外部时间API依赖，避免主线程HTTP卡顿与离线环境失败）
    private long now() {
        return System.currentTimeMillis();
    }
    private String formatTime(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        return String.format("%04d-%02d-%02d %02d:%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    // ========= 命令 =========
    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> res = new ArrayList<>();
        if (a.length == 1)
            res = Arrays.asList("add", "remove", "msg", "stats", "help");
        else if (a.length == 2 && Arrays.asList("remove", "msg").contains(a[0].toLowerCase())
                && s instanceof Player) {
            for (UUID f : friendMap.getOrDefault(((Player) s).getUniqueId(), new HashSet<>())) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(f);
                if (op.getName() != null) res.add(op.getName());
            }
        }
        return res;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // v2.1：社区中心单入口 /community（别名 /shequ）
        if (command.getName().equalsIgnoreCase("community")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("§c只有玩家可以打开社区中心！");
                return true;
            }
            openCommunityHub((Player) sender);
            return true;
        }
        if (!command.getName().equalsIgnoreCase("friend")) return false;
        // v2.2：/friend 无参数直接打开好友界面（/friend open 兼容保留）
        if (args.length == 0) {
            if (!(sender instanceof Player)) {
                showHelp(sender);
                return true;
            }
            openFriendGui((Player) sender);
            return true;
        }
        if (args[0].equalsIgnoreCase("help")) {
            showHelp(sender);
            return true;
        }
        String sub = args[0].toLowerCase();
        // v2.2：/friend open 已移除，/friend 直接打开菜单；未知子命令显示帮助
        if (sub.equals("add")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("§c只有玩家可以添加好友！");
                return true;
            }
            if (args.length < 2) {
                sender.sendMessage("§e用法: /friend add <玩家名>");
                return true;
            }
            addFriendByName((Player) sender, args[1]);
            return true;
        }
        if (sub.equals("remove")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("§c只有玩家可以删除好友！");
                return true;
            }
            if (args.length < 2) { // v2.0 修复：旧版误用 args[0]（那是"remove"本身）
                sender.sendMessage("§e用法: /friend remove <玩家名>");
                return true;
            }
            Player player = (Player) sender;
            OfflinePlayer op = Bukkit.getOfflinePlayer(args[1]);
            UUID puid = player.getUniqueId();
            UUID tuid = op.getUniqueId();
            if (!isFriend(puid, tuid)) {
                sender.sendMessage("§c你们不是好友");
                return true;
            }
            removeFriend(puid, tuid);
            sender.sendMessage("§a你和 " + op.getName() + " 已解除好友");
            if (op.isOnline()) ((Player) op).sendMessage("§e你和 " + player.getName() + " 已解除好友");
            return true;
        }
        if (sub.equals("msg")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("§c只有玩家可以发送消息！");
                return true;
            }
            if (args.length < 3) { // v2.0 修复：旧版 args.length<2 且消息拼接取错起点
                sender.sendMessage("§e用法: /friend msg <好友名> <消息>");
                return true;
            }
            Player player = (Player) sender;
            OfflinePlayer op = Bukkit.getOfflinePlayer(args[1]);
            if (!isFriend(player.getUniqueId(), op.getUniqueId())) {
                sender.sendMessage("§c对方不是你的好友！");
                return true;
            }
            String msg = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
            deliverMessage(player, op, msg);
            return true;
        }
        if (sub.equals("stats")) {
            if (!(sender instanceof Player)) {
                sender.sendMessage("§c只有玩家可以查看");
                return true;
            }
            showStats((Player) sender);
            return true;
        }
        // 未知子命令：显示帮助
        showHelp(sender);
        return true;
    }

    private void showHelp(CommandSender sender) {
        sender.sendMessage("§e§l---- FriendBox v2.2 好友箱子 帮助 ----");
        sender.sendMessage("§a/friend（或 /shequ）§7- 直接打开好友/社区界面");
        sender.sendMessage("§a/friend add <玩家名> §7- 添加好友（对方在好友申请列表中处理）");
        sender.sendMessage("§a/friend remove <玩家名> §7- 删除好友（有二级确认）");
        sender.sendMessage("§a/friend msg <好友名> <内容> §7- 和好友私聊（入库+实时送达）");
        sender.sendMessage("§a/friend stats §7- 查看好友统计");
        sender.sendMessage("§a/friend help §7- 查看本帮助");
        sender.sendMessage("§b提示: 好友界面底部按钮——添加好友/黑名单管理/删除好友/好友申请；申请不会自动弹窗打扰");
    }

    /** 按名字添加好友（命令与GUI引导共用）：申请统一入库；对方在线立即弹窗，离线则上线后弹窗 */
    private void addFriendByName(Player player, String name) {
        if (name.equalsIgnoreCase(player.getName())) {
            player.sendMessage("§c不能添加自己为好友！");
            return;
        }
        Player target = Bukkit.getPlayerExact(name);
        UUID puid = player.getUniqueId();
        if (target == null) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(name);
            if (!op.hasPlayedBefore() && !op.isOnline()) {
                player.sendMessage("§c该玩家未加入过服务器，无法添加！");
                return;
            }
            UUID tuid = op.getUniqueId();
            if (isFriend(puid, tuid)) {
                player.sendMessage("§e你们已经是好友！");
                return;
            }
            if (blacklistMap.getOrDefault(tuid, Collections.emptySet()).contains(puid)) {
                player.sendMessage("§c对方已将你拉黑！");
                return;
            }
            if (hasPendingRequest(puid, tuid)) {
                player.sendMessage("§e已向 " + op.getName() + " 发送过好友申请，等待对方在好友界面处理");
                return;
            }
            insertRequest(puid, player.getName(), tuid);
            player.sendMessage("§a好友申请已发送给 " + op.getName() + "（对方离线，Ta上线后在好友申请列表中处理）");
            return;
        }
        UUID tuid = target.getUniqueId();
        if (isFriend(puid, tuid)) {
            player.sendMessage("§e你们已经是好友！");
            return;
        }
        if (blacklistMap.getOrDefault(tuid, Collections.emptySet()).contains(puid)) {
            player.sendMessage("§c对方已将你拉黑！");
            return;
        }
        if (hasPendingRequest(puid, tuid)) {
            player.sendMessage("§e已向 " + target.getName() + " 发送过好友申请，等待对方处理");
            return;
        }
        sendFriendRequestWithGUI(player, target);
        player.sendMessage("§a请求已发送，等待 " + target.getName() + " 处理");
    }

    // ================= GUI =================
    private static ItemStack buildItem(Material mat, String name, List<String> lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (lore != null) meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 发送好友申请：入库+提醒（v2.3 不再自动弹窗，由对方在好友界面[好友申请]中处理） */
    private void sendFriendRequestWithGUI(Player from, Player to) {
        insertRequest(from.getUniqueId(), from.getName(), to.getUniqueId());
        to.sendMessage("§6[好友请求] §e" + from.getName() + " 请求加你好友，打开好友界面（/friend）点击 §d[好友申请] §e处理");
        to.playSound(to.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1F, 1F);
    }

    /** 好友主界面 */
    private void openFriendGui(Player player) {
        Inventory inv = Bukkit.createInventory(player, 54, "§3好友管理箱子");
        List<UUID> friends = new ArrayList<>(friendMap.getOrDefault(player.getUniqueId(), new HashSet<>()));
        int idx = 0;
        for (int row = 1; row <= 4 && idx < friends.size(); row++) {
            for (int col = 1; col <= 7 && idx < friends.size(); col++) {
                int slot = row * 9 + col;
                UUID fUuid = friends.get(idx++);
                OfflinePlayer f = Bukkit.getOfflinePlayer(fUuid);
                List<String> l = new ArrayList<>();
                l.add("§7状态:" + (f.isOnline() ? "§a在线" : "§7离线"));
                long last = lastOnlineTime.getOrDefault(fUuid, 0L);
                if (!f.isOnline() && last != 0) l.add("§7最后上线: " + formatTime(last));
                int unreadFrom = countUnreadFrom(player.getUniqueId(), fUuid);
                if (unreadFrom > 0) l.add("§c未读私信: " + unreadFrom + " 条");
                l.add("§r");
                l.add("§a§l[点击] §f管理/查看聊天记录");
                inv.setItem(slot, buildItem(Material.PLAYER_HEAD, "§b" + f.getName(), l));
            }
        }
        inv.setItem(46, buildItem(Material.EMERALD_BLOCK, "§a添加好友",
                Arrays.asList("§f点击后在聊天栏输入玩家名")));
        inv.setItem(47, buildItem(Material.COBWEB, "§8§l黑名单管理",
                Arrays.asList("§f查看被你拉黑的玩家",
                        "§f点击可将其移出黑名单",
                        "§7当前黑名单人数: " + blacklistMap.getOrDefault(player.getUniqueId(), new HashSet<>()).size())));
        inv.setItem(48, buildItem(Material.REDSTONE_BLOCK, "§c§l删除好友",
                Arrays.asList("§f打开好友删除列表",
                        "§f点击好友后再二次确认",
                        "§7与好友聊天互不影响，防止误删")));
        inv.setItem(49, buildItem(Material.BELL, "§d§l好友申请",
                Arrays.asList("§7待处理申请: §e" + countPendingRequests(player.getUniqueId()) + " §7条",
                        "§f点击查看申请列表，逐条同意/拒绝",
                        "§7申请不会自动弹窗打扰你")));
        inv.setItem(52, buildItem(Material.BOOK, "§e帮助/文档",
                Arrays.asList("§7点击查看所有命令帮助")));
        inv.setItem(53, buildItem(Material.CLOCK, "§b刷新界面",
                Arrays.asList("§7重新加载你的好友与数据")));
        player.openInventory(inv);
    }

    /** 黑名单管理GUI（v2.2）：查看黑名单，点击移除 */
    private void openBlacklistGui(Player player) {
        Inventory inv = Bukkit.createInventory(player, 27, "§8黑名单管理");
        for (int i = 0; i < 27; i++) inv.setItem(i, border());
        Set<UUID> blacks = blacklistMap.getOrDefault(player.getUniqueId(), new HashSet<>());
        inv.setItem(4, buildItem(Material.NAME_TAG, "§8§l黑名单管理",
                Arrays.asList("§7共 §e" + blacks.size() + " §7人",
                        "§7被拉黑的玩家无法添加你为好友",
                        "§7点击头像即可解除拉黑")));
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 23, 24, 25}; // 22 留给返回按钮
        int idx = 0;
        for (UUID b : blacks) {
            if (idx >= slots.length) break;
            OfflinePlayer ob = Bukkit.getOfflinePlayer(b);
            String bName = ob.getName() != null ? ob.getName() : "未知(" + b.toString().substring(0, 8) + ")";
            List<String> l = new ArrayList<>();
            l.add("§7状态:" + (ob.isOnline() ? "§a在线" : "§7离线"));
            long last = lastOnlineTime.getOrDefault(b, 0L);
            if (!ob.isOnline() && last != 0) l.add("§7最后上线: " + formatTime(last));
            l.add("§r");
            l.add("§a§l[点击] §f解除拉黑");
            inv.setItem(slots[idx++], buildItem(Material.SKELETON_SKULL, "§8" + bName, l));
        }
        if (blacks.isEmpty())
            inv.setItem(13, buildItem(Material.LIME_DYE, "§a黑名单是空的",
                    Arrays.asList("§7没有任何被拉黑的玩家")));
        inv.setItem(22, buildItem(Material.BARRIER, "§7返回好友界面", Arrays.asList("§f点击返回")));
        player.openInventory(inv);
    }

    /** 删除好友列表GUI（v2.2）：点选要删除的好友，进入二级确认 */
    private void openDeleteFriendGui(Player player) {
        Inventory inv = Bukkit.createInventory(player, 54, "§c删除好友列表");
        for (int i = 0; i < 54; i++) inv.setItem(i, border());
        List<UUID> friends = new ArrayList<>(friendMap.getOrDefault(player.getUniqueId(), new HashSet<>()));
        inv.setItem(4, buildItem(Material.NAME_TAG, "§c§l删除好友",
                Arrays.asList("§7共 §e" + friends.size() + " §7位好友",
                        "§c点击好友头像将进入二次确认",
                        "§7确认后才会真正解除好友关系")));
        int idx = 0;
        for (int row = 1; row <= 4 && idx < friends.size(); row++) {
            for (int col = 1; col <= 7 && idx < friends.size(); col++) {
                int slot = row * 9 + col;
                UUID fUuid = friends.get(idx++);
                OfflinePlayer f = Bukkit.getOfflinePlayer(fUuid);
                List<String> l = new ArrayList<>();
                l.add("§7状态:" + (f.isOnline() ? "§a在线" : "§7离线"));
                long last = lastOnlineTime.getOrDefault(fUuid, 0L);
                if (!f.isOnline() && last != 0) l.add("§7最后上线: " + formatTime(last));
                l.add("§r");
                l.add("§c§l[点击] §f删除此好友（需二次确认）");
                inv.setItem(slot, buildItem(Material.PLAYER_HEAD, "§c" + f.getName(), l));
            }
        }
        if (friends.isEmpty())
            inv.setItem(22, buildItem(Material.LIME_DYE, "§a你还没有好友",
                    Arrays.asList("§7先去添加好友吧")));
        inv.setItem(49, buildItem(Material.BARRIER, "§7返回好友界面", Arrays.asList("§f点击返回")));
        player.openInventory(inv);
    }

    /** 好友详细管理：聊天/拉黑（v2.2 删除功能移至主界面独立按钮，防止查看消息误删） */
    private void openFriendDetailMenu(Player player, OfflinePlayer friend) {
        Inventory inv = Bukkit.createInventory(player, 27, "§3好友管理 - " + friend.getName());
        int msgCount = countMessages(player.getUniqueId(), friend.getUniqueId());
        inv.setItem(11, buildItem(Material.WRITTEN_BOOK, "§a与Ta聊天",
                Arrays.asList("§f打开聊天记录箱子GUI",
                        "§7历史消息共 " + msgCount + " 条",
                        "§7可随时翻看与写信")));
        boolean isBlack = blacklistMap.getOrDefault(player.getUniqueId(), new HashSet<>()).contains(friend.getUniqueId());
        if (isBlack) {
            inv.setItem(15, buildItem(Material.LIME_DYE, "§a解除拉黑", Arrays.asList("§7点击移出黑名单")));
        } else {
            inv.setItem(15, buildItem(Material.COAL, "§8拉黑此人", Arrays.asList("§7点击可禁止其加你好友")));
        }
        inv.setItem(22, buildItem(Material.BARRIER, "§7返回主界面", Arrays.asList("§f点击返回")));
        player.openInventory(inv);
    }

    /** 添加好友GUI（引导聊天输入玩家名） */
    private void openAddFriendGui(Player player) {
        Inventory inv = Bukkit.createInventory(player, 9, "§a输入要添加的玩家名");
        inv.setItem(4, buildItem(Material.PAPER, "§e请在聊天栏输入玩家名",
                Arrays.asList("§7关闭界面后直接在聊天栏输入名字",
                        "§7输入'取消'退出")));
        inv.setItem(8, buildItem(Material.BARRIER, "§7返回主界面", Arrays.asList("§f点击返回")));
        player.openInventory(inv);
    }

    /** 删除确认GUI */
    private void openConfirmDelete(Player player, OfflinePlayer friend) {
        Inventory inv = Bukkit.createInventory(player, 9, "§c确认删除好友?");
        inv.setItem(2, buildItem(Material.REDSTONE_BLOCK, "§c确认删除",
                Arrays.asList("§e双向解除与TA的好友关系")));
        inv.setItem(6, buildItem(Material.BARRIER, "§7取消操作", Arrays.asList("§f返回")));
        player.openInventory(inv); // 先开界面（openInventory 会触发旧界面的关闭事件）
        pendingDelete.put(player.getUniqueId(), friend.getUniqueId()); // 后登记，避免被关闭事件清掉
    }

    /** 拉黑/解除拉黑确认GUI */
    private void openConfirmBlack(Player player, OfflinePlayer friend, boolean unblack) {
        Inventory inv = Bukkit.createInventory(player, 9, unblack ? "§a确认解除拉黑?" : "§8确认拉黑此人?");
        if (!unblack) {
            inv.setItem(2, buildItem(Material.COAL, "§8确认拉黑", Arrays.asList("§c将对方加入黑名单")));
        } else {
            inv.setItem(2, buildItem(Material.LIME_DYE, "§a确认解除", Arrays.asList("§f移出黑名单")));
        }
        inv.setItem(6, buildItem(Material.BARRIER, "§7取消操作", Arrays.asList("§f返回")));
        player.openInventory(inv); // 先开界面，后登记（同 openConfirmDelete）
        pendingBlack.put(player.getUniqueId(), friend.getUniqueId());
    }

    // ============================================================
    // v2.0 核心：聊天记录箱子GUI（每条消息一个物品，可翻历史页）
    // ============================================================
    private static final int[] CHAT_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34
    }; // 每页21条

    private void openChatGui(Player player, OfflinePlayer friend, int page) {
        List<String[]> msgs = loadMessages(player.getUniqueId(), friend.getUniqueId());
        int unread = countUnreadFrom(player.getUniqueId(), friend.getUniqueId());
        if (unread > 0) markReadFrom(player.getUniqueId(), friend.getUniqueId());
        int totalPages = Math.max(1, (msgs.size() + CHAT_SLOTS.length - 1) / CHAT_SLOTS.length);
        page = Math.max(1, Math.min(page, totalPages));
        Inventory inv = Bukkit.createInventory(player, 54,
                "§b与 " + friend.getName() + " 的聊天 §7" + page + "/" + totalPages);
        for (int i = 0; i < 54; i++) inv.setItem(i, border());
        List<String> headLore = new ArrayList<>();
        headLore.add("§7消息共 §e" + msgs.size() + " §7条");
        headLore.add(unread > 0 ? "§c本次标记已读: " + unread + " 条未读" : "§7无未读消息");
        headLore.add("§7全部已保存到数据库，随时可查");
        inv.setItem(4, buildItem(Material.NAME_TAG, "§b§l与 " + friend.getName() + " 的私信", headLore));
        int start = (page - 1) * CHAT_SLOTS.length;
        int end = Math.min(start + CHAT_SLOTS.length, msgs.size());
        for (int i = start, slot = 0; i < end; i++, slot++) {
            String[] m = msgs.get(i); // [sender, msg, timeStr, mine]
            boolean mine = "1".equals(m[3]);
            List<String> lore = new ArrayList<>();
            for (String line : wrap(m[1], 28).split("\n")) lore.add("§f" + line);
            lore.add("");
            lore.add("§7时间: " + m[2]);
            inv.setItem(CHAT_SLOTS[slot], buildItem(mine ? Material.LIME_DYE : Material.HORN_CORAL,
                    (mine ? "§a我" : "§b" + m[0]), lore));
        }
        if (page > 1) inv.setItem(48, buildItem(Material.ARROW, "§a« 更早消息", Arrays.asList("§7第 " + (page - 1) + " 页")));
        inv.setItem(45, buildItem(Material.WRITABLE_BOOK, "§e§l✎ 写信",
                Arrays.asList("§f点击后在聊天栏输入私信内容",
                        "§7对方在线立即收到，离线则入库待查")));
        inv.setItem(49, buildItem(Material.BARRIER, "§7返回好友管理", Arrays.asList("§f点击返回")));
        if (page < totalPages) inv.setItem(50, buildItem(Material.ARROW, "§a更新消息 »", Arrays.asList("§7第 " + (page + 1) + " 页")));
        player.openInventory(inv);
        player.setMetadata("friendbox_chat_target", new org.bukkit.metadata.FixedMetadataValue(this, friend.getUniqueId().toString()));
        player.setMetadata("friendbox_chat_page", new org.bukkit.metadata.FixedMetadataValue(this, page));
    }

    private ItemStack border() {
        return buildItem(Material.GRAY_STAINED_GLASS_PANE, " ", null);
    }

    private String wrap(String str, int lineLen) {
        if (str == null) return "";
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < str.length()) {
            int e = Math.min(i + lineLen, str.length());
            sb.append(str.substring(i, e));
            if (e < str.length()) sb.append("\n");
            i = e;
        }
        return sb.toString();
    }

    /** 读取与某好友的双向消息（时间正序）[sender,msg,timeStr,mine] */
    private List<String[]> loadMessages(UUID a, UUID b) {
        List<String[]> res = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT sender,msg,send_time FROM " + TABLE_MESSAGES +
                        " WHERE (player=? AND friend=?) OR (player=? AND friend=?) ORDER BY send_time ASC")) {
            ps.setString(1, a.toString()); ps.setString(2, b.toString());
            ps.setString(3, b.toString()); ps.setString(4, a.toString());
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                String sender = rs.getString("sender");
                String msg = rs.getString("msg");
                long t = rs.getLong("send_time");
                res.add(new String[]{sender, msg, formatTime(t), sender.equals(Bukkit.getOfflinePlayer(a).getName()) ? "1" : "0"});
            }
        } catch (SQLException e) {
            getLogger().warning("读取聊天记录失败: " + e.getMessage());
        }
        return res;
    }

    private int countMessages(UUID a, UUID b) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT count(*) FROM " + TABLE_MESSAGES +
                        " WHERE (player=? AND friend=?) OR (player=? AND friend=?)")) {
            ps.setString(1, a.toString()); ps.setString(2, b.toString());
            ps.setString(3, b.toString()); ps.setString(4, a.toString());
            ResultSet rs = ps.executeQuery();
            return rs.next() ? rs.getInt(1) : 0;
        } catch (SQLException e) { return 0; }
    }

    // ============================================================
    // v2.1 社区中心：帖子 + 好友 单入口主GUI（/community）
    // ============================================================
    private void openCommunityHub(Player player) {
        Inventory inv = Bukkit.createInventory(player, 27, "§6§l社区中心");
        for (int i = 0; i < 27; i++) inv.setItem(i, buildItem(Material.YELLOW_STAINED_GLASS_PANE, " ", null));
        boolean hasPosts = Bukkit.getPluginManager().isPluginEnabled("UIPosts");
        int unread = countUnread(player.getUniqueId());
        inv.setItem(11, buildItem(hasPosts ? Material.WRITTEN_BOOK : Material.BARRIER,
                "§e§l帖子广场",
                Arrays.asList("§7浏览玩家帖子、留言互动",
                        "§7发帖与续写段落",
                        hasPosts ? "§f点击进入" : "§c未检测到 UIPosts 插件")));
        inv.setItem(13, buildItem(Material.PLAYER_HEAD,
                "§b§l好友私信",
                Arrays.asList("§7好友管理、私信聊天记录",
                        unread > 0 ? "§c未读私信: " + unread + " 条" : "§7暂无未读私信",
                        "§f点击进入")));
        inv.setItem(15, buildItem(Material.BOOK, "§a§l社区指南",
                Arrays.asList("§f帖子: §7/uiposts 打开广场",
                        "§f好友: §7/friend open 打开好友",
                        "§f本中心: §7/community（/shequ）")));
        inv.setItem(22, buildItem(Material.BARRIER, "§7关闭", Arrays.asList("§f点击关闭界面")));
        player.openInventory(inv);
    }

    // ========= GUI事件 =========
    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        HumanEntity human = event.getWhoClicked();
        if (!(human instanceof Player)) return;
        Player player = (Player) human;
        String title = event.getView().getTitle();
        ItemStack item = event.getCurrentItem();
        if (title.equals("§6§l社区中心")) {
            event.setCancelled(true);
            if (item == null || !item.hasItemMeta()) return;
            String name = item.getItemMeta().getDisplayName();
            if (name.contains("帖子广场")) {
                if (Bukkit.getPluginManager().isPluginEnabled("UIPosts")) {
                    player.closeInventory();
                    player.performCommand("uiposts");
                } else {
                    player.sendMessage("§c服务器未安装 UIPosts 插件，帖子广场不可用");
                }
            } else if (name.contains("好友私信")) {
                openFriendGui(player);
            } else if (name.contains("社区指南")) {
                showHelp(player);
            } else if (name.equals("§7关闭")) {
                player.closeInventory();
            }
            return;
        }
        if (title.equals("§d好友申请列表")) {
            event.setCancelled(true);
            if (item == null || !item.hasItemMeta()) return;
            String name = item.getItemMeta().getDisplayName();
            if (name.equals("§7返回好友界面")) {
                openFriendGui(player);
                return;
            }
            if (item.getType() == Material.PLAYER_HEAD && name.startsWith("§d")) {
                String fromName = name.substring(2);
                // 从申请列表中按名字找回申请人UUID
                for (String[] r : getPendingRequests(player.getUniqueId())) {
                    String rn = r[1] != null ? r[1] : Bukkit.getOfflinePlayer(UUID.fromString(r[0])).getName();
                    if (fromName.equals(rn)) {
                        openRequestDecisionGui(player, UUID.fromString(r[0]), fromName);
                        return;
                    }
                }
            }
            return;
        }
        if (title.equals("§d处理好友申请")) {
            event.setCancelled(true);
            if (item == null || !item.hasItemMeta()) return;
            String name = item.getItemMeta().getDisplayName();
            UUID fromId = null;
            Player fromPlayer = null;
            if (item.getType() == Material.LIME_WOOL || item.getType() == Material.RED_WOOL) {
                fromId = pendingRequestDecision.remove(player.getUniqueId());
                if (fromId == null) { player.closeInventory(); return; }
                fromPlayer = Bukkit.getPlayer(fromId);
            }
            if (item.getType() == Material.LIME_WOOL && name.contains("同意")) {
                addFriend(player.getUniqueId(), fromId);
                deleteRequest(fromId, player.getUniqueId());
                player.sendMessage("§a你已同意 " + (fromPlayer != null ? fromPlayer.getName() : "对方") + " 的好友请求，成为好朋友了！");
                if (fromPlayer != null)
                    fromPlayer.sendMessage("§a你的好友申请被 " + player.getName() + " 同意啦，成为好朋友了！");
                openRequestListGui(player); // 回到列表继续处理下一条
            } else if (item.getType() == Material.RED_WOOL && name.contains("拒绝")) {
                deleteRequest(fromId, player.getUniqueId());
                player.sendMessage("§7你已拒绝此好友申请");
                if (fromPlayer != null)
                    fromPlayer.sendMessage("§c你的好友申请被 " + player.getName() + " 拒绝了。");
                openRequestListGui(player);
            }
            return;
        }
        if (title.equals("§8黑名单管理")) {
            event.setCancelled(true);
            if (item == null || !item.hasItemMeta()) return;
            String name = item.getItemMeta().getDisplayName();
            if (name.equals("§7返回好友界面")) {
                openFriendGui(player);
                return;
            }
            if (item.getType() == Material.SKELETON_SKULL && name.startsWith("§8")) {
                String bName = name.substring(2);
                OfflinePlayer op = Bukkit.getOfflinePlayer(bName);
                if (blacklistMap.getOrDefault(player.getUniqueId(), new HashSet<>()).contains(op.getUniqueId())) {
                    removeFromBlacklist(player.getUniqueId(), op.getUniqueId());
                    player.sendMessage("§a已将 " + op.getName() + " 移出黑名单，对方现在可以重新申请好友");
                    openBlacklistGui(player);
                }
            }
            return;
        }
        if (title.startsWith("§3好友管理箱子")) {
            event.setCancelled(true);
            if (item == null || !item.hasItemMeta()) return;
            String name = item.getItemMeta().getDisplayName();
            if (name.startsWith("§b")) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(name.substring(2));
                if (op != null && isFriend(player.getUniqueId(), op.getUniqueId())) {
                    openFriendDetailMenu(player, op);
                }
            } else if (name.equals("§a添加好友")) {
                player.closeInventory();
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1f, 2f);
                addFriendWaitingInput.add(player.getUniqueId());
                player.sendMessage("§e请在聊天栏输入要添加的玩家名（输入'取消'退出）：");
            } else if (name.startsWith("§8§l黑名单管理")) {
                openBlacklistGui(player);
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1f, 2f);
            } else if (name.startsWith("§c§l删除好友")) {
                openDeleteFriendGui(player);
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1f, 2f);
            } else if (name.startsWith("§d§l好友申请")) {
                openRequestListGui(player);
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1f, 2f);
            } else if (name.equals("§e帮助/文档")) {
                showHelp(player);
            } else if (name.equals("§b刷新界面")) {
                openFriendGui(player);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 2f);
            }
            return;
        }
        if (title.startsWith("§c删除好友列表")) {
            event.setCancelled(true);
            if (item == null || !item.hasItemMeta()) return;
            String name = item.getItemMeta().getDisplayName();
            if (name.equals("§7返回好友界面")) {
                openFriendGui(player);
                return;
            }
            if (item.getType() == Material.PLAYER_HEAD && name.startsWith("§c")) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(name.substring(2));
                if (isFriend(player.getUniqueId(), op.getUniqueId())) {
                    openConfirmDelete(player, op); // 进入二级确认
                }
            }
            return;
        }
        if (title.startsWith("§3好友管理 - ")) {
            event.setCancelled(true);
            if (item == null || !item.hasItemMeta()) return;
            String name = item.getItemMeta().getDisplayName();
            String fname = title.replace("§3好友管理 - ", "");
            OfflinePlayer op = Bukkit.getOfflinePlayer(fname);
            if (name.contains("聊天")) {
                openChatGui(player, op, 1);
            } else if (name.startsWith("§c删除好友")) {
                openConfirmDelete(player, op);
            } else if (name.startsWith("§8拉黑此人")) {
                openConfirmBlack(player, op, false);
            } else if (name.startsWith("§a解除拉黑")) {
                openConfirmBlack(player, op, true);
            } else if (name.contains("返回主界面")) {
                openFriendGui(player);
            }
            return;
        }
        if (title.startsWith("§b与 ")) {
            // 聊天记录GUI
            event.setCancelled(true);
            if (item == null || !item.hasItemMeta()) return;
            UUID fuuid = player.hasMetadata("friendbox_chat_target")
                    ? UUID.fromString(player.getMetadata("friendbox_chat_target").get(0).asString()) : null;
            int page = player.hasMetadata("friendbox_chat_page")
                    ? player.getMetadata("friendbox_chat_page").get(0).asInt() : 1;
            if (fuuid == null) { player.closeInventory(); return; }
            OfflinePlayer op = Bukkit.getOfflinePlayer(fuuid);
            String name = item.getItemMeta().getDisplayName();
            if (name.contains("写信")) {
                player.closeInventory();
                awaitingMsgInput.put(player.getUniqueId(), fuuid);
                player.sendMessage("§e请在聊天栏输入要发送给 §b" + op.getName() + " §e的私信（输入'取消'退出）：");
            } else if (name.contains("返回好友管理")) {
                openFriendDetailMenu(player, op);
            } else if (name.contains("更早消息")) {
                openChatGui(player, op, page - 1);
            } else if (name.contains("更新消息")) {
                openChatGui(player, op, page + 1);
            }
            return;
        }
        if (title.startsWith("§a输入要添加的玩家名")) {
            event.setCancelled(true);
            if (item == null) return;
            if (item.getType() == Material.BARRIER) {
                addFriendWaitingInput.remove(player.getUniqueId());
                openFriendGui(player);
            } else if (item.getType() == Material.PAPER) {
                player.closeInventory();
                addFriendWaitingInput.add(player.getUniqueId());
                player.sendMessage("§e请在聊天栏输入要添加的玩家名（输入'取消'退出）：");
            }
            return;
        }
        if (title.startsWith("§c确认删除好友?")) {
            event.setCancelled(true);
            if (item == null) return;
            if (item.getType() == Material.REDSTONE_BLOCK) {
                UUID f = pendingDelete.remove(player.getUniqueId());
                if (f != null) {
                    OfflinePlayer op = Bukkit.getOfflinePlayer(f);
                    removeFriend(player.getUniqueId(), f);
                    player.sendMessage("§a你和 " + op.getName() + " 已解除好友关系。");
                    if (op.isOnline()) ((Player) op).sendMessage("§e你和 " + player.getName() + " 已解除好友关系。");
                    openDeleteFriendGui(player); // v2.2：删除后回到删除列表
                }
            } else if (item.getType() == Material.BARRIER) openDeleteFriendGui(player); // v2.2：取消回到删除列表
            return;
        }
        if (title.contains("拉黑")) {
            event.setCancelled(true);
            if (item == null) return;
            // 取消操作：无需登记记录即可返回
            if (item.getType() == Material.BARRIER) {
                pendingBlack.remove(player.getUniqueId());
                openFriendGui(player);
                return;
            }
            UUID f = pendingBlack.remove(player.getUniqueId());
            if (f == null) return;
            OfflinePlayer op = Bukkit.getOfflinePlayer(f);
            if (item.getType() == Material.COAL) {
                addToBlacklist(player.getUniqueId(), f);
                player.sendMessage("§6你已拉黑 " + op.getName() + "，对方不能再添加你为好友");
                openFriendGui(player);
            } else if (item.getType() == Material.LIME_DYE) {
                removeFromBlacklist(player.getUniqueId(), f);
                player.sendMessage("§a解除拉黑成功。");
                openFriendGui(player);
            }
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        addFriendWaitingInput.remove(event.getPlayer().getUniqueId());
        pendingDelete.remove(event.getPlayer().getUniqueId());
        pendingBlack.remove(event.getPlayer().getUniqueId());
    }

    // ============================================================
    // 聊天输入引导（添加好友 / 写私信）—— v2.0 用聊天事件取代命令拦截
    // ============================================================
    @EventHandler
    public void onPlayerChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        UUID uid = player.getUniqueId();
        String msg = event.getMessage();

        // 1. GUI引导：输入要添加的玩家名
        if (addFriendWaitingInput.remove(uid)) {
            event.setCancelled(true);
            if ("取消".equalsIgnoreCase(msg)) {
                player.sendMessage("§7已取消添加好友");
                return;
            }
            final String name = msg.trim();
            Bukkit.getScheduler().runTask(this, () -> addFriendByName(player, name));
            return;
        }
        // 2. GUI写信：输入私信内容
        UUID friendId = awaitingMsgInput.remove(uid);
        if (friendId != null) {
            event.setCancelled(true);
            if ("取消".equalsIgnoreCase(msg)) {
                player.sendMessage("§7已取消写信");
                return;
            }
            final OfflinePlayer op = Bukkit.getOfflinePlayer(friendId);
            final String content = msg.length() > 200 ? msg.substring(0, 200) : msg;
            Bukkit.getScheduler().runTask(this, () -> {
                if (!isFriend(uid, friendId)) {
                    player.sendMessage("§c对方已不是你的好友，消息未发送");
                    return;
                }
                deliverMessage(player, op, content);
                openChatGui(player, op, 1);
            });
        }
    }

    /** 统一的消息投递：入库 + 在线好友实时收到全文 */
    private void deliverMessage(Player sender, OfflinePlayer target, String msg) {
        insertMessage(sender.getUniqueId(), target.getUniqueId(), sender.getName(), msg, now());
        sender.sendMessage("§a私信已发送给 " + target.getName() + ": §f" + msg);
        Player online = target.getPlayer();
        if (online != null) {
            online.sendMessage("§b[好友私信] §a" + sender.getName() + " §7» §f" + msg);
            online.playSound(online.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.5f);
        } else {
            sender.sendMessage("§7对方当前离线，消息已保存，Ta可在好友界面查看");
        }
    }

    // ===================== 数据操作 =======================
    public boolean isFriend(UUID player, UUID friend) {
        return friendMap.getOrDefault(player, new HashSet<>()).contains(friend);
    }
    private void addFriend(UUID player, UUID friend) {
        if (isFriend(player, friend)) return;
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO " + TABLE_FRIENDS + " (player, friend, since) VALUES (?,?,?)")) {
            ps.setString(1, player.toString());
            ps.setString(2, friend.toString());
            ps.setLong(3, now() / 1000L);
            ps.executeUpdate();
            friendMap.computeIfAbsent(player, k -> new HashSet<>()).add(friend);
        } catch (SQLException e) {
            getLogger().warning("添加好友失败:" + e.getMessage());
        }
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO " + TABLE_FRIENDS + " (player, friend, since) VALUES (?,?,?)")) {
            ps.setString(1, friend.toString());
            ps.setString(2, player.toString());
            ps.setLong(3, now() / 1000L);
            ps.executeUpdate();
            friendMap.computeIfAbsent(friend, k -> new HashSet<>()).add(player);
        } catch (SQLException ignore) {}
    }
    private void removeFriend(UUID player, UUID friend) {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM " + TABLE_FRIENDS + " WHERE player=? AND friend=?")) {
            ps.setString(1, player.toString());
            ps.setString(2, friend.toString());
            ps.executeUpdate();
            friendMap.getOrDefault(player, new HashSet<>()).remove(friend);
        } catch (SQLException e) {
            getLogger().warning("删除好友失败:" + e.getMessage());
        }
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM " + TABLE_FRIENDS + " WHERE player=? AND friend=?")) {
            ps.setString(1, friend.toString());
            ps.setString(2, player.toString());
            ps.executeUpdate();
            friendMap.getOrDefault(friend, new HashSet<>()).remove(player);
        } catch (SQLException ignore) {}
    }
    public void addToBlacklist(UUID player, UUID black) {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO " + TABLE_BLACKLISTS + " (player, black) VALUES (?, ?)")) {
            ps.setString(1, player.toString());
            ps.setString(2, black.toString());
            ps.executeUpdate();
            blacklistMap.computeIfAbsent(player, k -> new HashSet<>()).add(black);
        } catch (SQLException e) {
            getLogger().warning("拉黑好友失败:" + e.getMessage());
        }
    }
    public void removeFromBlacklist(UUID player, UUID black) {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM " + TABLE_BLACKLISTS + " WHERE player = ? AND black = ?")) {
            ps.setString(1, player.toString());
            ps.setString(2, black.toString());
            ps.executeUpdate();
            blacklistMap.getOrDefault(player, new HashSet<>()).remove(black);
        } catch (SQLException e) {
            getLogger().warning("解除拉黑失败:" + e.getMessage());
        }
    }
    private void insertMessage(UUID player, UUID friend, String sender, String msg, long sendTime) {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO " + TABLE_MESSAGES + " (player, friend, sender, msg, send_time) VALUES (?,?,?,?,?)")) {
            ps.setString(1, player.toString());
            ps.setString(2, friend.toString());
            ps.setString(3, sender);
            ps.setString(4, msg);
            ps.setLong(5, sendTime);
            ps.executeUpdate();
        } catch (SQLException e) {
            getLogger().warning("发送消息失败: " + e.getMessage());
        }
    }
    // ========= v2.1 未读私信 =========
    /** 某玩家收到的未读私信总数（row: player=发件人, friend=收件人） */
    private int countUnread(UUID receiver) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT count(*) FROM " + TABLE_MESSAGES + " WHERE friend=? AND is_read=0")) {
            ps.setString(1, receiver.toString());
            ResultSet rs = ps.executeQuery();
            return rs.next() ? rs.getInt(1) : 0;
        } catch (SQLException e) { return 0; }
    }

    /** 某玩家收到来自某人的未读私信数 */
    private int countUnreadFrom(UUID receiver, UUID sender) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT count(*) FROM " + TABLE_MESSAGES + " WHERE friend=? AND player=? AND is_read=0")) {
            ps.setString(1, receiver.toString());
            ps.setString(2, sender.toString());
            ResultSet rs = ps.executeQuery();
            return rs.next() ? rs.getInt(1) : 0;
        } catch (SQLException e) { return 0; }
    }

    /** 打开与某人的聊天记录时，把对方发来的未读消息标记为已读 */
    private void markReadFrom(UUID receiver, UUID sender) {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE " + TABLE_MESSAGES + " SET is_read=1 WHERE friend=? AND player=? AND is_read=0")) {
            ps.setString(1, receiver.toString());
            ps.setString(2, sender.toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            getLogger().warning("标记已读失败: " + e.getMessage());
        }
    }

    // ========= v2.1 好友申请持久化 =========
    /** 是否已存在待处理申请（防重复发送） */
    private boolean hasPendingRequest(UUID from, UUID to) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT count(*) FROM " + TABLE_REQUESTS + " WHERE from_uuid=? AND to_uuid=?")) {
            ps.setString(1, from.toString());
            ps.setString(2, to.toString());
            ResultSet rs = ps.executeQuery();
            return rs.next() && rs.getInt(1) > 0;
        } catch (SQLException e) { return false; }
    }

    /** 申请入库（关服不丢，对方上线弹窗处理） */
    private void insertRequest(UUID from, String fromName, UUID to) {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO " + TABLE_REQUESTS + " (from_uuid, from_name, to_uuid, time) VALUES (?,?,?,?)")) {
            ps.setString(1, from.toString());
            ps.setString(2, fromName);
            ps.setString(3, to.toString());
            ps.setLong(4, now());
            ps.executeUpdate();
        } catch (SQLException e) {
            getLogger().warning("保存好友申请失败: " + e.getMessage());
        }
    }

    /** 申请已处理（同意/拒绝）后删除记录 */
    private void deleteRequest(UUID from, UUID to) {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM " + TABLE_REQUESTS + " WHERE from_uuid=? AND to_uuid=?")) {
            ps.setString(1, from.toString());
            ps.setString(2, to.toString());
            ps.executeUpdate();
        } catch (SQLException e) {
            getLogger().warning("删除好友申请失败: " + e.getMessage());
        }
    }

    /** 读取某玩家收到的全部待处理申请，返回 [from_uuid, from_name, 时间串] 列表（时间正序） */
    private List<String[]> getPendingRequests(UUID to) {
        List<String[]> res = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT from_uuid, from_name, time FROM " + TABLE_REQUESTS + " WHERE to_uuid=? ORDER BY time ASC")) {
            ps.setString(1, to.toString());
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                res.add(new String[]{rs.getString(1), rs.getString(2), formatTime(rs.getLong(3))});
            }
        } catch (SQLException e) { }
        return res;
    }

    /** 待处理申请数量（按钮 lore 用） */
    private int countPendingRequests(UUID to) {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT count(*) FROM " + TABLE_REQUESTS + " WHERE to_uuid=?")) {
            ps.setString(1, to.toString());
            ResultSet rs = ps.executeQuery();
            return rs.next() ? rs.getInt(1) : 0;
        } catch (SQLException e) { return 0; }
    }

    /** 申请列表GUI（v2.3）：清理已加好友的失效申请后展示，点头像进入同意/拒绝 */
    private void openRequestListGui(Player player) {
        Inventory inv = Bukkit.createInventory(player, 54, "§d好友申请列表");
        for (int i = 0; i < 54; i++) inv.setItem(i, border());
        List<String[]> valid = new ArrayList<>();
        for (String[] r : getPendingRequests(player.getUniqueId())) {
            try {
                UUID fid = UUID.fromString(r[0]);
                if (isFriend(player.getUniqueId(), fid)) deleteRequest(fid, player.getUniqueId());
                else valid.add(r);
            } catch (Exception ignore) {}
        }
        inv.setItem(4, buildItem(Material.NAME_TAG, "§d§l好友申请",
                Arrays.asList("§7待处理申请: §e" + valid.size() + " §7条",
                        "§7点击头像后选择同意或拒绝",
                        "§7申请不会自动弹窗打扰你")));
        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34};
        int idx = 0;
        for (String[] r : valid) {
            if (idx >= slots.length) break;
            UUID fid;
            try { fid = UUID.fromString(r[0]); } catch (Exception e) { continue; }
            OfflinePlayer op = Bukkit.getOfflinePlayer(fid);
            String fromName = r[1] != null ? r[1] : (op.getName() != null ? op.getName() : r[0].substring(0, 8));
            List<String> l = new ArrayList<>();
            l.add("§7状态:" + (op.isOnline() ? "§a在线" : "§7离线"));
            l.add("§7申请时间: " + r[2]);
            l.add("§r");
            l.add("§d§l[点击] §f同意 / 拒绝此申请");
            inv.setItem(slots[idx++], buildItem(Material.PLAYER_HEAD, "§d" + fromName, l));
        }
        if (valid.isEmpty())
            inv.setItem(22, buildItem(Material.LIME_DYE, "§a没有待处理的好友申请",
                    Arrays.asList("§7收到新申请时会聊天栏提醒",
                            "§7随时来这里查看")));
        inv.setItem(49, buildItem(Material.BARRIER, "§7返回好友界面", Arrays.asList("§f点击返回")));
        player.openInventory(inv);
    }

    /** 单条申请的同意/拒绝GUI（v2.3，替代旧自动弹窗） */
    private void openRequestDecisionGui(Player player, UUID fromId, String fromName) {
        Inventory inv = Bukkit.createInventory(player, 9, "§d处理好友申请");
        inv.setItem(2, buildItem(Material.LIME_WOOL, "§a同意好友请求",
                Arrays.asList("§f点击同意来自 " + fromName + " 的申请")));
        inv.setItem(4, buildItem(Material.NAME_TAG, "§d" + fromName + " 的申请",
                Arrays.asList("§7同意后你们将成为好友",
                        "§7拒绝则忽略本次申请",
                        "§7对方不会骚扰到你")));
        inv.setItem(6, buildItem(Material.RED_WOOL, "§c拒绝好友请求",
                Arrays.asList("§7点击拒绝并忽略本次申请")));
        player.openInventory(inv); // 先开界面
        pendingRequestDecision.put(player.getUniqueId(), fromId); // 后登记（避开关闭事件清空）
    }

    /** 上线提醒：只发消息不弹窗（v2.3） */
    private void deliverPendingRequests(Player player) {
        List<String[]> reqs = getPendingRequests(player.getUniqueId());
        int valid = 0;
        for (String[] r : reqs) {
            try {
                UUID fromId = UUID.fromString(r[0]);
                if (isFriend(player.getUniqueId(), fromId)) deleteRequest(fromId, player.getUniqueId());
                else valid++;
            } catch (Exception ignore) {}
        }
        if (valid > 0) {
            player.sendMessage("§6[好友申请] §e你有 §b" + valid + " §e条待处理的好友申请，打开好友界面点击 §d[好友申请] §e处理");
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.5f);
        }
    }

    private void showStats(Player player) {
        StringBuilder sb = new StringBuilder();
        UUID uid = player.getUniqueId();
        sb.append("§9[你的好友统计]\n");
        Set<UUID> friends = friendMap.getOrDefault(uid, Collections.emptySet());
        sb.append("§a好友数: ").append(friends.size()).append("\n");
        sb.append("§c黑名单: ").append(blacklistMap.getOrDefault(uid, Collections.emptySet()).size()).append("\n");
        int msgCount = 0;
        try (PreparedStatement ps = connection.prepareStatement("SELECT count(*) FROM " + TABLE_MESSAGES + " WHERE player=? OR friend=?")) {
            ps.setString(1, uid.toString());
            ps.setString(2, uid.toString());
            ResultSet rs = ps.executeQuery();
            if (rs.next()) msgCount = rs.getInt(1);
        } catch (SQLException ignore) {}
        sb.append("§b聊天消息: ").append(msgCount).append("\n");
        sb.append("\n§e活跃好友排行:\n");
        try (PreparedStatement ps = connection.prepareStatement("SELECT sender,count(*) as cnt FROM " + TABLE_MESSAGES + " WHERE player=? OR friend=? GROUP BY sender ORDER BY cnt DESC LIMIT 3")) {
            ps.setString(1, uid.toString());
            ps.setString(2, uid.toString());
            ResultSet rs = ps.executeQuery();
            int rank = 1;
            while (rs.next()) {
                sb.append("§fTOP").append(rank++).append(": §b").append(rs.getString(1))
                        .append("§7 聊天").append(rs.getInt(2)).append("次\n");
            }
        } catch (SQLException ignore) {}
        long last = lastOnlineTime.getOrDefault(uid, 0L);
        sb.append("\n你的最后上线: ").append(last == 0L ? "未知" : formatTime(last));
        player.sendMessage(sb.toString());
    }
    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        long t = now();
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO " + TABLE_ONLINE + " (player, last_time) VALUES (?,?)")) {
            ps.setString(1, p.getUniqueId().toString());
            ps.setLong(2, t);
            ps.executeUpdate();
        } catch (SQLException ignore) {}
        lastOnlineTime.put(p.getUniqueId(), t);
        // v2.1：上线延迟 2 秒提示未读私信与待处理好友申请
        final Player joined = p;
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!joined.isOnline()) return;
            int unread = countUnread(joined.getUniqueId());
            if (unread > 0) {
                joined.sendMessage("§b[好友私信] §e你有 §c" + unread + " §e条未读私信，打开好友界面（/friend）点击好友查看");
                joined.playSound(joined.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.5f);
            }
            deliverPendingRequests(joined);
        }, 40L);
    }
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        long t = now();
        try (PreparedStatement ps = connection.prepareStatement("INSERT OR REPLACE INTO " + TABLE_ONLINE + " (player, last_time) VALUES (?,?)")) {
            ps.setString(1, p.getUniqueId().toString());
            ps.setLong(2, t);
            ps.executeUpdate();
        } catch (SQLException ignore) {}
        lastOnlineTime.put(p.getUniqueId(), t);
    }
}
