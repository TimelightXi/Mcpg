# Mcpg

一套 Minecraft 1.20.1 Bukkit/Spigot 插件的源码合集：抽奖、商店、挂机奖励、好友私信、论坛、物品绑定等多个模块放在同一个 Maven 工程里，按需拆包启用。

A collection of Minecraft 1.20.1 Bukkit plugins (lottery, shops, AFK rewards, friends/DM, GUI forum, item binding …) kept in one Maven project.

---

## 当前打包状态（重要）

`plugin.yml` 目前只注册了 **RandReward**：

```yaml
main: com.randreward.RandReward
```

所以直接 `mvn package` 打出的 jar **只有抽奖模块会真正启用**。其余模块源码齐全、编译通过，但没有写进 `plugin.yml` 的 `main` / `commands`，单独运行需要你补一段配置（见下文"模块单独启用"）。

## 模块一览

| 模块 | 包 | 主命令 | 说明 |
| --- | --- | --- | --- |
| RandReward | `com.randreward` | `/RandReward` | 抽奖/礼包箱：十连 CSGO 式翻牌动画、保底、奖池右键编辑、Vault + PlayerPoints 双经济、SQLite 存库 |
| AdvancedShop | `com.Advancedshop` | `/shop`、`/shopadmin` | 多经济系统商店，GUI 商品管理、货币兑换 |
| AfkRewards | `com.afkrewards` | `/afkrewards` | 挂机奖励：区域检测、多档奖励、每日/每周上限、GUI 管理 |
| EventCommander | `com.eventcommander` | `/eventrule` | 事件规则引擎：6×9 选择界面，把方块/伤害等事件挂到指令上 |
| FriendBox | `com.friendbox` | `/friend`、`/community` | 好友 + 私信一体：聊天记录箱子 GUI、未读提醒、申请列表、黑名单 |
| GiftPack | `com.giftpack` | `/giftpack` | 新手礼包：分页奖励、在线时长门限、金钱/物品/命令奖励、管理员重置 |
| ItemBinder | `com.itembinder` | `/itembinder` | 物品绑定与找回清理：覆盖箱子、潜影盒、末影箱、矿车/带箱马等容器，防找回刷物 |
| ItemCommands | `com.itemcommands` | `/ic` | 把手持物品绑定命令，右键使用并扣次数（bind/unbind/list/reload） |
| ItemLoreStats | `com.itemlorestats` | `/ils` | 按 Lore 标签自动附加属性修饰符，实时显示统计 |
| UIPosts | `com.uiposts` | `/uiposts` | 纯箱子 GUI 论坛：帖子广场、分段续写、留言删除、每周发帖限额 |

## 构建

```bash
# 需要 JDK 17
mvn clean package
```

产物在 `target/`，当前 `finalName` 是 `[A-随机奖励-byself]reward`（历史命名）。换模块发布时建议改 `pom.xml` 里的：

```xml
<finalName>mcpg</finalName>
```

以及 `plugin.yml` 的 `name` / `main`，避免中文加方括号的 jar 名在部分启动器或面板上出问题。

`sqlite-jdbc` 通过 shade 插件打进 jar，所以成品 jar 会到十几 MB，属正常现象。

## 部署

1. 把 jar 丢进服务端 `plugins/`。
2. 首次启动会在 `plugins/Mcpg/` 生成各模块的 yml 与数据库文件（目录名跟随 `plugin.yml` 的 `name`）。
3. 软依赖：**Vault**（金币）、**PlayerPoints**（点券）。没装也能启动，相关经济功能会自动降级/关闭；`ItemBinder` 还会探测 ChestShop、Shopkeepers 以清理其容器。
4. `api-version: 1.20`，适用于 Spigot/Paper 1.20.x。

## 模块单独启用

每个模块都是独立的 `JavaPlugin` 子类，在各自 `onEnable` 里 `getCommand("xxx")` 注册命令。想单独跑某一个，把 `plugin.yml` 换成对应主类即可，例如只跑商店：

```yaml
name: Mcpg
main: com.Advancedshop.Advancedshop
api-version: '1.20'

commands:
  shop:
    description: 打开商店界面
  shopadmin:
    description: 商店管理命令
```

需要注意：`getCommand()` 拿不到会抛 NPE，所以 `commands:` 段必须把该模块用到的命令全列出来。最省事的做法是每个模块复制一份 `plugin.yml`、各自打包成独立 jar。

## 目录结构

```
src/main/java/com/
├── randreward/       抽奖主体（动画、奖池、保底、持久化）
├── Advancedshop/     商店
├── afkrewards/       挂机奖励
├── eventcommander/   事件规则
├── friendbox/        好友与私信
├── giftpack/         新手礼包
├── itembinder/       物品绑定清理
├── itemcommands/     物品绑定命令
├── itemlorestats/    Lore 属性
├── uiposts/          GUI 论坛
└── common/           ItemNBTCodec 等共用工具
src/main/resources/plugin.yml
```

## 已知限制

- 只有 1.20.1 的 API 适配过，旧版本未验证。
- 多个模块共用 `plugins/Mcpg/` 数据目录，替换 `plugin.yml` 的 `name` 后数据目录也会跟着变，迁移时记得把旧目录改名。
- `RandReward` 的大文件把动画、GUI、存储写在一起（单文件数千行），后续重构空间很大。

## 许可证

MIT License，见根目录 `LICENSE`。
