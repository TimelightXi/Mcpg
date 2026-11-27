package com.eventcommander;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.*;
import org.bukkit.event.server.ServerListPingEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;

/**
 * @pluginName EventCommander
 * @author ScriptIrcUser
 * @version 2.5
 * @description 事件类型选择与权限选择为6x9大界面并含中文注释，界面整洁明了，适配1.20x，支持各类常用事件监听
 * [command]eventrule|事件规则管理/add/open/remove/reload/help[/command]
 * [Permission]eventcommander.admin|管理事件规则权限[/Permission]
 * si compiler EventCommander.java
 */
public class EventCommander extends JavaPlugin implements Listener {
    private static final int RULES_PER_PAGE = 27;
    private static final int EVENT_TYPES_PER_PAGE = 54;
    private static final int PERM_GROUPS_PER_PAGE = 54; // 权限组大界面每页数量

    private List<Rule> rules = new ArrayList<>();
    private File configFile;
    private YamlConfiguration yamlConfig;
    private final Map<UUID, Integer> playerPage = new HashMap<>();
    private final Map<UUID, EditGuiSession> editingGui = new HashMap<>();
    private final Map<UUID, Integer> confirmDeleteRule = new HashMap<>();
    private final Map<UUID, Integer> eventTypePage = new HashMap<>();
    private final Map<UUID, Integer> permGroupPage = new HashMap<>(); // 添加，记录权限组选页码

    // 支持的事件类型，含中文注释
    private final String[][] supportedEvents = new String[][]{
            {"player_join", "玩家进入服务器"},
            {"player_quit", "玩家退出服务器"},
            {"player_death", "玩家死亡"},
            {"player_respawn", "玩家重生"},
            {"player_interact", "玩家交互/点击方块"},
            {"player_chat", "玩家聊天"},
            {"player_move", "玩家移动"},
            {"player_dropitem", "玩家丢弃物品"},
            {"player_itemconsume", "玩家食用物品"},
            {"player_kick", "玩家被踢出"},
            {"player_command_preprocess", "玩家预处理命令"},
            {"player_changed_world", "玩家切换世界"},
            {"player_swap_hand_items", "玩家主副手切换物品"},
            {"player_teleport", "玩家传送"},
            {"player_advancement_done", "玩家获得进展"},
            {"player_bed_enter", "玩家上床"},
            {"player_bed_leave", "玩家下床"},
            {"player_edit_book", "玩家编辑书本"},
            {"player_jump", "玩家跳跃"}, // 新增跳跃事件
            {"player_toggle_sneak", "玩家切换潜行"},
            {"player_toggle_sprint", "玩家切换疾跑"},
            {"player_damaged", "玩家受伤"},
            {"player_armor_stand_manipulate", "玩家操作护甲架"},
            {"player_bucket_empty", "玩家倒桶液"},
            {"player_bucket_fill", "玩家装桶液"},
            {"player_item_break", "玩家物品损坏"},
            {"player_item_damage", "玩家物品受损"},
            {"player_egg_throw", "玩家扔蛋"},
            {"player_exp_change", "玩家经验变化"},
            {"player_fish", "玩家钓鱼"},
            {"player_interact_entity", "玩家与实体交互"},
            {"player_item_mend", "物品修复"},
            {"player_resource_pack_status", "资源包状态"},
            {"entity_damage", "实体受伤"},
            {"entity_death", "实体死亡"},
            {"block_break", "方块被破坏"},
            {"block_place", "方块被放置"},
            {"server_list_ping", "服务器PING"}
            // 其他可继续拓展...
    };
    private final String[][] supportedPerms = new String[][] {
            {"default", "默认玩家组"},
            {"admin", "管理员"},
            {"vip", "VIP玩家"}
    };
    @Override
    public void onEnable() {
        configFile = new File(getDataFolder(), "rules.yml");
        if (!configFile.exists()) {
            try {
                getDataFolder().mkdirs();
                configFile.createNewFile();
                YamlConfiguration initialConfig = YamlConfiguration.loadConfiguration(configFile);
                List<Map<String, Object>> defaultList = new ArrayList<>();
                Map<String, Object> defRule = new HashMap<>();
                defRule.put("event", "player_join");
                defRule.put("permission", "default");
                defRule.put("command", "say %player_name% 加入了服务器");
                defRule.put("delay", 1); // 这里修正为int数值
                defaultList.add(defRule);
                initialConfig.set("rules", defaultList);
                initialConfig.save(configFile);
            } catch (Exception ignored) {}
        }
        yamlConfig = YamlConfiguration.loadConfiguration(configFile);
        loadRulesFromConfig();
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("EventCommander 插件已启动, 适配MC 1.20x.");
    }
    @Override public void onDisable() {getLogger().info("EventCommander 插件已关闭, 感谢使用！");}

    //注册EventHandler事件监听器
    @EventHandler public void onPlayerJoin(PlayerJoinEvent e) { triggerEvent("player_join", e.getPlayer()); }
    @EventHandler public void onPlayerQuit(PlayerQuitEvent e) { triggerEvent("player_quit", e.getPlayer()); }
    @EventHandler public void onPlayerDeath(PlayerDeathEvent e) { triggerEvent("player_death", e.getEntity()); }
    @EventHandler public void onPlayerRespawn(PlayerRespawnEvent e) { triggerEvent("player_respawn", e.getPlayer()); }
    @EventHandler public void onPlayerInteract(PlayerInteractEvent e) { triggerEvent("player_interact", e.getPlayer()); }
    @EventHandler public void onAsyncPlayerChat(AsyncPlayerChatEvent e) { triggerEvent("player_chat", e.getPlayer()); handleGuiChatInput(e); }
    @EventHandler public void onPlayerMove(PlayerMoveEvent e) { triggerEvent("player_move", e.getPlayer()); }
    @EventHandler public void onPlayerDropItem(PlayerDropItemEvent e) { triggerEvent("player_dropitem", e.getPlayer()); }
    @EventHandler public void onPlayerItemConsume(PlayerItemConsumeEvent e) { triggerEvent("player_itemconsume", e.getPlayer()); }
    @EventHandler public void onPlayerKick(PlayerKickEvent e) { triggerEvent("player_kick", e.getPlayer()); }
    @EventHandler public void onPlayerCommandPreprocess(PlayerCommandPreprocessEvent e) { triggerEvent("player_command_preprocess", e.getPlayer()); }
    @EventHandler public void onPlayerChangedWorld(PlayerChangedWorldEvent e) { triggerEvent("player_changed_world", e.getPlayer()); }
    @EventHandler public void onPlayerSwapHandItems(PlayerSwapHandItemsEvent e) { triggerEvent("player_swap_hand_items", e.getPlayer()); }
    @EventHandler public void onPlayerTeleport(PlayerTeleportEvent e) { triggerEvent("player_teleport", e.getPlayer()); }
    @EventHandler public void onPlayerAdvancementDone(PlayerAdvancementDoneEvent e) { triggerEvent("player_advancement_done", e.getPlayer()); }
    // **扩展注册**
    @EventHandler
    public void onPlayerBedEnter(PlayerBedEnterEvent e) {
        triggerEvent("player_bed_enter", e.getPlayer());
    }
    @EventHandler
    public void onPlayerBedLeave(PlayerBedLeaveEvent e) {
        triggerEvent("player_bed_leave", e.getPlayer());
    }
    @EventHandler
    public void onPlayerEditBook(PlayerEditBookEvent e) {
        triggerEvent("player_edit_book", e.getPlayer());
    }
    @EventHandler
    public void onPlayerToggleSneak(PlayerToggleSneakEvent e) {
        triggerEvent("player_toggle_sneak", e.getPlayer());
    }
    @EventHandler
    public void onPlayerToggleSprint(PlayerToggleSprintEvent e) {
        triggerEvent("player_toggle_sprint", e.getPlayer());
    }
    @EventHandler
    public void onPlayerArmorStandManipulate(PlayerArmorStandManipulateEvent e) {
        triggerEvent("player_armor_stand_manipulate", e.getPlayer());
    }
    @EventHandler
    public void onPlayerBucketEmpty(PlayerBucketEmptyEvent e) {
        triggerEvent("player_bucket_empty", e.getPlayer());
    }
    @EventHandler
    public void onPlayerBucketFill(PlayerBucketFillEvent e) {
        triggerEvent("player_bucket_fill", e.getPlayer());
    }
    @EventHandler
    public void onPlayerItemBreak(PlayerItemBreakEvent e) {
        triggerEvent("player_item_break", e.getPlayer());
    }
    @EventHandler
    public void onPlayerItemDamage(PlayerItemDamageEvent e) {
        triggerEvent("player_item_damage", e.getPlayer());
    }
    @EventHandler
    public void onPlayerEggThrow(PlayerEggThrowEvent e) {
        triggerEvent("player_egg_throw", e.getPlayer());
    }
    @EventHandler
    public void onPlayerExpChange(PlayerExpChangeEvent e) {
        triggerEvent("player_exp_change", e.getPlayer());
    }
    @EventHandler
    public void onPlayerFish(PlayerFishEvent e) {
        triggerEvent("player_fish", e.getPlayer());
    }
    @EventHandler
    public void onPlayerInteractEntity(PlayerInteractEntityEvent e) {
        triggerEvent("player_interact_entity", e.getPlayer());
    }
    @EventHandler
    public void onPlayerItemMend(PlayerItemMendEvent e) {
        triggerEvent("player_item_mend", e.getPlayer());
    }
    @EventHandler
    public void onPlayerResourcePackStatus(PlayerResourcePackStatusEvent e) {
        triggerEvent("player_resource_pack_status", e.getPlayer());
    }

    @EventHandler public void onEntityDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player) return; // 玩家受伤由player_damaged专用
        if (e.getEntity() != null && e.getEntity().getCustomName() != null) {
            // 若需对自定义实体自定义处理
        }
        // 此处可扩展更多过滤逻辑
        // 这里只对实体怪物之类触发
        // 若需要以玩家权限过滤，则不合适
        // 若需用控制台权限就只触发命令
        Player p = null;
        triggerEventAny("entity_damage", e.getEntity());
    }
    @EventHandler public void onEntityDeath(EntityDeathEvent e) {
        if (e.getEntity() instanceof Player) return; // 玩家死亡专用player_death
        triggerEventAny("entity_death", e.getEntity());
    }
    @EventHandler public void onPlayerDamaged(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player) {
            triggerEvent("player_damaged", (Player) e.getEntity());
        }
    }
    @EventHandler public void onBlockBreak(BlockBreakEvent e) {
        triggerEvent("block_break", e.getPlayer());
    }
    @EventHandler public void onBlockPlace(BlockPlaceEvent e) {
        triggerEvent("block_place", e.getPlayer());
    }
    @EventHandler public void onServerListPing(ServerListPingEvent e) {
        // 服务器ping事件无法获取Player对象，因此特殊处理
        Bukkit.getScheduler().runTask(this, () -> {
            for (Rule rule : rules) {
                if ("server_list_ping".equalsIgnoreCase(rule.event)) {
                    String cmd = parseVars(rule.command, null);
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                }
            }
        });
    }

    private void triggerEvent(String eventId, Player player) {
        if (player == null) return;
        for (Rule rule : rules) {
            if (eventId.equalsIgnoreCase(rule.event) && checkPerm(player, rule.permission)) {
                String cmd = parseVars(rule.command, player);
                long delayTick = Math.max(1, rule.delay / 50L);
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    if ("console".equals(rule.commandType)) {
                        // 后台命令：由控制台执行
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                    } else {
                        // 前台命令：由玩家执行
                        if (player.isOnline()) {
                            player.performCommand(cmd.startsWith("/") ? cmd.substring(1) : cmd);
                        }
                    }
                }, delayTick);
            }
        }
    }

    private void triggerEventAny(String eventId, org.bukkit.entity.Entity entity) {
        for (Rule rule : rules) {
            if (eventId.equalsIgnoreCase(rule.event)) {
                String cmd = parseVarsAny(rule.command, entity);
                long delayTick = Math.max(1, rule.delay / 50L);
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    if ("console".equals(rule.commandType)) {
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                    } else {
                        // 前台命令在非玩家事件中无法执行
                        getLogger().warning("前台命令在非玩家事件中无法执行，规则将被跳过");
                    }
                }, delayTick);
            }
        }
    }

    // 权限校验
    private boolean checkPerm(Player p, String permId) {
        if (permId.equalsIgnoreCase("default")) return true;
        if (permId.equalsIgnoreCase("admin")) return p.hasPermission("eventcommander.admin");
        if (permId.equalsIgnoreCase("vip")) return p.hasPermission("eventcommander.vip");
        return p.hasPermission(permId);
    }
    // 变量替换处理
    private String parseVars(String str, Player p) {
        if (p==null) return str.replace("%player_name%", "null").replace("%player_uuid%", "null");
        return str.replace("%player_name%", p.getName()).replace("%player_uuid%", p.getUniqueId().toString());
    }
    private String parseVarsAny(String str, org.bukkit.entity.Entity entity) {
        if (entity==null) return str;
        String name = entity.getCustomName()!=null?entity.getCustomName():entity.getName();
        return str.replace("%player_name%", name);
    }
    private void loadRulesFromConfig() {
        rules.clear();
        List<?> list = yamlConfig.getList("rules");
        if (list != null) {
            for (Object o : list) {
                if (o instanceof Map) {
                    Map<?,?> map = (Map<?,?>) o;
                    Rule rule = new Rule();
                    rule.event = Objects.toString(map.get("event"), "");
                    rule.permission = Objects.toString(map.get("permission"), "");
                    rule.command = Objects.toString(map.get("command"), "");
                    Object delayObj = map.get("delay");
                    rule.delay = (delayObj instanceof Number) ? ((Number)delayObj).intValue() : 0;
                    rule.commandType = Objects.toString(map.get("commandType"), "console"); // 新增：加载命令类型
                    rules.add(rule);
                }
            }
        }
    }

    private void saveRulesToConfig() {
        List<Map<String, Object>> toSave = new ArrayList<>();
        for (Rule r : rules) {
            Map<String, Object> one = new HashMap<>();
            one.put("event", r.event);
            one.put("permission", r.permission);
            one.put("command", r.command);
            one.put("delay", r.delay);
            one.put("commandType", r.commandType); // 新增：保存命令类型
            toSave.add(one);
        }
        yamlConfig.set("rules", toSave);
        try { yamlConfig.save(configFile); } catch (Exception ignore) {}
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> res = new ArrayList<>();
        if (a.length == 1)
            res = Arrays.asList("open","reload","remove","add","help");
        return res;
    }
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("此命令只能由玩家执行！");
            return true;
        }
        Player player = (Player) sender;
        if (!player.hasPermission("eventcommander.admin")) {
            player.sendMessage(ChatColor.RED + "你没有权限！");
            return true;
        }
        if (args.length == 0 || (args.length > 0 && args[0].equalsIgnoreCase("open"))) {
            openGui(player, 0);
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("add")) {
            Bukkit.getScheduler().runTask(this, () -> openEditGui(player, null, -1));
            return true;
        }
        if (args.length > 1 && args[0].equalsIgnoreCase("remove")) {
            try {
                int idx = Integer.parseInt(args[1]) - 1;
                if (idx >= 0 && idx < rules.size()) {
                    confirmDeleteRule.put(player.getUniqueId(), idx);
                    Bukkit.getScheduler().runTask(this, () -> openConfirmDeleteGui(player, idx));
                } else {
                    player.sendMessage(ChatColor.RED+"编号超范围");
                }
            } catch (Exception e) {
                player.sendMessage(ChatColor.RED+"用法: /eventrule remove <编号>");
            }
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            yamlConfig = YamlConfiguration.loadConfiguration(configFile);
            loadRulesFromConfig();
            player.sendMessage(ChatColor.GREEN+"规则已重载，共: "+rules.size()+" 条。");
            return true;
        }
        if (args.length > 0 && args[0].equalsIgnoreCase("help")) {
            player.sendMessage(ChatColor.AQUA+"/eventrule open - 打开规则管理GUI");
            player.sendMessage(ChatColor.AQUA+"/eventrule add - 添加新规则");
            player.sendMessage(ChatColor.AQUA+"/eventrule remove <编号> - 删除指定编号规则(编号1开始)");
            player.sendMessage(ChatColor.AQUA+"/eventrule reload - 重载规则配置");
            player.sendMessage(ChatColor.AQUA+"/eventrule help - 查看此帮助");
            return true;
        }
        player.sendMessage(ChatColor.RED+"未知命令，请用 /eventrule help 查看命令格式");
        return true;
    }
    private void openGui(Player player, int page) {
        int totalPages = Math.max(1, (rules.size() + RULES_PER_PAGE - 1)/RULES_PER_PAGE);
        page = Math.max(0, Math.min(totalPages-1, page));
        playerPage.put(player.getUniqueId(), page);
        int invSize = 54;
        Inventory gui = Bukkit.createInventory(null, invSize, ChatColor.DARK_AQUA + "事件规则设置 第"+(page+1)+"页/"+totalPages);
        int start = page*RULES_PER_PAGE;
        for (int i = 0; i < RULES_PER_PAGE; i++) {
            int idx = start + i;
            if (idx >= rules.size()) break;
            Rule rule = rules.get(idx);
            ItemStack item = new ItemStack(Material.PAPER);
            ItemMeta meta = item.getItemMeta();
            meta.setDisplayName(ChatColor.AQUA + "规则  #" + (idx+1));
            // 在 openGui 方法中修改规则显示
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "事件: " + rule.event);
            lore.add(ChatColor.GREEN + "权限: " + rule.permission);
            lore.add(ChatColor.GOLD + "命令: " + rule.command);
            lore.add(ChatColor.LIGHT_PURPLE + "类型: " + ("console".equals(rule.commandType) ? "后台命令" : "前台命令")); // 新增显示命令类型
            lore.add(ChatColor.GRAY + "左键: 编辑  右键: 删除(二级确认)");
            meta.setLore(lore);
            item.setItemMeta(meta);
            gui.setItem(i, item);
        }
        ItemStack add = new ItemStack(Material.NETHER_STAR);
        ItemMeta addMeta = add.getItemMeta();
        addMeta.setDisplayName(ChatColor.GREEN + "点击新增规则");
        add.setItemMeta(addMeta);
        gui.setItem(invSize - 5, add);
        ItemStack prev = new ItemStack(Material.ARROW);
        ItemMeta prevMeta = prev.getItemMeta();
        prevMeta.setDisplayName(ChatColor.YELLOW + "上一页");
        prev.setItemMeta(prevMeta);
        gui.setItem(invSize - 7, prev);
        ItemStack next = new ItemStack(Material.ARROW);
        ItemMeta nextMeta = next.getItemMeta();
        nextMeta.setDisplayName(ChatColor.YELLOW + "下一页");
        next.setItemMeta(nextMeta);
        gui.setItem(invSize - 3, next);
        player.openInventory(gui);
    }
    private void openConfirmDeleteGui(Player player, int idx) {
        Inventory gui = Bukkit.createInventory(null, 9, ChatColor.RED+"确认删除规则 #"+(idx+1));
        Rule rule = rules.get(idx);
        ItemStack info = new ItemStack(Material.PAPER);
        ItemMeta infoMeta = info.getItemMeta();
        infoMeta.setDisplayName(ChatColor.GOLD+"规则信息");
        infoMeta.setLore(Arrays.asList(
                ChatColor.YELLOW + "事件: " + rule.event,
                ChatColor.GREEN + "权限: " + rule.permission,
                ChatColor.GOLD + "命令: " + rule.command,
                ChatColor.LIGHT_PURPLE + "延迟(ms): " + rule.delay // 新增显示
        ));
        info.setItemMeta(infoMeta);
        gui.setItem(3, info);
        ItemStack del = new ItemStack(Material.REDSTONE_BLOCK);
        ItemMeta delMeta = del.getItemMeta();
        delMeta.setDisplayName(ChatColor.RED+"确认删除");
        del.setItemMeta(delMeta);
        gui.setItem(5, del);
        ItemStack back = new ItemStack(Material.BARRIER);
        ItemMeta backMeta = back.getItemMeta();
        backMeta.setDisplayName(ChatColor.GRAY+"取消");
        back.setItemMeta(backMeta);
        gui.setItem(8, back);
        player.openInventory(gui);
    }
    // 修复后的规则编辑窗口打开方法，保证delay实时反映
    private void openEditGui(Player player, Rule rule, int idx) {
        Inventory gui = Bukkit.createInventory(null, 27, ChatColor.GOLD+"规则编辑");
        ItemStack eventItem = new ItemStack(Material.NAME_TAG);
        ItemMeta eventMeta = eventItem.getItemMeta();
        String eventDisplay = (rule!=null && rule.event!=null && !rule.event.isEmpty()) ?
                (ChatColor.GREEN+"事件类型: "+rule.event) : ChatColor.YELLOW+"事件类型 (点击选择)";
        eventMeta.setDisplayName(eventDisplay);
        List<String> eventLore = new ArrayList<>();
        eventLore.add(ChatColor.GRAY+"已设置为: "+(rule!=null?rule.event:"无"));
        eventLore.add(ChatColor.GRAY+"点击选择事件类型");
        eventMeta.setLore(eventLore);
        eventItem.setItemMeta(eventMeta);
        gui.setItem(10, eventItem);

        ItemStack permItem = new ItemStack(Material.BOOK);
        ItemMeta permMeta = permItem.getItemMeta();
        String permDisplay = (rule!=null && rule.permission!=null && !rule.permission.isEmpty()) ?
                (ChatColor.GREEN+"权限组: "+rule.permission) : ChatColor.GREEN+"权限组 (点击选择)";
        permMeta.setDisplayName(permDisplay);
        List<String> permLore = new ArrayList<>();
        permLore.add(ChatColor.GRAY+"已设置为: "+(rule!=null?rule.permission:"无"));
        permLore.add(ChatColor.GRAY+"点击选择权限组");
        permMeta.setLore(permLore);
        permItem.setItemMeta(permMeta);
        gui.setItem(12, permItem);

        // 在 openEditGui 方法中修改命令按钮部分
        ItemStack cmdItem = new ItemStack(Material.COMMAND_BLOCK);
        ItemMeta cmdMeta = cmdItem.getItemMeta();
        String cmdTypeDisplay = (rule!=null && rule.commandType!=null) ?
                ("console".equals(rule.commandType) ? "后台命令" : "前台命令") : "未设置";
        String cmdDisplay = (rule!=null && rule.command!=null && !rule.command.isEmpty()) ?
                (ChatColor.AQUA+"命令设置: "+cmdTypeDisplay) : ChatColor.AQUA+"命令设置 (点击选择)";
        cmdMeta.setDisplayName(cmdDisplay);
        List<String> cmdLore = new ArrayList<>();
        cmdLore.add(ChatColor.GRAY+"当前类型: "+cmdTypeDisplay);
        cmdLore.add(ChatColor.GRAY+"已输入: "+(rule!=null?rule.command:"无"));
        cmdLore.add(ChatColor.GRAY+"支持%player_name%,%player_uuid%");
        cmdLore.add(ChatColor.GRAY+"点击选择命令类型");
        cmdMeta.setLore(cmdLore);
        cmdItem.setItemMeta(cmdMeta);
        gui.setItem(14, cmdItem);
        // 核心修复: 保证delay全部取rule.delay
        int delayVal = rule != null ? rule.delay : 0;
        String delayDisplay = ChatColor.LIGHT_PURPLE + "命令延迟(ms): " + delayVal;
        ItemStack delayItem = new ItemStack(Material.CLOCK);
        ItemMeta delayMeta = delayItem.getItemMeta();
        delayMeta.setDisplayName(delayDisplay);
        List<String> delayLore = new ArrayList<>();
        delayLore.add(ChatColor.GRAY + "左键+1ms, 右键-1ms, 最小为0");
        delayLore.add(ChatColor.GRAY + "命令将在事件触发后延迟执行");
        delayMeta.setLore(delayLore);
        delayItem.setItemMeta(delayMeta);
        gui.setItem(15, delayItem);
        ItemStack save = new ItemStack(Material.EMERALD_BLOCK);
        ItemMeta saveMeta = save.getItemMeta();
        saveMeta.setDisplayName(ChatColor.GREEN+"保存本规则");
        save.setItemMeta(saveMeta);
        gui.setItem(16, save);
        ItemStack back = new ItemStack(Material.BARRIER);
        ItemMeta backMeta = back.getItemMeta();
        backMeta.setDisplayName(ChatColor.RED+"返回规则列表");
        back.setItemMeta(backMeta);
        gui.setItem(26, back);
        // 用于编辑的rule必须传递session.editingRule，以便设delay时累计！
        editingGui.put(player.getUniqueId(), new EditGuiSession(idx, rule));
        player.openInventory(gui);
    }
    // 分页界面并含事件中文
    private void openEventTypeGui(Player player) {
        int page = eventTypePage.getOrDefault(player.getUniqueId(), 0);
        int totalPages = (supportedEvents.length + EVENT_TYPES_PER_PAGE - 1) / EVENT_TYPES_PER_PAGE;
        page = Math.max(0, Math.min(totalPages - 1, page));
        eventTypePage.put(player.getUniqueId(), page);
        Inventory gui = Bukkit.createInventory(null, 54, ChatColor.BLUE+"事件类型选择 第"+(page+1)+"页/"+totalPages);
        int start = page * EVENT_TYPES_PER_PAGE;
        for(int i=0;i<EVENT_TYPES_PER_PAGE;i++){
            int idx = start+i;
            if(idx >= supportedEvents.length)break;
            ItemStack eitem = new ItemStack(Material.PAPER);
            ItemMeta emeta = eitem.getItemMeta();
            emeta.setDisplayName(ChatColor.YELLOW+supportedEvents[idx][0]);
            emeta.setLore(Collections.singletonList(ChatColor.GRAY+supportedEvents[idx][1]));
            eitem.setItemMeta(emeta);
            gui.setItem(i, eitem);
        }
        ItemStack prev = new ItemStack(Material.ARROW);
        ItemMeta prevMeta = prev.getItemMeta();
        prevMeta.setDisplayName(ChatColor.YELLOW+"上一页");
        prev.setItemMeta(prevMeta);
        gui.setItem(52, prev);
        ItemStack next = new ItemStack(Material.ARROW);
        ItemMeta nextMeta = next.getItemMeta();
        nextMeta.setDisplayName(ChatColor.YELLOW+"下一页");
        next.setItemMeta(nextMeta);
        gui.setItem(53, next);
        ItemStack back = new ItemStack(Material.BARRIER);
        ItemMeta backMeta = back.getItemMeta();
        backMeta.setDisplayName(ChatColor.GRAY+"返回编辑");
        back.setItemMeta(backMeta);
        gui.setItem(45, back);
        player.openInventory(gui);
    }
    // 权限组选取界面：分页大界面支持前后翻页
    private void openPermChooseGui(Player player) {
        int page = permGroupPage.getOrDefault(player.getUniqueId(), 0);
        int totalPages = (supportedPerms.length + PERM_GROUPS_PER_PAGE - 1) / PERM_GROUPS_PER_PAGE;
        page = Math.max(0, Math.min(totalPages - 1, page));
        permGroupPage.put(player.getUniqueId(), page);
        Inventory gui = Bukkit.createInventory(null, 54, ChatColor.BLUE + "权限组选择 第" + (page + 1) + "/" + totalPages);
        int start = page * PERM_GROUPS_PER_PAGE;
        for (int i = 0; i < PERM_GROUPS_PER_PAGE; i++) {
            int idx = start + i;
            if (idx >= supportedPerms.length) break;
            ItemStack perm = new ItemStack(Material.BOOK);
            ItemMeta meta = perm.getItemMeta();
            meta.setDisplayName(ChatColor.GREEN + supportedPerms[idx][0]);
            meta.setLore(Collections.singletonList(ChatColor.GRAY + supportedPerms[idx][1]));
            perm.setItemMeta(meta);
            gui.setItem(i, perm);
        }
        ItemStack prev = new ItemStack(Material.ARROW);
        ItemMeta prevMeta = prev.getItemMeta();
        prevMeta.setDisplayName(ChatColor.YELLOW + "上一页");
        prev.setItemMeta(prevMeta);
        gui.setItem(52, prev);

        ItemStack next = new ItemStack(Material.ARROW);
        ItemMeta nextMeta = next.getItemMeta();
        nextMeta.setDisplayName(ChatColor.YELLOW + "下一页");
        next.setItemMeta(nextMeta);
        gui.setItem(53, next);

        ItemStack back = new ItemStack(Material.BARRIER);
        ItemMeta backMeta = back.getItemMeta();
        backMeta.setDisplayName(ChatColor.GRAY + "返回编辑");
        back.setItemMeta(backMeta);
        gui.setItem(45, back);

        player.openInventory(gui);
    }

    // 规则编辑器对话会话对象
    private static class EditGuiSession {
        int editIdx;
        Rule editingRule;
        int waitingField = -1;
        EditGuiSession(int idx, Rule original) {
            this.editIdx = idx;
            if (original!=null) {
                editingRule = new Rule();
                editingRule.event = original.event;
                editingRule.permission = original.permission;
                editingRule.command = original.command;
                editingRule.delay = original.delay;
                editingRule.commandType = original.commandType; // 复制命令类型
            } else {
                editingRule = new Rule();
                editingRule.event = "";
                editingRule.permission = "";
                editingRule.command = "";
                editingRule.delay = 0;
                editingRule.commandType = "console"; // 默认后台命令
            }
        }
    }

    // 新增：命令类型选择GUI
    private void openCommandTypeGui(Player player) {
        Inventory gui = Bukkit.createInventory(null, 27, ChatColor.BLUE+"选择命令类型");

        // 后台命令选项
        ItemStack consoleCmd = new ItemStack(Material.COMMAND_BLOCK);
        ItemMeta consoleMeta = consoleCmd.getItemMeta();
        consoleMeta.setDisplayName(ChatColor.RED + "后台命令");
        consoleMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "命令由控制台执行",
                ChatColor.GRAY + "拥有最高权限",
                ChatColor.GRAY + "点击选择后台命令"
        ));
        consoleCmd.setItemMeta(consoleMeta);
        gui.setItem(11, consoleCmd);

        // 前台命令选项
        ItemStack playerCmd = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta playerMeta = playerCmd.getItemMeta();
        playerMeta.setDisplayName(ChatColor.GREEN + "前台命令");
        playerMeta.setLore(Arrays.asList(
                ChatColor.GRAY + "命令由玩家执行",
                ChatColor.GRAY + "受玩家权限限制",
                ChatColor.GRAY + "点击选择前台命令"
        ));
        playerCmd.setItemMeta(playerMeta);
        gui.setItem(15, playerCmd);

        // 返回按钮
        ItemStack back = new ItemStack(Material.BARRIER);
        ItemMeta backMeta = back.getItemMeta();
        backMeta.setDisplayName(ChatColor.GRAY+"返回编辑");
        back.setItemMeta(backMeta);
        gui.setItem(22, back);

        player.openInventory(gui);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player player = (Player) e.getWhoClicked();
        String title = e.getView().getTitle();
        if (title==null) return;
        if (title.contains("事件规则设置")) {
            e.setCancelled(true);
            int slot = e.getRawSlot();
            int page = playerPage.getOrDefault(player.getUniqueId(), 0);
            int invSize = e.getInventory().getSize();
            int start = page*RULES_PER_PAGE;
            if (slot >= 0 && slot < RULES_PER_PAGE && (start+slot) < rules.size()) {
                if (e.isRightClick()) {
                    confirmDeleteRule.put(player.getUniqueId(), start+slot);
                    Bukkit.getScheduler().runTask(this, () -> openConfirmDeleteGui(player, start+slot));
                } else {
                    player.closeInventory();
                    Bukkit.getScheduler().runTaskLater(this, () -> openEditGui(player, rules.get(start+slot), start+slot), 1L);
                }
                return;
            }
            if (slot == invSize - 5) {
                player.closeInventory();
                Bukkit.getScheduler().runTaskLater(this, () -> openEditGui(player, null, -1), 1L);
                return;
            }
            if (slot == invSize - 7) {
                Bukkit.getScheduler().runTask(this, () -> openGui(player, Math.max(page-1,0)));
                return;
            }
            if (slot == invSize - 3) {
                int maxPage = Math.max(1, (rules.size() + RULES_PER_PAGE - 1)/RULES_PER_PAGE);
                Bukkit.getScheduler().runTask(this, () -> openGui(player, Math.min(page+1, maxPage-1)));
                return;
            }
        }
        if (title.contains("确认删除规则")) {
            e.setCancelled(true);
            int slot = e.getRawSlot();
            Integer dIdx = confirmDeleteRule.get(player.getUniqueId());
            if(dIdx == null || dIdx >= rules.size()) {
                player.closeInventory();
                return;
            }
            if(slot == 5) {
                rules.remove((int)dIdx);
                saveRulesToConfig();
                player.sendMessage(ChatColor.GREEN+"规则已删除。");
                confirmDeleteRule.remove(player.getUniqueId());
                Bukkit.getScheduler().runTask(this, () -> openGui(player, 0));
                return;
            }
            if(slot == 8) {
                confirmDeleteRule.remove(player.getUniqueId());
                Bukkit.getScheduler().runTask(this, () -> openGui(player, 0));
                return;
            }
        }
        if (title.contains("规则编辑")) {
            e.setCancelled(true);
            EditGuiSession ses = editingGui.get(player.getUniqueId());
            if (ses==null) return;
            int slot = e.getRawSlot();
            if (slot==10) {
                // 事件类型：单击直接打开选择界面
                eventTypePage.put(player.getUniqueId(), 0);
                openEventTypeGui(player);
                return;
            }
            if (slot==12) {
                // 权限组：单击直接打开选择界面
                openPermChooseGui(player);
                return;
            }
            if (slot==14) {
                // 修改：点击命令设置按钮，打开命令类型选择界面
                openCommandTypeGui(player);
                return;
            }
            if(slot==15) {
                int val = ses.editingRule.delay;
                if (e.isLeftClick()) val++;
                if (e.isRightClick()) val = Math.max(val-1, 0);
                ses.editingRule.delay = val;
                player.sendMessage(ChatColor.LIGHT_PURPLE+"已设置命令延迟(ms): "+val);
                Bukkit.getScheduler().runTask(this, () -> openEditGui(player, ses.editingRule, ses.editIdx));
                return;
            }
            // 在规则保存部分添加命令类型保存
            if (slot==16) {
                if (ses.editingRule.event.isEmpty()||ses.editingRule.permission.isEmpty()||ses.editingRule.command.isEmpty()) {
                    player.sendMessage(ChatColor.RED+"有信息为空无法保存");
                    return;
                }
                boolean isEdit = ses.editIdx>=0 && ses.editIdx<rules.size();
                if (isEdit) {
                    Rule rule = rules.get(ses.editIdx);
                    rule.event = ses.editingRule.event;
                    rule.permission = ses.editingRule.permission;
                    rule.command = ses.editingRule.command;
                    rule.delay = ses.editingRule.delay;
                    rule.commandType = ses.editingRule.commandType; // 保存命令类型
                } else {
                    Rule rule = new Rule();
                    rule.event = ses.editingRule.event;
                    rule.permission = ses.editingRule.permission;
                    rule.command = ses.editingRule.command;
                    rule.delay = ses.editingRule.delay;
                    rule.commandType = ses.editingRule.commandType; // 保存命令类型
                    rules.add(rule);
                }
                saveRulesToConfig();
                player.sendMessage(ChatColor.GREEN+"规则已保存");
                editingGui.remove(player.getUniqueId());
                Bukkit.getScheduler().runTask(this, () -> openGui(player, 0));
                return;
            }
            if(slot==26) {
                editingGui.remove(player.getUniqueId());
                Bukkit.getScheduler().runTask(this, () -> openGui(player, 0));
                return;
            }
        }
        if (title.contains("事件类型选择")) {
            e.setCancelled(true);
            EditGuiSession ses = editingGui.get(player.getUniqueId());
            if (ses==null) return;
            int slot = e.getRawSlot();
            int page = eventTypePage.getOrDefault(player.getUniqueId(),0);
            int totalPages = (supportedEvents.length + EVENT_TYPES_PER_PAGE - 1) / EVENT_TYPES_PER_PAGE;
            int idx = page * EVENT_TYPES_PER_PAGE + slot;
            if(slot >= 0 && slot < EVENT_TYPES_PER_PAGE && idx < supportedEvents.length) {
                ses.editingRule.event = supportedEvents[idx][0];
                player.sendMessage(ChatColor.GOLD+"已设置事件类型: "+supportedEvents[idx][0]);
                eventTypePage.remove(player.getUniqueId());
                Bukkit.getScheduler().runTask(this, () -> openEditGui(player, ses.editingRule, ses.editIdx));
                return;
            }
            if(slot == 52) {
                if(page>0) {
                    eventTypePage.put(player.getUniqueId(), page-1);
                    Bukkit.getScheduler().runTask(this, () -> openEventTypeGui(player));
                }
                return;
            }
            if(slot == 53) {
                if(page<totalPages-1) {
                    eventTypePage.put(player.getUniqueId(), page+1);
                    Bukkit.getScheduler().runTask(this, () -> openEventTypeGui(player));
                }
                return;
            }
            if(slot == 45) {
                eventTypePage.remove(player.getUniqueId());
                Bukkit.getScheduler().runTask(this, () -> openEditGui(player, ses.editingRule, ses.editIdx));
                return;
            }
        }
        if (title.contains("权限组选择")) {
            e.setCancelled(true);
            EditGuiSession ses = editingGui.get(player.getUniqueId());
            if (ses == null) return;
            int slot = e.getRawSlot();
            int page = permGroupPage.getOrDefault(player.getUniqueId(), 0);
            int totalPages = (supportedPerms.length + PERM_GROUPS_PER_PAGE - 1) / PERM_GROUPS_PER_PAGE;
            int idx = page * PERM_GROUPS_PER_PAGE + slot;

            // 选择实际权限组
            if (slot >= 0 && slot < PERM_GROUPS_PER_PAGE && idx < supportedPerms.length) {
                ses.editingRule.permission = supportedPerms[idx][0];
                player.sendMessage(ChatColor.GREEN + "已设置权限组: " + supportedPerms[idx][0]);
                permGroupPage.remove(player.getUniqueId());
                Bukkit.getScheduler().runTask(this, () -> openEditGui(player, ses.editingRule, ses.editIdx));
                return;
            }
            // 翻页逻辑
            if (slot == 52) {
                if (page > 0) {
                    permGroupPage.put(player.getUniqueId(), page - 1);
                    Bukkit.getScheduler().runTask(this, () -> openPermChooseGui(player));
                }
                return;
            }
            if (slot == 53) {
                if (page < totalPages - 1) {
                    permGroupPage.put(player.getUniqueId(), page + 1);
                    Bukkit.getScheduler().runTask(this, () -> openPermChooseGui(player));
                }
                return;
            }
            if (slot == 45) {
                permGroupPage.remove(player.getUniqueId());
                Bukkit.getScheduler().runTask(this, () -> openEditGui(player, ses.editingRule, ses.editIdx));
                return;
            }
        }
        // 在 onInventoryClick 方法中添加对命令类型选择界面的处理
        if (title.contains("选择命令类型")) {
            e.setCancelled(true);
            EditGuiSession ses = editingGui.get(player.getUniqueId());
            if (ses==null) return;
            int slot = e.getRawSlot();

            if (slot == 11) {
                // 选择后台命令
                ses.editingRule.commandType = "console";
                player.sendMessage(ChatColor.RED + "已选择后台命令");
                ses.waitingField = 2; // 设置为等待输入命令状态
                player.closeInventory();
                player.sendMessage(ChatColor.AQUA+"请输入命令（支持%player_name%,%player_uuid%），发送q取消");
                return;
            }
            if (slot == 15) {
                // 选择前台命令
                ses.editingRule.commandType = "player";
                player.sendMessage(ChatColor.GREEN + "已选择前台命令");
                ses.waitingField = 2; // 设置为等待输入命令状态
                player.closeInventory();
                player.sendMessage(ChatColor.AQUA+"请输入命令（支持%player_name%,%player_uuid%），发送q取消");
                return;
            }
            if (slot == 22) {
                // 返回编辑界面
                Bukkit.getScheduler().runTask(this, () -> openEditGui(player, ses.editingRule, ses.editIdx));
                return;
            }
        }
    }
    private void handleGuiChatInput(AsyncPlayerChatEvent e) {
        EditGuiSession ses = editingGui.get(e.getPlayer().getUniqueId());
        if (ses==null||ses.waitingField<0) return;
        e.setCancelled(true);
        String msg = e.getMessage();
        if (msg.trim().equalsIgnoreCase("q")) {
            ses.waitingField=-1;
            e.getPlayer().sendMessage(ChatColor.GRAY+"已取消本次输入");
            Bukkit.getScheduler().runTaskLater(this, () -> openEditGui(e.getPlayer(), ses.editingRule, ses.editIdx), 1L);
            return;
        }
        if(ses.waitingField==2) {
            ses.editingRule.command = msg.trim();
            ses.waitingField=-1;
            String cmdType = "console".equals(ses.editingRule.commandType) ? "后台" : "前台";
            e.getPlayer().sendMessage(ChatColor.AQUA+"已设置"+cmdType+"命令: "+msg.trim());
            Bukkit.getScheduler().runTaskLater(this, () -> openEditGui(e.getPlayer(), ses.editingRule, ses.editIdx), 1L);
        }
    }
    private static class Rule {
        String event;
        String permission;
        String command;
        int delay = 0;
        String commandType = "console"; // 新增：命令类型，console=后台命令，player=前台命令
    }
}

