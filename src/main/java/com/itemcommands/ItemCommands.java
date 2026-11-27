package com.itemcommands;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.stream.Collectors;

/**
 * @pluginName ItemCommands
 * @author AI Assistant
 * @version 1.0
 * @description 物品命令绑定插件 – 将命令绑定到手持物品上，右键使用，支持消耗次数。
 *
 * [command]ic|主命令:支持bind/unbind/list/reload/help[/command]
 * [Permission]ic.admin|允许使用所有命令[/Permission]
 * [Permission]ic.use|允许使用绑定了命令的物品[/Permission]
 */
public class ItemCommands extends JavaPlugin implements Listener, TabCompleter {

    // ======= 配置与常量 =======
    private static final String CONFIG_FILE = "config.yml";

    // 存储命令数据的PDC键
    private NamespacedKey commandKey;
    private NamespacedKey usesKey;

    // 是否启用ActionBar显示
    private boolean actionBarEnabled;
    // 是否启用使用音效
    private boolean soundEnabled;

    // 配色常量
    public static final ChatColor CMD_HEADER   = ChatColor.GOLD;
    public static final ChatColor CMD_INFO     = ChatColor.AQUA;
    public static final ChatColor CMD_SUCCESS  = ChatColor.GREEN;
    public static final ChatColor CMD_ERROR    = ChatColor.RED;
    public static final ChatColor CMD_WARN     = ChatColor.YELLOW;
    public static final ChatColor ITEM_LORE    = ChatColor.GRAY;
    public static final ChatColor ACTIONBAR    = ChatColor.GRAY;

    @Override
    public void onEnable() {
        // 初始化NamespacedKey
        commandKey = new NamespacedKey(this, "bound_command");
        usesKey = new NamespacedKey(this, "uses_left");

        Bukkit.getPluginManager().registerEvents(this, this);
        PluginCommand cmd = getCommand("ic");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        loadConfig();
        getLogger().info("ItemCommands v1.0 已启用 – 兼容Spigot 1.20.1");
    }

    @Override
    public void onDisable() {
        getLogger().info("ItemCommands 已关闭");
    }

    // ======= 配置加载 =======
    private void loadConfig() {
        saveDefaultConfig();
        reloadConfig();
        actionBarEnabled = getConfig().getBoolean("action-bar.enabled", true);
        soundEnabled = getConfig().getBoolean("sound.enabled", true);
    }

    // ============ 命令与补全 =============
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(CMD_ERROR + "请在游戏内执行此命令。");
            return true;
        }
        Player p = (Player) sender;

        if (!p.hasPermission("ic.admin")) {
            p.sendMessage(CMD_ERROR + "你没有权限 (ic.admin)");
            return true;
        }

        if (args.length == 0) {
            sendHelp(p);
            return true;
        }

        String sub = args[0].toLowerCase();
        switch (sub) {
            case "bind":
                if (args.length < 2) {
                    p.sendMessage(CMD_WARN + "用法: /ic bind <命令> [使用次数]");
                    p.sendMessage(CMD_WARN + "示例: /ic bind \"tp %player%\" 5");
                    p.sendMessage(CMD_WARN + "%player% 会被替换为使用者名字");
                    p.sendMessage(CMD_WARN + "不填写次数则为无限使用");
                    return true;
                }

                // 构建命令字符串（从第2个参数开始，最后一个可能是数字）
                StringBuilder cmdBuilder = new StringBuilder();
                int uses = -1; // -1表示无限使用

                for (int i = 1; i < args.length; i++) {
                    if (i == args.length - 1 && args[i].matches("\\d+")) {
                        uses = Integer.parseInt(args[i]);
                    } else {
                        if (cmdBuilder.length() > 0) cmdBuilder.append(" ");
                        cmdBuilder.append(args[i]);
                    }
                }

                String boundCommand = cmdBuilder.toString();
                if (boundCommand.isEmpty()) {
                    p.sendMessage(CMD_ERROR + "命令不能为空！");
                    return true;
                }

                handleBind(p, boundCommand, uses);
                break;
            case "unbind":
                handleUnbind(p);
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
            completions = Arrays.asList("bind", "unbind", "list", "reload", "help");
        } else if (args.length >= 2 && args[0].equalsIgnoreCase("bind")) {
            // 提示常用命令模板
            completions = Arrays.asList(
                    "tp %player%",
                    "heal %player%",
                    "give %player% diamond 1",
                    "effect give %player% speed 30 2",
                    "xp 100 %player%",
                    "weather clear",
                    "time set day"
            );
        }
        return completions.stream()
                .filter(s -> s.toLowerCase().startsWith(args[args.length - 1].toLowerCase()))
                .collect(Collectors.toList());
    }

    // ======= 命令处理 =======
    private void handleBind(Player p, String command, int uses) {
        ItemStack item = p.getInventory().getItemInMainHand();

        if (item == null || item.getType() == Material.AIR) {
            p.sendMessage(CMD_ERROR + "请手持一个物品！");
            return;
        }

        ItemMeta meta = item.getItemMeta();

        // 检查是否已经绑定了命令
        if (meta.getPersistentDataContainer().has(commandKey, PersistentDataType.STRING)) {
            p.sendMessage(CMD_WARN + "此物品已经绑定了命令，如需重新绑定请先使用 /ic unbind");
            return;
        }

        // 存储命令和使用次数到PDC
        meta.getPersistentDataContainer().set(commandKey, PersistentDataType.STRING, command);
        meta.getPersistentDataContainer().set(usesKey, PersistentDataType.INTEGER, uses);

        // 添加Lore显示信息
        List<String> lore = meta.hasLore() ? meta.getLore() : new ArrayList<>();
        lore.add("");
        lore.add(ITEM_LORE + "§m-------------------");
        lore.add(ITEM_LORE + "✦ 右键使用 ✦");
        lore.add(ITEM_LORE + "绑定命令: " + ChatColor.WHITE + "/" + command.replace("%player%", "<玩家>"));

        if (uses > 0) {
            lore.add(ITEM_LORE + "剩余次数: " + ChatColor.GREEN + uses);
        } else {
            lore.add(ITEM_LORE + "剩余次数: " + ChatColor.AQUA + "∞");
        }
        lore.add(ITEM_LORE + "§m-------------------");

        meta.setLore(lore);
        item.setItemMeta(meta);

        p.sendMessage(CMD_SUCCESS + "已成功将命令绑定到手持物品！");
        p.sendMessage(CMD_INFO + "绑定命令: /" + command.replace("%player%", "<玩家>"));
        p.sendMessage(CMD_INFO + (uses > 0 ? "使用次数: " + uses : "无限使用"));
    }

    private void handleUnbind(Player p) {
        ItemStack item = p.getInventory().getItemInMainHand();

        if (item == null || item.getType() == Material.AIR) {
            p.sendMessage(CMD_ERROR + "请手持一个物品！");
            return;
        }

        ItemMeta meta = item.getItemMeta();

        if (!meta.getPersistentDataContainer().has(commandKey, PersistentDataType.STRING)) {
            p.sendMessage(CMD_WARN + "此物品没有绑定任何命令。");
            return;
        }

        // 获取绑定的命令用于显示
        String boundCommand = meta.getPersistentDataContainer().get(commandKey, PersistentDataType.STRING);

        // 移除PDC数据
        meta.getPersistentDataContainer().remove(commandKey);
        meta.getPersistentDataContainer().remove(usesKey);

        // 移除相关的Lore行
        if (meta.hasLore()) {
            List<String> lore = meta.getLore();
            lore.removeIf(line ->
                    line.contains("右键使用") ||
                            line.contains("绑定命令:") ||
                            line.contains("剩余次数:") ||
                            line.contains("§m-------------------")
            );
            // 移除多余的空行
            lore.removeIf(String::isEmpty);
            meta.setLore(lore.isEmpty() ? null : lore);
        }

        item.setItemMeta(meta);
        p.sendMessage(CMD_SUCCESS + "已解除物品的命令绑定: /" + boundCommand);
    }

    private void handleList(Player p) {
        p.sendMessage(CMD_HEADER + "=== 背包中的命令物品 ===");
        boolean found = false;
        for (ItemStack item : p.getInventory().getContents()) {
            if (item != null && item.hasItemMeta()) {
                ItemMeta meta = item.getItemMeta();
                if (meta.getPersistentDataContainer().has(commandKey, PersistentDataType.STRING)) {
                    found = true;
                    String cmd = meta.getPersistentDataContainer().get(commandKey, PersistentDataType.STRING);
                    int uses = meta.getPersistentDataContainer().getOrDefault(usesKey, PersistentDataType.INTEGER, -1);
                    String name = item.getType().name();
                    if (meta.hasDisplayName()) {
                        name = meta.getDisplayName();
                    }
                    p.sendMessage(CMD_INFO + "- " + name + ChatColor.GRAY +
                            " x" + item.getAmount() +
                            " | 命令: /" + cmd +
                            " | 次数: " + (uses > 0 ? uses : "∞"));
                }
            }
        }
        if (!found) {
            p.sendMessage(CMD_WARN + "背包中没有找到任何绑定了命令的物品。");
        }
    }

    private void sendHelp(Player p) {
        p.sendMessage(CMD_HEADER + "[ItemCommands 帮助]");
        p.sendMessage(CMD_INFO + "/ic bind <命令> [次数]" + ChatColor.GRAY + " - 绑定命令到手持物品");
        p.sendMessage(CMD_INFO + "/ic unbind" + ChatColor.GRAY + " - 解除手持物品的命令绑定");
        p.sendMessage(CMD_INFO + "/ic list" + ChatColor.GRAY + " - 列出背包中所有绑定了命令的物品");
        p.sendMessage(CMD_INFO + "/ic reload" + ChatColor.GRAY + " - 重载配置文件");
        p.sendMessage(CMD_INFO + "/ic help" + ChatColor.GRAY + " - 显示此帮助");
        p.sendMessage(CMD_WARN + "提示: 在命令中使用 %player% 代表使用者");
        p.sendMessage(CMD_WARN + "权限: ic.admin (管理) , ic.use (使用物品)");
    }

    // ======= 事件监听：右键使用物品 =======
    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }

        Player player = event.getPlayer();
        ItemStack item = player.getInventory().getItemInMainHand();

        if (item == null || item.getType() == Material.AIR || !item.hasItemMeta()) {
            return;
        }

        ItemMeta meta = item.getItemMeta();
        if (!meta.getPersistentDataContainer().has(commandKey, PersistentDataType.STRING)) {
            return;
        }

        // 检查权限
        if (!player.hasPermission("ic.use")) {
            player.sendMessage(CMD_ERROR + "你没有使用此物品的权限 (ic.use)");
            return;
        }

        // 取消事件防止触发其他行为
        event.setCancelled(true);

        // 获取命令和使用次数
        String boundCommand = meta.getPersistentDataContainer().get(commandKey, PersistentDataType.STRING);
        int usesLeft = meta.getPersistentDataContainer().getOrDefault(usesKey, PersistentDataType.INTEGER, -1);

        // 检查使用次数
        if (usesLeft == 0) {
            player.sendMessage(CMD_ERROR + "此物品已经耗尽使用次数！");
            player.getInventory().setItemInMainHand(null);
            return;
        }

        // ====== 关键修复：根据剩余次数决定是否分离 ======
        int amount = item.getAmount();

        // 替换占位符
        String finalCommand = boundCommand.replace("%player%", player.getName());

        // 执行命令
        boolean success = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), finalCommand);

        if (success) {
            // 更新使用次数
            if (usesLeft > 0) {
                usesLeft--;
            }

            // ====== 处理物品消耗 ======
            if (amount > 1) {
                // 堆叠物品
                if (usesLeft > 0) {
                    // 剩余次数大于0：从堆叠中分离出一个独立物品
                    // 1. 减少原堆叠的数量
                    item.setAmount(amount - 1);
                    player.getInventory().setItemInMainHand(item);

                    // 2. 创建一个新的单独物品（拥有独立的NBT）
                    ItemStack singleItem = new ItemStack(item.getType(), 1);
                    ItemMeta singleMeta = singleItem.getItemMeta();

                    // 复制原始物品的显示名称
                    if (meta.hasDisplayName()) {
                        singleMeta.setDisplayName(meta.getDisplayName());
                    }

                    // 复制Lore（深拷贝）
                    List<String> originalLore = meta.hasLore() ? meta.getLore() : new ArrayList<>();
                    List<String> newLore = new ArrayList<>(originalLore);

                    // 设置新物品的NBT数据
                    singleMeta.getPersistentDataContainer().set(commandKey, PersistentDataType.STRING, boundCommand);
                    singleMeta.getPersistentDataContainer().set(usesKey, PersistentDataType.INTEGER, usesLeft);

                    // 更新Lore中的剩余次数
                    for (int i = 0; i < newLore.size(); i++) {
                        if (newLore.get(i).contains("剩余次数:")) {
                            newLore.set(i, ITEM_LORE + "剩余次数: " + ChatColor.GREEN + usesLeft);
                            break;
                        }
                    }
                    singleMeta.setLore(newLore);
                    singleItem.setItemMeta(singleMeta);

                    // 3. 将分离出的物品放入玩家背包
                    HashMap<Integer, ItemStack> leftover = player.getInventory().addItem(singleItem);
                    for (Map.Entry<Integer, ItemStack> entry : leftover.entrySet()) {
                        player.getWorld().dropItemNaturally(player.getLocation(), entry.getValue());
                    }

                    // 4. 刷新背包显示
                    player.updateInventory();

                    player.sendMessage(CMD_INFO + "已从堆叠中取出一个物品使用，剩余 " + (amount - 1) + " 个在手上。");
                } else {
                    // 剩余次数为0：直接消耗堆叠中的一个物品
                    item.setAmount(amount - 1);
                    player.getInventory().setItemInMainHand(item);
                    player.sendMessage(CMD_INFO + "已使用一个物品，剩余 " + (amount - 1) + " 个。");
                }
            } else {
                // 单件物品：更新NBT中的使用次数
                if (usesLeft > 0) {
                    // 还有剩余次数，更新Lore
                    meta.getPersistentDataContainer().set(usesKey, PersistentDataType.INTEGER, usesLeft);

                    List<String> lore = meta.hasLore() ? meta.getLore() : new ArrayList<>();
                    for (int i = 0; i < lore.size(); i++) {
                        if (lore.get(i).contains("剩余次数:")) {
                            lore.set(i, ITEM_LORE + "剩余次数: " + ChatColor.GREEN + usesLeft);
                            break;
                        }
                    }
                    meta.setLore(lore);
                    item.setItemMeta(meta);
                } else {
                    // 次数用尽，移除物品
                    player.getInventory().setItemInMainHand(null);
                    player.sendMessage(CMD_WARN + "物品使用次数已耗尽，已自动销毁。");
                }
            }

            // 显示成功消息
            if (actionBarEnabled) {
                String itemName = item.getType().name();
                if (meta.hasDisplayName()) {
                    itemName = meta.getDisplayName();
                }
                String message = ACTIONBAR + "✔ 已使用 " + ChatColor.stripColor(itemName) +
                        ChatColor.GRAY + " | 剩余次数: " + (usesLeft > 0 ? usesLeft : (usesLeft == 0 ? "0" : "∞"));
                player.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(message));
            }

            // 播放音效
            if (soundEnabled) {
                player.playSound(player.getLocation(), "entity.experience_orb.pickup", 1.0f, 1.0f);
            }
        } else {
            player.sendMessage(CMD_ERROR + "命令执行失败！");
        }
    }
}