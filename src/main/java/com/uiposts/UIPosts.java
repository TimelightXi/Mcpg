package com.uiposts;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.*;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * @pluginName UIPosts
 * @author ScriptIrc Engine
 * @version 4.2
 * @description 纯箱子GUI论坛：广场卡片(标题+摘要) 左键查看/右键作者编辑，帖子按段落存储与续写（最多20段），留言支持删除；每周每人限发3帖防刷屏
 * [command]uiposts|主命令:打开广场/发帖/删除/查看/列表/帮助[/command]
 * [Permission]uiposts.post|允许发帖[/Permission]
 * [Permission]uiposts.reply|允许留言[/Permission]
 * [Permission]uiposts.del|允许删除帖子[/Permission]
 * [Permission]uiposts.admin|管理与编辑任何帖子[/Permission]
 */
public class UIPosts extends JavaPlugin implements Listener, TabCompleter {
    // == 存储 ==
    private static final String DB_FILE = "uiposts.db";
    /** 段落分隔符（不可见控制字符，不会与正文冲突）；旧数据无分隔符=单段，自动兼容 */
    private static final String SECTION_SEP = "\u0001";
    private static final int MAX_SECTIONS = 20;     // 每帖最多段落数（防垃圾信息，一页21格放得下）
    private static final int SECTION_LEN = 100;     // 每段字符上限
    private static final int TITLE_LEN = 24;        // 标题字符上限
    private static final int SUMMARY_LEN = 30;      // 广场卡片摘要长度
    private static final int POST_COOLDOWN_MS = 5000;
    private static final int WEEKLY_POST_LIMIT = 3; // 每人每周（周一起算）最多发帖数

    private Connection connection;
    private final SimpleDateFormat TIME_FMT = new SimpleDateFormat("yyyy-MM-dd HH:mm");

    // == 玩家交互状态（聊天输入引导）==
    private final Set<UUID> awaitingPostTitle = new HashSet<>();          // 发帖：等待标题
    private final Map<UUID, String> awaitingPostSection = new HashMap<>();// 发帖：等待第1段内容（value=暂存标题）
    private final Map<UUID, int[]> awaitingEditSection = new HashMap<>(); // 编辑：等待替换某段（value=[postId, sectionIdx]）
    private final Set<UUID> awaitingAppendSection = new HashSet<>();      // 编辑：等待续写新段
    private final Map<UUID, Integer> awaitingReply = new HashMap<>();     // 留言：等待内容（value=postId）
    private final Map<UUID, Long> lastPostTime = new HashMap<>();

    // == 配色 ==
    private static final ChatColor PRIMARY = ChatColor.AQUA, SECONDARY = ChatColor.YELLOW,
            SUCCESS = ChatColor.GREEN, ERROR = ChatColor.RED, INFO = ChatColor.GRAY, BRIGHT = ChatColor.GOLD;

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        PluginCommand cmd = getCommand("uiposts");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        initDatabase();
        getLogger().info("UIPosts v4.2 已启用（每周每人限发3帖，每帖最多20段，兼容旧数据）");
    }

    @Override
    public void onDisable() {
        try { if (connection != null && !connection.isClosed()) connection.close(); } catch (Exception ignored) {}
        getLogger().info("UIPosts 插件关闭.");
    }

    // ======= 数据库（兼容旧库自动迁移）=======
    private void initDatabase() {
        try {
            File dbFile = new File(getDataFolder(), DB_FILE);
            if (!getDataFolder().exists()) getDataFolder().mkdirs();
            connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getPath());
            Statement st = connection.createStatement();
            st.executeUpdate("CREATE TABLE IF NOT EXISTS posts (id INTEGER PRIMARY KEY AUTOINCREMENT, player VARCHAR, content TEXT, time VARCHAR)");
            st.executeUpdate("CREATE TABLE IF NOT EXISTS replies (id INTEGER PRIMARY KEY AUTOINCREMENT, post_id INTEGER, player VARCHAR, content TEXT, time VARCHAR)");
            st.close();
            // 旧库迁移：posts 补 title 列（v4.0 新增）
            boolean hasTitle = false;
            try (ResultSet rs = connection.createStatement().executeQuery("PRAGMA table_info(posts)")) {
                while (rs.next()) {
                    if ("title".equalsIgnoreCase(rs.getString("name"))) { hasTitle = true; break; }
                }
            }
            if (!hasTitle) {
                connection.createStatement().executeUpdate("ALTER TABLE posts ADD COLUMN title VARCHAR");
                getLogger().info("已为 posts 表补充 title 列（旧帖标题将取内容开头自动生成）");
            }
            // 旧库迁移：posts 补 ts 列（v4.2 每周发帖上限用，旧帖置0不计数）
            boolean hasTs = false;
            try (ResultSet rs = connection.createStatement().executeQuery("PRAGMA table_info(posts)")) {
                while (rs.next()) {
                    if ("ts".equalsIgnoreCase(rs.getString("name"))) { hasTs = true; break; }
                }
            }
            if (!hasTs) {
                connection.createStatement().executeUpdate("ALTER TABLE posts ADD COLUMN ts INTEGER DEFAULT 0");
                getLogger().info("已为 posts 表补充 ts 列（旧帖不计入每周发帖上限）");
            }
        } catch (Exception e) { e.printStackTrace(); }
    }

    // ======= 段落存取（\u0001 分隔，旧数据=单段）=======
    private String[] getSections(String content) {
        if (content == null || content.isEmpty()) return new String[]{""};
        return content.split(SECTION_SEP, -1);
    }
    private String joinSections(List<String> sections) {
        return String.join(SECTION_SEP, sections);
    }
    private String getPostTitle(int id, String content, String titleCol) {
        if (titleCol != null && !titleCol.trim().isEmpty()) return titleCol;
        String first = getSections(content)[0];
        return first.length() > 16 ? first.substring(0, 16) + "…" : first;
    }

    // ============ 命令与补全 =============
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(INFO + "请在游戏内使用 /uiposts 命令。");
            return true;
        }
        Player p = (Player) sender;
        String sub = args.length == 0 ? "chest" : args[0].toLowerCase();
        switch (sub) {
            case "help":
            case "?":
                sendHelp(p);
                return true;
            case "chest":
            case "book": // 旧命令兼容：书本模式已并入GUI
                openPlaza(p, 1);
                return true;
            case "detail": {
                if (args.length < 2) { p.sendMessage(SECONDARY + "用法: /uiposts detail <帖子id>"); return true; }
                int pid = safeInt(args[1], -1);
                Post post = pid < 1 ? null : getPostById(pid);
                if (post == null) { p.sendMessage(ERROR + "未找到帖子 #" + args[1]); return true; }
                openViewGUI(p, post, 1);
                return true;
            }
            case "post": {
                if (!p.hasPermission("uiposts.post")) { p.sendMessage(ERROR + "无权限 uiposts.post"); return true; }
                startPostFlow(p);
                return true;
            }
            case "del": {
                if (args.length < 2) { p.sendMessage(INFO + "用法: /uiposts del <帖子ID>"); return true; }
                deletePostFlow(p, safeInt(args[1], -1));
                return true;
            }
            case "info": {
                if (args.length < 2) { p.sendMessage(INFO + "用法: /uiposts info <帖子ID>"); return true; }
                int infoId = safeInt(args[1], -1);
                Post infoPost = infoId < 1 ? null : getPostById(infoId);
                if (infoPost == null) { p.sendMessage(ERROR + "未找到帖子 #" + args[1]); return true; }
                p.sendMessage(BRIGHT + "帖子 #" + infoId + " §f《" + getPostTitle(infoPost.id, infoPost.content, infoPost.title) + "》");
                p.sendMessage(SUCCESS + "作者：" + ChatColor.WHITE + infoPost.player + "  时间：" + ChatColor.WHITE + infoPost.time);
                String[] secs = getSections(infoPost.content);
                for (int i = 0; i < secs.length; i++) {
                    p.sendMessage(ChatColor.WHITE + "第" + (i + 1) + "段：" + secs[i]);
                }
                List<Reply> replies = getReplies(infoId);
                if (replies.isEmpty()) p.sendMessage(INFO + "暂无留言");
                else {
                    p.sendMessage(PRIMARY + "留言（共" + replies.size() + "条）：");
                    int idx = 1;
                    for (Reply r : replies) p.sendMessage(ChatColor.WHITE + " " + (idx++) + ". " + r.player + ": " + r.content);
                }
                return true;
            }
            case "list": {
                int page = args.length >= 2 ? safeInt(args[1], 1) : 1;
                if (page < 1) page = 1;
                int perPage = 7, total = countPosts(), totalPages = Math.max(1, (total + perPage - 1) / perPage);
                List<Post> posts = getPostsByPage(page, perPage);
                p.sendMessage(BRIGHT + "帖子列表 第" + page + "/" + totalPages + "页（共" + total + "条）");
                if (posts.isEmpty()) p.sendMessage(INFO + "暂无帖子！");
                else for (Post pp : posts)
                    p.sendMessage(PRIMARY + "#" + pp.id + BRIGHT + " [" + getPostTitle(pp.id, pp.content, pp.title) + "] "
                            + INFO + "作者" + pp.player);
                return true;
            }
            default:
                sendHelp(p);
                return true;
        }
    }

    private void sendHelp(Player p) {
        p.sendMessage(BRIGHT + "[UIPosts v4.2 帮助]");
        p.sendMessage(PRIMARY + "/uiposts" + INFO + " - 打开帖子广场（左键看帖/右键作者编辑）");
        p.sendMessage(PRIMARY + "/uiposts post" + INFO + " - 发帖（每周限" + WEEKLY_POST_LIMIT + "帖，正文最多" + MAX_SECTIONS + "段）");
        p.sendMessage(PRIMARY + "/uiposts detail <id>" + INFO + " - 直接查看某帖");
        p.sendMessage(PRIMARY + "/uiposts del <id>" + INFO + " - 删除自己的帖子");
        p.sendMessage(PRIMARY + "/uiposts info <id>" + INFO + " - 聊天栏查看全文和留言");
        p.sendMessage(PRIMARY + "/uiposts list [页]" + INFO + " - 帖子列表");
        p.sendMessage(INFO + "留言板内右键留言可删除（自己/楼主/管理员）");
        p.sendMessage(INFO + "权限：" + SECONDARY + "uiposts.post uiposts.reply uiposts.del uiposts.admin");
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> res = new ArrayList<>();
        if (a.length == 1)
            res = Arrays.asList("chest", "detail", "post", "del", "info", "list", "help");
        else if (a.length == 2 && Arrays.asList("del", "info", "detail").contains(a[0].toLowerCase())) {
            for (Post p : getPostsByPage(1, 50)) res.add(String.valueOf(p.id));
        }
        return res;
    }

    private int safeInt(String x, int def) { try { return Integer.parseInt(x); } catch (Exception e) { return def; } }

    // ======= 通用物品工具 =======
    private ItemStack button(Material mat, String name, String... lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(Arrays.asList(lore));
            item.setItemMeta(meta);
        }
        return item;
    }
    private ItemStack border() {
        return button(Material.BLACK_STAINED_GLASS_PANE, " ");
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

    // ============================================================
    // GUI 1：帖子广场（卡片=标题+摘要；左键查看，右键作者/管理编辑）
    // ============================================================
    private static final int[] PLAZA_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43
    }; // 28 卡片

    private void openPlaza(Player p, int page) {
        int totalPages = Math.max(1, (countPosts() + PLAZA_SLOTS.length - 1) / PLAZA_SLOTS.length);
        page = Math.max(1, Math.min(page, totalPages));
        Inventory inv = Bukkit.createInventory(null, 54, BRIGHT + "§l帖子广场 §7" + page + "/" + totalPages);
        for (int i = 0; i < 54; i++) inv.setItem(i, border());
        List<Post> posts = getPostsByPage(page, PLAZA_SLOTS.length);
        int i = 0;
        for (; i < posts.size() && i < PLAZA_SLOTS.length; i++) {
            Post post = posts.get(i);
            String title = getPostTitle(post.id, post.content, post.title);
            String[] secs = getSections(post.content);
            boolean mine = post.player.equalsIgnoreCase(p.getName());
            boolean canEdit = (mine || p.hasPermission("uiposts.admin")) && p.hasPermission("uiposts.post");
            int replyCount = countReplies(post.id);
            List<String> lore = new ArrayList<>();
            // 头文摘要：第一段截取
            String summary = secs[0].length() > SUMMARY_LEN ? secs[0].substring(0, SUMMARY_LEN) + "…" : secs[0];
            for (String line : wrap(summary, 28).split("\n")) lore.add(ChatColor.WHITE + line);
            lore.add("");
            lore.add(INFO + "作者: " + ChatColor.WHITE + post.player + "  " + INFO + post.time);
            lore.add(SECONDARY + "段落 " + secs.length + "  §5留言 " + replyCount);
            lore.add("");
            lore.add(PRIMARY + "§l[左键] §f查看全文与留言");
            if (canEdit) lore.add(BRIGHT + "§l[右键] §f编辑本帖（作者）");
            ItemStack card = button(Material.PAPER, BRIGHT + "#" + post.id + " §f§l" + title, lore.toArray(new String[0]));
            inv.setItem(PLAZA_SLOTS[i], card);
        }
        // 底部功能按钮
        inv.setItem(45, button(Material.NAME_TAG, ChatColor.WHITE + "§l帖子统计",
                BRIGHT + "总帖数: " + SUCCESS + countPosts(),
                SECONDARY + "你发帖: " + ChatColor.WHITE + countPlayerPosts(p.getName())));
        inv.setItem(47, button(Material.SUNFLOWER, SUCCESS + "§l刷新",
                INFO + "点击回首页并刷新"));
        if (page > 1)
            inv.setItem(48, button(Material.ARROW, SUCCESS + "« 上一页", INFO + "第 " + (page - 1) + " 页"));
        int weeklyUsed = countWeeklyPosts(p.getName());
        inv.setItem(49, button(Material.ANVIL, PRIMARY + "§l✎ 我要发帖",
                INFO + "点击开始发帖（标题→正文段落）",
                SECONDARY + "本周已发 " + weeklyUsed + "/" + WEEKLY_POST_LIMIT + " 帖（周一重置）",
                INFO + "每帖正文最多 " + MAX_SECTIONS + " 段，每 " + (POST_COOLDOWN_MS / 1000) + " 秒可发一帖"));
        if (page < totalPages)
            inv.setItem(50, button(Material.ARROW, SUCCESS + "下一页 »", INFO + "第 " + (page + 1) + " 页"));
        inv.setItem(52, button(Material.BARRIER, ERROR + "§l关闭", INFO + "点击关闭界面"));
        p.openInventory(inv);
        p.setMetadata("uiposts_plaza_page", new FixedMetadataValue(this, page));
    }

    // ============================================================
    // GUI 2：查看帖子（段落物品：标题=段落序号，lore=该段全文）
    // ============================================================
    private static final int[] SECTION_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34
    }; // 21格，可一页展示20段

    private void openViewGUI(Player p, Post post, int replyPageHint) {
        String title = getPostTitle(post.id, post.content, post.title);
        Inventory inv = Bukkit.createInventory(null, 54, PRIMARY + "帖子 #" + post.id + " §f" + title);
        for (int i = 0; i < 54; i++) inv.setItem(i, border());
        // 顶部信息
        inv.setItem(4, button(Material.NAME_TAG, BRIGHT + "§l帖子 #" + post.id + " §f" + title,
                INFO + "作者: " + ChatColor.WHITE + post.player,
                INFO + "时间: " + ChatColor.WHITE + post.time,
                INFO + "共 " + getSections(post.content).length + " 段 / " + countReplies(post.id) + " 条留言"));
        // 段落
        String[] secs = getSections(post.content);
        int n = Math.min(secs.length, SECTION_SLOTS.length);
        for (int i = 0; i < n; i++) {
            List<String> lore = new ArrayList<>();
            for (String line : wrap(secs[i], 30).split("\n")) lore.add(ChatColor.WHITE + line);
            inv.setItem(SECTION_SLOTS[i], button(Material.WRITTEN_BOOK,
                    SECONDARY + "§l第 " + (i + 1) + " 段", lore.toArray(new String[0])));
        }
        // 功能按钮
        inv.setItem(45, button(Material.BOOK, PRIMARY + "§l留言板",
                INFO + "查看本帖全部留言",
                SECONDARY + "共 " + countReplies(post.id) + " 条"));
        boolean canReply = p.hasPermission("uiposts.reply");
        inv.setItem(49, button(Material.WRITABLE_BOOK,
                canReply ? BRIGHT + "§l✎ 我要留言" : INFO + "✎ 我要留言(无权限)",
                canReply ? INFO + "点击后在聊天栏输入留言" : ERROR + "需要 uiposts.reply 权限"));
        inv.setItem(48, button(Material.ARROW, SUCCESS + "« 返回广场", INFO + "回到帖子广场"));
        p.openInventory(inv);
        p.setMetadata("uiposts_view_id", new FixedMetadataValue(this, post.id));
    }

    // ============================================================
    // GUI 3：留言板（每条留言一个物品，分页）
    // ============================================================
    private static final int[] REPLY_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34
    }; // 每页21条

    private void openRepliesGUI(Player p, int postId, int page) {
        Post post = getPostById(postId);
        if (post == null) { p.sendMessage(ERROR + "帖子已不存在"); openPlaza(p, 1); return; }
        List<Reply> all = getReplies(postId);
        int totalPages = Math.max(1, (all.size() + REPLY_SLOTS.length - 1) / REPLY_SLOTS.length);
        page = Math.max(1, Math.min(page, totalPages));
        String title = getPostTitle(postId, post.content, post.title);
        Inventory inv = Bukkit.createInventory(null, 54, PRIMARY + "留言板 §7帖子#" + postId + " " + page + "/" + totalPages);
        for (int i = 0; i < 54; i++) inv.setItem(i, border());
        inv.setItem(4, button(Material.NAME_TAG, BRIGHT + "§l《" + title + "》 的留言",
                SECONDARY + "共 " + all.size() + " 条"));
        int start = (page - 1) * REPLY_SLOTS.length;
        int end = Math.min(start + REPLY_SLOTS.length, all.size());
        for (int i = start, slot = 0; i < end; i++, slot++) {
            Reply r = all.get(i);
            List<String> lore = new ArrayList<>();
            for (String line : wrap(r.content, 28).split("\n")) lore.add(ChatColor.WHITE + line);
            lore.add("");
            lore.add(INFO + r.time);
            if (canDeleteReply(p, r, post))
                lore.add(ERROR + "§l[右键] §f删除此留言");
            inv.setItem(REPLY_SLOTS[slot], button(Material.PAPER,
                    PRIMARY + "§l#" + (i + 1) + " " + ChatColor.WHITE + r.player, lore.toArray(new String[0])));
        }
        if (page > 1) inv.setItem(48, button(Material.ARROW, SUCCESS + "« 更早留言", INFO + "第 " + (page - 1) + " 页"));
        boolean canReply = p.hasPermission("uiposts.reply");
        inv.setItem(49, button(Material.WRITABLE_BOOK,
                canReply ? BRIGHT + "§l✎ 我要留言" : INFO + "✎ 我要留言(无权限)",
                canReply ? INFO + "点击后在聊天栏输入留言" : ERROR + "需要 uiposts.reply 权限"));
        if (page < totalPages) inv.setItem(50, button(Material.ARROW, SUCCESS + "更新留言 »", INFO + "第 " + (page + 1) + " 页"));
        inv.setItem(45, button(Material.ARROW, SUCCESS + "« 返回帖子", INFO + "回到帖子内容"));
        p.openInventory(inv);
        p.setMetadata("uiposts_reply_id", new FixedMetadataValue(this, postId));
        p.setMetadata("uiposts_reply_page", new FixedMetadataValue(this, page));
    }

    // ============================================================
    // GUI 4：编辑帖子（作者/admin 右键卡片进入）
    // ============================================================
    private void openEditGUI(Player p, Post post) {
        String title = getPostTitle(post.id, post.content, post.title);
        Inventory inv = Bukkit.createInventory(null, 54, BRIGHT + "编辑帖子 #" + post.id);
        for (int i = 0; i < 54; i++) inv.setItem(i, border());
        inv.setItem(4, button(Material.NAME_TAG, BRIGHT + "§l编辑《" + title + "》",
                INFO + "点击下方段落物品进行修改",
                INFO + "修改后在聊天栏输入该段新内容",
                INFO + "共 " + getSections(post.content).length + "/" + MAX_SECTIONS + " 段"));
        String[] secs = getSections(post.content);
        int n = Math.min(secs.length, SECTION_SLOTS.length);
        for (int i = 0; i < n; i++) {
            List<String> lore = new ArrayList<>();
            for (String line : wrap(secs[i], 30).split("\n")) lore.add(ChatColor.WHITE + line);
            lore.add("");
            lore.add(BRIGHT + "§l[点击] §f输入新内容替换本段");
            inv.setItem(SECTION_SLOTS[i], button(Material.WRITABLE_BOOK,
                    SECONDARY + "§l第 " + (i + 1) + " 段", lore.toArray(new String[0])));
        }
        if (secs.length < MAX_SECTIONS)
            inv.setItem(45, button(Material.EMERALD, SUCCESS + "§l[+] 续写新段",
                    INFO + "在第 " + (secs.length + 1) + " 段追加内容",
                    INFO + "点击后在聊天栏输入"));
        if (secs.length > 1)
            inv.setItem(46, button(Material.RED_WOOL, ERROR + "§l[-] 删除末段",
                    INFO + "删除第 " + secs.length + " 段"));
        inv.setItem(48, button(Material.ARROW, SUCCESS + "« 返回广场", INFO + "不保存直接返回"));
        p.openInventory(inv);
        p.setMetadata("uiposts_edit_id", new FixedMetadataValue(this, post.id));
    }

    // ============================================================
    // 点击事件（按 GUI 标题前缀分发）
    // ============================================================
    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player) e.getWhoClicked();
        String title = e.getView().getTitle();
        if (title == null) return;
        ItemStack cur = e.getCurrentItem();

        if (title.startsWith(BRIGHT + "§l帖子广场")) {
            e.setCancelled(true);
            if (cur == null || !cur.hasItemMeta()) return;
            int page = p.hasMetadata("uiposts_plaza_page")
                    ? p.getMetadata("uiposts_plaza_page").get(0).asInt() : 1;
            int slot = e.getSlot();
            if (slot == 45 || slot == 47 || slot == 52) {
                if (slot == 52) p.closeInventory();
                else openPlaza(p, 1);
                return;
            }
            if (slot == 48) { openPlaza(p, page - 1); return; }
            if (slot == 50) { openPlaza(p, page + 1); return; }
            if (slot == 49) {
                if (!p.hasPermission("uiposts.post")) { p.sendMessage(ERROR + "无权发帖: 需要权限 uiposts.post"); return; }
                long now = System.currentTimeMillis();
                if (lastPostTime.containsKey(p.getUniqueId()) && now - lastPostTime.get(p.getUniqueId()) < POST_COOLDOWN_MS) {
                    p.sendMessage(ERROR + "冷却中！每 " + (POST_COOLDOWN_MS / 1000) + " 秒可发一次");
                    return;
                }
                p.closeInventory();
                startPostFlow(p);
                return;
            }
            // 卡片
            int idx = -1;
            for (int i = 0; i < PLAZA_SLOTS.length; i++) {
                if (PLAZA_SLOTS[i] == slot) { idx = i; break; }
            }
            List<Post> posts = getPostsByPage(page, PLAZA_SLOTS.length);
            if (idx >= 0 && idx < posts.size()) {
                Post post = posts.get(idx);
                boolean mine = post.player.equalsIgnoreCase(p.getName());
                if (e.isRightClick() && (mine || p.hasPermission("uiposts.admin"))) {
                    if (!p.hasPermission("uiposts.post")) { p.sendMessage(ERROR + "编辑需要 uiposts.post 权限"); return; }
                    openEditGUI(p, post);
                } else {
                    openViewGUI(p, post, 1);
                }
            }
            return;
        }

        if (title.startsWith(PRIMARY + "帖子 #")) {
            e.setCancelled(true);
            if (cur == null || !cur.hasItemMeta()) return;
            int postId = p.hasMetadata("uiposts_view_id")
                    ? p.getMetadata("uiposts_view_id").get(0).asInt() : -1;
            Post post = postId > 0 ? getPostById(postId) : null;
            if (post == null) { p.closeInventory(); return; }
            int slot = e.getSlot();
            if (slot == 45) { openRepliesGUI(p, post.id, 1); return; }
            if (slot == 49) {
                if (!p.hasPermission("uiposts.reply")) { p.sendMessage(ERROR + "无权留言：uiposts.reply"); return; }
                p.closeInventory();
                awaitingReply.put(p.getUniqueId(), post.id);
                p.sendMessage(SECONDARY + "请在聊天栏输入你的留言（限50字），输入'取消'退出：");
                return;
            }
            if (slot == 48) { openPlaza(p, 1); return; }
            return;
        }

        if (title.startsWith(PRIMARY + "留言板")) {
            e.setCancelled(true);
            if (cur == null || !cur.hasItemMeta()) return;
            int postId = p.hasMetadata("uiposts_reply_id")
                    ? p.getMetadata("uiposts_reply_id").get(0).asInt() : -1;
            int page = p.hasMetadata("uiposts_reply_page")
                    ? p.getMetadata("uiposts_reply_page").get(0).asInt() : 1;
            if (postId < 1) { p.closeInventory(); return; }
            int slot = e.getSlot();
            if (slot == 45) { Post post = getPostById(postId); if (post != null) openViewGUI(p, post, page); return; }
            if (slot == 48) { openRepliesGUI(p, postId, page - 1); return; }
            if (slot == 50) { openRepliesGUI(p, postId, page + 1); return; }
            if (slot == 49) {
                if (!p.hasPermission("uiposts.reply")) { p.sendMessage(ERROR + "无权留言：uiposts.reply"); return; }
                p.closeInventory();
                awaitingReply.put(p.getUniqueId(), postId);
                p.sendMessage(SECONDARY + "请在聊天栏输入你的留言（限50字），输入'取消'退出：");
                return;
            }
            // 右键留言物品 = 删除该留言（留言作者/帖子作者/admin）
            int rIdx = -1;
            for (int i = 0; i < REPLY_SLOTS.length; i++) {
                if (REPLY_SLOTS[i] == slot) { rIdx = i; break; }
            }
            if (rIdx >= 0 && e.isRightClick()) {
                List<Reply> all = getReplies(postId);
                int listIdx = (page - 1) * REPLY_SLOTS.length + rIdx;
                if (listIdx < all.size()) {
                    Reply r = all.get(listIdx);
                    Post rPost = getPostById(postId);
                    if (rPost != null && canDeleteReply(p, r, rPost)) {
                        deleteReply(r.id);
                        p.sendMessage(SUCCESS + "已删除 " + r.player + " 的留言");
                        openRepliesGUI(p, postId, page);
                    } else {
                        p.sendMessage(ERROR + "只能删除自己的留言（帖子作者或管理员可删本帖任意留言）");
                    }
                }
            }
            return;
        }

        if (title.startsWith(BRIGHT + "编辑帖子 #")) {
            e.setCancelled(true);
            if (cur == null || !cur.hasItemMeta()) return;
            int postId = p.hasMetadata("uiposts_edit_id")
                    ? p.getMetadata("uiposts_edit_id").get(0).asInt() : -1;
            Post post = postId > 0 ? getPostById(postId) : null;
            if (post == null) { p.closeInventory(); return; }
            // 权限复核：作者或管理员
            if (!post.player.equalsIgnoreCase(p.getName()) && !p.hasPermission("uiposts.admin")) {
                p.closeInventory(); p.sendMessage(ERROR + "你已无权编辑该帖子"); return;
            }
            int slot = e.getSlot();
            if (slot == 48) { openPlaza(p, 1); return; }
            String[] secs = getSections(post.content);
            int secIdx = -1;
            for (int i = 0; i < SECTION_SLOTS.length; i++) {
                if (SECTION_SLOTS[i] == slot && i < secs.length) { secIdx = i; break; }
            }
            if (secIdx >= 0) {
                p.closeInventory();
                awaitingEditSection.put(p.getUniqueId(), new int[]{post.id, secIdx});
                p.sendMessage(SECONDARY + "请输入第 " + (secIdx + 1) + " 段的新内容（限" + SECTION_LEN + "字），输入'取消'退出：");
                return;
            }
            if (slot == 45 && secs.length < MAX_SECTIONS) {
                p.closeInventory();
                awaitingAppendSection.add(p.getUniqueId());
                p.setMetadata("uiposts_append_id", new FixedMetadataValue(this, post.id));
                p.sendMessage(SECONDARY + "请输入第 " + (secs.length + 1) + " 段的内容（限" + SECTION_LEN + "字），输入'取消'退出：");
                return;
            }
            if (slot == 46 && secs.length > 1) {
                List<String> list = new ArrayList<>(Arrays.asList(secs));
                list.remove(list.size() - 1);
                updatePostContent(post.id, joinSections(list));
                p.sendMessage(SUCCESS + "已删除第 " + secs.length + " 段");
                openEditGUI(p, getPostById(post.id));
                return;
            }
        }
    }

    // ============================================================
    // 聊天输入引导（发帖两步 / 编辑段落 / 续写 / 留言）
    // ============================================================
    @EventHandler
    public void onPlayerChat(org.bukkit.event.player.AsyncPlayerChatEvent e) {
        Player player = e.getPlayer();
        UUID uid = player.getUniqueId();
        String msg = e.getMessage();

        // 1. 发帖第一步：标题
        if (awaitingPostTitle.remove(uid)) {
            e.setCancelled(true);
            if ("取消".equals(msg)) { player.sendMessage(ERROR + "已取消发帖"); return; }
            if (msg.trim().isEmpty()) { player.sendMessage(ERROR + "标题不能为空，请重新输入或'取消'"); awaitingPostTitle.add(uid); return; }
            String title = msg.length() > TITLE_LEN ? msg.substring(0, TITLE_LEN) : msg;
            player.sendMessage(SUCCESS + "标题已记录: §f" + title);
            player.sendMessage(SECONDARY + "请输入第 1 段内容（限" + SECTION_LEN + "字），输入'取消'退出：");
            awaitingPostSection.put(uid, title);
            return;
        }
        // 2. 发帖第二步：第一段内容
        String pendingTitle = awaitingPostSection.remove(uid);
        if (pendingTitle != null) {
            e.setCancelled(true);
            if ("取消".equals(msg)) { player.sendMessage(ERROR + "已取消发帖"); return; }
            if (msg.trim().isEmpty()) { player.sendMessage(ERROR + "内容不能为空，请重新输入或'取消'"); awaitingPostSection.put(uid, pendingTitle); return; }
            String content = msg.length() > SECTION_LEN ? msg.substring(0, SECTION_LEN) : msg;
            savePost(player, pendingTitle, content);
            lastPostTime.put(uid, System.currentTimeMillis());
            player.sendMessage(SUCCESS + "发帖成功！可在广场右键自己的帖子继续续写段落");
            Bukkit.getScheduler().runTask(this, () -> openPlaza(player, 1));
            return;
        }
        // 3. 编辑：替换某段
        int[] editTarget = awaitingEditSection.remove(uid);
        if (editTarget != null) {
            e.setCancelled(true);
            if ("取消".equals(msg)) { player.sendMessage(ERROR + "已取消修改"); return; }
            if (msg.trim().isEmpty()) { player.sendMessage(ERROR + "内容不能为空，修改未保存"); return; }
            String content = msg.length() > SECTION_LEN ? msg.substring(0, SECTION_LEN) : msg;
            int postId = editTarget[0], secIdx = editTarget[1];
            Post post = getPostById(postId);
            if (post == null) { player.sendMessage(ERROR + "帖子已不存在"); return; }
            String[] secs = getSections(post.content);
            if (secIdx >= secs.length) { player.sendMessage(ERROR + "段落序号已失效"); return; }
            secs[secIdx] = content;
            updatePostContent(postId, joinSections(Arrays.asList(secs)));
            player.sendMessage(SUCCESS + "第 " + (secIdx + 1) + " 段已更新");
            Bukkit.getScheduler().runTask(this, () -> {
                Post np = getPostById(postId);
                if (np != null) openEditGUI(player, np);
            });
            return;
        }
        // 4. 编辑：续写新段
        if (awaitingAppendSection.remove(uid)) {
            e.setCancelled(true);
            if ("取消".equals(msg)) { player.sendMessage(ERROR + "已取消续写"); return; }
            if (msg.trim().isEmpty()) { player.sendMessage(ERROR + "内容不能为空，请重新输入或'取消'"); awaitingAppendSection.add(uid); return; }
            int postId = player.hasMetadata("uiposts_append_id")
                    ? player.getMetadata("uiposts_append_id").get(0).asInt() : -1;
            player.removeMetadata("uiposts_append_id", this);
            Post post = postId > 0 ? getPostById(postId) : null;
            if (post == null) { player.sendMessage(ERROR + "帖子已不存在"); return; }
            String[] secs = getSections(post.content);
            if (secs.length >= MAX_SECTIONS) { player.sendMessage(ERROR + "段落已达上限(" + MAX_SECTIONS + "段)"); return; }
            String content = msg.length() > SECTION_LEN ? msg.substring(0, SECTION_LEN) : msg;
            List<String> list = new ArrayList<>(Arrays.asList(secs));
            list.add(content);
            updatePostContent(postId, joinSections(list));
            player.sendMessage(SUCCESS + "已续写第 " + list.size() + " 段");
            Bukkit.getScheduler().runTask(this, () -> {
                Post np = getPostById(postId);
                if (np != null) openEditGUI(player, np);
            });
            return;
        }
        // 5. 留言
        Integer replyPostId = awaitingReply.remove(uid);
        if (replyPostId != null) {
            e.setCancelled(true);
            if ("取消".equals(msg)) { player.sendMessage(ERROR + "已取消留言"); return; }
            if (msg.trim().isEmpty()) { player.sendMessage(ERROR + "留言不能为空"); return; }
            String content = msg.length() > 50 ? msg.substring(0, 50) : msg;
            saveReply(player, replyPostId, content);
            player.sendMessage(SUCCESS + "留言成功！");
            final int pid = replyPostId;
            Bukkit.getScheduler().runTask(this, () -> openRepliesGUI(player, pid, 1));
        }
    }

    // ============================================================
    // 发帖流程入口
    // ============================================================
    private void startPostFlow(Player p) {
        // 每周发帖上限（周一起算，防恶意刷帖）
        int used = countWeeklyPosts(p.getName());
        if (used >= WEEKLY_POST_LIMIT) {
            p.sendMessage(ERROR + "本周发帖已达上限（" + used + "/" + WEEKLY_POST_LIMIT + "），每周一 0 点重置，请下周再试");
            return;
        }
        p.sendMessage(INFO + "本周已发帖 " + used + "/" + WEEKLY_POST_LIMIT + "，发布后将剩余 " + (WEEKLY_POST_LIMIT - used - 1) + " 次");
        p.closeInventory();
        p.sendMessage(PRIMARY + "请输入帖子标题（限" + TITLE_LEN + "字），输入'取消'退出：");
        awaitingPostTitle.add(p.getUniqueId());
    }

    private void deletePostFlow(Player p, int delId) {
        if (delId < 1) { p.sendMessage(ERROR + "帖子ID无效"); return; }
        Post delp = getPostById(delId);
        if (delp == null) { p.sendMessage(ERROR + "未找到帖子 #" + delId); return; }
        boolean isOwner = delp.player.equalsIgnoreCase(p.getName());
        if (!isOwner && !p.hasPermission("uiposts.admin")) {
            p.sendMessage(ERROR + "只能删除自己帖子，或需要 uiposts.admin 权限");
            return;
        }
        deletePost(delId);
        p.sendMessage(SUCCESS + "已删除帖子 #" + delId);
    }

    // ============================================================
    // 数据层（时间使用本地时钟，去除外部API依赖）
    // ============================================================
    private String now() {
        return TIME_FMT.format(new java.util.Date());
    }

    /** 本周一 00:00 的时间戳（每周发帖上限的统计起点） */
    private long weekStartMillis() {
        Calendar c = Calendar.getInstance();
        int dow = c.get(Calendar.DAY_OF_WEEK);       // SUNDAY=1 ... SATURDAY=7
        int daysFromMonday = (dow - Calendar.MONDAY + 7) % 7;
        c.add(Calendar.DAY_OF_MONTH, -daysFromMonday);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** 本周（周一起算）已发帖数 */
    private int countWeeklyPosts(String player) {
        try {
            PreparedStatement ps = connection.prepareStatement(
                    "SELECT count(*) FROM posts WHERE player=? AND ts>=?");
            ps.setString(1, player);
            ps.setLong(2, weekStartMillis());
            ResultSet rs = ps.executeQuery();
            int c = rs.next() ? rs.getInt(1) : 0;
            rs.close(); ps.close();
            return c;
        } catch (Exception e) { return 0; }
    }

    private void savePost(Player p, String title, String firstSection) {
        try {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO posts(player,content,time,title,ts) VALUES(?,?,?,?,?)");
            ps.setString(1, p.getName());
            ps.setString(2, firstSection);
            ps.setString(3, now());
            ps.setString(4, title);
            ps.setLong(5, System.currentTimeMillis());
            ps.executeUpdate();
            ps.close();
        } catch (SQLException e) { getLogger().warning("保存帖子失败: " + e.getMessage()); }
    }

    private void updatePostContent(int postId, String content) {
        try {
            PreparedStatement ps = connection.prepareStatement("UPDATE posts SET content=? WHERE id=?");
            ps.setString(1, content);
            ps.setInt(2, postId);
            ps.executeUpdate();
            ps.close();
        } catch (SQLException e) { getLogger().warning("更新帖子失败: " + e.getMessage()); }
    }

    private void saveReply(Player p, int postId, String content) {
        try {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO replies(post_id,player,content,time) VALUES(?,?,?,?)");
            ps.setInt(1, postId);
            ps.setString(2, p.getName());
            ps.setString(3, content);
            ps.setString(4, now());
            ps.executeUpdate();
            ps.close();
        } catch (SQLException e) { getLogger().warning("保存留言失败: " + e.getMessage()); }
    }

    private int countPosts() {
        try (ResultSet rs = connection.createStatement().executeQuery("SELECT count(*) FROM posts")) {
            return rs.next() ? rs.getInt(1) : 0;
        } catch (Exception e) { return 0; }
    }

    private int countPlayerPosts(String name) {
        try {
            PreparedStatement ps = connection.prepareStatement("SELECT count(*) FROM posts WHERE player=?");
            ps.setString(1, name);
            ResultSet rs = ps.executeQuery();
            int c = rs.next() ? rs.getInt(1) : 0;
            rs.close(); ps.close();
            return c;
        } catch (Exception e) { return 0; }
    }

    private int countReplies(int postId) {
        try {
            PreparedStatement ps = connection.prepareStatement("SELECT count(*) FROM replies WHERE post_id=?");
            ps.setInt(1, postId);
            ResultSet rs = ps.executeQuery();
            int c = rs.next() ? rs.getInt(1) : 0;
            rs.close(); ps.close();
            return c;
        } catch (Exception e) { return 0; }
    }

    private List<Post> getPostsByPage(int page, int size) {
        List<Post> res = new ArrayList<>();
        try {
            PreparedStatement ps = connection.prepareStatement(
                    "SELECT id,player,content,time,title FROM posts ORDER BY id DESC LIMIT ? OFFSET ?");
            ps.setInt(1, size);
            ps.setInt(2, (page - 1) * size);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                res.add(new Post(rs.getInt("id"), rs.getString("player"),
                        rs.getString("content"), rs.getString("time"), rs.getString("title")));
            }
            rs.close(); ps.close();
        } catch (SQLException e) { getLogger().warning("读取帖子列表失败: " + e.getMessage()); }
        return res;
    }

    private Post getPostById(int pid) {
        try {
            PreparedStatement ps = connection.prepareStatement(
                    "SELECT id,player,content,time,title FROM posts WHERE id=?");
            ps.setInt(1, pid);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                Post p = new Post(rs.getInt("id"), rs.getString("player"),
                        rs.getString("content"), rs.getString("time"), rs.getString("title"));
                rs.close(); ps.close();
                return p;
            }
            rs.close(); ps.close();
        } catch (SQLException e) { }
        return null;
    }

    private void deletePost(int pid) {
        try {
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM posts WHERE id=?")) {
                ps.setInt(1, pid); ps.executeUpdate();
            }
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM replies WHERE post_id=?")) {
                ps.setInt(1, pid); ps.executeUpdate();
            }
        } catch (SQLException e) { getLogger().warning("删除帖子失败: " + e.getMessage()); }
    }

    /** 删除一条留言（v4.1：留言作者本人/帖子作者/uiposts.admin 均可删） */
    private void deleteReply(int replyId) {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM replies WHERE id=?")) {
            ps.setInt(1, replyId);
            ps.executeUpdate();
        } catch (SQLException e) { getLogger().warning("删除留言失败: " + e.getMessage()); }
    }

    /** 删除留言权限：留言作者本人 / 帖子作者 / 管理员 */
    private boolean canDeleteReply(Player p, Reply r, Post post) {
        if (p.hasPermission("uiposts.admin")) return true;
        if (r.player.equalsIgnoreCase(p.getName())) return true;
        return post.player.equalsIgnoreCase(p.getName());
    }

    private List<Reply> getReplies(int postId) {
        List<Reply> res = new ArrayList<>();
        try {
            PreparedStatement ps = connection.prepareStatement(
                    "SELECT id,player,content,time FROM replies WHERE post_id=? ORDER BY id ASC");
            ps.setInt(1, postId);
            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                res.add(new Reply(rs.getInt("id"), rs.getString("player"), rs.getString("content"), rs.getString("time")));
            }
            rs.close(); ps.close();
        } catch (SQLException e) { }
        return res;
    }

    // ============ 数据结构 ============
    private static class Post {
        int id; String player; String content; String time; String title;
        Post(int id, String player, String content, String time, String title) {
            this.id = id; this.player = player; this.content = content; this.time = time; this.title = title;
        }
    }
    private static class Reply {
        int id; String player; String content; String time;
        Reply(int id, String pl, String c, String t) { this.id = id; player = pl; content = c; time = t; }
    }
}
