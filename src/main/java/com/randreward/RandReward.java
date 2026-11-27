package com.randreward;

import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.metadata.FixedMetadataValue;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.*;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
/**
 * @pluginName RandReward
 * @author ScriptIrc Engine
 * @version 3.0.2-guiopt-seteco
 * @description /RandReward <命令> 抽奖插件，支持一键跳过整个十连动画，/RandReward set 命令功能增强。
 * [command]RandReward|抽奖主命令，包含所有子命令：help/open/reload/admin/add/set/remove[/command]
 * [Permission]RandReward.admin|礼包管理权限[/Permission]
 * si compiler RandReward.java
 * 经济类型 金币/money 点券/point
 */
public class RandReward extends JavaPlugin implements Listener, CommandExecutor {
    //=================== 核心成员变量与静态常量 ===================//
    private Connection db;
    private final Map<String, List<GiftReward>> boxConfig = new HashMap<>();
    private Object vaultEconomy = null;
    private boolean hasPlayerPoints = false;
    private final Map<UUID, List<GiftBoxItem>> playerRewardBoxes = new HashMap<>();  // 奖励箱（分页支持）
    private final Map<String, String> boxCostType = new HashMap<>();
    private final Map<String, Double> boxCostAmount = new HashMap<>();
    private File rewardBoxFile;
    private org.bukkit.configuration.file.FileConfiguration rewardBoxConfig;
    private File ymlConfigFile;
    private org.bukkit.configuration.file.FileConfiguration ymlConfig;
    private File pityFile;
    private org.bukkit.configuration.file.FileConfiguration pityConfig;
    private final Map<UUID, TenDrawTask> runningTenDraws = new HashMap<>();
    private final Map<UUID, CSGODrawAnimator> runningSingleDraws = new HashMap<>();
    private final Map<UUID, Boolean> playerAnimPrefs = new HashMap<>(); // 玩家动画偏好
    private final Map<UUID, Integer> poolPages = new HashMap<>();       // 玩家当前看的奖池页码（从 0 开始）
    // ---- 管理员右键编辑奖池：待提交的新奖励 / 等待聊天输入的奖池 ----
    private final Map<UUID, List<GiftReward>> pendingPoolAdds = new HashMap<>();
    private final Map<UUID, String> pendingCommandBox = new java.util.concurrent.ConcurrentHashMap<>();
    // ---- 添加命令两步走：先输入标题（如 vip特权），再输入具体命令 ----
    private final Map<UUID, String> pendingCommandStage = new java.util.concurrent.ConcurrentHashMap<>(); // title / cmd
    private final Map<UUID, String> pendingCommandTitle = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, String> pendingCommandLore = new java.util.concurrent.ConcurrentHashMap<>();
    // ---- 编辑界面会话：翻页/加金钱/加命令都只在内存里增删，保存才写盘 ----
    private final Map<UUID, EditorSession> editorSessions = new HashMap<>();
    // ---- 奖池管理（主界面 47 号按钮进入）：奖池设置草稿 + 聊天框输入状态 ----
    private final Map<UUID, PoolDraft> poolDrafts = new HashMap<>();
    private final Map<UUID, String> pendingPoolField = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Integer> poolManagerPages = new HashMap<>();
    private final Set<UUID> multiDrawLock = Collections.synchronizedSet(new HashSet<>());
    private static final int[] VISIBLE_IDX = {19,20,21,22,23,24,25};
    private static final int[] REWARD_LINE_OTHER_SLOTS = {19,20,21,23,24,25};
    private static final int REWARD_CENTRE_SLOT = 22;
    private static final int SINGLE_BTN_SLOT = 48;
    private static final int MULTI_BTN_SLOT = 50;
    private static final int SKIP_BTN_SLOT = 52;
    private static final int DRAW_COUNTER_SLOT = 49;   // 「开始抽奖」按钮
    private static final int DRAW_INFO_SLOT = 4;       // 顶部「抽奖统计」
    private static final int BACK_BTN_SLOT = 53;       // 返回礼包中心
    private static final int ANIM_TOGGLE_SLOT = 46;
    private static final int HISTORY_SLOT = 45;        // 父界面「历史抽奖记录」
    private static final int TEN_RESTART_SLOT = 49;    // 十连「开始抽奖 / 继续抽」＝49（与结算按钮同格）
    private static final int PREV_PAGE_SLOT = 47;      // 父界面奖池上一页
    private static final int NEXT_PAGE_SLOT = 51;      // 父界面奖池下一页
    private static final int TEN_BACK_SLOT = 53;       // 十连子界面的「返回奖池」＝最后一格
    private static final int POOL_PAGE_SIZE = 45;      // 父界面一页能铺 45 格（0~44）
    private static final int[] DECOR_GLASS_SLOTS = {0,1,2,3,4,5,6,7,8,9,17,18,26,27,35,36,44,45,46,47,48,49,50,51,52,53};
    private static final int REWARD_BOX_PAGE_SIZE = 45; // 修改为45（前6行）
    private static final int MAIN_BOX_PAGE_SIZE = 45;   // 主界面每页显示的奖池数量
    private static final int REWARD_BOX_GUI_SIZE = 54;
    // 动画主动重开界面时会触发假的 InventoryCloseEvent，用它挡掉
    private boolean refreshingInventory = false;


    /** 奖励箱条目封装 */
    private static class GiftBoxItem implements Serializable {
        public String type; // item|money|command
        public String name; public String itemId; public int itemAmount; public double money; public String command;
        public String moneyType = "money"; // 金钱奖励的货币类型：money=金币 / points=点券
        public String nbt; // 真物品序列化串（b64: 开头），有值时按物品原件发放
        public String sourceBox; // 来源礼包池（可选，方便追溯）
        public int stackCount = 1; // 新增：堆叠数量
        public String uniqueKey; // 新增：用于识别相同奖励的唯一键

        public GiftBoxItem(GiftReward gr, String box) {
            this.type = gr.type;
            this.name = gr.name;
            this.itemId = gr.itemId;
            this.itemAmount = gr.itemAmount;
            this.money = gr.money;
            this.moneyType = (gr.moneyType == null || gr.moneyType.isEmpty()) ? "money" : gr.moneyType;
            this.command = gr.command;
            this.nbt = gr.nbt;
            this.sourceBox = box;
            this.uniqueKey = generateUniqueKey(gr, box);
        }

        // 生成唯一标识符，用于判断是否为相同奖励
        private String generateUniqueKey(GiftReward gr, String box) {
            if (gr.nbt != null && !gr.nbt.isEmpty()) {
                // 自定义物品：名字+数据哈希，避免两把不同的剑被堆叠成一件
                return "nbt_" + gr.name + "_" + Math.abs(gr.nbt.hashCode());
            }
            if ("item".equals(gr.type)) {
                return "item_" + gr.itemId + "_" + gr.itemAmount;
            } else if ("money".equals(gr.type)) {
                return "money_" + (gr.moneyType == null ? "money" : gr.moneyType) + "_" + gr.money;
            } else if ("command".equals(gr.type)) {
                return "command_" + gr.command.hashCode();
            }
            return "unknown_" + System.currentTimeMillis();
        }

        public String display() {
            String baseDisplay;
            if("item".equals(type)) baseDisplay = ChatColor.GREEN + "[物品] " + name + " ×" + itemAmount;
            else if("money".equals(type)) baseDisplay = ChatColor.YELLOW + "[金钱] " + money
                    + ("points".equals(moneyType) ? " 点券" : " 金币");
            else if("command".equals(type)) baseDisplay = ChatColor.AQUA + "[命令] " + command;
            else baseDisplay = ChatColor.GRAY + "未知";

            // 添加堆叠数量显示
            if (stackCount > 1) {
                baseDisplay += ChatColor.GOLD + " [×" + stackCount + "]";
            }
            return baseDisplay;
        }

        // 判断两个奖励是否相同
        public boolean isSameAs(GiftBoxItem other) {
            return this.uniqueKey.equals(other.uniqueKey);
        }
    }

    /** 奖励数据结构定义。 */
    private static class GiftReward implements Serializable {
        public String type;
        public double chance;
        public String name;
        public String itemId;
        public int itemAmount;
        public double money;
        public String moneyType = "money"; // money=金币 / points=点券（金钱奖励的币种）
        public String command;
        public String lore = "";       // 自定义 lore（命令类奖励用，| 分隔多行）
        // ---- 真物品支持 ----
        public String nbt = "";        // 物品序列化串（b64: 开头），为空则按 itemId 拼材质
        public String rarity = "";     // 显式品质：legendary/epic/rare/good/common（空则按概率推断）
        public String key = "";        // 池内奖励键（PDC 反查用）
        public String box = "";        // 所属池名
        public transient ItemStack template; // 解析后的真实物品模板（内存缓存）
        public String display() {
            if("item".equals(type) || (nbt != null && !nbt.isEmpty())) return ChatColor.GREEN+"[物品] "+name+" ×"+itemAmount;
            if("money".equals(type)) return ChatColor.YELLOW+"[金钱] "+money+("points".equals(moneyType) ? " 点券" : " 金币");
            if("command".equals(type)) return ChatColor.AQUA+"[命令] "+name;
            return ChatColor.GRAY+"未知";
        }
    }

    /**
     * 十连抽演出：背面卡牌 → 洗牌抖动 → 逐张翻牌（稀有度从低到高，最好的留最后）→ 结算面板
     * 用原版容器 GUI 就能实现的「翻牌」版十连，不再使用单抽那种横向轮播
     */
    private class TenDrawNewAnimator implements Runnable {
        private final int[] CARD_SLOTS = {11, 12, 13, 14, 15, 29, 30, 31, 32, 33};
        private final int[] BASE_SLOTS = {20, 21, 22, 23, 24, 38, 39, 40, 41, 42};
        private final int TITLE_SLOT = 4;
        private final int STATS_SLOT = 45;
        private final int ACTION_SLOT = 49;
        private final int BEST_SLOT = 47;   // 最稀有战利品展示位（53 让给「返回奖池」）
        private final int SHUFFLE_TICKS = 10;
        private final int[] REVEAL_TICKS = {12, 14, 17, 20, 24, 28, 33, 38, 44, 50};
        private final int END_TICK = 58;

        private final Player player;
        private final String box;
        private final List<GiftReward> pool;
        private final double cost;
        private final String ecoType;
        private final int[] pities;
        private final Inventory giftInv;

        private final GiftReward[] finalRewards = new GiftReward[10];
        private final int[] revealOrder = new int[10];

        private final Inventory resultInv;
        private org.bukkit.scheduler.BukkitTask task;
        private int tick = 0;
        private int revealed = 0;
        private int flashCard = -1;
        private int flashTick = 0;
        private boolean finished = false;
        private boolean started = false;
        private final ThreadLocalRandom random = ThreadLocalRandom.current();
        private Runnable onFinish;

        public TenDrawNewAnimator(Player player, String box, List<GiftReward> pool, Inventory giftInv,
                                  double cost, String ecoType, List<GiftReward> rollResults, int[] pities) {
            this.player = player;
            this.box = box;
            this.pool = pool;
            this.giftInv = giftInv;
            this.cost = cost;
            this.ecoType = ecoType;
            this.pities = pities;

            for (int i = 0; i < 10; i++) {
                if (pities[i] >= 79) {
                    finalRewards[i] = getBestReward(pool);
                } else {
                    finalRewards[i] = (rollResults != null && i < rollResults.size()) ? rollResults.get(i) : null;
                }
            }

            // 按稀有度从低到高排队，最好的留到最后翻
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < 10; i++) order.add(i);
            order.sort((a, b) -> Integer.compare(rarityRank(finalRewards[a]), rarityRank(finalRewards[b])));
            for (int i = 0; i < 10; i++) revealOrder[i] = order.get(i);

            resultInv = Bukkit.createInventory(null, 54, ChatColor.AQUA + "✦ " + box + " ✦ 十连结果");
        }

        /** 准备页：铺好牌桌和「开始抽奖」按钮，不跑动画、不扣费 */
        public void previewStage() {
            buildStage();
            refreshingInventory = true;
            try {
                player.openInventory(resultInv);
            } finally {
                refreshingInventory = false;
            }
        }

        /** 真正开抽：动画这时才开始跑 */
        public void start() {
            if (!started) {
                buildStage();   // 全新牌桌：10 张背面卡 + 底托 + 标题
            }
            started = true;
            // 抽奖过程中：49 显示「正在抽奖」（点它不打断），47/53 先清空，52 才是唯一跳过口
            resultInv.setItem(ACTION_SLOT, buildDrawingItem());
            resultInv.setItem(TEN_BACK_SLOT, new ItemStack(Material.AIR));
            resultInv.setItem(BEST_SLOT, new ItemStack(Material.AIR));
            setSkipButtonAvailable(resultInv, true);
            refreshingInventory = true;
            try {
                player.openInventory(resultInv);
            } finally {
                refreshingInventory = false;
            }
            task = Bukkit.getScheduler().runTaskLater(RandReward.this, this, 1L);
        }

        public boolean isStarted() {
            return started;
        }

        /** 初始舞台：10 张背面卡 + 灰色底托 + 标题 + 跳过按钮 */
        private void buildStage() {
            for (int i = 0; i < CARD_SLOTS.length; i++) {
                resultInv.setItem(CARD_SLOTS[i], buildCover(false));
                resultInv.setItem(BASE_SLOTS[i], buildBase(0));
            }

            resultInv.setItem(TITLE_SLOT, buildTenTitle());
            // 49 号就是「开始抽奖」：准备页点了开抽，结算页点了再抽一轮
            resultInv.setItem(TEN_RESTART_SLOT, buildStartDrawItem(box, 10));
            // 「返回奖池」固定在最后一格 53
            if (!started) {
                resultInv.setItem(TEN_BACK_SLOT, buildReturnToPoolButton());
            }

            // 子界面也带上父界面底部那几个按钮：动画切换(46)、跳过(52)
            resultInv.setItem(ANIM_TOGGLE_SLOT,
                    buildAnimToggleButton(playerAnimPrefs.getOrDefault(player.getUniqueId(), true)));
            setSkipButtonAvailable(resultInv, started);
        }

        @Override
        public void run() {
            if (finished) return;
            tick++;

            // 阶段一：洗牌抖动（每 2 tick 让所有背面卡在箱子/末影箱之间跳一次）
            if (tick <= SHUFFLE_TICKS && tick % 2 == 0) {
                boolean alt = (tick % 4 == 0);
                for (int i = 0; i < CARD_SLOTS.length; i++) {
                    if (isRevealed(i)) continue;
                    resultInv.setItem(CARD_SLOTS[i], buildCover(alt));
                }
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.6f);
            }

            // 阶段二：翻牌（先闪一格稀有度色，下一 tick 翻出真正奖品）
            if (revealed < 10 && flashCard < 0 && tick >= REVEAL_TICKS[revealed]) {
                int idx = revealOrder[revealed];
                resultInv.setItem(CARD_SLOTS[idx], buildBase(rarityRank(finalRewards[idx])));
                flashCard = idx;
                flashTick = tick + 1;
                player.playSound(player.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.7f, 1.3f);
            }
            if (flashCard >= 0 && tick >= flashTick) {
                int idx = flashCard;
                flashCard = -1;
                resultInv.setItem(CARD_SLOTS[idx], buildRevealedCard(finalRewards[idx]));
                resultInv.setItem(BASE_SLOTS[idx], buildBase(rarityRank(finalRewards[idx])));

                int rank = rarityRank(finalRewards[idx]);
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 0.7f + rank * 0.2f);
                if (rank >= 2) player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.0f);
                if (rank >= 3) player.spawnParticle(Particle.FIREWORKS_SPARK,
                        player.getLocation().add(0, 2, 0), 18, 0.5, 0.5, 0.5, 0.1);
                if (rank >= 4) player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
                revealed++;
            }

            // 阶段三：全部翻完 → 结算面板
            if (revealed >= 10 && tick >= END_TICK) {
                finishAnimation();
                return;
            }

            task = Bukkit.getScheduler().runTaskLater(RandReward.this, this, 1L);
        }

        private boolean isRevealed(int cardIndex) {
            for (int k = 0; k < revealed; k++) {
                if (revealOrder[k] == cardIndex) return true;
            }
            return false;
        }

        /** 结算：发奖 + 统计面板 + 返回按钮（只落盘一次） */
        private void finishAnimation() {
            if (finished) return;
            finished = true;
            if (task != null) task.cancel();
            flashCard = -1;

            // 兜底：还没翻的牌直接亮出来
            for (int k = revealed; k < 10; k++) {
                int idx = revealOrder[k];
                resultInv.setItem(CARD_SLOTS[idx], buildRevealedCard(finalRewards[idx]));
                resultInv.setItem(BASE_SLOTS[idx], buildBase(rarityRank(finalRewards[idx])));
            }
            revealed = 10;

            boolean hasRewards = false;
            for (int i = 0; i < 10; i++) {
                // 优先从翻出的卡牌上反查（PDC 标签），读不到再退回预先算好的结果
                GiftReward reward = resolvePrize(resultInv.getItem(CARD_SLOTS[i]), box);
                if (reward == null) reward = finalRewards[i];
                if (reward == null) continue;
                setPlayerDraws(player.getUniqueId(), box, pities[i] >= 79 ? 0 : pities[i] + 1);
                giveRewardSilent(player, reward, box);
                saveHistory(player.getUniqueId(), player.getName(), box, reward, boxCostAmount.get(box));
                hasRewards = true;
            }
            savePityData();
            saveRewardBoxData();

            resultInv.setItem(TITLE_SLOT, buildTenTitle());
            resultInv.setItem(STATS_SLOT, buildStatsItem());
            // 结算页：49 回到「开始抽奖」可以继续抽，53 返回奖池（去掉「本次最佳」展示位）
            resultInv.setItem(TEN_RESTART_SLOT, buildStartDrawItem(box, 10));
            resultInv.setItem(TEN_BACK_SLOT, buildReturnToPoolButton());
            setSkipButtonAvailable(resultInv, false);

            runningTenDraws.remove(player.getUniqueId());
            multiDrawLock.remove(player.getUniqueId());

            if (player.isOnline()) {
                player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
                if (hasRewards) {
                    player.sendMessage(ChatColor.AQUA + "十连完成，奖励已存入奖励箱，使用 " +
                            ChatColor.YELLOW + "/Randreward box" + ChatColor.AQUA + " 查看领取");
                } else {
                    player.sendMessage(ChatColor.GREEN + "✦ 十连抽奖完成！");
                }
            }

            if (onFinish != null) onFinish.run();

            // 抽完不自动退出：停在结算页，由玩家点 49 / 47 号自己回去
        }

        public void skip() {
            if (finished) return;
            finishAnimation();
        }

        public boolean isFinished() {
            return finished;
        }

        // ---------- 卡片/底座绘制 ----------

        private ItemStack buildCover(boolean alt) {
            ItemStack item = new ItemStack(alt ? Material.ENDER_CHEST : Material.CHEST, 1);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(ChatColor.GOLD + "？");
                meta.setLore(Collections.singletonList(ChatColor.DARK_GRAY + "✦ 十连抽奖 ✦"));
                item.setItemMeta(meta);
            }
            return item;
        }

        private ItemStack buildBase(int rank) {
            ItemStack item = new ItemStack(rarityMaterial(rank), 1);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(" ");
                item.setItemMeta(meta);
            }
            return item;
        }

        private ItemStack buildRevealedCard(GiftReward reward) {
            ItemStack item = buildItem(reward);
            if (reward == null) return item;
            int rank = rarityRank(reward);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(rarityColor(rank) + "✦ " + ChatColor.stripColor(reward.display()));
                List<String> lore = new ArrayList<>();
                lore.add(rarityColor(rank) + "★ " + rarityName(rank));
                lore.add(ChatColor.GRAY + "概率 " + fmtPct(reward.chance));
                meta.setLore(lore);
                item.setItemMeta(meta);
            }
            return item;
        }

        /** 顶部标题：显示本池已抽次数与保底进度（十连结束后按最新值重刷） */
        private ItemStack buildTenTitle() {
            int drawTimes = getPlayerDraws(player.getUniqueId(), box);
            int prog = drawTimes % 80;
            int left = 80 - prog;

            ItemStack title = new ItemStack(Material.NETHER_STAR);
            ItemMeta tm = title.getItemMeta();
            if (tm != null) {
                tm.setDisplayName(ChatColor.AQUA + "✦ 十连抽奖 ✦");
                List<String> lore = new ArrayList<>();
                lore.add(ChatColor.GRAY + "▸ 奖励池: " + box);
                lore.add(ChatColor.YELLOW + "▸ 已抽次数: " + drawTimes + " 次");
                lore.add(ChatColor.GOLD + "▸ 保底进度: " + prog + "/80");
                lore.add(ChatColor.GRAY + "▸ 距离保底: " + left + " 次");
                lore.add(" ");
                lore.add(ChatColor.GRAY + "共 " + CARD_SLOTS.length + " 件奖励");
                lore.add(ChatColor.GRAY + "洗牌后逐张翻开，最好的留到最后");
                tm.setLore(lore);
                title.setItemMeta(tm);
            }
            return title;
        }

        private ItemStack buildStatsItem() {
            int[] counts = new int[5];
            int total = 0;
            for (GiftReward r : finalRewards) {
                if (r == null) continue;
                counts[rarityRank(r)]++;
                total++;
            }

            ItemStack item = new ItemStack(Material.PAPER, 1);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(ChatColor.AQUA + "✦ 本次十连统计");
                List<String> lore = new ArrayList<>();
                if (total == 0) {
                    lore.add(ChatColor.GRAY + "▸ 本次没有奖励");
                } else {
                    for (int rank = 4; rank >= 0; rank--) {
                        if (counts[rank] <= 0) continue;
                        lore.add(rarityColor(rank) + "▸ " + rarityName(rank) + " x" + counts[rank]);
                    }
                    lore.add(ChatColor.GRAY + "▸ 共 " + total + " 件");
                }
                meta.setLore(lore);
                item.setItemMeta(meta);
            }
            return item;
        }

        private ItemStack buildBestItem() {
            GiftReward best = null;
            int bestRank = -1;
            for (GiftReward r : finalRewards) {
                int rank = rarityRank(r);
                if (rank > bestRank) {
                    bestRank = rank;
                    best = r;
                }
            }
            ItemStack item = buildRevealedCard(best);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                List<String> lore = new ArrayList<>();
                if (meta.getLore() != null) lore.addAll(meta.getLore());
                lore.add(ChatColor.GOLD + "◆ 本次最佳");
                meta.setLore(lore);
                item.setItemMeta(meta);
            }
            return item;
        }

        private ItemStack buildActionButton(boolean done) {
            ItemStack item = new ItemStack(done ? Material.EMERALD : Material.LIME_DYE, 1);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                if (done) {
                    meta.setDisplayName(ChatColor.GREEN + "✦ 返回抽奖界面");
                    meta.setLore(Collections.singletonList(ChatColor.GRAY + "▸ 点击回到主抽奖界面"));
                } else {
                    meta.setDisplayName(ChatColor.YELLOW + "✦ 跳过动画");
                    meta.setLore(Collections.singletonList(ChatColor.GRAY + "▸ 立即揭晓全部 10 张"));
                }
                item.setItemMeta(meta);
            }
            return item;
        }

        // ---------- 稀有度 ----------

        private int rarityRank(GiftReward reward) {
            if (reward == null) return 0;
            int explicit = explicitRarity(reward.rarity);
            if (explicit >= 0) return explicit; // 显式品质优先，概率只作兜底
            double c = reward.chance;
            if (c < 0.01) return 4;
            if (c < 0.05) return 3;
            if (c < 0.10) return 2;
            if (c < 0.30) return 1;
            return 0;
        }

        private Material rarityMaterial(int rank) {
            switch (rank) {
                case 4: return Material.YELLOW_STAINED_GLASS_PANE;
                case 3: return Material.PURPLE_STAINED_GLASS_PANE;
                case 2: return Material.BLUE_STAINED_GLASS_PANE;
                case 1: return Material.LIME_STAINED_GLASS_PANE;
                default: return Material.GRAY_STAINED_GLASS_PANE;
            }
        }

        private ChatColor rarityColor(int rank) {
            switch (rank) {
                case 4: return ChatColor.YELLOW;
                case 3: return ChatColor.LIGHT_PURPLE;
                case 2: return ChatColor.AQUA;
                case 1: return ChatColor.GREEN;
                default: return ChatColor.GRAY;
            }
        }

        private String rarityName(int rank) {
            switch (rank) {
                case 4: return "传说";
                case 3: return "史诗";
                case 2: return "稀有";
                case 1: return "精良";
                default: return "普通";
            }
        }

        public void setOnFinish(Runnable callback) {
            this.onFinish = callback;
        }
    }
    /**
     * 修改TenDrawTask类，使用新的动画系统
     */
    private class TenDrawTask {
        private final Player player;
        private final String box;
        private final List<GiftReward> pool;
        private final Inventory inv;
        private final double cost;
        private final String ecoType;
        private final List<GiftReward> rollResults;
        private final int[] pities;

        private TenDrawNewAnimator animator;
        private boolean finished = false;
        private Runnable onFinished;

        public TenDrawTask(Player player, String box, List<GiftReward> pool, Inventory inv,
                           double cost, String ecoType, List<GiftReward> rollResults, int[] pities) {
            this.player = player;
            this.box = box;
            this.pool = pool;
            this.inv = inv;
            this.cost = cost;
            this.ecoType = ecoType;
            this.rollResults = rollResults;
            this.pities = pities;
        }

        /**
         * 准备页：只打开子界面展示牌桌，不扣费、不开抽
         */
        public void prepare() {
            if (animator == null) {
                animator = new TenDrawNewAnimator(player, box, pool, inv, cost, ecoType, rollResults, pities);
                animator.setOnFinish(() -> {
                    finished = true;
                    if (onFinished != null) {
                        onFinished.run();
                    }
                });
            }
            animator.previewStage();
        }

        /**
         * 开始十连抽动画
         */
        public void start() {
            // 创建新的动画器
            if (animator == null) {
                animator = new TenDrawNewAnimator(player, box, pool, inv, cost, ecoType, rollResults, pities);
                animator.setOnFinish(() -> {
                    finished = true;
                    if (onFinished != null) {
                        onFinished.run();
                    }
                });
            }

            animator.start();
        }

        public boolean isStarted() {
            return animator != null && animator.isStarted();
        }

        /**
         * 跳过动画
         */
        public void skipAll() {
            if (finished) return;
            if (animator != null) {
                animator.skip();
            }
        }

        public void setFinishTask(Runnable cb) {
            this.onFinished = () -> {
                finished = true;
                runningTenDraws.remove(player.getUniqueId());
                multiDrawLock.remove(player.getUniqueId());
                if (cb != null) {
                    cb.run();
                }
            };
        }

        public boolean isFinished() {
            return finished || (animator != null && animator.isFinished());
        }
    }

    // RandReward 外层类添加此方法（与 buildItemPreview、buildItemDisplay 同层级）：
    private ItemStack buildItem(GiftReward gr) {
        if(gr==null) return new ItemStack(Material.BARRIER, 1);
        ItemStack it;
        // 真物品优先：直接克隆模板，保留附魔/属性/CustomModelData/成书/头颅 等全部数据
        if (gr.template != null) {
            it = gr.template.clone();
            return tagPrize(it, gr);
        }
        if ("item".equals(gr.type)) {
            Material mat = Material.matchMaterial(gr.itemId);
            it = new ItemStack(mat==null?Material.STONE:mat, gr.itemAmount);
        } else if("money".equals(gr.type)) {
            it = new ItemStack("points".equals(gr.moneyType) ? Material.EMERALD : Material.GOLD_INGOT, 1);
        } else if("command".equals(gr.type)){
            // 命令类奖励可选 itemId 作为图标展示（如附魔剑），未配置则回退纸片
            Material cMat = (gr.itemId == null || gr.itemId.isEmpty()) ? null : Material.matchMaterial(gr.itemId);
            it = new ItemStack(cMat == null ? Material.PAPER : cMat, 1);
        } else {
            it = new ItemStack(Material.BARRIER,1);
        }
        ItemMeta im = it.getItemMeta();
        if(im != null) {
            im.setDisplayName(gr.display());
            List<String> loreLines = new ArrayList<>();
            if (gr.lore != null && !gr.lore.isEmpty()) {
                for (String line : gr.lore.split("\\|")) {
                    if (line != null && !line.trim().isEmpty()) loreLines.add(ChatColor.GRAY + line.trim());
                }
            }
            loreLines.add("概率: " + fmtPct(gr.chance));
            im.setLore(loreLines);
            it.setItemMeta(im);
        }
        return tagPrize(it, gr);
    }

    // ================= 真物品序列化 / PDC 反查（CrazyCrates 式"看格子"结算） =================
    private static final String SER_PREFIX = "b64:";

    /** 物品 -> 可写入 yml 的字符串（Bukkit 官方 ItemStack 序列化 + Base64） */
    private String encodeItemStack(ItemStack item) {
        if (item == null || item.getType() == Material.AIR) return "";
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream();
             BukkitObjectOutputStream oos = new BukkitObjectOutputStream(bos)) {
            oos.writeObject(item);
            oos.flush();
            return SER_PREFIX + Base64.getEncoder().encodeToString(bos.toByteArray());
        } catch (Exception e) {
            getLogger().warning("[RandReward] 物品序列化失败: " + e);
            return "";
        }
    }

    /** 字符串 -> 物品（读取时去掉所有空白，绕开 yml 长行折行） */
    private ItemStack decodeItemStack(String raw) {
        if (raw == null) return null;
        String s = raw.replaceAll("\\s+", "");
        if (s.isEmpty() || !s.startsWith(SER_PREFIX)) return null;
        try (ByteArrayInputStream bis = new ByteArrayInputStream(
                Base64.getDecoder().decode(s.substring(SER_PREFIX.length())));
             BukkitObjectInputStream ois = new BukkitObjectInputStream(bis)) {
            Object o = ois.readObject();
            if (o instanceof ItemStack && ((ItemStack) o).getType() != Material.AIR) return (ItemStack) o;
            return null;
        } catch (Exception e) {
            getLogger().warning("[RandReward] 物品反序列化失败: " + e.getMessage());
            return null;
        }
    }

    private NamespacedKey prizeKey() {
        return new NamespacedKey(this, "prize");
    }

    /** 给候选物品打上 池名|奖励键 标签，结算时从格子里读回来 */
    private ItemStack tagPrize(ItemStack it, GiftReward gr) {
        if (it == null || gr == null || gr.box == null || gr.key == null || gr.key.isEmpty()) return it;
        ItemMeta im = it.getItemMeta();
        if (im == null) return it;
        im.getPersistentDataContainer().set(prizeKey(), PersistentDataType.STRING, gr.box + "|" + gr.key);
        it.setItemMeta(im);
        return it;
    }

    /** 从界面格子里的物品反查奖励（读 PDC 标签） */
    private GiftReward resolvePrize(ItemStack it, String fallbackBox) {
        if (it == null || it.getType() == Material.AIR) return null;
        ItemMeta im = it.getItemMeta();
        if (im == null) return null;
        String v = im.getPersistentDataContainer().get(prizeKey(), PersistentDataType.STRING);
        if (v == null || !v.contains("|")) return null;
        String boxName = v.substring(0, v.indexOf('|'));
        String key = v.substring(v.indexOf('|') + 1);
        List<GiftReward> list = boxConfig.get(boxName);
        if (list == null) list = boxConfig.get(fallbackBox);
        if (list == null) return null;
        for (GiftReward g : list) {
            if (key.equals(g.key)) return g;
        }
        return null;
    }

    /** 显式品质字符串 -> 等级（0普通 1精良 2稀有 3史诗 4传说），无法识别返回 -1 */
    private int explicitRarity(String rarity) {
        if (rarity == null) return -1;
        switch (rarity.trim().toLowerCase()) {
            case "legendary": case "legend": case "mythic": case "传说": case "神话": return 4;
            case "epic": case "史诗": return 3;
            case "rare": case "稀有": return 2;
            case "good": case "uncommon": case "精良": return 1;
            case "common": case "普通": return 0;
            default: return -1;
        }
    }

    /**
     * CSGO风格走马灯动画类 - 替换原有的HorseRaceDrawAnimator
     */
    private class CSGODrawAnimator implements Runnable {
        private final Player player;
        private final String box;
        private final List<GiftReward> pool;
        private final Inventory inv;
        private final double cost;
        private final String ecoType;
        private final int pityCount;
        private final GiftReward finalReward;

        private org.bukkit.scheduler.BukkitTask task;
        private int tick = 0;
        private int movesDone = 0;
        private boolean finished = false;
        private boolean settled = false;

        // 9 格卷轴（3x3），中心为第 5 格（索引 4）
        private final int[] CSGO_SLOTS = {18, 19, 20, 21, 22, 23, 24, 25, 26};
        private final int CENTER_INDEX = 4;

        // 第一阶段：每 tick 走一格（≈2.5s）；第二阶段：间隔逐次 +1，形成阶梯减速
        private final int FAST_MOVES = 51;
        private final int[] SLOW_GAPS = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
        private final int TOTAL_MOVES = FAST_MOVES + SLOW_GAPS.length;
        private final int SETTLE_DELAY = 6; // 定格后停留几 tick 再结算

        private final List<GiftReward> tape = new ArrayList<>();
        private final int[] slowMoveTicks = new int[SLOW_GAPS.length];

        private int pos = 0;
        private final ThreadLocalRandom random = ThreadLocalRandom.current();

        private Runnable onFinish;

        public CSGODrawAnimator(Player player, String box, List<GiftReward> pool, Inventory inv,
                                double cost, String ecoType, int pityCount, GiftReward finalReward) {
            this.player = player;
            this.box = box;
            this.pool = pool;
            this.inv = inv;
            this.cost = cost;
            this.ecoType = ecoType;
            this.pityCount = pityCount;
            this.finalReward = finalReward;

            initTape();
            initSlowTicks();
        }

        /** 卷轴带：平时全是随机奖品，最后一次移动时中心格必须正好是最终奖励 */
        private void initTape() {
            tape.clear();
            if (pool == null || pool.isEmpty()) {
                tape.add(finalReward);
                return;
            }
            int need = TOTAL_MOVES + CSGO_SLOTS.length;
            for (int i = 0; i < need; i++) {
                tape.add(pool.get(random.nextInt(pool.size())));
            }
            tape.set(TOTAL_MOVES + CENTER_INDEX, finalReward);
        }

        /** 减速阶段的绝对 tick：51+1, 51+3, 51+6 ... 51+55 */
        private void initSlowTicks() {
            int cumulative = 0;
            for (int i = 0; i < SLOW_GAPS.length; i++) {
                cumulative += SLOW_GAPS[i];
                slowMoveTicks[i] = FAST_MOVES + cumulative;
            }
        }

        @Override
        public void run() {
            if (finished) return;
            tick++;

            boolean move = tick <= FAST_MOVES;
            if (!move) {
                for (int t : slowMoveTicks) {
                    if (tick == t) {
                        move = true;
                        break;
                    }
                }
            }

            if (move && movesDone < TOTAL_MOVES) {
                pos++;
                movesDone++;
                renderFrame();
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f, 1.0f);
            }

            if (tick % 6 == 0) refreshView();

            if (movesDone >= TOTAL_MOVES) {
                int settleTick = slowMoveTicks[slowMoveTicks.length - 1] + SETTLE_DELAY;
                if (tick >= settleTick && !settled) {
                    settled = true;
                    settle();
                    return;
                }
            }

            task = Bukkit.getScheduler().runTaskLater(RandReward.this, this, 1L);
        }

        /** 强制刷新已打开的界面（setItem 在 1.20.1 下不一定会立即同步给客户端） */
        private void refreshView() {
            refreshingInventory = true;
            try {
                player.openInventory(inv);
            } finally {
                refreshingInventory = false;
            }
        }

        /** 渲染 9 格卷轴：位置 pos 决定中心显示哪一格卷轴带 */
        private void renderFrame() {
            if (tape.isEmpty()) return;
            for (int i = 0; i < CSGO_SLOTS.length; i++) {
                int index = (pos + i) % tape.size();
                GiftReward reward = tape.get(index);
                inv.setItem(CSGO_SLOTS[i], buildCSGOItem(reward, i == CENTER_INDEX));
            }
        }

        /** 中心格高亮，两侧普通显示 */
        private ItemStack buildCSGOItem(GiftReward reward, boolean isCenter) {
            ItemStack item = buildItem(reward);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                String text = reward == null ? "？" : ChatColor.stripColor(reward.display());
                if (isCenter) {
                    meta.setDisplayName(ChatColor.GOLD + "➤➤ " + text + ChatColor.GOLD + " ➤➤");
                    meta.setLore(Collections.singletonList(ChatColor.YELLOW + "◀ 中奖位置 ▶"));
                } else {
                    meta.setDisplayName(ChatColor.GRAY + "■ " + text);
                }
                item.setItemMeta(meta);
            }
            return item;
        }

        /** 奖励品质描述 */
        private String getRewardQuality(GiftReward reward) {
            int rank = explicitRarity(reward.rarity);
            if (rank < 0) {
                double chance = reward.chance;
                if (chance < 0.01) rank = 4;
                else if (chance < 0.05) rank = 3;
                else if (chance < 0.1) rank = 2;
                else if (chance < 0.3) rank = 1;
                else rank = 0;
            }
            switch (rank) {
                case 4: return ChatColor.LIGHT_PURPLE + "传说";
                case 3: return ChatColor.RED + "史诗";
                case 2: return ChatColor.BLUE + "稀有";
                case 1: return ChatColor.GREEN + "精良";
                default: return ChatColor.GRAY + "普通";
            }
        }

        /** 定格：中心展示最终奖励，两侧渐暗，稍后结算 */
        private void settle() {
            finished = true;
            if (task != null) task.cancel();

            for (int i = 0; i < CSGO_SLOTS.length; i++) {
                if (i == CENTER_INDEX) {
                    inv.setItem(CSGO_SLOTS[i], buildFinalRewardItem(finalReward));
                    player.spawnParticle(Particle.FIREWORKS_SPARK, player.getLocation().add(0, 2, 0),
                            15, 0.5, 0.5, 0.5, 0.1);
                    player.spawnParticle(Particle.HEART, player.getLocation().add(0, 2.5, 0),
                            5, 0.3, 0.3, 0.3, 0);
                } else {
                    inv.setItem(CSGO_SLOTS[i], buildSideItem(Math.abs(i - CENTER_INDEX)));
                }
            }

            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);

            Bukkit.getScheduler().runTaskLater(RandReward.this, this::giveRewardAndFinish, 10L);
        }

        /** 中心最终奖励物品 */
        private ItemStack buildFinalRewardItem(GiftReward reward) {
            ItemStack item = buildItem(reward);
            if (reward == null) return item;
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(ChatColor.GOLD + "✧✧✧ " + ChatColor.stripColor(reward.display()) + ChatColor.GOLD + " ✧✧✧");
                meta.setLore(Arrays.asList(
                        ChatColor.GREEN + "★ 恭喜抽中！ ★",
                        ChatColor.YELLOW + "概率: " + fmtPct(reward.chance),
                        ChatColor.AQUA + "品质: " + getRewardQuality(reward)
                ));
                item.setItemMeta(meta);
            }
            return item;
        }

        /** 两侧渐暗物品 */
        private ItemStack buildSideItem(int distanceFromCenter) {
            Material[] glassTypes = {Material.WHITE_STAINED_GLASS_PANE, Material.LIGHT_GRAY_STAINED_GLASS_PANE,
                    Material.GRAY_STAINED_GLASS_PANE};
            int typeIndex = Math.min(Math.max(distanceFromCenter - 1, 0), glassTypes.length - 1);
            ItemStack item = new ItemStack(glassTypes[typeIndex]);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(" ");
                item.setItemMeta(meta);
            }
            return item;
        }

        /** 发奖并收尾（保底、落盘、计数刷新、回调） */
        private void giveRewardAndFinish() {
            // CrazyCrates 式结算：先读中间那格的物品标签反查奖励，读不到才用预先算好的结果
            GiftReward actualReward = resolvePrize(inv.getItem(CSGO_SLOTS[CENTER_INDEX]), box);
            if (actualReward == null) actualReward = finalReward;
            if (pityCount >= 79) {
                actualReward = getBestReward(pool);
                setPlayerDraws(player.getUniqueId(), box, 0);
                if (player.isOnline()) {
                    player.sendMessage(ChatColor.LIGHT_PURPLE + "✦ 保底触发！");
                    player.sendMessage(ChatColor.GOLD + "已达到80抽，获得：" +
                            (actualReward == null ? "未知奖励" : actualReward.display()));
                }
            } else {
                setPlayerDraws(player.getUniqueId(), box, pityCount + 1);
            }

            giveRewardSilent(player, actualReward, box);
            saveRewardBoxData();
            if (actualReward != null) {
                saveHistory(player.getUniqueId(), player.getName(), box, actualReward, boxCostAmount.get(box));
                if (player.isOnline()) {
                    player.sendMessage(ChatColor.GREEN + "✦ 抽奖结果 ✦");
                    player.sendMessage(ChatColor.AQUA + "获得奖励: " + ChatColor.YELLOW + actualReward.display());
                }
            }

            savePityData();
            if (player.isOnline()) {
                setSkipButtonAvailable(inv, false);
            }
            runningSingleDraws.remove(player.getUniqueId());

            if (onFinish != null) onFinish.run();

            // 抽完不自动退出：停在单抽子界面；49 变回「开始抽奖」可以继续抽，53 返回奖池
            if (player.isOnline()) {
                inv.setItem(DRAW_INFO_SLOT, buildDrawStatsItem(player, box));
                inv.setItem(DRAW_COUNTER_SLOT, buildStartDrawItem(box, 1));
                inv.setItem(BACK_BTN_SLOT, buildReturnToPoolButton());
            }
        }

        public void start() {
            setupCSGOGUI();
            refreshView();
            task = Bukkit.getScheduler().runTaskLater(RandReward.this, this, 1L);
            runningSingleDraws.put(player.getUniqueId(), this);
            setSkipButtonAvailable(inv, true);
        }

        /** 卷轴行在打开界面时就已铺好，这里只刷新顶部信息，避免点抽奖瞬间整行闪成"准备中" */
        private void setupCSGOGUI() {
            inv.setItem(DRAW_INFO_SLOT, buildDrawStatsItem(player, box));
        }

        /** 跳过：直接定格到最终结果并结算 */
        public void skip() {
            if (finished) return;
            finished = true;
            if (task != null) task.cancel();
            pos = TOTAL_MOVES;
            movesDone = TOTAL_MOVES;
            renderFrame();
            giveRewardAndFinish();
        }

        public void setOnFinish(Runnable callback) {
            this.onFinish = callback;
        }

        public int getSequenceLength() {
            return tape.size();
        }

        public int getStopPosition() {
            return TOTAL_MOVES + CENTER_INDEX;
        }

        public String getSequencePreview() {
            StringBuilder sb = new StringBuilder();
            sb.append("CSGO卷轴预览 (").append(tape.size()).append("项):\n");
            for (int i = 0; i < Math.min(tape.size(), 15); i++) {
                GiftReward reward = tape.get(i);
                String marker = (i == TOTAL_MOVES + CENTER_INDEX) ? "★" : "○";
                sb.append(marker).append(" ").append(reward == null ? "[NULL]" : reward.display()).append("\n");
            }
            sb.append("总移动次数: ").append(TOTAL_MOVES);
            return sb.toString();
        }
    }
    /**
     * 静默发放奖励（不发送消息）
     */
    private void giveRewardSilent(Player p, GiftReward gr, String box) {
        List<GiftBoxItem> boxList = playerRewardBoxes.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>());

        GiftBoxItem newItem = new GiftBoxItem(gr, box);

        // 检查是否存在相同奖励
        boolean stacked = false;
        for (GiftBoxItem existingItem : boxList) {
            if (existingItem.isSameAs(newItem)) {
                // 相同奖励，增加堆叠数量
                existingItem.stackCount++;
                stacked = true;
                break;
            }
        }

        if (!stacked) {
            // 新奖励，添加到列表
            boxList.add(newItem);
        }
        // 注意：这里不再立即落盘，由调用方在结算后统一 saveRewardBoxData()，
        // 避免十连一次写 10 遍 reward_boxes.yml。
    }
    //================= 插件启用/关闭流程 =================//
    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("RandReward")).setExecutor(this);
        setupEco();
        try {initDB();} catch(Exception e){e.printStackTrace();}
        loadYamlConfig();loadBoxConfig();loadPityData();loadRewardBoxData();
        getLogger().info("[RandReward] 奖励内容预览+动画开关已启用！");
    }
    @Override
    public void onDisable() {
        saveYamlConfig();savePityData();saveRewardBoxData();
        try{if(db!=null)db.close();}catch(Exception ignore){}
    }
    /**
     * 退服时立即结算：动画任务不能继续跑在已离线的 Player 上，否则奖励会丢
     */
    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        Player p = e.getPlayer();
        CSGODrawAnimator csgo = runningSingleDraws.get(p.getUniqueId());
        if (csgo != null) csgo.skip();
        TenDrawTask task = runningTenDraws.get(p.getUniqueId());
        if (task != null) task.skipAll();
        runningSingleDraws.remove(p.getUniqueId());
        runningTenDraws.remove(p.getUniqueId());
        multiDrawLock.remove(p.getUniqueId());
    }
    private void loadRewardBoxData() {
        rewardBoxFile = new File(getDataFolder(), "reward_boxes.yml");
        if(!rewardBoxFile.exists()) try { rewardBoxFile.createNewFile(); } catch(IOException ig){}
        rewardBoxConfig = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(rewardBoxFile);
        playerRewardBoxes.clear();
        for(String uuid : rewardBoxConfig.getKeys(false)) {
            List<?> list = rewardBoxConfig.getList(uuid);
            List<GiftBoxItem> items = new ArrayList<>();
            for(Object obj : list) {
                if(obj instanceof Map) {
                    Map<?,?> map = (Map<?,?>)obj;
                    GiftBoxItem gi = new GiftBoxItem(new GiftReward(),"");
                    gi.type = (String)map.get("type");
                    gi.name = (String)map.get("name");
                    gi.itemId = (String)map.get("itemId");
                    gi.itemAmount = map.get("itemAmount") != null ? ((Number)map.get("itemAmount")).intValue() : 1;
                    gi.money = map.get("money") != null ? ((Number)map.get("money")).doubleValue() : 0.0;
                    gi.moneyType = map.get("moneyType") != null ? (String)map.get("moneyType") : "money";
                    if (gi.moneyType == null || gi.moneyType.isEmpty()) gi.moneyType = "money";
                    gi.command = (String)map.get("command");
                    gi.nbt = (String)map.get("nbt");
                    gi.sourceBox = (String)map.get("sourceBox");
                    gi.stackCount = map.get("stackCount") != null ? ((Number)map.get("stackCount")).intValue() : 1;
                    gi.uniqueKey = (String)map.get("uniqueKey");
                    if (gi.uniqueKey == null) {
                        // 兼容旧数据，生成uniqueKey
                        gi.uniqueKey = gi.generateUniqueKey(new GiftReward(), gi.sourceBox);
                    }
                    items.add(gi);
                }
            }
            playerRewardBoxes.put(UUID.fromString(uuid), items);
        }

    }

    private void saveRewardBoxData() {
        if(rewardBoxFile == null || rewardBoxConfig == null) return;
        for(UUID uuid : playerRewardBoxes.keySet()) {
            List<Map<String,Object>> dataList = new ArrayList<>();
            for(GiftBoxItem gi : playerRewardBoxes.get(uuid)) {
                Map<String,Object> map = new HashMap<>();
                map.put("type",gi.type);
                map.put("name",gi.name);
                map.put("itemId",gi.itemId);
                map.put("itemAmount",gi.itemAmount);
                map.put("money",gi.money);
                map.put("moneyType", gi.moneyType == null || gi.moneyType.isEmpty() ? "money" : gi.moneyType);
                map.put("command",gi.command);
                if(gi.nbt != null && !gi.nbt.isEmpty()) map.put("nbt", gi.nbt);
                map.put("sourceBox",gi.sourceBox);
                map.put("stackCount", gi.stackCount);
                map.put("uniqueKey", gi.uniqueKey);
                dataList.add(map);
            }
            rewardBoxConfig.set(uuid.toString(), dataList);
        }
        try { rewardBoxConfig.save(rewardBoxFile); } catch(IOException e){e.printStackTrace();}
    }

    /* 刷新底部「抽奖统计」与两个入口按钮 */
    private void refreshDrawCounter(Player p, String box, List<GiftReward> pool, Inventory inv) {
        inv.setItem(DRAW_COUNTER_SLOT, buildDrawStatsItem(p, box));
        inv.setItem(SINGLE_BTN_SLOT, buildEnterButton(p, box, false));
        inv.setItem(MULTI_BTN_SLOT, buildEnterButton(p, box, true));
        p.updateInventory();
    }
    private void initDB() throws Exception {
        File dbFile = new File(getDataFolder(),"giftbox.db");
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        // 插件自带的 sqlite 驱动是 shade 进 jar 的，ServiceLoader 在 Bukkit 类加载器下不一定能发现，
        // 显式注册一次，避免 DriverManager 找不到驱动的 "No suitable driver"。
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException ignored) {
            getLogger().warning("未找到 org.sqlite.JDBC，抽奖历史将无法写入数据库");
        }
        db = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getPath());
        Statement st=db.createStatement();
        // 存储玩家名与花费金额
        st.executeUpdate("CREATE TABLE IF NOT EXISTS history (uuid VARCHAR, player VARCHAR, box VARCHAR, reward VARCHAR, money DOUBLE, time VARCHAR)");
        st.close();
    }
    private void loadYamlConfig() {
        ymlConfigFile = new File(getDataFolder(), "rewardboxes.yml");
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        if (!ymlConfigFile.exists()) {
            try {
                BufferedWriter bw = new BufferedWriter(new FileWriter(ymlConfigFile));
                bw.write("# RandReward 默认奖池示例(可自定义增删池和奖励)\n");
                bw.write("demo:\n");
                bw.write("  costType: 'money'\n");
                bw.write("  costAmount: 20\n");
                bw.write("  rewards:\n");
                bw.write("    reward1:\n");
                bw.write("      type: 'item'\n");
                bw.write("      name: '钻石'\n");
                bw.write("      chance: 0.5\n");
                bw.write("      itemId: 'DIAMOND'\n");
                bw.write("      itemAmount: 1\n");
                bw.write("    reward2:\n");
                bw.write("      type: 'money'\n");
                bw.write("      name: '金币大礼包'\n");
                bw.write("      chance: 0.3\n");
                bw.write("      money: 100\n");
                bw.write("    reward3:\n");
                bw.write("      type: 'command'\n");
                bw.write("      name: '称号奖励'\n");
                bw.write("      chance: 0.2\n");
                bw.write("      command: 'tell %player% 成为幸运儿'\n");
                bw.flush();
                bw.close();
            } catch(IOException e) {e.printStackTrace();}
        }
        ymlConfig = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(ymlConfigFile);
    }
    private void saveYamlConfig() {
        if(ymlConfigFile==null || ymlConfig==null) return;
        try { ymlConfig.save(ymlConfigFile); } catch(Exception e){e.printStackTrace();}
    }
    private void loadBoxConfig() {
        boxConfig.clear();
        boxCostType.clear();
        boxCostAmount.clear();

        Set<String> topLevelKeys = ymlConfig.getKeys(false);
        for(String box: topLevelKeys) {
            if(!ymlConfig.isConfigurationSection(box)) continue;

            List<GiftReward> list = new ArrayList<>();
            org.bukkit.configuration.ConfigurationSection section = ymlConfig.getConfigurationSection(box);
            String ctype = section.getString("costType","money");
            double camount = section.getDouble("costAmount",10.0);
            boxCostType.put(box, ctype);
            boxCostAmount.put(box, camount);

            org.bukkit.configuration.ConfigurationSection poolSec = section.getConfigurationSection("rewards");
            if(poolSec == null) continue;

            // 计算总概率用于归一化
            double totalChance = 0.0;
            Map<String, Double> rawChances = new HashMap<>();

            for(String key: poolSec.getKeys(false)) {
                org.bukkit.configuration.ConfigurationSection sec = poolSec.getConfigurationSection(key);
                double chance = sec.getDouble("chance", 0.0);
                rawChances.put(key, chance);
                totalChance += chance;
            }

            // 归一化处理：如果总概率不为1，则按比例调整
            for(String key: poolSec.getKeys(false)) {
                org.bukkit.configuration.ConfigurationSection sec = poolSec.getConfigurationSection(key);
                GiftReward gr = new GiftReward();
                gr.type = sec.getString("type");
                gr.name = sec.getString("name","无名");

                double rawChance = rawChances.get(key);
                if (totalChance > 0) {
                    // 归一化概率
                    gr.chance = totalChance <= 1.0 ? rawChance : (rawChance / totalChance);
                } else {
                    gr.chance = 0.0;
                }

                gr.money = sec.getDouble("money",0.0);
                gr.moneyType = sec.getString("moneyType", "money");
                if (gr.moneyType == null || gr.moneyType.isEmpty()) gr.moneyType = "money";
                gr.itemId = sec.getString("itemId","");
                gr.itemAmount = sec.getInt("itemAmount",1);
                gr.command = sec.getString("command", "");
                List<String> loreLines = sec.getStringList("lore");
                gr.lore = loreLines.isEmpty() ? sec.getString("lore", "") : String.join("|", loreLines);
                // ---- 真物品 / 显式品质 / 反查键 ----
                gr.box = box;
                gr.key = key;
                String nbtRaw = sec.getString("nbt", "");
                gr.nbt = nbtRaw == null ? "" : nbtRaw;
                gr.rarity = sec.getString("rarity", "");
                if (gr.rarity == null) gr.rarity = "";
                if (!gr.nbt.isEmpty()) {
                    gr.template = decodeItemStack(gr.nbt);
                    if (gr.template == null) {
                        getLogger().warning("[RandReward] 礼包 " + box + " 的奖励 " + key + " 物品数据解析失败，已回退按 itemId 发放");
                        gr.nbt = "";
                    } else {
                        if (gr.type == null || gr.type.isEmpty()) gr.type = "item";
                        if (gr.itemAmount <= 0) gr.itemAmount = gr.template.getAmount();
                        if (gr.name == null || gr.name.isEmpty() || "无名".equals(gr.name)) {
                            ItemMeta tmpMeta = gr.template.getItemMeta();
                            gr.name = (tmpMeta != null && tmpMeta.hasDisplayName())
                                    ? ChatColor.stripColor(tmpMeta.getDisplayName())
                                    : gr.template.getType().name();
                        }
                    }
                }
                list.add(gr);
            }

            boxConfig.put(box, list);

            // 记录概率调整信息
            if (totalChance > 1.0) {
                getLogger().info("礼包 " + box + " 概率已自动归一化: 原总概率=" + totalChance + " → 调整后=1.0");
            } else if (totalChance < 1.0 && totalChance > 0) {
                getLogger().info("礼包 " + box + " 概率总和为 " + totalChance + "，将按实际权重计算");
            }
        }
    }
    private boolean validateBoxConfig(String boxName, org.bukkit.configuration.ConfigurationSection section) {
        if (section == null) return false;

        org.bukkit.configuration.ConfigurationSection rewards = section.getConfigurationSection("rewards");
        if (rewards == null || rewards.getKeys(false).isEmpty()) {
            getLogger().warning("礼包 " + boxName + " 没有定义任何奖励！");
            return false;
        }

        double totalChance = 0.0;
        for (String key : rewards.getKeys(false)) {
            org.bukkit.configuration.ConfigurationSection reward = rewards.getConfigurationSection(key);
            double chance = reward.getDouble("chance", -1);

            if (chance < 0) {
                getLogger().warning("礼包 " + boxName + " 奖励 " + key + " 的概率配置错误！");
                return false;
            }
            totalChance += chance;
        }

        if (totalChance <= 0) {
            getLogger().warning("礼包 " + boxName + " 的总概率为0或负数！");
            return false;
        }

        return true;
    }
    // 修改随机抽取算法，支持权重机制
    private GiftReward drawRandom(List<GiftReward> pool) {
        if (pool == null || pool.isEmpty()) return null;

        double totalWeight = 0.0;
        for (GiftReward g : pool) {
            totalWeight += g.chance;
        }

        if (totalWeight <= 0) {
            // 如果所有概率都为0，则随机返回一个
            return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
        }

        double randomValue = ThreadLocalRandom.current().nextDouble() * totalWeight;
        double currentWeight = 0.0;

        for (GiftReward g : pool) {
            currentWeight += g.chance;
            if (randomValue <= currentWeight) {
                return g;
            }
        }

        // 保险机制：返回最后一个
        return pool.get(pool.size() - 1);
    }
    private void loadPityData() {
        pityFile = new File(getDataFolder(), "pitydata.yml");
        if(!pityFile.exists()) {
            try { pityFile.createNewFile(); } catch(IOException e) {e.printStackTrace();}
        }
        pityConfig = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(pityFile);
    }
    private void savePityData() {
        if(pityFile==null||pityConfig==null) return;
        try { pityConfig.save(pityFile); } catch(Exception e) {e.printStackTrace();}
    }
    private int getPlayerDraws(UUID uuid, String box) {
        return pityConfig.getInt(uuid.toString()+"."+box, 0);
    }
    private void setPlayerDraws(UUID uuid, String box, int n) {
        pityConfig.set(uuid.toString()+"."+box, n);
    }
    private void setupEco() {
        Plugin eco = getServer().getPluginManager().getPlugin("Vault");
        if (eco != null) {
            try {
                vaultEconomy = Bukkit.getServer().getServicesManager().getRegistration(
                        Class.forName("net.milkbowl.vault.economy.Economy")).getProvider();
            } catch (Exception e) {vaultEconomy = null;}
        }
        Plugin points = getServer().getPluginManager().getPlugin("PlayerPoints");
        hasPlayerPoints = points != null;
    }

    // 在 onTabComplete 方法中修改 remove 命令的自动补全
    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> res = new ArrayList<>();
        if (a.length == 1) {
            res = Arrays.asList("help","open","reload","admin","add","set","remove","box");
        }
        if (a.length == 2 && "set".equalsIgnoreCase(a[0])) {
            res = Arrays.asList("chance","eco");
        }
        if (a.length == 3 && "set".equalsIgnoreCase(a[0]) && "eco".equalsIgnoreCase(a[1])) {
            res = Arrays.asList("money","points");
        }
        if (a.length == 2 && "remove".equalsIgnoreCase(a[0])) {
            // 移除命令的自动补全：显示所有可用的礼包名
            res = new ArrayList<>(boxConfig.keySet());
        }
        if (a.length == 3 && "remove".equalsIgnoreCase(a[0])) {
            // 当输入到第三个参数时，显示指定礼包中的所有奖励名
            String boxName = a[1];
            if (boxConfig.containsKey(boxName)) {
                List<GiftReward> rewards = boxConfig.get(boxName);
                for (GiftReward reward : rewards) {
                    res.add(reward.name);
                }
            }
        }
        return res;
    }

    /**
     * /RandReward item set <池> <键> <概率> [品质]  —— 把主手物品原样录进奖池（附魔/属性/CustomModelData/成书/头颅 全保留）
     * /RandReward item give <池> <键>              —— 发一份模板物品给自己验货
     * /RandReward item list [池]                   —— 查看奖励与物品解析状态
     */
    private void handleItemCommand(CommandSender sender, String[] args) {
        if (!sender.hasPermission("RandReward.admin")) { sender.sendMessage(ChatColor.RED + "无权限！"); return; }
        if (args.length < 2) {
            sender.sendMessage(ChatColor.YELLOW + "/RandReward item set <池> <键> <概率> [品质]" + ChatColor.GRAY + " 把主手物品录进奖池");
            sender.sendMessage(ChatColor.YELLOW + "/RandReward item give <池> <键>" + ChatColor.GRAY + " 发一份模板物品试效果");
            sender.sendMessage(ChatColor.YELLOW + "/RandReward item list [池]" + ChatColor.GRAY + " 查看奖励与物品解析状态");
            sender.sendMessage(ChatColor.GRAY + "品质可填: legendary/epic/rare/good/common（不填则按概率推断）");
            return;
        }
        String act = args[1].toLowerCase();

        if (act.equals("set")) {
            if (!(sender instanceof Player)) { sender.sendMessage(ChatColor.RED + "该操作只能由玩家执行（要读你手上的物品）"); return; }
            if (args.length < 5) { sender.sendMessage(ChatColor.YELLOW + "用法: /RandReward item set <池> <键> <概率> [品质]"); return; }
            Player p = (Player) sender;
            String box = args[2];
            String key = args[3];
            if (!ymlConfig.isConfigurationSection(box)) { sender.sendMessage(ChatColor.RED + "没有这个礼包池: " + box); return; }
            double chance;
            try { chance = Double.parseDouble(args[4]); } catch (NumberFormatException e) {
                sender.sendMessage(ChatColor.RED + "概率必须是数字，如 0.05"); return;
            }
            if (chance < 0 || chance > 1) { sender.sendMessage(ChatColor.RED + "概率范围 0~1"); return; }

            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand == null || hand.getType() == Material.AIR) {
                sender.sendMessage(ChatColor.RED + "请把要录入的物品拿在主手！");
                return;
            }
            String ser = encodeItemStack(hand);
            if (ser.isEmpty()) { sender.sendMessage(ChatColor.RED + "物品序列化失败，看控制台日志"); return; }

            String path = box + ".rewards." + key;
            org.bukkit.configuration.ConfigurationSection sec = ymlConfig.getConfigurationSection(path);
            if (sec == null) sec = ymlConfig.createSection(path);

            ItemMeta hm = hand.getItemMeta();
            String nm = (hm != null && hm.hasDisplayName()) ? ChatColor.stripColor(hm.getDisplayName()) : hand.getType().name();
            sec.set("type", "item");
            sec.set("name", nm);
            sec.set("chance", chance);
            sec.set("itemId", hand.getType().name());
            sec.set("itemAmount", hand.getAmount());
            sec.set("nbt", ser);
            if (args.length >= 6) sec.set("rarity", args[5].toLowerCase());
            saveYamlConfig();
            loadBoxConfig();

            sender.sendMessage(ChatColor.GREEN + "✔ 已录入 " + ChatColor.AQUA + box + " / " + key
                    + ChatColor.GREEN + "：" + ChatColor.WHITE + nm + " ×" + hand.getAmount()
                    + ChatColor.GRAY + "（概率 " + fmtPct(chance) + "，数据 " + ser.length() + " 字符）");
            sender.sendMessage(ChatColor.GRAY + "提示：键名不要带点号；已就地重新加载奖池，无需 reload");
            return;
        }

        if (act.equals("give")) {
            if (!(sender instanceof Player)) { sender.sendMessage(ChatColor.RED + "只能由玩家执行"); return; }
            if (args.length < 4) { sender.sendMessage(ChatColor.YELLOW + "用法: /RandReward item give <池> <键>"); return; }
            Player p = (Player) sender;
            GiftReward gr = findReward(args[2], args[3]);
            if (gr == null) { sender.sendMessage(ChatColor.RED + "找不到该奖励: " + args[2] + " / " + args[3]); return; }
            ItemStack it = (gr.template != null) ? gr.template.clone() : buildItem(gr);
            p.getInventory().addItem(it);
            sender.sendMessage(ChatColor.GREEN + "已发放模板物品: " + ChatColor.WHITE + gr.name
                    + (gr.template == null ? ChatColor.GRAY + "（这条没有真物品数据，发的是材质占位品）" : ""));
            return;
        }

        if (act.equals("list")) {
            List<String> boxes = (args.length >= 3) ? Collections.singletonList(args[2]) : new ArrayList<>(boxConfig.keySet());
            for (String b : boxes) {
                List<GiftReward> list = boxConfig.get(b);
                if (list == null) { sender.sendMessage(ChatColor.RED + "没有这个池: " + b); continue; }
                sender.sendMessage(ChatColor.AQUA + "── " + b + " ── " + ChatColor.GRAY + list.size() + " 条奖励");
                for (GiftReward g : list) {
                    String tag = g.template != null ? ChatColor.GREEN + "[真物品]"
                            : (g.nbt != null && !g.nbt.isEmpty() ? ChatColor.RED + "[数据损坏]" : ChatColor.GRAY + "[材质]");
                    sender.sendMessage(ChatColor.GRAY + "  " + g.key + ChatColor.WHITE + " | " + g.type
                            + " | " + g.name + " | " + fmtPct(g.chance)
                            + (g.rarity.isEmpty() ? "" : " | " + g.rarity) + " " + tag);
                }
            }
            return;
        }

        sender.sendMessage(ChatColor.YELLOW + "未知子命令，可用: set / give / list");
    }

    private GiftReward findReward(String box, String key) {
        List<GiftReward> list = boxConfig.get(box);
        if (list == null) return null;
        for (GiftReward g : list) {
            if (key.equals(g.key)) return g;
        }
        for (GiftReward g : list) {
            if (key.equals(g.name)) return g;
        }
        return null;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if(!cmd.getName().equalsIgnoreCase("RandReward")) return false;
        // 只保留一个入口：任何参数都直接打开主界面（后台仅保留 reload 维护配置）
        String first = args.length == 0 ? "" : args[0].toLowerCase(java.util.Locale.ROOT);
        if (!first.equals("reload")) {
            if (sender instanceof Player) {
                openGiftMainGUI((Player) sender);
            } else {
                sender.sendMessage(ChatColor.YELLOW + "[RandReward] 游戏内输入 /rr 直接打开抽奖中心；后台只能执行 /RandReward reload");
            }
            return true;
        }
        // 修复open命令逻辑
        if (args.length == 0) {
            // /RandReward 直接打开主界面
            if (sender instanceof Player) {
                openGiftMainGUI((Player) sender);
            } else {
                sender.sendMessage("必须由玩家执行该命令！");
            }
            return true;
        }
        if (args[0].equalsIgnoreCase("open")) {
            if (args.length == 1) {
                // /RandReward open 仅打开主界面
                if (sender instanceof Player) {
                    openGiftMainGUI((Player) sender);
                } else {
                    sender.sendMessage("必须由玩家执行该命令！");
                }
                return true;
            } else if (args.length >=2) {
                // /RandReward open <礼包名>
                String box = args[1];
                if (!boxConfig.containsKey(box)) {
                    sender.sendMessage(ChatColor.RED + "没有这个礼包! 可用: " + boxConfig.keySet());
                    return true;
                }
                if (sender instanceof Player) {
                    openGiftView((Player) sender, box, boxConfig.get(box));
                } else {
                    sender.sendMessage("必须由玩家执行该命令！");
                }
                return true;
            }
        }

        String sub = args[0].toLowerCase();
        if(sub.equals("item")) {
            handleItemCommand(sender, args);
            return true;
        }
        if(sub.equals("reload")) {
            // 重载相关内容...
            sender.sendMessage(ChatColor.AQUA+"[RandReward] 正在重载配置和数据...");
            loadYamlConfig();
            loadBoxConfig();
            loadPityData();
            sender.sendMessage(ChatColor.GREEN+"重载完毕！");
            return true;
        } else if(sub.equals("help")) {
            showHelp(sender);
            return true;
        } else if(sub.equals("admin")) {
            // 管理界面...
            if (!(sender instanceof Player)) {sender.sendMessage("仅玩家可用!");return true;}
            Player p = (Player) sender;
            if (!p.hasPermission("RandReward.admin")) {p.sendMessage(ChatColor.RED+"无权限！");return true;}
            openAdminGUI(p, 1);
            return true;
        } else if(sub.equals("add")) {
            if(!sender.hasPermission("RandReward.admin")) {
                sender.sendMessage("无权限");
                return true;
            }

            if(args.length < 2) {
                sender.sendMessage(ChatColor.YELLOW + "/RandReward add <抽奖池名称>");
                sender.sendMessage(ChatColor.GRAY + "示例: /RandReward add 新手礼包");
                return true;
            }

            String boxName = args[1];

            // 检查礼包是否已存在
            if(ymlConfig.isConfigurationSection(boxName)) {
                sender.sendMessage(ChatColor.RED + "抽奖池 '" + boxName + "' 已存在！");
                return true;
            }

            // 创建默认礼包配置
            org.bukkit.configuration.ConfigurationSection newBox = ymlConfig.createSection(boxName);

            // 设置默认经济类型和价格
            newBox.set("costType", "money");
            newBox.set("costAmount", 10.0);

            // 创建默认奖励池
            org.bukkit.configuration.ConfigurationSection rewards = newBox.createSection("rewards");

            // 添加3个默认奖励示例
            org.bukkit.configuration.ConfigurationSection reward1 = rewards.createSection("reward1");
            reward1.set("type", "item");
            reward1.set("name", "钻石");
            reward1.set("chance", 0.5);
            reward1.set("itemId", "DIAMOND");
            reward1.set("itemAmount", 1);

            org.bukkit.configuration.ConfigurationSection reward2 = rewards.createSection("reward2");
            reward2.set("type", "money");
            reward2.set("name", "金币奖励");
            reward2.set("chance", 0.3);
            reward2.set("money", 100.0);

            org.bukkit.configuration.ConfigurationSection reward3 = rewards.createSection("reward3");
            reward3.set("type", "command");
            reward3.set("name", "幸运称号");
            reward3.set("chance", 0.2);
            reward3.set("command", "tell %player% 恭喜你获得幸运称号！");

            // 保存配置
            saveYamlConfig();
            loadBoxConfig();

            sender.sendMessage(ChatColor.GREEN + "✓ 成功创建抽奖池 '" + boxName + "'");
            sender.sendMessage(ChatColor.AQUA + "默认配置:");
            sender.sendMessage(ChatColor.GRAY + "- 消耗: 10金币/次");
            sender.sendMessage(ChatColor.GRAY + "- 包含: 钻石、金币、称号奖励");
            sender.sendMessage(ChatColor.YELLOW + "使用 /RandReward set 命令可修改详细配置");

            return true;
        } else if(sub.equals("set")) {
            // 新增 set 命令多功能分支
            if(!sender.hasPermission("RandReward.admin")) {sender.sendMessage("无权限"); return true;}
            if(args.length < 3) {
                sender.sendMessage(ChatColor.YELLOW+"用法:/RandReward set chance <礼包> <奖励名称> <新概率>");
                sender.sendMessage(ChatColor.YELLOW+"用法:/RandReward set eco <礼包>");
                sender.sendMessage(ChatColor.YELLOW+"用法:/RandReward set playerpoints <礼包>");
                return true;
            }
            String settp = args[1].toLowerCase();
            // 修改概率
            if(settp.equals("chance")) {
                // /RandReward set chance <礼包> <奖励名称> <新概率>
                if(args.length < 5) {
                    sender.sendMessage(ChatColor.YELLOW+"/RandReward set chance <礼包> <奖励名称> <新概率>");
                    return true;
                }
                String box=args[2], rname=args[3];
                double newc;
                try { newc = Double.parseDouble(args[4]); }
                catch(NumberFormatException ex) {
                    sender.sendMessage(ChatColor.RED+"概率必须为数字！");
                    return true;
                }
                boolean found=false;
                org.bukkit.configuration.ConfigurationSection section = ymlConfig.getConfigurationSection(box);
                if(section!=null && section.isConfigurationSection("rewards")) {
                    for(String key: section.getConfigurationSection("rewards").getKeys(false)) {
                        org.bukkit.configuration.ConfigurationSection node = section.getConfigurationSection("rewards").getConfigurationSection(key);
                        if(node.getString("name").equals(rname)) {
                            node.set("chance", newc); found=true; break;
                        }
                    }
                    if(found) {saveYamlConfig();sender.sendMessage(ChatColor.GREEN+"概率已更新");loadBoxConfig();}
                    else sender.sendMessage("未找到奖励");
                } else sender.sendMessage("礼包不存在");
                return true;
                // 设置经济类型 money
            } else if(settp.equals("eco")) {
                // /RandReward set eco <礼包> <money|points>
                if(args.length < 4) {
                    sender.sendMessage(ChatColor.YELLOW+"/RandReward set eco <礼包> <money|points>");
                    sender.sendMessage(ChatColor.GRAY+"示例: /RandReward set eco demo money - 设置为金币类型");
                    sender.sendMessage(ChatColor.GRAY+"示例: /RandReward set eco demo points - 设置为点券类型");
                    return true;
                }
                String box=args[2];
                String ecoType=args[3].toLowerCase();

                if(!ecoType.equals("money") && !ecoType.equals("points")) {
                    sender.sendMessage(ChatColor.RED+"经济类型必须是 money(金币) 或 points(点券)!");
                    return true;
                }

                org.bukkit.configuration.ConfigurationSection section = ymlConfig.getConfigurationSection(box);
                if(section==null) {sender.sendMessage("礼包不存在");return true;}

                section.set("costType", ecoType.equals("points") ? "points" : "money");
                saveYamlConfig(); loadBoxConfig();

                String typeName = ecoType.equals("points") ? "点券" : "金币";
                sender.sendMessage(ChatColor.GREEN+"礼包["+box+"]已设置为" + typeName + "经济类型");
                return true;
            }  else {
                sender.sendMessage(ChatColor.RED+"未知设置类型,支持: chance/eco/playerpoints");
                return true;
            }
        } else if(sub.equals("remove")) {
            if(!sender.hasPermission("RandReward.admin")) {
                sender.sendMessage("无权限");
                return true;
            }

            if(args.length < 2) {
                sender.sendMessage(ChatColor.YELLOW + "/RandReward remove <礼包名>");
                sender.sendMessage(ChatColor.YELLOW + "/RandReward remove <礼包名> <奖励名>");
                sender.sendMessage(ChatColor.GRAY + "示例1: /RandReward remove 新手礼包 - 移除整个礼包");
                sender.sendMessage(ChatColor.GRAY + "示例2: /RandReward remove 新手礼包 钻石 - 移除礼包中的钻石奖励");
                return true;
            }

            String box = args[1];

            // 检查礼包是否存在
            if(!ymlConfig.isConfigurationSection(box)) {
                sender.sendMessage(ChatColor.RED + "礼包 '" + box + "' 不存在！");
                sender.sendMessage(ChatColor.YELLOW + "可用礼包: " + boxConfig.keySet());
                return true;
            }

            // 情况1: 只提供礼包名 - 移除整个礼包
            if(args.length == 2) {
                // 确认移除整个礼包
                ymlConfig.set(box, null);
                saveYamlConfig();
                loadBoxConfig();

                sender.sendMessage(ChatColor.GREEN + "✓ 成功移除礼包 '" + box + "'");
                return true;
            }

            // 情况2: 提供礼包名和奖励名 - 移除指定奖励
            if(args.length >= 3) {
                String rewardName = args[2];
                boolean found = false;

                org.bukkit.configuration.ConfigurationSection section = ymlConfig.getConfigurationSection(box);
                if(section != null && section.isConfigurationSection("rewards")) {
                    org.bukkit.configuration.ConfigurationSection rewards = section.getConfigurationSection("rewards");
                    Iterator<String> it = rewards.getKeys(false).iterator();

                    while(it.hasNext()) {
                        String key = it.next();
                        org.bukkit.configuration.ConfigurationSection node = rewards.getConfigurationSection(key);
                        if(node != null && rewardName.equals(node.getString("name"))) {
                            rewards.set(key, null);
                            found = true;
                            sender.sendMessage(ChatColor.GREEN + "✓ 成功移除奖励 '" + rewardName + "'");
                            break;
                        }
                    }

                    if(found) {
                        // 检查奖励池是否为空，如果为空则移除整个礼包
                        if(rewards.getKeys(false).isEmpty()) {
                            ymlConfig.set(box, null);
                            sender.sendMessage(ChatColor.YELLOW + "奖励池已空，自动移除礼包 '" + box + "'");
                        }

                        saveYamlConfig();
                        loadBoxConfig();
                    } else {
                        sender.sendMessage(ChatColor.RED + "在礼包 '" + box + "' 中未找到奖励 '" + rewardName + "'");
                        sender.sendMessage(ChatColor.GRAY + "提示: 使用 /RandReward open " + box + " 查看该礼包的所有奖励");
                    }
                } else {
                    sender.sendMessage(ChatColor.RED + "礼包 '" + box + "' 的奖励配置异常");
                }
                return true;
            }
        } else if(sub.equals("box")) {
            // 打开奖励箱界面，支持分页
            if (!(sender instanceof Player)) {sender.sendMessage("仅玩家可用!");return true;}
            Player p = (Player)sender;
            openRewardBoxGUI(p, 1); // 默认第1页
            return true;
        } else {
            if (!boxConfig.containsKey(sub)) {
                sender.sendMessage(ChatColor.RED+"没有这个礼包! 可用: "+boxConfig.keySet());
                return true;
            }
            if(!(sender instanceof Player)) { sender.sendMessage("只能玩家使用抽奖!"); return true; }
            Player p=(Player)sender;
            openGiftView(p, sub, boxConfig.get(sub));
            return true;
        }
        return false;
    }

    private void showHelp(CommandSender sender) {
        sender.sendMessage(ChatColor.GOLD + "╔╔══════════════════════════════╗╗");
        sender.sendMessage(ChatColor.AQUA + "          RandReward 抽奖系统");
        sender.sendMessage(ChatColor.GOLD + "╚╚══════════════════════════════╝╝");

        sender.sendMessage(ChatColor.YELLOW + "✦ 基础命令 ✦");
        sender.sendMessage(ChatColor.GREEN + "/RandReward help " + ChatColor.WHITE + "- 显示帮助信息");
        sender.sendMessage(ChatColor.GREEN + "/RandReward reload " + ChatColor.WHITE + "- 重载配置文件");
        sender.sendMessage(ChatColor.GREEN + "/RandReward open <礼包名> " + ChatColor.WHITE + "- 打开指定礼包抽奖");
        sender.sendMessage(ChatColor.GREEN + "/RandReward box " + ChatColor.WHITE + "- 查看奖励箱");

        sender.sendMessage(ChatColor.YELLOW + "✦ 管理命令 (需权限) ✦");
        sender.sendMessage(ChatColor.GREEN + "/RandReward admin " + ChatColor.GRAY + "- 管理界面");
        sender.sendMessage(ChatColor.GREEN + "/RandReward add <礼包名>");
        sender.sendMessage(ChatColor.GREEN + "/RandReward set chance <礼包> <奖励> <概率>");
        sender.sendMessage(ChatColor.GREEN + "/RandReward set eco <礼包> <money|points> " + ChatColor.GRAY + "- 设置经济类型"); // 修改这一行

        // 在 showHelp 方法中修改 remove 命令的说明
        sender.sendMessage(ChatColor.GREEN + "/RandReward remove <礼包名> " + ChatColor.WHITE + "- 移除整个礼包");
        sender.sendMessage(ChatColor.GREEN + "/RandReward remove <礼包名> <奖励名> " + ChatColor.WHITE + "- 移除礼包中的指定奖励");

        sender.sendMessage(ChatColor.YELLOW + "✦ 系统信息 ✦");
        sender.sendMessage(ChatColor.AQUA + "保底机制: " + ChatColor.WHITE + "同一礼包80抽必得最高价值奖励");
        sender.sendMessage(ChatColor.AQUA + "动画模式: " + ChatColor.WHITE + "支持CSGO风格动画，可一键切换");
    }

    // ----------- 奖池主GUI与奖励详细展示 -----------
    private void openGiftMainGUI(Player p) {
        openGiftMainGUI(p, 0);
    }

    /** 主界面：0~44 每页 45 个奖池，45 上一页 / 49 奖励箱 / 53 下一页 */
    private void openGiftMainGUI(Player p, int page) {
        int totalBoxes = boxConfig.size();
        int totalPages = Math.max(1, (totalBoxes + MAIN_BOX_PAGE_SIZE - 1) / MAIN_BOX_PAGE_SIZE);
        if (page < 0) page = 0;
        if (page >= totalPages) page = totalPages - 1;

        Inventory inv = Bukkit.createInventory(null, 54, ChatColor.DARK_PURPLE + "✦ 抽奖礼包中心 ✦");
        int start = page * MAIN_BOX_PAGE_SIZE;
        int idx = 0;
        int skipped = 0;
        for (Map.Entry<String, List<GiftReward>> entry : boxConfig.entrySet()) {
            if (skipped++ < start) continue;
            if (idx >= MAIN_BOX_PAGE_SIZE) break;
            String box = entry.getKey();
            List<GiftReward> rewards = entry.getValue();
            ItemStack it = new ItemStack(Material.CHEST);
            ItemMeta im = it.getItemMeta();
            if (im != null) {
                im.setDisplayName(ChatColor.AQUA + "✦ " + box);
                List<String> lore = new ArrayList<>();
                lore.add(ChatColor.YELLOW + "▸ 奖励数量: " + rewards.size());
                if (boxCostAmount.containsKey(box))
                    lore.add(ChatColor.GOLD + "▸ 消耗: " + boxCostAmount.get(box) +
                            (boxCostType.getOrDefault(box, "money").equals("money") ? "金币" : "点券"));
                lore.add(ChatColor.GRAY + "▸ 左键: 打开抽奖 / 查看奖池");
                if (isPoolAdmin(p))
                    lore.add(ChatColor.RED + "▸ 右键: 管理员编辑奖池（加物品/金钱/命令）");
                im.setLore(lore);
                it.setItemMeta(im);
            }
            inv.setItem(idx++, it);
        }

        // 统一规范：45 页码 / 48 上一页 / 49 奖励箱 / 50 下一页
        inv.setItem(45, buildPageInfoItem(page, totalPages, totalBoxes, "个奖池"));
        inv.setItem(48, buildMainPageButton(page, totalPages, false));
        inv.setItem(49, buildRewardBoxEntryButton(p));
        if (isPoolAdmin(p)) inv.setItem(47, buildPoolManageEntryButton());
        inv.setItem(50, buildMainPageButton(page, totalPages, true));
        inv.setItem(53, buildCloseButton());

        refreshingInventory = true;
        try {
            p.openInventory(inv);
        } finally {
            refreshingInventory = false;
        }
        p.setMetadata("rg_main_gui", new FixedMetadataValue(this, true));
        p.setMetadata("rg_main_page", new FixedMetadataValue(this, page));
    }

    private ItemStack buildMainPageButton(int page, int totalPages, boolean next) {
        boolean enabled = next ? page < totalPages - 1 : page > 0;
        ItemStack item = new ItemStack(enabled ? Material.ARROW : Material.GRAY_DYE);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName((enabled ? ChatColor.GREEN : ChatColor.DARK_GRAY)
                    + (next ? "✦ 下一页" : "✦ 上一页"));
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 当前第 " + (page + 1) + "/" + totalPages + " 页");
            lore.add(enabled ? ChatColor.GREEN + "▸ 点击切换到" + (next ? "下一页" : "上一页")
                    : ChatColor.DARK_GRAY + "▸ 已经到" + (next ? "最后一页" : "第一页"));
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildMainPageInfo(int page, int totalPages, int totalBoxes) {
        ItemStack item = new ItemStack(Material.MAP);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + "✦ 第 " + (page + 1) + "/" + totalPages + " 页");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 共 " + totalBoxes + " 个奖池（每页 " + MAIN_BOX_PAGE_SIZE + " 个）");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 主界面底部正中的「奖励箱」入口：抽到的奖励先进奖励箱，在这里领 */
    private ItemStack buildRewardBoxEntryButton(Player p) {
        ItemStack item = new ItemStack(Material.ENDER_CHEST);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            List<GiftBoxItem> items = playerRewardBoxes.getOrDefault(p.getUniqueId(), new ArrayList<>());
            int total = 0;
            for (GiftBoxItem gi : items) total += Math.max(1, gi.stackCount);
            meta.setDisplayName(ChatColor.LIGHT_PURPLE + "✦ 奖励箱" +
                    (total > 0 ? ChatColor.RED + " (" + total + ")" : ""));
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 抽到的奖励会先存进奖励箱");
            lore.add(total > 0 ? ChatColor.GREEN + "▸ 待领取: " + total + " 件"
                    : ChatColor.DARK_GRAY + "▸ 目前没有待领取的奖励");
            lore.add(ChatColor.YELLOW + "▸ 点击打开奖励箱领取");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 主界面 47 号「奖池管理」入口（仅管理员可见） */
    private ItemStack buildPoolManageEntryButton() {
        ItemStack item = new ItemStack(Material.WRITABLE_BOOK);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "✦ 奖池管理");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 新建奖池 / 改名 / 改消耗 / 改货币");
            lore.add(ChatColor.GRAY + "▸ 点已有奖池进入设置，再编辑奖励内容");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    // ================= 奖池管理：奖池列表 → 奖池设置 =================
    private void openPoolManagerGUI(Player p) {
        poolManagerPages.putIfAbsent(p.getUniqueId(), 0);
        openPoolManagerGUI(p, poolManagerPages.get(p.getUniqueId()));
    }

    private void openPoolManagerGUI(Player p, int page) {
        if (!isPoolAdmin(p)) {
            p.sendMessage(ChatColor.RED + "✗ 无权限：只有管理员可以管理奖池");
            return;
        }
        List<String> pools = new ArrayList<>(boxConfig.keySet());
        int totalPages = Math.max(1, (pools.size() + MAIN_BOX_PAGE_SIZE - 1) / MAIN_BOX_PAGE_SIZE);
        if (page < 0) page = 0;
        if (page >= totalPages) page = totalPages - 1;
        poolManagerPages.put(p.getUniqueId(), page);

        Inventory inv = Bukkit.createInventory(null, 54, ChatColor.GOLD + "✦ 奖池管理 ✦");
        int start = page * MAIN_BOX_PAGE_SIZE;
        for (int i = 0; i < MAIN_BOX_PAGE_SIZE; i++) {
            int idx = start + i;
            if (idx >= pools.size()) break;
            inv.setItem(i, buildPoolManageCard(pools.get(idx)));
        }
        inv.setItem(45, buildPageInfoItem(page, totalPages, pools.size(), "个奖池"));
        inv.setItem(48, buildMainPageButton(page, totalPages, false));
        inv.setItem(49, buildPoolCreateButton());
        inv.setItem(50, buildMainPageButton(page, totalPages, true));
        inv.setItem(53, buildReturnToMainButton());

        refreshingInventory = true;
        try {
            p.openInventory(inv);
        } finally {
            refreshingInventory = false;
        }
    }

    /** 统一页码展示：放在最后一行第 1 格（45 号） */
    private ItemStack buildPageInfoItem(int page, int totalPages, int total, String unit) {
        ItemStack item = new ItemStack(Material.MAP);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + "✦ 第 " + (page + 1) + "/" + totalPages + " 页");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 共 " + total + " " + unit + "（每页 " + MAIN_BOX_PAGE_SIZE + " 个）");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildReturnToMainButton() {
        ItemStack item = new ItemStack(Material.COMPASS);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + "✦ 返回抽奖中心");
            meta.setLore(Collections.singletonList(ChatColor.GRAY + "▸ 回到主界面选奖池"));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildPoolCreateButton() {
        ItemStack item = new ItemStack(Material.LIME_CONCRETE);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GREEN + "✦ 新建奖池");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 打开一张空的奖池设置页");
            lore.add(ChatColor.GRAY + "▸ 名称 / 单抽金额 / 货币类型 必须填");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildPoolManageCard(String box) {
        ItemStack item = new ItemStack(Material.CHEST);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.AQUA + "✦ " + box);
            List<String> lore = new ArrayList<>();
            int count = boxConfig.getOrDefault(box, new ArrayList<>()).size();
            lore.add(ChatColor.YELLOW + "▸ 奖励数量: " + count);
            double cost = ymlConfig != null ? ymlConfig.getDouble(box + ".costAmount", 0.0) : 0.0;
            String type = ymlConfig != null ? ymlConfig.getString(box + ".costType", "money") : "money";
            lore.add(ChatColor.GOLD + "▸ 单抽消耗: " + fmtMoney(cost) + ("points".equals(type) ? " 点券" : " 金币"));
            List<String> poolLore = ymlConfig != null ? ymlConfig.getStringList(box + ".lore") : new ArrayList<>();
            for (String line : poolLore) {
                if (line != null && !line.trim().isEmpty()) lore.add(ChatColor.GRAY + "  " + line);
            }
            lore.add(ChatColor.GREEN + "▸ 左键: 进入奖池设置");
            lore.add(ChatColor.RED + "▸ 右键: 删除整个奖池");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void openPoolSettingsGUI(Player p, PoolDraft d) {
        if (!isPoolAdmin(p)) return;
        poolDrafts.put(p.getUniqueId(), d);
        Inventory inv = Bukkit.createInventory(null, 27,
                ChatColor.DARK_AQUA + "✦ 奖池设置 ✦ " + (d.name == null || d.name.isEmpty() ? "新奖池" : d.name));

        inv.setItem(4, buildPoolSettingInfo(d));
        inv.setItem(10, buildPoolFieldButton(Material.NAME_TAG, "✦ 修改奖池名称",
                d.name == null || d.name.isEmpty() ? "未设置" : d.name, "▸ 聊天框输入奖池名字"));
        inv.setItem(12, buildPoolFieldButton(Material.GOLD_INGOT, "✦ 修改单抽金额",
                d.cost < 0 ? "未设置" : fmtMoney(d.cost), "▸ 聊天框输入数字，如 100"));
        inv.setItem(14, buildPoolFieldButton(Material.EMERALD, "✦ 货币类型",
                "points".equals(d.type) ? "点券" : "金币", "▸ 点击切换 金币 / 点券"));
        inv.setItem(16, buildPoolFieldButton(Material.WRITABLE_BOOK, "✦ 修改奖池 lore（可选）",
                d.lore == null || d.lore.isEmpty() ? "未设置（可跳过）" : d.lore.replace("|", " / "),
                "▸ 聊天框输入说明，多行用 | 分隔"));
        inv.setItem(22, buildPoolSaveButton(d));
        inv.setItem(24, buildPoolContentButton(d));
        inv.setItem(26, buildReturnToPoolManagerButton());

        refreshingInventory = true;
        try {
            p.openInventory(inv);
        } finally {
            refreshingInventory = false;
        }
    }

    private ItemStack buildPoolSettingInfo(PoolDraft d) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + "✦ 奖池设置" + (d.isNew ? "（新奖池）" : ""));
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 名称: " + (d.name == null || d.name.isEmpty() ? ChatColor.RED + "未设置" : ChatColor.WHITE + d.name));
            lore.add(ChatColor.GRAY + "▸ 单抽金额: " + (d.cost < 0 ? ChatColor.RED + "未设置" : ChatColor.WHITE + fmtMoney(d.cost)));
            lore.add(ChatColor.GRAY + "▸ 货币类型: " + ChatColor.WHITE + ("points".equals(d.type) ? "点券" : "金币"));
            lore.add(ChatColor.GRAY + "▸ lore: " + (d.lore == null || d.lore.isEmpty() ? "未设置" : d.lore.replace("|", " / ")));
            lore.add(ChatColor.DARK_GRAY + "▸ 名称 / 金额 / 货币 三项必填，lore 可选");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildPoolFieldButton(Material mat, String title, String value, String hint) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.AQUA + title);
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "▸ 当前: " + value);
            lore.add(ChatColor.GRAY + hint);
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildPoolSaveButton(PoolDraft d) {
        ItemStack item = new ItemStack(Material.LIME_CONCRETE);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            boolean ready = (d.name != null && !d.name.trim().isEmpty()) && d.cost >= 0;
            meta.setDisplayName((ready ? ChatColor.GREEN : ChatColor.RED) + "✦ 保存奖池设置");
            List<String> lore = new ArrayList<>();
            lore.add(ready ? ChatColor.GREEN + "▸ 三项必填已就绪，点击写入配置"
                    : ChatColor.RED + "▸ 还缺少: " + (d.name == null || d.name.trim().isEmpty() ? "名称 " : "")
                    + (d.cost < 0 ? "单抽金额" : ""));
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildPoolContentButton(PoolDraft d) {
        ItemStack item = new ItemStack(Material.CHEST);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "✦ 编辑奖励内容");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 进入格子界面：已有内容会加载出来");
            lore.add(ChatColor.GRAY + "▸ 拿走＝删除，丢入物品/按钮添加＝新增");
            lore.add(ChatColor.DARK_GRAY + "▸ 新奖池会先保存设置再进入");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildReturnToPoolManagerButton() {
        ItemStack item = new ItemStack(Material.COMPASS);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + "✦ 返回奖池管理");
            meta.setLore(Collections.singletonList(ChatColor.GRAY + "▸ 不保存直接返回列表"));
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 点设置界面的字段按钮：关界面，等聊天框输入 */
    private void requestPoolField(Player p, String field) {
        PoolDraft d = poolDrafts.get(p.getUniqueId());
        if (d == null) return;
        pendingPoolField.put(p.getUniqueId(), field);
        p.closeInventory();
        switch (field) {
            case "name":
                p.sendMessage(ChatColor.GOLD + "[RandReward] 请在聊天框输入奖池名字（≤32 字，会成为配置键）");
                break;
            case "cost":
                p.sendMessage(ChatColor.GOLD + "[RandReward] 请在聊天框输入单抽金额（数字，0 表示免费）");
                break;
            default:
                p.sendMessage(ChatColor.GOLD + "[RandReward] 请在聊天框输入奖池 lore（多行用 | 分隔，输入 skip 清除）");
                break;
        }
        p.sendMessage(ChatColor.GRAY + "输入 cancel 取消本次输入");
    }

    @EventHandler
    public void onPoolFieldChat(AsyncPlayerChatEvent e) {
        Player p = e.getPlayer();
        String field = pendingPoolField.get(p.getUniqueId());
        if (field == null) return;
        PoolDraft d = poolDrafts.get(p.getUniqueId());
        if (d == null) { pendingPoolField.remove(p.getUniqueId()); return; }
        e.setCancelled(true);
        String raw = e.getMessage() == null ? "" : e.getMessage().trim();
        if (raw.isEmpty() || raw.equalsIgnoreCase("cancel")) {
            pendingPoolField.remove(p.getUniqueId());
            Bukkit.getScheduler().runTask(this, () -> openPoolSettingsGUI(p, d));
            return;
        }
        pendingPoolField.remove(p.getUniqueId());

        if ("name".equals(field)) {
            String name = raw.length() > 32 ? raw.substring(0, 32) : raw;
            name = name.replace('.', '_').replace(' ', '_');
            // 已有奖池改名时允许同名（等于不改），新建或改到别的池名要查重
            if ((d.origBox == null || !d.origBox.equals(name)) && boxConfig.containsKey(name)) {
                p.sendMessage(ChatColor.RED + "✗ 已存在同名奖池: " + name);
                Bukkit.getScheduler().runTask(this, () -> openPoolSettingsGUI(p, d));
                return;
            }
            d.name = name;
            p.sendMessage(ChatColor.GREEN + "✔ 奖池名称: " + name);
        } else if ("cost".equals(field)) {
            try {
                double cost = Double.parseDouble(raw);
                if (cost < 0) throw new NumberFormatException();
                d.cost = cost;
                p.sendMessage(ChatColor.GREEN + "✔ 单抽金额: " + fmtMoney(cost)
                        + ("points".equals(d.type) ? " 点券" : " 金币"));
            } catch (Exception ex) {
                p.sendMessage(ChatColor.RED + "✗ 金额必须是 ≥0 的数字");
            }
        } else {
            if (raw.equalsIgnoreCase("skip") || raw.equals("跳过") || raw.equals("-")) {
                d.lore = "";
                p.sendMessage(ChatColor.YELLOW + "✔ 已清除奖池 lore");
            } else {
                if (raw.length() > 96) raw = raw.substring(0, 96);
                d.lore = raw;
                p.sendMessage(ChatColor.GREEN + "✔ 奖池 lore 已记录");
            }
        }
        Bukkit.getScheduler().runTask(this, () -> openPoolSettingsGUI(p, d));
    }

    /** 保存奖池设置：新建 / 改名 / 改消耗与货币 / 改 lore，都写进 rewardboxes.yml */
    private boolean savePoolDraft(Player p, PoolDraft d) {
        if (ymlConfig == null) return false;
        if (d.name == null || d.name.trim().isEmpty()) {
            p.sendMessage(ChatColor.RED + "✗ 请先设置奖池名称");
            return false;
        }
        if (d.cost < 0) {
            p.sendMessage(ChatColor.RED + "✗ 请先设置单抽金额");
            return false;
        }
        String key = d.name.trim();
        String old = d.origBox;

        if (old != null && !old.equals(key)) {
            if (ymlConfig.isConfigurationSection(key)) {
                p.sendMessage(ChatColor.RED + "✗ 已存在同名奖池: " + key);
                return false;
            }
            org.bukkit.configuration.ConfigurationSection src = ymlConfig.getConfigurationSection(old);
            if (src == null) {
                p.sendMessage(ChatColor.RED + "✗ 原奖池配置已丢失: " + old);
                return false;
            }
            ymlConfig.createSection(key, src.getValues(true));
            ymlConfig.set(old, null);
        } else if (old == null && ymlConfig.isConfigurationSection(key)) {
            p.sendMessage(ChatColor.RED + "✗ 已存在同名奖池: " + key);
            return false;
        }

        org.bukkit.configuration.ConfigurationSection sec = ymlConfig.getConfigurationSection(key);
        if (sec == null) sec = ymlConfig.createSection(key);
        sec.set("costType", d.type);
        sec.set("costAmount", d.cost);
        if (d.lore != null && !d.lore.isEmpty()) {
            List<String> loreLines = new ArrayList<>();
            for (String line : d.lore.split("\\|")) {
                if (line != null && !line.trim().isEmpty()) loreLines.add(line.trim());
            }
            sec.set("lore", loreLines);
        } else {
            sec.set("lore", null);
        }
        if (sec.getConfigurationSection("rewards") == null) sec.createSection("rewards");

        saveYamlConfig();
        loadBoxConfig();
        d.origBox = key;
        d.name = key;
        d.isNew = false;
        p.sendMessage(ChatColor.GREEN + "✔ 奖池已保存: " + key + "（" + fmtMoney(d.cost)
                + ("points".equals(d.type) ? " 点券" : " 金币") + " / 单抽）");
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.4f);
        return true;
    }
    // 新增: 奖池奖励全部展示GUI
    private void openBoxPreviewGUI(Player p, String box, List<GiftReward> rewards) {
        int size = ((rewards.size()-1)/9+1)*9; // 行对齐
        size = Math.min(54, Math.max(size, 9));
        Inventory inv = Bukkit.createInventory(null, size, ChatColor.GREEN + "✦ 预览 ✦ " + box);
        int idx = 0;
        for(GiftReward gr:rewards) {
            ItemStack it = buildItemPreview(gr);
            inv.setItem(idx++, it);
        }
        p.openInventory(inv);
        p.setMetadata("rg_box_preview", new FixedMetadataValue(this, box));
    }
    /** 概率统一格式化：保留两位小数，避免 0.8999999999999999 这类浮点尾巴 */
    private String fmtPct(double chance) {
        return String.format(java.util.Locale.ROOT, "%.2f", chance * 100) + "%";
    }

    private ItemStack buildItemPreview(GiftReward gr) {
        if(gr==null) return new ItemStack(Material.BARRIER, 1);
        ItemStack it;
        if (gr.template != null) {
            it = gr.template.clone();
        } else if ("item".equals(gr.type)) {
            Material mat = Material.matchMaterial(gr.itemId);
            it = new ItemStack(mat==null?Material.STONE:mat, gr.itemAmount);
        } else if("money".equals(gr.type)) {
            it = new ItemStack(Material.GOLD_INGOT,1);
        } else if("command".equals(gr.type)){
            // 命令类奖励可选 itemId 作为图标展示（如附魔剑），未配置则回退纸片
            Material cMat = (gr.itemId == null || gr.itemId.isEmpty()) ? null : Material.matchMaterial(gr.itemId);
            it = new ItemStack(cMat == null ? Material.PAPER : cMat, 1);
        } else {
            it = new ItemStack(Material.BARRIER,1);
        }
        ItemMeta im = it.getItemMeta();
        if(im != null) {
            im.setDisplayName(ChatColor.AQUA + "✦ " + gr.display());
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "▸ 概率: " + fmtPct(gr.chance));
            if ("item".equals(gr.type))
                lore.add(ChatColor.GRAY + "▸ 物品ID: " + gr.itemId);
            if ("money".equals(gr.type))
                lore.add(ChatColor.GRAY + "▸ 金币: " + gr.money);
            if ("command".equals(gr.type))
                lore.add(ChatColor.GRAY + "▸ 发放方式: 抽中后由服务端执行命令");
            im.setLore(lore);
            it.setItemMeta(im);
        }
        return it;
    }
    /**
     * 修改抽奖界面打开方法，适配新的十连抽界面
     */
    private void openGiftView(Player p, String box, List<GiftReward> rewards) {
        openGiftView(p, box, rewards, 0);
    }

    /** 父界面（奖池展示）：page 从 0 开始，一页 45 格 */
    private void openGiftView(Player p, String box, List<GiftReward> rewards, int page) {
        int total = rewards == null ? 0 : rewards.size();
        int totalPages = Math.max(1, (total + POOL_PAGE_SIZE - 1) / POOL_PAGE_SIZE);
        if (page < 0) page = 0;
        if (page >= totalPages) page = totalPages - 1;
        poolPages.put(p.getUniqueId(), page);

        Inventory inv = Bukkit.createInventory(null, 54, ChatColor.AQUA + "✦ " + box + " ✦ 抽奖界面");

        // 上五行（0~44）整片铺当前页的奖池内容
        int start = page * POOL_PAGE_SIZE;
        for (int i = 0; i < POOL_PAGE_SIZE; i++) {
            int idx = start + i;
            inv.setItem(i, (rewards != null && idx < rewards.size()) ? buildPoolCard(rewards.get(idx)) : buildEmptyPane());
        }

        // 47 上一页 / 51 下一页：奖池内容超过 45 格时，压在「进入单抽」「进入多抽」两边
        if (totalPages > 1) {
            inv.setItem(PREV_PAGE_SLOT, buildPoolPageButton(false, page > 0, page + 1, totalPages));
            inv.setItem(NEXT_PAGE_SLOT, buildPoolPageButton(true, page < totalPages - 1, page + 1, totalPages));
        }

        // 最下面一行按钮：45 历史抽奖记录 / 48 进入单抽 / 49 抽奖统计 / 50 进入多抽 / 53 返回
        // 46 动画切换、52 跳过 只在真正抽奖的子界面里出现，父界面留空
        inv.setItem(HISTORY_SLOT, buildHistoryButton(p, box));
        inv.setItem(SINGLE_BTN_SLOT, buildEnterButton(p, box, false));
        inv.setItem(MULTI_BTN_SLOT, buildEnterButton(p, box, true));
        inv.setItem(DRAW_COUNTER_SLOT, buildDrawStatsItem(p, box));
        inv.setItem(BACK_BTN_SLOT, buildBackButton());

        p.openInventory(inv);
        p.setMetadata("rg_gift_box", new FixedMetadataValue(this, box));
    }

    /** 父界面奖池翻页按钮：上一页 / 下一页 */
    private ItemStack buildPoolPageButton(boolean next, boolean enabled, int page, int totalPages) {
        ItemStack item = new ItemStack(next ? Material.SPECTRAL_ARROW : Material.ARROW, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName((enabled ? ChatColor.GREEN : ChatColor.DARK_GRAY)
                    + (next ? "✦ 下一页" : "✦ 上一页"));
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "▸ 当前页: " + page + "/" + totalPages);
            if (enabled) lore.add(ChatColor.GRAY + "▸ 点击切换到" + (next ? "下一页" : "上一页"));
            else lore.add(ChatColor.DARK_GRAY + "▸ 已经到" + (next ? "最后一页" : "第一页"));
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 「正在抽奖」占位按钮：动画进行中放在 49 号，点了不打断 */
    private ItemStack buildDrawingItem() {
        ItemStack item = new ItemStack(Material.CLOCK, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GRAY + "✦ 正在抽奖…");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.DARK_GRAY + "▸ 本次抽奖进行中");
            lore.add(ChatColor.DARK_GRAY + "▸ 请等待结果揭晓");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 父界面 45 号「历史抽奖记录」入口 */
    private ItemStack buildHistoryButton(Player p, String box) {
        int total = countPlayerBoxHistory(p.getUniqueId(), box);
        ItemStack item = new ItemStack(Material.WRITTEN_BOOK, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "✦ 历史抽奖记录");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "▸ 奖池: " + box);
            lore.add(ChatColor.GRAY + "▸ 本奖池记录: " + total + " 条");
            lore.add(ChatColor.GREEN + "▸ 点击查看我的中奖记录");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 统计某玩家在某奖池的历史抽奖条数 */
    private int countPlayerBoxHistory(UUID uuid, String box) {
        if (db == null || uuid == null) return 0;
        try (PreparedStatement ps = db.prepareStatement(
                "SELECT COUNT(*) FROM history WHERE uuid=? AND box=?")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, box);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getInt(1);
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    /** 历史抽奖记录界面：0~44 记录，45 上一页 / 46 返回奖池 / 49 页码 / 53 下一页 */
    private void openDrawHistoryGUI(Player p, String box, int page) {
        int total = countPlayerBoxHistory(p.getUniqueId(), box);
        int totalPages = Math.max(1, (total + 44) / 45);
        if (page < 1) page = 1;
        if (page > totalPages) page = totalPages;

        Inventory inv = Bukkit.createInventory(null, 54,
                ChatColor.GOLD + "✦ " + box + " ✦ 抽奖记录 ✦ 第" + page + "/" + totalPages + "页");

        int offset = (page - 1) * 45;
        if (db != null && offset < total) {
            try (PreparedStatement ps = db.prepareStatement(
                    "SELECT reward, money, time FROM history WHERE uuid=? AND box=? ORDER BY rowid DESC LIMIT 45 OFFSET ?")) {
                ps.setString(1, p.getUniqueId().toString());
                ps.setString(2, box);
                ps.setInt(3, offset);
                try (ResultSet rs = ps.executeQuery()) {
                    int slot = 0;
                    while (rs.next() && slot < 45) {
                        String raw = rs.getString(1);
                        double money = rs.getDouble(2);
                        String time = rs.getString(3);
                        inv.setItem(slot++, buildHistoryItem(resolveRewardByName(box, raw), raw, money, time));
                    }
                }
            } catch (Exception ignored) {
            }
        }

        if (total == 0) {
            ItemStack empty = new ItemStack(Material.PAPER, 1);
            ItemMeta meta = empty.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(ChatColor.GRAY + "✦ 暂无抽奖记录");
                meta.setLore(Collections.singletonList(ChatColor.DARK_GRAY + "▸ 在本奖池抽一次就会留下记录"));
                empty.setItemMeta(meta);
            }
            inv.setItem(22, empty);
        }

        inv.setItem(45, buildHistoryPageInfo(page, totalPages, total));
        inv.setItem(48, buildHistoryPageButton(false, page > 1, page, totalPages));
        inv.setItem(50, buildHistoryPageButton(true, page < totalPages, page, totalPages));
        inv.setItem(53, buildReturnToPoolButton());

        p.setMetadata("rg_hist_page", new FixedMetadataValue(this, page));
        refreshingInventory = true;
        try {
            p.openInventory(inv);
        } finally {
            refreshingInventory = false;
        }
        p.setMetadata("rg_gift_box", new FixedMetadataValue(this, box));
    }

    /** 用历史记录里的奖励文本回查当前奖池配置，好拿到对应的物品图标 */
    private GiftReward resolveRewardByName(String box, String rawDisplay) {
        List<GiftReward> pool = boxConfig.get(box);
        if (pool == null || rawDisplay == null) return null;
        String target = ChatColor.stripColor(rawDisplay);
        if (target == null) return null;
        target = target.trim();
        for (GiftReward r : pool) {
            if (r == null) continue;
            String n = ChatColor.stripColor(r.display());
            if (n != null && n.trim().equals(target)) return r;
        }
        return null;
    }

    private ItemStack buildHistoryItem(GiftReward matched, String rawDisplay, double money, String time) {
        String plain = ChatColor.stripColor(rawDisplay == null ? "" : rawDisplay);
        if (plain == null || plain.isEmpty()) {
            plain = matched == null ? "未知奖励" : ChatColor.stripColor(matched.display());
        }
        // 能对上奖池条目就用真实物品图标，对不上（奖池已改）才退回纸片
        ItemStack item = matched != null ? buildItem(matched) : new ItemStack(Material.PAPER, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.AQUA + "✦ " + plain);
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 时间: " + (time == null ? "未知" : time));
            lore.add(ChatColor.YELLOW + "▸ 消耗: " + money);
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildHistoryPageButton(boolean next, boolean enabled, int page, int totalPages) {
        ItemStack item = new ItemStack(next ? Material.SPECTRAL_ARROW : Material.ARROW, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName((enabled ? ChatColor.GREEN : ChatColor.DARK_GRAY)
                    + (next ? "✦ 下一页" : "✦ 上一页"));
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "▸ 当前页: " + page + "/" + totalPages);
            if (!enabled) lore.add(ChatColor.DARK_GRAY + "▸ 已经到" + (next ? "最后一页" : "第一页"));
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildHistoryPageInfo(int page, int totalPages, int total) {
        ItemStack item = new ItemStack(Material.BOOK, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "✦ 第 " + page + "/" + totalPages + " 页");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 共 " + total + " 条记录");
            lore.add(ChatColor.GRAY + "▸ 最新记录排在最前");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 是否为奖池管理员（OP 或 RandReward.admin 权限） */
    private boolean isPoolAdmin(Player p) {
        return p != null && (p.isOp() || p.hasPermission("RandReward.admin"));
    }

    /** 奖池设置草稿：名称 / 单抽金额 / 货币类型 必填，lore 可选 */
    private static class PoolDraft {
        String origBox;      // 已有奖池的原键名；新建为 null
        String name = "";    // 奖池名（同时是配置键）
        double cost = -1;    // 单抽金额，-1 表示未设置
        String type = "money";
        String lore = "";
        boolean isNew = true;
    }

    /** 编辑界面会话：整个奖池以内存列表为准，翻页只换渲染，不丢已添加的内容 */
    private static class EditorSession {
        String box;
        Inventory inv;
        List<GiftReward> entries = new ArrayList<>();
        Map<Integer, Integer> slotEntry = new HashMap<>();  // 当前页 槽位 -> entries 下标
        int page = 0;
        int originSize = 0;
        boolean dirty = false;
    }

    /** 管理员右键打开的奖池编辑界面：0~44 分页展示整池，45 加金钱 / 46 加命令 / 48 上一页 / 49 保存 / 50 下一页 / 53 返回 */
    private void openAdminPoolEditor(Player p, String box) {
        if (!isPoolAdmin(p)) {
            p.sendMessage(ChatColor.RED + "✗ 无权限：只有管理员可以编辑奖池");
            return;
        }
        EditorSession s = editorSessions.get(p.getUniqueId());
        if (s == null || !box.equals(s.box)) {
            s = new EditorSession();
            s.box = box;
            s.inv = Bukkit.createInventory(null, 54,
                    ChatColor.DARK_RED + "✦ " + box + " ✦ 奖池编辑");
            List<GiftReward> pool = boxConfig.get(box);
            if (pool != null) s.entries.addAll(pool);
            s.originSize = s.entries.size();
            editorSessions.put(p.getUniqueId(), s);
        }
        p.setMetadata("rg_edit_box", new FixedMetadataValue(this, box));
        renderEditorPage(p, s);
        refreshingInventory = true;
        try {
            p.openInventory(s.inv);
        } finally {
            refreshingInventory = false;
        }
        p.sendMessage(ChatColor.YELLOW + "[RandReward] 编辑奖池 " + box +
                "：格子里是已有奖励（拿走＝删除），48/50 翻页，最后点 49 保存");
    }

    /** 渲染当前页：0~44 放本页条目，45~53 是按钮 */
    private void renderEditorPage(Player p, EditorSession s) {
        Inventory inv = s.inv;
        for (int i = 0; i < 45; i++) inv.setItem(i, null);
        s.slotEntry.clear();

        int totalPages = editorTotalPages(s);
        if (s.page >= totalPages) s.page = totalPages - 1;
        if (s.page < 0) s.page = 0;

        int start = s.page * 45;
        for (int i = 0; i < 45; i++) {
            int idx = start + i;
            if (idx >= s.entries.size()) break;
            inv.setItem(i, buildEditorEntryItem(s.entries.get(idx)));
            s.slotEntry.put(i, idx);
        }

        inv.setItem(45, buildPageInfoItem(s.page, totalPages, s.entries.size(), "条奖励"));
        inv.setItem(46, buildEditorMoneyButton());
        inv.setItem(47, buildEditorCommandButton());
        inv.setItem(48, buildEditorPageButton(s, -1, totalPages));
        inv.setItem(49, buildEditorSaveButton(s, totalPages));
        inv.setItem(50, buildEditorPageButton(s, 1, totalPages));
        inv.setItem(51, buildEditorHint());
        inv.setItem(53, buildBackButton());
    }

    private int editorTotalPages(EditorSession s) {
        return Math.max(1, (s.entries.size() + 44) / 45);
    }

    private void changeEditorPage(Player p, EditorSession s, int delta) {
        int totalPages = editorTotalPages(s);
        int np = s.page + delta;
        if (np < 0 || np >= totalPages) {
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.5f, 0.7f);
            return;
        }
        s.page = np;
        renderEditorPage(p, s);
        p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.8f, 1.2f);
    }

    /** 编辑界面里一条奖励的展示形态：真实图标 + 概率/内容说明 */
    private ItemStack buildEditorEntryItem(GiftReward gr) {
        ItemStack item = buildItem(gr);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            String nm = (gr.name == null || gr.name.isEmpty()) ? item.getType().name() : gr.name;
            if ("item".equals(gr.type) && gr.itemAmount > 1) nm = nm + " ×" + gr.itemAmount;
            meta.setDisplayName(ChatColor.WHITE + "✦ " + nm);
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "▸ 概率: " + fmtPct(gr.chance));
            if ("money".equals(gr.type)) {
                boolean ppts = "points".equals(gr.moneyType);
                lore.add(ChatColor.GOLD + "▸ 金钱奖励: " + fmtMoney(gr.money) + (ppts ? " 点券" : " 金币"));
            } else if ("command".equals(gr.type)) {
                lore.add(ChatColor.AQUA + "▸ 命令奖励: /" + (gr.command == null ? "" : gr.command));
            }
            lore.add(ChatColor.RED + "▸ 左键: 取回物品并删除这条奖励");
            lore.add(ChatColor.RED + "▸ 右键: 直接删除这条奖励");
            lore.add(ChatColor.DARK_GRAY + "▸ 改动点 49 保存才生效");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 翻页按钮：48 上一页 / 50 下一页 */
    private ItemStack buildEditorPageButton(EditorSession s, int delta, int totalPages) {
        boolean enabled = delta < 0 ? s.page > 0 : s.page < totalPages - 1;
        Material mat = enabled ? Material.ARROW : Material.GRAY_DYE;
        ItemStack item = new ItemStack(mat, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            String label = delta < 0 ? "✦ 上一页" : "✦ 下一页";
            meta.setDisplayName((enabled ? ChatColor.GREEN : ChatColor.DARK_GRAY) + label);
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 当前第 " + (s.page + 1) + "/" + totalPages + " 页");
            lore.add(enabled ? ChatColor.GREEN + "▸ 点击翻页，已添加的内容不会丢失"
                    : ChatColor.DARK_GRAY + "▸ 已经到" + (delta < 0 ? "第一页" : "最后一页"));
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildEditorPageInfo(EditorSession s, int totalPages) {
        ItemStack item = new ItemStack(Material.MAP, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + "✦ 第 " + (s.page + 1) + "/" + totalPages + " 页");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 奖池共 " + s.entries.size() + " 条（每页 45 条）");
            lore.add(ChatColor.GRAY + "▸ 本页 " + Math.min(45, Math.max(0, s.entries.size() - s.page * 45)) + " 条");
            lore.add(ChatColor.DARK_GRAY + "▸ 正在编辑: " + s.box);
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildEditorMoneyButton() {
        ItemStack item = new ItemStack(Material.GOLD_INGOT, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "✦ 添加金钱");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 点击进入金钱添加子界面");
            lore.add(ChatColor.GRAY + "▸ 每添加一次＝一条独立金钱奖励");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildEditorCommandButton() {
        ItemStack item = new ItemStack(Material.PAPER, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.AQUA + "✦ 添加命令");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 点击后关闭界面，三步走完才生效");
            lore.add(ChatColor.GRAY + "▸ 第1步：奖励标题（如 vip特权）");
            lore.add(ChatColor.GRAY + "▸ 第2步：lore 说明，可输入 skip 跳过");
            lore.add(ChatColor.GRAY + "▸ 第3步：对应命令，%player% 替换成中奖玩家名");
            lore.add(ChatColor.DARK_GRAY + "▸ 命令奖励统一以纸张显示");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildEditorSaveButton(EditorSession s, int totalPages) {
        ItemStack item = new ItemStack(Material.LIME_CONCRETE, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GREEN + "✦ 保存并写入配置");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "▸ 当前共 " + s.entries.size() + " 条（第 " + (s.page + 1) + "/" + totalPages + " 页）");
            lore.add(ChatColor.YELLOW + "▸ 相比打开时 " + (s.originSize > 0 ? s.originSize + " 条" : "空池")
                    + " → 变化 " + (s.entries.size() - s.originSize) + " 条");
            lore.add(ChatColor.GRAY + "▸ 翻页不会丢数据，点这里才真正写盘");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildEditorHint() {
        ItemStack item = new ItemStack(Material.BOOK, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + "✦ 编辑说明");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 0~44 格是本页奖池，48/50 翻页");
            lore.add(ChatColor.GRAY + "▸ 拿走格子里的奖励＝删除该条");
            lore.add(ChatColor.GRAY + "▸ 把背包物品丢进格子＝新增（Shift 点击也行）");
            lore.add(ChatColor.GRAY + "▸ 新奖励默认概率 10%，保存后自动归一化");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 保存：把会话里的完整奖池重写回 rewardboxes.yml（顺序、删除、新增一并生效） */
    private void saveEditorSession(Player p, EditorSession s) {
        if (!s.dirty) {
            p.sendMessage(ChatColor.YELLOW + "[RandReward] 没有改动：拿走候格里的奖励＝删除，丢入物品＝新增，改动后点 49 保存");
            return;
        }
        rewriteBoxRewards(s.box, s.entries);
        loadBoxConfig();

        s.entries.clear();
        List<GiftReward> pool = boxConfig.get(s.box);
        if (pool != null) s.entries.addAll(pool);
        s.originSize = s.entries.size();
        s.page = 0;
        s.dirty = false;
        renderEditorPage(p, s);
        p.sendMessage(ChatColor.GREEN + "✔ 已写入配置：当前奖池共 " + s.entries.size() + " 条（" + s.box + "）");
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
    }

    /** 用内存列表整体重写 <box>.rewards 段并落盘 */
    private void rewriteBoxRewards(String box, List<GiftReward> entries) {
        if (ymlConfig == null) return;
        org.bukkit.configuration.ConfigurationSection sec = ymlConfig.getConfigurationSection(box);
        if (sec == null) return;
        sec.set("rewards", null);
        org.bukkit.configuration.ConfigurationSection rs = sec.createSection("rewards");

        long stamp = System.currentTimeMillis();
        int i = 0;
        for (GiftReward gr : entries) {
            if (gr == null) continue;
            String key = "gui_" + stamp + "_" + (i++);
            org.bukkit.configuration.ConfigurationSection n = rs.createSection(key);
            String type = gr.type == null ? "item" : gr.type;
            n.set("type", type);
            n.set("name", gr.name);
            n.set("chance", gr.chance);
            if ("item".equals(type)) {
                n.set("itemId", gr.itemId);
                n.set("itemAmount", gr.itemAmount);
                if (gr.nbt != null && !gr.nbt.isEmpty()) n.set("nbt", gr.nbt);
                if (gr.rarity != null && !gr.rarity.isEmpty()) n.set("rarity", gr.rarity);
            } else if ("money".equals(type)) {
                n.set("money", gr.money);
                n.set("moneyType", (gr.moneyType == null || gr.moneyType.isEmpty()) ? "money" : gr.moneyType);
            } else if ("command".equals(type)) {
                n.set("command", gr.command);
                n.set("itemId", "");
                if (gr.lore != null && !gr.lore.isEmpty()) {
                    List<String> loreLines = new ArrayList<>();
                    for (String line : gr.lore.split("\\|")) {
                        if (line != null && !line.trim().isEmpty()) loreLines.add(line.trim());
                    }
                    if (!loreLines.isEmpty()) n.set("lore", loreLines);
                }
            }
        }
        saveYamlConfig();
    }

    /** 金钱添加子界面：按钮控制金额，中间 13 号切换货币类型，确认后作为一条独立金钱奖励进入待保存列表 */
    private void openMoneyAddGUI(Player p, String box, double amount) {
        if (!isPoolAdmin(p)) return;
        if (amount < 1) amount = 1;
        String type = p.hasMetadata("rg_money_type")
                ? p.getMetadata("rg_money_type").get(0).asString() : "money";
        if (!"points".equals(type)) type = "money";

        Inventory inv = Bukkit.createInventory(null, 27,
                ChatColor.GOLD + "✦ " + box + " ✦ 添加金钱");
        inv.setItem(4, buildMoneyAmountItem(amount, type));
        // 减：9(-10000) 10(-1000) 11(-100) 12(-1)，左移两格与右侧完全镜像对称
        inv.setItem(9, buildMoneyStepItem(-10000));
        inv.setItem(10, buildMoneyStepItem(-1000));
        inv.setItem(11, buildMoneyStepItem(-100));
        inv.setItem(12, buildMoneyStepItem(-1));
        // 中间 13：切换货币类型（金币 / 点券）
        inv.setItem(13, buildMoneyTypeItem(type));
        // 加：14(+1) 15(+100) 16(+1000) 17(+10000)
        inv.setItem(14, buildMoneyStepItem(1));
        inv.setItem(15, buildMoneyStepItem(100));
        inv.setItem(16, buildMoneyStepItem(1000));
        inv.setItem(17, buildMoneyStepItem(10000));
        inv.setItem(22, buildMoneyConfirmItem(amount, type));
        inv.setItem(26, buildReturnToEditorItem());

        p.setMetadata("rg_money_amount", new FixedMetadataValue(this, amount));
        p.setMetadata("rg_money_type", new FixedMetadataValue(this, type));
        refreshingInventory = true;
        try {
            p.openInventory(inv);
        } finally {
            refreshingInventory = false;
        }
    }

    /** 13 号货币切换按钮：固定用时钟图标，不与上方金额展示物品重复 */
    private ItemStack buildMoneyTypeItem(String type) {
        boolean points = "points".equals(type);
        ItemStack item = new ItemStack(Material.CLOCK, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.AQUA + "✦ 切换货币类型");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 当前: " + ChatColor.WHITE + (points ? "点券" : "金币"));
            lore.add(ChatColor.GRAY + "▸ 点击切换 金币 / 点券");
            lore.add(ChatColor.GRAY + "▸ 只影响本条奖励的发放币种");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildMoneyAmountItem(double amount, String type) {
        boolean points = "points".equals(type);
        ItemStack item = new ItemStack(points ? Material.EMERALD : Material.GOLD_INGOT, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GOLD + "✦ 当前金额: " + fmtMoney(amount)
                    + (points ? " 点券" : " 金币"));
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 用下面按钮加减金额");
            lore.add(ChatColor.GRAY + "▸ 每次确认＝一条独立金钱奖励");
            lore.add(ChatColor.GRAY + "▸ 中间按钮切换 金币 / 点券");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildMoneyStepItem(int delta) {
        ItemStack item = new ItemStack(delta > 0 ? Material.EMERALD : Material.REDSTONE, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName((delta > 0 ? ChatColor.GREEN : ChatColor.RED) + (delta > 0 ? "+" : "") + delta);
            meta.setLore(Collections.singletonList(ChatColor.GRAY + "▸ 点击调整金额"));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildMoneyConfirmItem(double amount, String type) {
        boolean points = "points".equals(type);
        ItemStack item = new ItemStack(Material.LIME_CONCRETE, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GREEN + "✦ 确认添加 " + fmtMoney(amount)
                    + (points ? " 点券" : " 金币"));
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 加入待保存列表后回到编辑界面");
            lore.add(ChatColor.GRAY + "▸ 可重复添加多条不同金额");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildReturnToEditorItem() {
        ItemStack item = new ItemStack(Material.COMPASS, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + "✦ 返回奖池编辑");
            meta.setLore(Collections.singletonList(ChatColor.GRAY + "▸ 不添加，直接回编辑界面"));
            item.setItemMeta(meta);
        }
        return item;
    }

    private String fmtMoney(double amount) {
        if (amount == Math.floor(amount)) return String.valueOf((long) amount);
        return String.valueOf(amount);
    }

    private void addPendingMoneyReward(Player p, String box, double amount, String type) {
        boolean points = "points".equals(type);
        GiftReward gr = new GiftReward();
        gr.type = "money";
        gr.moneyType = points ? "points" : "money";
        gr.money = amount;
        gr.name = (points ? "点券 " : "金币 ") + fmtMoney(amount);
        gr.chance = 0.10;
        gr.box = box;
        EditorSession s = editorSessions.get(p.getUniqueId());
        if (s != null && box.equals(s.box)) {
            s.entries.add(gr);
            s.dirty = true;
            s.page = (s.entries.size() - 1) / 45;   // 跳到新增的那一页
        } else {
            pendingPoolAdds.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>()).add(gr);
        }
        p.sendMessage(ChatColor.GREEN + "✔ 已加入奖池（内存）：金钱奖励 "
                + (points ? "点券 " : "金币 ") + fmtMoney(amount) + "（独立一条），点 49 保存生效");
        openAdminPoolEditor(p, box);
    }

    /** 点「添加命令」：关界面，聊天框依次填 标题 → lore（可选）→ 命令，全部走完才真正加入 */
    private void requestCommandInput(Player p, String box) {
        if (!isPoolAdmin(p)) return;
        pendingCommandBox.put(p.getUniqueId(), box);
        pendingCommandStage.put(p.getUniqueId(), "title");
        pendingCommandTitle.remove(p.getUniqueId());
        p.closeInventory();
        p.sendMessage(ChatColor.GOLD + "━━━ 添加命令奖励（第 1/3 步）━━━");
        p.sendMessage(ChatColor.YELLOW + "[RandReward] 请输入这条命令奖励的标题名称，例如：" + ChatColor.AQUA + "vip特权");
        p.sendMessage(ChatColor.GRAY + "输入 " + ChatColor.WHITE + "cancel" + ChatColor.GRAY + " 随时取消（中途取消不计入奖励）");
    }

    @EventHandler
    public void onAdminCommandChat(AsyncPlayerChatEvent e) {
        Player p = e.getPlayer();
        String box = pendingCommandBox.get(p.getUniqueId());
        if (box == null) return;
        e.setCancelled(true);

        String raw = e.getMessage() == null ? "" : e.getMessage().trim();
        String stage = pendingCommandStage.getOrDefault(p.getUniqueId(), "title");

        if (raw.isEmpty() || raw.equalsIgnoreCase("cancel")) {
            clearCommandInput(p);
            p.sendMessage(ChatColor.RED + "✗ 已取消添加命令奖励（本次未加入任何内容）");
            Bukkit.getScheduler().runTask(this, () -> openAdminPoolEditor(p, box));
            return;
        }

        // 第 1 步：标题
        if ("title".equals(stage)) {
            if (raw.length() > 32) raw = raw.substring(0, 32);
            pendingCommandTitle.put(p.getUniqueId(), raw);
            pendingCommandStage.put(p.getUniqueId(), "lore");
            p.sendMessage(ChatColor.GOLD + "━━━ 添加命令奖励（第 2/3 步，可选）━━━");
            p.sendMessage(ChatColor.GREEN + "✔ 标题已记录：" + ChatColor.WHITE + raw);
            p.sendMessage(ChatColor.YELLOW + "[RandReward] 请输入这条奖励的 lore 说明（多行用 | 分隔）");
            p.sendMessage(ChatColor.GRAY + "不需要 lore 就输入 " + ChatColor.WHITE + "skip" + ChatColor.GRAY + " 直接进入下一步");
            return;
        }

        // 第 2 步：lore（可选）
        if ("lore".equals(stage)) {
            String lore = "";
            if (!(raw.equalsIgnoreCase("skip") || raw.equals("跳过") || raw.equals("-"))) {
                if (raw.length() > 96) raw = raw.substring(0, 96);
                lore = raw;
            }
            pendingCommandLore.put(p.getUniqueId(), lore);
            pendingCommandStage.put(p.getUniqueId(), "cmd");
            p.sendMessage(ChatColor.GOLD + "━━━ 添加命令奖励（第 3/3 步）━━━");
            p.sendMessage(ChatColor.GREEN + "✔ lore " + (lore.isEmpty() ? "已跳过（不设置）" : "已记录：" + ChatColor.WHITE + lore.replace("|", " / ")));
            p.sendMessage(ChatColor.YELLOW + "[RandReward] 请输入这条奖励对应的命令（不用带 /，%player% 会替换成中奖玩家）");
            return;
        }

        // 第 3 步：命令本体，三步都走完才真正加入
        String cmd = raw.startsWith("/") ? raw.substring(1) : raw;
        String title = pendingCommandTitle.getOrDefault(p.getUniqueId(), cmd);
        String lore = pendingCommandLore.getOrDefault(p.getUniqueId(), "");
        clearCommandInput(p);

        GiftReward gr = new GiftReward();
        gr.type = "command";
        gr.command = cmd;
        gr.name = title;
        gr.lore = lore == null ? "" : lore;
        gr.itemId = "";   // 命令奖励展示为纸张
        gr.chance = 0.10;
        gr.box = box;

        Bukkit.getScheduler().runTask(this, () -> {
            EditorSession s = editorSessions.get(p.getUniqueId());
            if (s != null && box.equals(s.box)) {
                s.entries.add(gr);
                s.dirty = true;
                s.page = (s.entries.size() - 1) / 45;
            } else {
                pendingPoolAdds.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>()).add(gr);
            }
            p.sendMessage(ChatColor.GREEN + "✔ 已加入奖池（内存）：命令奖励 " + ChatColor.WHITE + title
                    + (lore.isEmpty() ? "" : ChatColor.GRAY + "（lore " + lore.split("\\|").length + " 行）")
                    + ChatColor.GRAY + "，点 49 保存生效");
            openAdminPoolEditor(p, box);
        });
    }

    /** 中途退出（下线）视为放弃：命令奖励没走完三步就不计入，编辑会话也一并清掉 */
    @EventHandler
    public void onAdminEditQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        clearCommandInput(p);
        editorSessions.remove(p.getUniqueId());
        poolDrafts.remove(p.getUniqueId());
        pendingPoolField.remove(p.getUniqueId());
    }

    /** 清空命令奖励的三步输入状态 */
    private void clearCommandInput(Player p) {
        pendingCommandBox.remove(p.getUniqueId());
        pendingCommandStage.remove(p.getUniqueId());
        pendingCommandTitle.remove(p.getUniqueId());
        pendingCommandLore.remove(p.getUniqueId());
    }

    /** 把背包物品转成奖池奖励条目（保留附魔/NBT 全部数据） */
    private GiftReward rewardFromItemStack(ItemStack stack) {
        if (stack == null || stack.getType() == Material.AIR || stack.getAmount() <= 0) return null;
        GiftReward gr = new GiftReward();
        gr.type = "item";
        gr.itemId = stack.getType().name();
        gr.itemAmount = stack.getAmount();
        gr.nbt = encodeItemStack(stack);
        ItemMeta meta = stack.getItemMeta();
        String name = (meta != null && meta.hasDisplayName())
                ? ChatColor.stripColor(meta.getDisplayName()) : stack.getType().name();
        if (name == null || name.isEmpty()) name = stack.getType().name();
        gr.name = name;
        gr.chance = 0.10;
        return gr;
    }

    /** 追加到 rewardboxes.yml 的 <box>.rewards 下并落盘 */
    private void appendRewardsToConfig(String box, List<GiftReward> rewards) {
        if (ymlConfig == null) return;
        org.bukkit.configuration.ConfigurationSection sec = ymlConfig.getConfigurationSection(box);
        if (sec == null) return;
        org.bukkit.configuration.ConfigurationSection rewardsSec = sec.getConfigurationSection("rewards");
        if (rewardsSec == null) rewardsSec = sec.createSection("rewards");

        long stamp = System.currentTimeMillis();
        int i = 0;
        for (GiftReward gr : rewards) {
            String key = "gui_" + stamp + "_" + (i++);
            org.bukkit.configuration.ConfigurationSection rs = rewardsSec.createSection(key);
            rs.set("type", gr.type);
            rs.set("name", gr.name);
            rs.set("chance", gr.chance);
            if ("item".equals(gr.type)) {
                rs.set("itemId", gr.itemId);
                rs.set("itemAmount", gr.itemAmount);
                if (gr.nbt != null && !gr.nbt.isEmpty()) rs.set("nbt", gr.nbt);
            } else if ("money".equals(gr.type)) {
                rs.set("money", gr.money);
                rs.set("moneyType", (gr.moneyType == null || gr.moneyType.isEmpty()) ? "money" : gr.moneyType);
            } else if ("command".equals(gr.type)) {
                rs.set("command", gr.command);
                rs.set("itemId", "");
                if (gr.lore != null && !gr.lore.isEmpty()) {
                    List<String> loreLines = new ArrayList<>();
                    for (String line : gr.lore.split("\\|")) {
                        if (line != null && !line.trim().isEmpty()) loreLines.add(line.trim());
                    }
                    if (!loreLines.isEmpty()) rs.set("lore", loreLines);
                }
            }
        }
        saveYamlConfig();
    }

    /** 结算页 47 号「继续抽」：重新洗一轮奖池并直接开抽 */
    private void restartTenDraw(Player p, String box) {
        List<GiftReward> pool = boxConfig.get(box);
        if (pool == null || pool.isEmpty()) {
            p.sendMessage(ChatColor.RED + "奖池为空，无法抽奖！");
            return;
        }
        if (runningTenDraws.containsKey(p.getUniqueId())) {
            p.sendMessage(ChatColor.RED + "正在十连抽奖中，请稍后！");
            return;
        }
        int pity = getPlayerDraws(p.getUniqueId(), box);
        List<GiftReward> rewards = new ArrayList<>(10);
        int[] pities = new int[10];
        int cur = pity;
        for (int t = 0; t < 10; t++) {
            pities[t] = cur;
            if (cur >= 79) { rewards.add(getBestReward(pool)); cur = 0; }
            else { rewards.add(drawRandom(pool)); cur++; }
        }

        double costAll = boxCostAmount.getOrDefault(box, 10.0) * 10;
        String eco = boxCostType.getOrDefault(box, "money");
        TenDrawTask task = new TenDrawTask(p, box, pool, p.getOpenInventory().getTopInventory(),
                costAll, eco, rewards, pities);
        task.setFinishTask(() -> {
            runningTenDraws.remove(p.getUniqueId());
            multiDrawLock.remove(p.getUniqueId());
        });
        runningTenDraws.put(p.getUniqueId(), task);
        startTenFromPrep(p, box, task);
    }

    /** 奖池展示卡：真实物品/图标 + 名称 + 概率 */
    private ItemStack buildPoolCard(GiftReward r) {
        ItemStack it = buildItem(r);
        if (r == null) return it;
        ItemMeta im = it.getItemMeta();
        if (im != null) {
            im.setDisplayName(ChatColor.AQUA + "✦ " + ChatColor.stripColor(r.display()));
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "▸ 概率: " + fmtPct(r.chance));
            im.setLore(lore);
            it.setItemMeta(im);
        }
        return it;
    }

    /** 奖池位不足 45 条时的空底 */
    private ItemStack buildEmptyPane() {
        ItemStack glass = new ItemStack(Material.GRAY_STAINED_GLASS_PANE, 1);
        ItemMeta meta = glass.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(" ");
            glass.setItemMeta(meta);
        }
        return glass;
    }

    /** 「进入单抽 / 进入多抽」按钮：小箱子 / 大箱子 */
    private ItemStack buildEnterButton(Player p, String box, boolean ten) {
        double cost = boxCostAmount.getOrDefault(box, 10.0) * (ten ? 10 : 1);
        String eco = boxCostType.getOrDefault(box, "money");
        String ecoName = eco.equals("money") ? "金币" : eco.equals("points") ? "点券" : eco;

        ItemStack item = new ItemStack(ten ? Material.ENDER_CHEST : Material.CHEST, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName((ten ? ChatColor.LIGHT_PURPLE : ChatColor.GOLD) + "✦ 进入" + (ten ? "多抽" : "单抽"));
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "▸ 消耗: " + cost + " " + ecoName);
            lore.add(ChatColor.GRAY + "▸ 点击直接打开" + (ten ? "十连抽" : "单抽") + "子界面");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }
    /** 轮播行上下边框用的玻璃：中奖列金色，其余灰色 */
    private ItemStack buildFrameGlass(boolean centerColumn) {
        ItemStack glass = new ItemStack(centerColumn ? Material.YELLOW_STAINED_GLASS_PANE
                : Material.GRAY_STAINED_GLASS_PANE, 1);
        ItemMeta meta = glass.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(centerColumn ? ChatColor.GOLD + "中奖列" : " ");
            glass.setItemMeta(meta);
        }
        return glass;
    }
    /** 抽奖界面初始铺 CSGO 卷轴行（9 格预览）+ 顶部保底信息 */
    private void fillCsgoStage(Player p, String box, List<GiftReward> rewards, Inventory inv) {
        int drawTimes = getPlayerDraws(p.getUniqueId(), box);
        if (rewards != null && !rewards.isEmpty()) {
            int n = rewards.size();
            int offset = drawTimes % n;
            for (int i = 0; i < 9; i++) {
                GiftReward r = rewards.get((offset + i) % n);
                ItemStack it = buildItem(r);
                ItemMeta im = it.getItemMeta();
                if (im != null) {
                    String text = r == null ? "？" : ChatColor.stripColor(r.display());
                    if (i == 4) {
                        im.setDisplayName(ChatColor.GOLD + "➤➤ " + text + ChatColor.GOLD + " ➤➤");
                        im.setLore(Collections.singletonList(ChatColor.YELLOW + "◀ 中奖位置 ▶"));
                    } else {
                        im.setDisplayName(ChatColor.GRAY + "■ " + text);
                    }
                    it.setItemMeta(im);
                }
                inv.setItem(18 + i, it);
            }
        }
        inv.setItem(DRAW_INFO_SLOT, buildDrawStatsItem(p, box));
    }

    /** 「开始抽奖」按钮：放在子界面 49 号，点了才真正扣费开抽 */
    private ItemStack buildStartDrawItem(String box, int times) {
        double cost = boxCostAmount.getOrDefault(box, 10.0) * times;
        String eco = boxCostType.getOrDefault(box, "money");
        String ecoName = eco.equals("money") ? "金币" : eco.equals("points") ? "点券" : eco;

        ItemStack item = new ItemStack(Material.LIME_CONCRETE, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.GREEN + "✦ 开始抽奖");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "▸ 本次消耗: " + cost + " " + ecoName);
            lore.add(ChatColor.GRAY + "▸ 当前模式: " + (times == 10 ? "十连抽" : "单抽"));
            lore.add(ChatColor.GREEN + "▸ 点击开始抽奖");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 单抽子界面（准备页）：只铺卷轴预览，不扣费不开抽 */
    private void openSinglePrep(Player p, String box, List<GiftReward> pool) {
        if (runningSingleDraws.containsKey(p.getUniqueId())) {
            p.sendMessage(ChatColor.RED + "正在抽奖中，请稍后！");
            return;
        }

        Inventory child = Bukkit.createInventory(null, 54,
                ChatColor.AQUA + "✦ " + box + " ✦ 单抽动画");
        for (int slot = 9; slot <= 17; slot++) child.setItem(slot, buildFrameGlass(slot == 13));
        for (int slot = 27; slot <= 35; slot++) child.setItem(slot, buildFrameGlass(slot == 31));
        fillCsgoStage(p, box, pool, child);
        child.setItem(ANIM_TOGGLE_SLOT,
                buildAnimToggleButton(playerAnimPrefs.getOrDefault(p.getUniqueId(), true)));
        child.setItem(DRAW_COUNTER_SLOT, buildStartDrawItem(box, 1));
        setSkipButtonAvailable(child, false);
        child.setItem(BACK_BTN_SLOT, buildReturnToPoolButton());

        refreshingInventory = true;
        try {
            p.openInventory(child);
        } finally {
            refreshingInventory = false;
        }
        p.setMetadata("rg_gift_box", new FixedMetadataValue(this, box));
    }

    /** 单抽子界面点「开始抽奖」：此时才扣费、才开跑动画 */
    private void startSingleFromPrep(Player p, String box, Inventory child) {
        List<GiftReward> pool = boxConfig.get(box);
        if (pool == null || pool.isEmpty()) {
            p.sendMessage(ChatColor.RED + "奖池为空，无法抽奖！");
            return;
        }
        if (runningSingleDraws.containsKey(p.getUniqueId())) {
            p.sendMessage(ChatColor.RED + "正在抽奖中，请稍后！");
            return;
        }

        double cost = boxCostAmount.getOrDefault(box, 10.0);
        String eco = boxCostType.getOrDefault(box, "money");
        int pity = getPlayerDraws(p.getUniqueId(), box);

        if (!consumeEco(p, cost, eco)) return;

        boolean useAnim = playerAnimPrefs.getOrDefault(p.getUniqueId(), true);

        // 无动画模式：直接开奖并发奖，然后回奖池界面
        if (!useAnim) {
            GiftReward reward = (pity >= 79) ? getBestReward(pool) : drawRandom(pool);
            if (pity >= 79) setPlayerDraws(p.getUniqueId(), box, 0);
            else setPlayerDraws(p.getUniqueId(), box, pity + 1);

            giveRewardSilent(p, reward, box);
            saveRewardBoxData();
            saveHistory(p.getUniqueId(), p.getName(), box, reward, boxCostAmount.get(box));
            savePityData();

            p.sendMessage(ChatColor.GREEN + "你抽中了:" + (reward == null ? "[NULL]" : reward.display()));
            openGiftView(p, box, pool);
            return;
        }

        GiftReward reward = (pity >= 79) ? getBestReward(pool) : drawRandom(pool);
        // 开抽后 49 号变成「正在抽奖」，动画中点它不会打断；52 才是跳过口，53 返回按钮先隐藏
        child.setItem(DRAW_COUNTER_SLOT, buildDrawingItem());
        child.setItem(BACK_BTN_SLOT, new ItemStack(Material.AIR));
        CSGODrawAnimator animator = new CSGODrawAnimator(p, box, pool, child, cost, eco, pity, reward);
        animator.setOnFinish(() -> {
            runningSingleDraws.remove(p.getUniqueId());
            setSkipButtonAvailable(child, false);
        });
        animator.start();

        p.sendMessage(ChatColor.GRAY + "[CSGO动画] 开始CSGO风格抽奖动画");
    }

    /** 十连子界面（准备页）：洗好 10 张结果、打开牌桌，但不扣费不开抽 */
    private void openTenPrep(Player p, String box, List<GiftReward> pool, Inventory parentInv) {
        if (runningTenDraws.containsKey(p.getUniqueId())) {
            p.sendMessage(ChatColor.RED + "正在十连抽奖中，请稍后！");
            return;
        }
        if (pool == null || pool.isEmpty()) {
            p.sendMessage(ChatColor.RED + "奖池为空，无法抽奖！");
            return;
        }

        double costAll = boxCostAmount.getOrDefault(box, 10.0) * 10;
        String eco = boxCostType.getOrDefault(box, "money");
        int pity = getPlayerDraws(p.getUniqueId(), box);

        List<GiftReward> rewards = new ArrayList<>(10);
        int[] drawPityArr = new int[10];
        int curPity = pity;
        for (int t = 0; t < 10; t++) {
            drawPityArr[t] = curPity;
            if (curPity >= 79) { rewards.add(getBestReward(pool)); curPity = 0; }
            else { rewards.add(drawRandom(pool)); curPity++; }
        }

        TenDrawTask task = new TenDrawTask(p, box, pool, parentInv, costAll, eco, rewards, drawPityArr);
        task.setFinishTask(() -> {
            runningTenDraws.remove(p.getUniqueId());
            multiDrawLock.remove(p.getUniqueId());
        });
        // 先打开准备页再登记任务：打开界面时父界面的 close 事件才不会再把它删掉
        task.prepare();
        runningTenDraws.put(p.getUniqueId(), task);
        p.setMetadata("rg_gift_box", new FixedMetadataValue(this, box));
    }

    /** 十连子界面点「开始抽奖」：此时才扣费、才开跑翻牌 */
    private void startTenFromPrep(Player p, String box, TenDrawTask task) {
        synchronized (multiDrawLock) {
            if (multiDrawLock.contains(p.getUniqueId())) {
                p.sendMessage(ChatColor.RED + "本次十连动画尚未结束,请稍后!");
                return;
            }
            multiDrawLock.add(p.getUniqueId());
        }

        double costAll = boxCostAmount.getOrDefault(box, 10.0) * 10;
        String eco = boxCostType.getOrDefault(box, "money");

        if (!consumeEco(p, costAll, eco)) {
            multiDrawLock.remove(p.getUniqueId());
            runningTenDraws.remove(p.getUniqueId());
            return;
        }

        boolean useAnim = playerAnimPrefs.getOrDefault(p.getUniqueId(), true);

        // 无动画模式：直接把 10 张结果全部发掉，然后回奖池界面
        if (!useAnim) {
            runningTenDraws.remove(p.getUniqueId());
            multiDrawLock.remove(p.getUniqueId());

            List<GiftReward> pool = boxConfig.get(box);
            int pity = getPlayerDraws(p.getUniqueId(), box);
            int curPity = pity;
            for (int t = 0; t < 10; t++) {
                GiftReward reward = (curPity >= 79) ? getBestReward(pool) : drawRandom(pool);
                if (curPity >= 79) { setPlayerDraws(p.getUniqueId(), box, 0); curPity = 0; }
                else { setPlayerDraws(p.getUniqueId(), box, curPity + 1); curPity++; }

                giveRewardSilent(p, reward, box);
                saveHistory(p.getUniqueId(), p.getName(), box, reward, boxCostAmount.get(box));
                p.sendMessage(ChatColor.GREEN + "第" + (t + 1) + "抽获得: "
                        + (reward == null ? "[NULL]" : reward.display()));
            }
            saveRewardBoxData();
            savePityData();
            p.sendMessage(ChatColor.GREEN + "十连开奖完成！所有奖励已存入奖励箱，使用 /Randreward box 查看领取！");
            openGiftView(p, box, pool);
            return;
        }

        task.start();
    }

    /** 「抽奖统计」：奖励池、次数与保底 */
    private ItemStack buildDrawStatsItem(Player p, String box) {
        int drawTimes = getPlayerDraws(p.getUniqueId(), box);
        int prog = drawTimes % 80;
        int left = 80 - prog;

        ItemStack info = new ItemStack(Material.PAPER, 1);
        ItemMeta meta = info.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.LIGHT_PURPLE + "✦ 抽奖统计");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 奖励池: " + box);
            lore.add(ChatColor.YELLOW + "▸ 已抽次数: " + drawTimes + " 次");
            lore.add(ChatColor.GOLD + "▸ 保底进度: " + prog + "/80");
            lore.add(ChatColor.GRAY + "▸ 距离保底: " + left + " 次");
            meta.setLore(lore);
            info.setItemMeta(meta);
        }
        return info;
    }

    /** 子界面用：返回奖池界面（父界面） */
    private ItemStack buildReturnToPoolButton() {
        ItemStack item = new ItemStack(Material.COMPASS, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + "✦ 返回奖池界面");
            meta.setLore(Collections.singletonList(ChatColor.GRAY + "▸ 回到奖池物品展示界面"));
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 「关闭界面」按钮：主界面最后一格（53），点击直接关掉 GUI */
    private ItemStack buildCloseButton() {
        ItemStack item = new ItemStack(Material.BARRIER, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.RED + "✖ 关闭界面");
            meta.setLore(Collections.singletonList(ChatColor.GRAY + "▸ 点击直接关闭抽奖界面"));
            item.setItemMeta(meta);
        }
        return item;
    }

    /** 「返回礼包中心」按钮 */
    private ItemStack buildBackButton() {
        ItemStack item = new ItemStack(Material.ARROW, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + "✦ 返回礼包中心");
            meta.setLore(Collections.singletonList(ChatColor.GRAY + "▸ 回到礼包选择界面"));
            item.setItemMeta(meta);
        }
        return item;
    }

    // 动画开关按钮
    private ItemStack buildAnimToggleButton(boolean anim) {
        Material mat = anim ? Material.REDSTONE_TORCH : Material.LEVER;
        ItemStack item = new ItemStack(mat, 1);
        ItemMeta meta = item.getItemMeta();
        if(meta != null) {
            meta.setDisplayName(ChatColor.AQUA + "✦ 动画模式切换");
            List<String> lore = new ArrayList<>();
            lore.add(anim ? ChatColor.GREEN + "▸ 当前: 有动画模式" : ChatColor.YELLOW + "▸ 当前: 无动画模式");
            lore.add(anim ? ChatColor.GRAY + "▸ 炫酷展示效果" : ChatColor.GRAY + "▸ 极速开奖体验");
            lore.add(ChatColor.GRAY + "▸ 点击切换模式");
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }
    private ItemStack buildItemDisplay(GiftReward gr) {
        if(gr==null) return new ItemStack(Material.BARRIER, 1);
        ItemStack it;
        if (gr.template != null) {
            it = gr.template.clone();
        } else if ("item".equals(gr.type)) {
            Material mat = Material.matchMaterial(gr.itemId);
            it = new ItemStack(mat==null?Material.STONE:mat, gr.itemAmount);
        } else if("money".equals(gr.type)) {
            it = new ItemStack("points".equals(gr.moneyType) ? Material.EMERALD : Material.GOLD_INGOT,1);
        } else if("command".equals(gr.type)){
            // 命令类奖励可选 itemId 作为图标展示（如附魔剑），未配置则回退纸片
            Material cMat = (gr.itemId == null || gr.itemId.isEmpty()) ? null : Material.matchMaterial(gr.itemId);
            it = new ItemStack(cMat == null ? Material.PAPER : cMat, 1);
        } else {
            it = new ItemStack(Material.BARRIER,1);
        }
        ItemMeta im = it.getItemMeta();
        if(im != null) {
            im.setDisplayName(ChatColor.AQUA + "✦ " + gr.display());
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "▸ 概率: " + fmtPct(gr.chance));
            lore.add(ChatColor.GRAY + "▸ 奖池预览物品");
            im.setLore(lore);
            it.setItemMeta(im);
        }
        return it;
    }

    private void openRewardBoxGUI(Player p, int page) {
        List<GiftBoxItem> boxItems = playerRewardBoxes.getOrDefault(p.getUniqueId(), new ArrayList<>());
        int total = boxItems.size();
        int pageSize = REWARD_BOX_PAGE_SIZE;
        int totalPages = Math.max(1, (total + pageSize - 1) / pageSize);
        if(page < 1) page = 1;
        if(page > totalPages) page = totalPages;

        Inventory inv = Bukkit.createInventory(null, REWARD_BOX_GUI_SIZE,
                ChatColor.YELLOW + "✦ 奖励箱 ✦ 第" + page + "/" + totalPages + "页");

        int start = (page - 1) * pageSize;
        for(int i = 0; i < pageSize; i++) {
            int idx = start + i;
            if(idx >= boxItems.size()) break;
            GiftBoxItem gi = boxItems.get(idx);
            ItemStack is = buildRewardBoxItem(gi);
            inv.setItem(i, is);
        }

        // 分页按钮
        ItemStack prevBtn = new ItemStack(Material.ARROW, 1);
        ItemMeta imPrev = prevBtn.getItemMeta();
        if(imPrev != null){
            imPrev.setDisplayName(ChatColor.GREEN + "✦ 上一页");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 切换到第 " + (page-1) + " 页");
            imPrev.setLore(lore);
            prevBtn.setItemMeta(imPrev);
        }
        inv.setItem(48, prevBtn);

        ItemStack nextBtn = new ItemStack(Material.ARROW, 1);
        ItemMeta imNext = nextBtn.getItemMeta();
        if(imNext != null){
            imNext.setDisplayName(ChatColor.GREEN + "✦ 下一页");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 切换到第 " + (page+1) + " 页");
            imNext.setLore(lore);
            nextBtn.setItemMeta(imNext);
        }
        inv.setItem(50, nextBtn);
        inv.setItem(45, buildPageInfoItem(page - 1, totalPages, boxItems.size(), "条奖励"));

        // 添加一键领取全部按钮
        ItemStack claimAllBtn = new ItemStack(Material.CHEST, 1);
        ItemMeta claimMeta = claimAllBtn.getItemMeta();
        if(claimMeta != null){
            claimMeta.setDisplayName(ChatColor.GOLD + "✦ 一键领取");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GREEN + "▸ 点击领取本页所有奖励");
            lore.add(ChatColor.GRAY + "▸ 右键查看奖励统计");
            lore.add(ChatColor.YELLOW + "▸ 当前页奖励数: " + Math.min(boxItems.size() - start, pageSize));
            claimMeta.setLore(lore);
            claimAllBtn.setItemMeta(claimMeta);
        }
        inv.setItem(49, claimAllBtn); // 中间位置

        // 返回抽奖中心：统一放最后一格 53
        ItemStack backBtn = new ItemStack(Material.COMPASS, 1);
        ItemMeta backMeta = backBtn.getItemMeta();
        if (backMeta != null) {
            backMeta.setDisplayName(ChatColor.YELLOW + "✦ 返回抽奖中心");
            backMeta.setLore(Collections.singletonList(ChatColor.GRAY + "▸ 回到主界面选奖池"));
            backBtn.setItemMeta(backMeta);
        }
        inv.setItem(53, backBtn);

        p.openInventory(inv);
        p.setMetadata("rg_reward_box_page", new FixedMetadataValue(this, page));
    }

    private ItemStack buildRewardBoxItem(GiftBoxItem gi) {
        ItemStack realNbt = (gi.nbt != null && !gi.nbt.isEmpty()) ? decodeItemStack(gi.nbt) : null;
        ItemStack it;
        if (realNbt != null) {
            it = realNbt.clone();
            it.setAmount(1); // 图标固定 1 个，真实数量在 Lore 里
        } else if ("item".equals(gi.type)) {
            Material mat = Material.matchMaterial(gi.itemId);
            it = new ItemStack(mat == null ? Material.STONE : mat, 1); // 数量固定为1，用Lore显示实际数量
        } else if("money".equals(gi.type)) {
            it = new ItemStack("points".equals(gi.moneyType) ? Material.EMERALD : Material.GOLD_INGOT, 1);
        } else if("command".equals(gi.type)){
            it = new ItemStack(Material.PAPER,1);
        } else {
            it = new ItemStack(Material.BARRIER,1);
        }

        ItemMeta im = it.getItemMeta();
        if(im != null){
            if (realNbt == null) {
                im.setDisplayName(ChatColor.AQUA + "✦ " +
                        (gi.stackCount > 1 ? ChatColor.GOLD + "[" + gi.stackCount + "次] " : "") +
                        gi.display().replace(ChatColor.GOLD + " [×" + gi.stackCount + "]", ""));
            }

            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 左键: 领取1次");
            if (gi.stackCount > 1) {
                lore.add(ChatColor.GREEN + "▸ 右键: 领取全部 (" + gi.stackCount + "次)");
            }
            lore.add(ChatColor.DARK_GRAY + "▸ 类型: " + gi.type);
            if(gi.sourceBox != null)
                lore.add(ChatColor.DARK_GRAY + "▸ 来源: " + gi.sourceBox);

            im.setLore(lore);
            it.setItemMeta(im);
        }
        return it;
    }

    private void claimReward(Player p, GiftBoxItem gi, int count, int itemIndex, int page) {
        List<GiftBoxItem> boxItems = playerRewardBoxes.getOrDefault(p.getUniqueId(), new ArrayList<>());

        if (count > gi.stackCount) {
            count = gi.stackCount; // 确保不超过实际数量
        }

        boolean success = true;
        for (int i = 0; i < count; i++) {
            if (!giveRewardBoxPrize(p, gi)) {
                success = false;
                break;
            }
        }

        if (success) {
            if (count >= gi.stackCount) {
                // 领取全部，移除该项
                boxItems.remove(itemIndex);
                p.sendMessage(ChatColor.GREEN + "成功领取奖励 " + gi.display() + " (全部" + count + "次)");
            } else {
                // 领取部分，减少堆叠数量
                gi.stackCount -= count;
                p.sendMessage(ChatColor.GREEN + "成功领取奖励 " + gi.display() + " (" + count + "次)");
            }

            saveRewardBoxData();
            openRewardBoxGUI(p, page); // 刷新界面
        } else {
            p.sendMessage(ChatColor.RED + "奖励发放失败！");
        }
    }

    /**
     * 一键领取本页所有奖励
     */
    private void claimAllRewardsInPage(Player p, int page) {
        List<GiftBoxItem> boxItems = playerRewardBoxes.getOrDefault(p.getUniqueId(), new ArrayList<>());
        int pageSize = REWARD_BOX_PAGE_SIZE;
        int start = (page - 1) * pageSize;
        int end = Math.min(start + pageSize, boxItems.size());

        int totalClaimed = 0;
        List<GiftBoxItem> toRemove = new ArrayList<>();

        for (int i = start; i < end; i++) {
            if (i >= boxItems.size()) break;

            GiftBoxItem gi = boxItems.get(i);
            boolean success = true;
            for (int j = 0; j < gi.stackCount; j++) {
                if (!giveRewardBoxPrize(p, gi)) {
                    success = false;
                    break;
                }
            }

            if (success) {
                totalClaimed += gi.stackCount;
                toRemove.add(gi);
            }
        }

        // 移除已领取的奖励
        boxItems.removeAll(toRemove);

        if (totalClaimed > 0) {
            p.sendMessage(ChatColor.GREEN + "成功领取本页所有奖励，共 " + totalClaimed + " 项奖励！");
            saveRewardBoxData();
            openRewardBoxGUI(p, page); // 刷新界面
        } else {
            p.sendMessage(ChatColor.YELLOW + "没有可领取的奖励或领取失败！");
        }
    }
    // 监听GUI点击支持跳过动画
    @EventHandler
    public void onInvClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player p = (Player)e.getWhoClicked();
        String title = e.getView().getTitle();

        // 修复奖励箱界面判断 - 适配新的标题格式
        if (title.startsWith(ChatColor.YELLOW + "✦ 奖励箱 ✦")) {
            e.setCancelled(true);
            if (!p.hasMetadata("rg_reward_box_page")) return;
            int page = p.getMetadata("rg_reward_box_page").get(0).asInt();
            int slot = e.getSlot();
            List<GiftBoxItem> boxItems = playerRewardBoxes.getOrDefault(p.getUniqueId(), new ArrayList<>());
            int totalPages = Math.max(1, (boxItems.size() + REWARD_BOX_PAGE_SIZE - 1)/REWARD_BOX_PAGE_SIZE);
            int pageSize = 45;

            if(slot == 48) { // 上一页
                if(page > 1) openRewardBoxGUI(p, page-1);
                return;
            }
            if(slot == 50) { // 下一页
                if(page < totalPages) openRewardBoxGUI(p, page+1);
                return;
            }
            if(slot == 49) { // 一键领取全部按钮
                claimAllRewardsInPage(p, page);
                return;
            }
            if(slot == 53) { // 返回抽奖中心
                openGiftMainGUI(p);
                return;
            }
            if(slot == 45) return;   // 页码
            // 普通奖励槽位点击
            int idx = (page-1)*pageSize + slot;
            if(idx >= 0 && idx < boxItems.size()) {
                GiftBoxItem gi = boxItems.get(idx);
                if (e.isRightClick() && gi.stackCount > 1) {
                    // 右键领取全部
                    claimReward(p, gi, gi.stackCount, idx, page);
                } else {
                    // 左键领取1次
                    claimReward(p, gi, 1, idx, page);
                }
            }
            return;
        }

        // 主界面：45 上一页 / 49 奖励箱 / 53 下一页，0~44 是奖池卡
        if (title.equals(ChatColor.DARK_PURPLE + "✦ 抽奖礼包中心 ✦")) {
            e.setCancelled(true);
            int raw = e.getRawSlot();
            int page = p.hasMetadata("rg_main_page") ? p.getMetadata("rg_main_page").get(0).asInt() : 0;
            if (raw == 48) {
                openGiftMainGUI(p, page - 1);
                return;
            }
            if (raw == 50) {
                openGiftMainGUI(p, page + 1);
                return;
            }
            if (raw == 53) {   // 关闭界面
                p.closeInventory();
                return;
            }
            if (raw == 49) {
                p.playSound(p.getLocation(), Sound.BLOCK_ENDER_CHEST_OPEN, 0.8f, 1.1f);
                openRewardBoxGUI(p, 1);
                return;
            }
            if (raw == 47) {
                if (isPoolAdmin(p)) openPoolManagerGUI(p);
                return;
            }
            if (raw >= 45) return;
            if(e.getCurrentItem()==null||e.getCurrentItem().getType()!=Material.CHEST) return;
            ItemMeta im = e.getCurrentItem().getItemMeta();
            if(im==null||!im.hasDisplayName()) return;
            String displayName = im.getDisplayName();
            if(displayName.startsWith(ChatColor.AQUA + "✦ ")) {
                String box = displayName.substring((ChatColor.AQUA + "✦ ").length());
                if(boxConfig.containsKey(box)) {
                    if (e.isRightClick()) {
                        // 右键＝管理员特权：编辑奖池；普通玩家右键不再预览
                        if (isPoolAdmin(p)) {
                            pendingPoolAdds.remove(p.getUniqueId());
                            editorSessions.remove(p.getUniqueId());   // 每次从主界面进编辑，重新按配置加载
                            openAdminPoolEditor(p, box);
                        }
                        return;
                    }
                    // 左键进入抽奖界面，进去就能看到整个奖池的预览
                    openGiftView(p, box, boxConfig.get(box));
                }
            }
            return;
        }

        // 奖池管理（主界面 47 号进入）：0~44 奖池卡，45/53 翻页，48 返回，49 新建
        if (title.equals(ChatColor.GOLD + "✦ 奖池管理 ✦")) {
            e.setCancelled(true);
            if (!isPoolAdmin(p)) return;
            int raw = e.getRawSlot();
            if (raw < 0) return;
            int page = poolManagerPages.getOrDefault(p.getUniqueId(), 0);
            switch (raw) {
                case 48: openPoolManagerGUI(p, page - 1); return;
                case 50: openPoolManagerGUI(p, page + 1); return;
                case 53: openGiftMainGUI(p); return;
                case 49: {
                    PoolDraft d = new PoolDraft();   // 新奖池默认空
                    d.isNew = true;
                    d.type = "money";
                    openPoolSettingsGUI(p, d);
                    return;
                }
                case 45: case 51: return;
                default: break;
            }
            if (raw >= 45) return;
            ItemStack cur = e.getCurrentItem();
            if (cur == null || cur.getType() != Material.CHEST) return;
            ItemMeta cm = cur.getItemMeta();
            if (cm == null || !cm.hasDisplayName()) return;
            String dn = cm.getDisplayName();
            if (!dn.startsWith(ChatColor.AQUA + "✦ ")) return;
            String box = dn.substring((ChatColor.AQUA + "✦ ").length());
            if (!boxConfig.containsKey(box)) return;

            if (e.isRightClick()) {
                ymlConfig.set(box, null);
                saveYamlConfig();
                loadBoxConfig();
                editorSessions.remove(p.getUniqueId());
                poolDrafts.remove(p.getUniqueId());
                p.sendMessage(ChatColor.RED + "✗ 已删除奖池: " + box);
                p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.5f, 0.8f);
                openPoolManagerGUI(p, page);
                return;
            }
            PoolDraft d = new PoolDraft();
            d.isNew = false;
            d.origBox = box;
            d.name = box;
            d.cost = ymlConfig.getDouble(box + ".costAmount", 0.0);
            d.type = ymlConfig.getString(box + ".costType", "money");
            d.lore = String.join("|", ymlConfig.getStringList(box + ".lore"));
            openPoolSettingsGUI(p, d);
            return;
        }

        // 奖池设置：名称/金额/货币必填，lore 可选，24 进入奖励内容编辑
        if (title.startsWith(ChatColor.DARK_AQUA + "✦ 奖池设置 ✦")) {
            e.setCancelled(true);
            if (!isPoolAdmin(p)) return;
            PoolDraft d = poolDrafts.get(p.getUniqueId());
            if (d == null) return;
            switch (e.getRawSlot()) {
                case 10: requestPoolField(p, "name"); return;
                case 12: requestPoolField(p, "cost"); return;
                case 14:
                    d.type = "points".equals(d.type) ? "money" : "points";
                    p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.1f);
                    openPoolSettingsGUI(p, d);
                    return;
                case 16: requestPoolField(p, "lore"); return;
                case 22: savePoolDraft(p, d); return;
                case 24:
                    if (!savePoolDraft(p, d)) return;   // 新奖池先落配置才能编辑内容
                    editorSessions.remove(p.getUniqueId());
                    openAdminPoolEditor(p, d.name);
                    return;
                case 26: openPoolManagerGUI(p); return;
                default: return;
            }
        }

        // 奖池编辑界面（管理员右键进入）：0~44 分页虚拟渲染，拿走＝删除，翻页不丢数据
        if (title.startsWith(ChatColor.DARK_RED + "✦ ") && title.contains(" ✦ 奖池编辑")) {
            EditorSession s = editorSessions.get(p.getUniqueId());
            if (s == null || !p.hasMetadata("rg_edit_box")) return;
            int raw = e.getRawSlot();
            if (raw < 0) return;

            // 玩家背包：Shift 点击＝把物品加入奖池（走内存，不靠原版放入）
            if (raw >= 54) {
                if (e.isShiftClick()) {
                    GiftReward gr = rewardFromItemStack(e.getCurrentItem());
                    if (gr == null) return;
                    e.setCancelled(true);
                    gr.box = s.box;
                    gr.chance = 0.10;
                    s.entries.add(gr);
                    s.dirty = true;
                    s.page = (s.entries.size() - 1) / 45;
                    renderEditorPage(p, s);
                    p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.7f, 1.3f);
                    p.sendMessage(ChatColor.GREEN + "✔ 已加入奖池（内存）：" + gr.name + "，点 49 保存生效");
                }
                return;
            }

            e.setCancelled(true);
            if (!isPoolAdmin(p)) {
                p.sendMessage(ChatColor.RED + "✗ 无权限编辑奖池");
                return;
            }
            switch (raw) {
                case 45: return;
                case 46: openMoneyAddGUI(p, s.box, 100); return;
                case 47: requestCommandInput(p, s.box); return;
                case 48: changeEditorPage(p, s, -1); return;
                case 49: saveEditorSession(p, s); return;
                case 50: changeEditorPage(p, s, 1); return;
                case 51: return;
                case 53: openGiftMainGUI(p); return;
                default: break;
            }
            if (raw >= 45) return;

            // 0~44 格子：手上拿着东西 = 新增；空手点击 = 取回/删除
            ItemStack cursor = e.getCursor();
            if (cursor != null && cursor.getType() != Material.AIR) {
                GiftReward gr = rewardFromItemStack(cursor);
                if (gr != null) {
                    gr.box = s.box;
                    gr.chance = 0.10;
                    s.entries.add(gr);
                    s.dirty = true;
                    e.setCursor(null);
                    s.page = (s.entries.size() - 1) / 45;
                    renderEditorPage(p, s);
                    p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.7f, 1.3f);
                    p.sendMessage(ChatColor.GREEN + "✔ 已加入奖池（内存）：" + gr.name + "，点 49 保存生效");
                }
                return;
            }

            Integer idx = s.slotEntry.get(raw);
            if (idx == null || idx >= s.entries.size()) return;
            GiftReward gr = s.entries.get(idx);
            if (e.isRightClick()) {
                s.entries.remove(idx.intValue());
                s.dirty = true;
                p.sendMessage(ChatColor.RED + "✗ 已删除：" + ChatColor.stripColor(gr.display()));
                p.playSound(p.getLocation(), Sound.BLOCK_LAVA_EXTINGUISH, 0.6f, 1.2f);
            } else {
                ItemStack give = buildItem(gr);
                java.util.HashMap<Integer, ItemStack> leftover = p.getInventory().addItem(give);
                if (!leftover.isEmpty()) p.getWorld().dropItemNaturally(p.getLocation(), give);
                s.entries.remove(idx.intValue());
                s.dirty = true;
                p.sendMessage(ChatColor.YELLOW + "[RandReward] 已取回并删除：" + ChatColor.stripColor(gr.display()));
                p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1.0f, 0.8f);
            }
            s.page = Math.min(s.page, editorTotalPages(s) - 1);
            renderEditorPage(p, s);
            return;
        }

        // 金钱添加子界面：按钮加减金额，确认后成为独立一条金钱奖励
        if (title.startsWith(ChatColor.GOLD + "✦ ") && title.contains(" ✦ 添加金钱")) {
            e.setCancelled(true);
            if (!p.hasMetadata("rg_edit_box")) return;
            String editBox = p.getMetadata("rg_edit_box").get(0).asString();
            Inventory top = e.getView().getTopInventory();
            if (e.getClickedInventory() == null || !e.getClickedInventory().equals(top)) return;

            double amount = p.hasMetadata("rg_money_amount")
                    ? p.getMetadata("rg_money_amount").get(0).asDouble() : 100.0;
            String curType = p.hasMetadata("rg_money_type")
                    ? p.getMetadata("rg_money_type").get(0).asString() : "money";
            int delta;
            switch (e.getSlot()) {
                case 9: delta = -10000; break;
                case 10: delta = -1000; break;
                case 11: delta = -100; break;
                case 12: delta = -1; break;
                case 14: delta = 1; break;
                case 15: delta = 100; break;
                case 16: delta = 1000; break;
                case 17: delta = 10000; break;
                case 13: {
                    // 中间按钮：切换货币类型（金币 ⇄ 点券），原地刷新
                    String next = "points".equals(curType) ? "money" : "points";
                    p.setMetadata("rg_money_type", new FixedMetadataValue(this, next));
                    top.setItem(13, buildMoneyTypeItem(next));
                    top.setItem(4, buildMoneyAmountItem(amount, next));
                    top.setItem(22, buildMoneyConfirmItem(amount, next));
                    p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f, 1.2f);
                    return;
                }
                case 22:
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1.0f, 1.2f);
                    addPendingMoneyReward(p, editBox, amount, curType);
                    return;
                case 26:
                    p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f, 0.7f);
                    openAdminPoolEditor(p, editBox);
                    return;
                default:
                    return;
            }
            amount += delta;
            if (amount < 1) amount = 1;
            if (amount > 1_000_000_000D) amount = 1_000_000_000D;
            // 原地刷新，不重开界面：避免界面闪烁、丢失点击手感
            p.setMetadata("rg_money_amount", new FixedMetadataValue(this, amount));
            top.setItem(4, buildMoneyAmountItem(amount, curType));
            top.setItem(22, buildMoneyConfirmItem(amount, curType));
            // 每次点击都有声音，加减音调不同，便于数点击次数
            p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f, delta > 0 ? 1.4f : 0.7f);
            return;
        }

        // 防止预览界面物品被拿出
        if (title.startsWith(ChatColor.GREEN + "✦ 预览 ✦")) {
            e.setCancelled(true);
            return;
        }

        // 十连结果界面（翻牌演出）：动画中点击=立即揭晓，结束后点 49 号返回抽奖界面
        if (title.startsWith(ChatColor.AQUA + "✦ ") && title.contains(" ✦ 十连结果")) {
            e.setCancelled(true);
            if (!p.hasMetadata("rg_gift_box")) return;
            String boxName = p.getMetadata("rg_gift_box").get(0).asString();
            TenDrawTask tenTask = runningTenDraws.get(p.getUniqueId());

            if (tenTask != null && !tenTask.isFinished()) {
                // 46 只切换动画偏好，不打断本次翻牌（准备页里也允许切）
                if (e.getSlot() == ANIM_TOGGLE_SLOT) {
                    boolean old = playerAnimPrefs.getOrDefault(p.getUniqueId(), true);
                    playerAnimPrefs.put(p.getUniqueId(), !old);
                    p.sendMessage((!old ? ChatColor.GREEN : ChatColor.YELLOW)
                            + "[RandReward] 已切换为" + (!old ? "有动画模式" : "无动画模式") + "（下次抽奖生效）");
                    e.getInventory().setItem(ANIM_TOGGLE_SLOT, buildAnimToggleButton(!old));
                    return;
                }
                // 准备页（还没开抽）：47 开始抽奖 / 53 返回奖池，其它格一律不处理
                if (!tenTask.isStarted()) {
                    if (e.getSlot() == TEN_RESTART_SLOT) {
                        startTenFromPrep(p, boxName, tenTask);
                        return;
                    }
                    if (e.getSlot() == TEN_BACK_SLOT) {
                        // 未开抽就退出：丢弃任务，不扣费、不结算
                        runningTenDraws.remove(p.getUniqueId());
                        List<GiftReward> poolData = boxConfig.get(boxName);
                        if (poolData == null) poolData = new ArrayList<>();
                        refreshingInventory = true;
                        try {
                            openGiftView(p, boxName, poolData);
                        } finally {
                            refreshingInventory = false;
                        }
                    }
                    return;
                }
                // 抽奖进行中：只有 52「跳过」能提前揭晓，49「正在抽奖」等其它格一律不打断
                if (e.getSlot() == SKIP_BTN_SLOT) {
                    tenTask.skipAll();
                }
                return;
            }
            // 结算完成：47 变回「开始抽奖」可继续抽，53 返回奖池（不会自动退出）
            if (e.getSlot() == TEN_RESTART_SLOT) {
                restartTenDraw(p, boxName);
                return;
            }
            if (e.getSlot() == TEN_BACK_SLOT) {
                List<GiftReward> poolData = boxConfig.get(boxName);
                if (poolData == null) poolData = new ArrayList<>();
                refreshingInventory = true;
                try {
                    openGiftView(p, boxName, poolData);
                } finally {
                    refreshingInventory = false;
                }
            }
            return;
        }

        // 单抽子界面：底部按钮 = 动画切换 / 抽奖统计 / 跳过 / 返回奖池
        if (title.startsWith(ChatColor.AQUA + "✦ ") && title.contains(" ✦ 单抽动画")) {
            e.setCancelled(true);
            if (e.getSlot() == ANIM_TOGGLE_SLOT) {
                boolean old = playerAnimPrefs.getOrDefault(p.getUniqueId(), true);
                playerAnimPrefs.put(p.getUniqueId(), !old);
                p.sendMessage((!old ? ChatColor.GREEN : ChatColor.YELLOW)
                        + "[RandReward] 已切换为" + (!old ? "有动画模式" : "无动画模式") + "（下次抽奖生效）");
                e.getInventory().setItem(ANIM_TOGGLE_SLOT, buildAnimToggleButton(!old));
                return;
            }
            if (e.getSlot() == SKIP_BTN_SLOT) {
                CSGODrawAnimator anim = runningSingleDraws.get(p.getUniqueId());
                if (anim != null) {
                    p.sendMessage(ChatColor.GREEN + "跳过CSGO动画，奖励直接发放！");
                    anim.skip();
                }
                return;
            }
            // 准备页（还没开抽）：49 号是「开始抽奖」，点了才真正扣费开抽；53 直接返回奖池
            if (runningSingleDraws.get(p.getUniqueId()) == null) {
                if (e.getSlot() == BACK_BTN_SLOT) {
                    if (!p.hasMetadata("rg_gift_box")) return;
                    String boxName = p.getMetadata("rg_gift_box").get(0).asString();
                    openGiftView(p, boxName, boxConfig.get(boxName));
                    return;
                }
                if (e.getSlot() == DRAW_COUNTER_SLOT) {
                    if (!p.hasMetadata("rg_gift_box")) return;
                    String boxName = p.getMetadata("rg_gift_box").get(0).asString();
                    startSingleFromPrep(p, boxName, e.getInventory());
                }
                return;
            }
            if (e.getSlot() == BACK_BTN_SLOT) {
                CSGODrawAnimator anim = runningSingleDraws.get(p.getUniqueId());
                if (anim != null) {
                    // 动画进行中 53 号已被隐藏，误点也不打断、不结算
                    return;
                } else {
                    if (!p.hasMetadata("rg_gift_box")) return;
                    String boxName = p.getMetadata("rg_gift_box").get(0).asString();
                    openGiftView(p, boxName, boxConfig.get(boxName));
                }
                return;
            }
            return;
        }

        // 历史抽奖记录界面：45 页码 / 48 上一页 / 50 下一页 / 53 返回奖池
        if (title.startsWith(ChatColor.GOLD + "✦ ") && title.contains(" ✦ 抽奖记录 ✦")) {
            e.setCancelled(true);
            if (!p.hasMetadata("rg_gift_box")) return;
            String boxName = p.getMetadata("rg_gift_box").get(0).asString();
            int page = p.hasMetadata("rg_hist_page") ? p.getMetadata("rg_hist_page").get(0).asInt() : 1;
            int total = countPlayerBoxHistory(p.getUniqueId(), boxName);
            int totalPages = Math.max(1, (total + 44) / 45);

            if (e.getSlot() == 48 && page > 1) {
                openDrawHistoryGUI(p, boxName, page - 1);
                return;
            }
            if (e.getSlot() == 50 && page < totalPages) {
                openDrawHistoryGUI(p, boxName, page + 1);
                return;
            }
            if (e.getSlot() == 53) {
                List<GiftReward> poolData = boxConfig.get(boxName);
                if (poolData == null) poolData = new ArrayList<>();
                refreshingInventory = true;
                try {
                    openGiftView(p, boxName, poolData);
                } finally {
                    refreshingInventory = false;
                }
            }
            return;
        }

        // 修复抽奖界面判断 - 适配新的标题格式
        if (title.startsWith(ChatColor.AQUA + "✦ ") && title.contains(" ✦ 抽奖界面")) {
            e.setCancelled(true);
            if (!p.hasMetadata("rg_gift_box")) return;
            String box = p.getMetadata("rg_gift_box").get(0).asString();
            List<GiftReward> pool = boxConfig.get(box);

            // 返回礼包中心
            if(e.getSlot() == BACK_BTN_SLOT) {
                e.setCancelled(true);
                openGiftMainGUI(p);
                return;
            }

            // 45 历史抽奖记录：查看本奖池的个人获奖记录
            if(e.getSlot()==HISTORY_SLOT) {
                openDrawHistoryGUI(p, box, 1);
                return;
            }

            // 47 上一页 / 51 下一页：奖池超过 45 格时翻页
            if(e.getSlot()==PREV_PAGE_SLOT || e.getSlot()==NEXT_PAGE_SLOT) {
                int totalPages = Math.max(1, ((pool == null ? 0 : pool.size()) + POOL_PAGE_SIZE - 1) / POOL_PAGE_SIZE);
                if (totalPages > 1) {
                    int cur = poolPages.getOrDefault(p.getUniqueId(), 0);
                    int target = e.getSlot()==PREV_PAGE_SLOT ? cur - 1 : cur + 1;
                    if (target >= 0 && target < totalPages) {
                        openGiftView(p, box, pool, target);
                    }
                }
                return;
            }

            // 48 进入单抽 / 50 进入多抽：只打开子界面，子界面里点「开始抽奖」才真正扣费开抽
            if(e.getSlot()==SINGLE_BTN_SLOT) {
                openSinglePrep(p, box, pool);
                return;
            }
            if(e.getSlot()==MULTI_BTN_SLOT) {
                openTenPrep(p, box, pool, e.getInventory());
                return;
            }
        }
    }

    private boolean giveRewardBoxPrize(Player p, GiftBoxItem gi) {
        switch(gi.type) {
            case "item":
                // 自定义物品：按序列化的物品原件发放（附魔/属性/CustomModelData/成书/头颅 全部保留）
                if (gi.nbt != null && !gi.nbt.isEmpty()) {
                    ItemStack real = decodeItemStack(gi.nbt);
                    if (real != null) {
                        if (!hasEnoughInventorySpace(p, real.getType(), real.getAmount())) {
                            p.sendMessage(ChatColor.RED + "✗ 背包空间不足");
                            p.sendMessage(ChatColor.YELLOW + "请清理背包空间后重新尝试领取");
                            return false;
                        }
                        HashMap<Integer, ItemStack> leftOver = p.getInventory().addItem(real);
                        if (!leftOver.isEmpty()) {
                            p.sendMessage(ChatColor.RED + "部分物品无法放入背包，请检查空间！");
                            return false;
                        }
                        return true;
                    }
                    p.sendMessage(ChatColor.RED + "✗ 自定义物品数据损坏，已回退为普通物品发放");
                }
                Material mat = Material.matchMaterial(gi.itemId);
                if(mat != null) {
                    // 检查背包空间
                    if (!hasEnoughInventorySpace(p, mat, gi.itemAmount)) {
                        p.sendMessage(ChatColor.RED + "✗ 背包空间不足");
                        p.sendMessage(ChatColor.YELLOW + "请清理背包空间后重新尝试领取");
                        return false;
                    }

                    try {
                        ItemStack item = new ItemStack(mat, gi.itemAmount);
                        HashMap<Integer, ItemStack> leftOver = p.getInventory().addItem(item);

                        if (!leftOver.isEmpty()) {
                            p.sendMessage(ChatColor.RED + "部分物品无法放入背包，请检查空间！");
                            return false;
                        }
                        return true;
                    } catch(Exception ex) {
                        p.sendMessage(ChatColor.RED + "物品发放失败，请联系管理员！");
                        return false;
                    }
                }
                return false;

            case "money": {
                boolean points = gi.moneyType != null && "points".equals(gi.moneyType);
                if (points) {
                    if (!hasPlayerPoints) {
                        p.sendMessage(ChatColor.RED + "点券发放失败：PlayerPoints 未安装！");
                        return false;
                    }
                    try {
                        Plugin pp = getServer().getPluginManager().getPlugin("PlayerPoints");
                        if (pp == null) {
                            p.sendMessage(ChatColor.RED + "点券发放失败：PlayerPoints 未加载！");
                            return false;
                        }
                        Object api = pp.getClass().getMethod("getAPI").invoke(pp);
                        java.lang.reflect.Method give = api.getClass().getMethod("give", UUID.class, int.class);
                        Object result = give.invoke(api, p.getUniqueId(), (int) Math.round(gi.money));
                        if (result instanceof Boolean && !(Boolean) result) {
                            p.sendMessage(ChatColor.RED + "点券发放失败！");
                            return false;
                        }
                        return true;
                    } catch (Exception ex) {
                        p.sendMessage(ChatColor.RED + "点券发放异常: " + ex.getClass().getSimpleName());
                        ex.printStackTrace();
                        return false;
                    }
                }
                if(vaultEconomy != null) {
                    try {
                        vaultEconomy.getClass().getMethod("depositPlayer", OfflinePlayer.class, double.class)
                                .invoke(vaultEconomy, p, gi.money);
                        return true;
                    } catch(Exception ex){
                        p.sendMessage(ChatColor.RED + "金钱发放失败！");
                        return false;
                    }
                }
                p.sendMessage(ChatColor.RED + "经济系统未就绪！");
                return false;
            }

            case "command":
                try {
                    String cmd = gi.command.replace("%player%", p.getName());
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
                    return true;
                } catch(Exception ex){
                    p.sendMessage(ChatColor.RED + "命令执行失败！");
                    return false;
                }
            default:
                return false;
        }
    }

    // 新增背包空间检查方法
    private boolean hasEnoughInventorySpace(Player p, Material material, int amount) {
        ItemStack testItem = new ItemStack(material, 64); // 最大堆叠数
        int maxStackSize = testItem.getMaxStackSize();
        int neededStacks = (int) Math.ceil((double) amount / maxStackSize);

        int emptySlots = 0;
        for (ItemStack item : p.getInventory().getStorageContents()) {
            if (item == null || item.getType() == Material.AIR) {
                emptySlots++;
            } else if (item.getType() == material && item.getAmount() < maxStackSize) {
                // 计算已有物品的剩余空间
                int remainingSpace = maxStackSize - item.getAmount();
                if (remainingSpace >= amount) {
                    return true; // 可以堆叠到已有物品中
                }
                amount -= remainingSpace;
                neededStacks = (int) Math.ceil((double) amount / maxStackSize);
            }
        }

        return emptySlots >= neededStacks;
    }
    // ------------------ 关闭GUI强制处理 -----------------
    // 关闭界面时强制跳过动画并恢复按钮
    @EventHandler
    public void onInvClose(org.bukkit.event.inventory.InventoryCloseEvent e) {
        Player p = (Player)e.getPlayer();

        // 动画为刷新画面而重开同一个 Inventory 时，忽略这次“假关闭”
        if (refreshingInventory) return;

        // 只有真正还有动画在跑时才处理（不再依赖界面标题，标题随礼包名变化）
        CSGODrawAnimator csgoAnim = runningSingleDraws.get(p.getUniqueId());
        if(csgoAnim != null) {
            csgoAnim.skip();
            p.sendMessage(ChatColor.GREEN + "已结束CSGO动画并立即结算");
        }

        TenDrawTask task = runningTenDraws.get(p.getUniqueId());
        if(task!=null) {
            if (!task.isStarted()) {
                // 还停在准备页（未开抽、未扣费），直接丢弃，不结算
                runningTenDraws.remove(p.getUniqueId());
            } else {
                task.skipAll();
                p.sendMessage(ChatColor.GREEN + "已结束十连动画并立即结算");
            }
        }
    }
    // 跳过按钮状态切换
    private void setSkipButtonAvailable(Inventory inv, boolean enabled) {
        ItemStack skipBtn = new ItemStack(enabled ? Material.EMERALD : Material.GLASS, 1);
        ItemMeta sm = skipBtn.getItemMeta();
        if(enabled) {
            sm.setDisplayName(ChatColor.GREEN + "✦ 跳过动画");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.YELLOW + "▸ 点击跳过当前动画");
            lore.add(ChatColor.GRAY + "▸ 支持单抽/十连跳过");
            sm.setLore(lore);
        } else {
            sm.setDisplayName(ChatColor.DARK_GREEN + "✦ 跳过动画");
            List<String> lore = new ArrayList<>();
            lore.add(ChatColor.GRAY + "▸ 抽奖过程中可用");
            sm.setLore(lore);
        }
        skipBtn.setItemMeta(sm);
        inv.setItem(SKIP_BTN_SLOT, skipBtn);
    }

    // 示例：获得最大奖励，用于保底
    private GiftReward getBestReward(List<GiftReward> pool) {
        if(pool==null||pool.isEmpty()) return null;
        GiftReward best = pool.get(0);
        for(GiftReward g : pool) if(g.chance > best.chance) best = g;
        return best;
    }

    private boolean consumeEco(Player p, double amount, String type) {
        if (type.equals("money")) {
            if (vaultEconomy == null) {p.sendMessage("money经济不可用!"); return false;}
            try {
                double bal = (double) vaultEconomy.getClass().getMethod("getBalance", OfflinePlayer.class).invoke(vaultEconomy, p);
                if (bal<amount) {p.sendMessage(ChatColor.RED+"余额不足！（金币）");return false;}
                vaultEconomy.getClass().getMethod("withdrawPlayer", OfflinePlayer.class, double.class).invoke(vaultEconomy, p, amount);
                return true;
            } catch (Exception e) {p.sendMessage("money异常!");}
        } else if (type.equals("points")) {
            if (!hasPlayerPoints) {
                p.sendMessage("PlayerPoints不可用!");
                return false;
            }
            try {
                Plugin pp = getServer().getPluginManager().getPlugin("PlayerPoints");
                if(pp == null) {
                    p.sendMessage("PlayerPoints插件未加载!");
                    return false;
                }
                // 尝试适配PlayerPoints API常见用法（look方法/UUID参数）
                Object api = pp.getClass().getMethod("getAPI").invoke(pp);
                // look(UUID) 方法返回余额
                java.lang.reflect.Method look = api.getClass().getMethod("look", UUID.class);
                java.lang.reflect.Method take = api.getClass().getMethod("take", UUID.class, int.class);
                UUID uuid = p.getUniqueId();
                int bal = (Integer) look.invoke(api, uuid);
                if (bal < (int) amount) {
                    p.sendMessage(ChatColor.RED + "点券不足!");
                    return false;
                }
                Object result = take.invoke(api, uuid, (int) Math.round(amount));
                if (result instanceof Boolean && !(Boolean) result) {
                    p.sendMessage("扣除PlayerPoints失败!");
                    return false;
                }
                return true;

            } catch (Exception e) {
                p.sendMessage("PlayerPoints经济错误: " + e.getClass().getSimpleName() + " - " + e.getMessage());
                e.printStackTrace();
            }
            return false;
        }
        return false;
    }

    private void saveHistory(UUID uuid, String pname, String box, GiftReward gr, double cost) {
        try {
            PreparedStatement ps = db.prepareStatement("INSERT INTO history VALUES(?,?,?,?,?,?)");
            ps.setString(1, uuid.toString());
            ps.setString(2, pname);
            ps.setString(3, box);
            ps.setString(4, gr.display());
            ps.setDouble(5, cost);
            ps.setString(6, new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()));
            ps.executeUpdate();ps.close();
        }catch(Exception ex){}
    }
    private void openAdminGUI(Player p, int page) {
        Inventory inv = Bukkit.createInventory(null, 27, ChatColor.LIGHT_PURPLE + "✦ 礼包管理 ✦ 第" + page + "页");
        int idx=0;
        for(String key: boxConfig.keySet()) {
            if(idx>=20) break;
            List<GiftReward> pool = boxConfig.get(key);
            ItemStack chest = new ItemStack(Material.CHEST);
            ItemMeta im = chest.getItemMeta();
            if(im != null) {
                im.setDisplayName(ChatColor.AQUA + "✦ " + key);
                List<String> lore = Arrays.asList(
                        ChatColor.YELLOW + "▸ 奖励数量:" + pool.size(),
                        ChatColor.GOLD + "▸ 消耗:" + boxCostAmount.getOrDefault(key,10.0) +
                                (boxCostType.getOrDefault(key,"money").equals("money") ? "金币" : "点券")
                );
                im.setLore(lore);
                chest.setItemMeta(im);
            }
            inv.setItem(idx++, chest);
        }
        p.openInventory(inv);
        p.setMetadata("rg_admin_page", new FixedMetadataValue(this, page));
    }
}

