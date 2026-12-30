<div align="center">

# 小雅互联 · xiaoya_link

**把 Minecraft 服务器接进 QQ 群：聊天双向同步、群里执行指令、账号绑定、登录验证、物品发放、状态播报。**

Minecraft 服务端模组 + [AstrBot](https://astrbot.app) 插件 · 按 MC 版本分别构建，装服务端对应那一版

![MC](https://img.shields.io/badge/Minecraft-1.20.1%20%7C%201.21.1-3C8527?logo=minecraft&logoColor=white)
![Loader](https://img.shields.io/badge/Loader-Forge%20%7C%20NeoForge-EA7A00)
![Side](https://img.shields.io/badge/Side-Server%20only-555)
![License](https://img.shields.io/badge/License-MIT-2F81F7)

</div>

---

## 📥 下载：按你的服务端版本选一个 jar

只装在**服务端** `mods/`，客户端不用装。同一个仓库分支，每个版本各自编译，互不影响。

| 你的服务端 | 加载器 | 下载 | 状态 |
| --- | --- | --- | --- |
| **1.21.1** | NeoForge 21.1.x | [`xiaoya_link-mc1.21.1-neoforge-1.1.0.jar`](../../releases/latest) | ✅ 构建通过 · 已在服上运行 |
| **1.20.1** | Forge 47.x | [`xiaoya_link-mc1.20.1-forge-1.1.0.jar`](../../releases/latest) | ✅ 构建通过 · 待人实跑 |
| 其他版本 | — | — | ⏳ 按需增加，见下方「版本规划」 |

> 全部产物在 [Releases](../../releases) 里，一个版本对应一个 jar；同名 `build-*.log` 是它的构建日志。
> 认准文件名里的 `mc<版本>-<加载器>`（末尾 `-1.1.0` 是模组版本号）：`mc1.21.1-neoforge` 只给 1.21.1 的 NeoForge 用，`mc1.20.1-forge` 只给 1.20.1 的 Forge 用，装错版本服务端会直接拒绝加载。
> 1.20.1 版用真的 ForgeGradle + Forge 47.4.32 编译并做了 reobf（已核对 jar 内是生产名字），但还没在真实 1.20.1 服上跑过，第一个吃螃蟹的记得看 `logs/latest.log` 有没有 `xiaoya_link` 加载行。

---

## ✨ 能干什么

| 能力 | 说明 |
| --- | --- |
| 💬 双向聊天同步 | 游戏内聊天 → 群里（带玩家名）；群消息 → 游戏内广播 `[QQ] 昵称: 内容` |
| 🚪 上下线 / 死亡播报 | 玩家进服、退出、死亡地点与死因自动推到群 |
| 🛠 群内执行指令 | 群里 `#指令 <命令>`，OP 才有效，输出回传到群里 |
| 🔗 账号绑定 | QQ ↔ 游戏 ID 绑定，一人一号，插件面板可视化增删改查 |
| 🔒 登录验证（可开关） | 绑定后自己决定开不开：开了必须先在群里领通行证，**5 分钟有效、进服即作废**，没领就进服会被踢 |
| 🎒 物品发放 | 群里查物品（支持中文名）、指定数量 + 附魔直接发到绑定玩家背包 |
| 📊 状态播报 | 在线人数、TPS、MSPT、CPU、内存、JVM 堆、运行时长、游戏天数 |
| 🔁 配置热重载 | `.json` 改完 `/xiaoyalink reload`，不用重启服务端 |

---

## 🚀 三步装好

**1. 服务端放 mod**

把对应版本的 jar 丢进 `mods/`，启动一次服务端，会生成 `config/xiaoya_link.json`。

**2. 填三行配置**

```json
{
  "listenPort": 25566,
  "astrbotUrl": "http://127.0.0.1:25567",
  "token": "xiaoya-change-me"
}
```

`listenPort` 是模组监听端口（插件来拉数据），`astrbotUrl` 是 AstrBot 插件地址，`token` 两端必须一致。改完 `/xiaoyalink reload` 生效。

**3. 装 AstrBot 插件**

AstrBot → 插件管理 → 上传 `astrbot_plugin_xiaoya_link` 包 → 在插件面板「服务器」页填同一端口与 token → 群里发一句绑定指令即可。

`/xiaoyalink status` 可以随时在游戏里看模组自身状态，排查连接问题先看这行。

---

## ⚙️ 配置说明（`config/xiaoya_link.json`）

| 字段 | 默认 | 作用 |
| --- | --- | --- |
| `listenPort` | 25566 | 模组 HTTP 服务端口（插件侧要填一样的） |
| `astrbotUrl` | `http://127.0.0.1:25567` | 插件地址，模组把事件推给它 |
| `token` | `xiaoya-change-me` | 通信校验令牌 |
| `serverName` | `Minecraft 服务器` | 显示在群消息与面板里的服名 |
| `syncChat` | `true` | 同步游戏内聊天到群 |
| `syncJoinQuit` | `true` | 同步上下线 |
| `syncDeath` | `true` | 同步死亡信息 |
| `loginGraceTicks` | `60` | 登录验证宽限（20 tick = 1 秒，默认 3 秒），超时未通过就踢 |
| `heartbeatSeconds` | `30` | 心跳间隔 |

登录验证的通行证有效期是 **5 分钟、一次有效**：领了没进服就作废重领，进服后再退出、重进要重新领。开关在插件面板里，玩家也可以自己关。

---

## 💬 群内指令

| 指令 | 谁能用 | 作用 |
| --- | --- | --- |
| `绑定 <游戏ID>` | 所有人 | 绑定自己的游戏号 |
| `解绑` | 所有人 | 解除绑定 |
| `登录` | 已绑定 | 领取通行证（登录验证开着时才需要） |
| `状态` | 所有人 | 在线人数 / TPS / CPU / 内存 |
| `玩家` | 所有人 | 在线玩家列表 |
| `背包` / `物品 <关键词>` | 已绑定 | 查物品（中文名可搜） |
| `#指令 <命令>` | OP | 在服务端执行控制台指令 |

---

## 🧩 仓库结构

```
xiaoya_link/
├─ common/src/main/java/com/xiaoya/link/core/   # 跨版本共享核心（纯 Java 8，不碰任何 MC 类）
│   Log · Platform · BridgeConfig · LangDict · HttpBridge · ItemApi · LoginGate · Core
├─ mc1.21.1-neoforge/                           # 适配层：事件 → 核心
├─ mc1.20.1-forge/                              # 适配层：事件 → 核心
└─ .github/workflows/build.yml                  # 矩阵构建 + 自动发 Release
```

**加一个新 MC 版本 = 只写一个适配层**：`XxxPlatform implements Platform`（约 250 行，搬注册表、广播、踢人、指令执行）+ 一个 `@Mod` 入口转发事件，`build.gradle` 里加一行 `sourceSets.main.java.srcDirs += rootProject.file('../common/src/main/java')` 就吃上全部逻辑；`build.yml` 的矩阵里加一行，Release 就多一个 jar。

### 版本规划

| 版本 | 加载器 | 说明 |
| --- | --- | --- |
| 1.21.1 | NeoForge | 已支持 |
| 1.20.1 | Forge | 已支持 |
| 1.20.1 | NeoForge / Fabric | 待加（核心不用改） |
| 1.19.2 / 1.18.2 | Forge / Fabric | 待加 |
| 1.16.5 | Forge | 待加（核心已按 Java 8 写） |
| 1.12.2 | Forge | 需换老构建链，单独评估 |

需要哪个版本直接提 Issue 说一声，按这个套路加，不动核心。

---

## ❓ FAQ

**装完没反应？**
先 `/xiaoyalink status` 看模组是否自检通过，再确认 `listenPort` 没被占用、插件侧端口与 token 一致。

**群里发消息游戏里没出现？**
检查目标群是否在插件面板「群管理」里**手动绑定**到本服务器。未绑定的群，插件不回任何内容。

**登录验证没开却提示要登录？**
开关在插件面板，玩家自己也能关；通行证 5 分钟过期、一次有效，重进要重领。

**能装客户端吗？**
不需要，也不建议——纯服务端模组，客户端零改动，整合包玩家无感。

**可以商用/二次修改吗？**
MIT，随意，保留版权声明即可。

---

<div align="center">

**小雅互联** · Minecraft 服务端模组 + AstrBot 插件

</div>
