<div align="center">

# 小雅互联 · xiaoya_link

**Minecraft 服务器 + AstrBot 插件 + 自带 Web 控制台**
把服务器和 QQ 群接成一条线：游戏里的聊天、上下线、死亡能进群，群里的发言、指令、签到能进游戏。
两种接法：**模组模式**（NeoForge 1.21.1，功能最全）与 **RCON 通用模式**（任意 MC 版本 / Forge / Fabric / Quilt / Paper / 原版，不装模组）。

![mod](https://img.shields.io/badge/mod-1.0.6-blue?style=flat-square)
![plugin](https://img.shields.io/badge/plugin-1.8.0-blue?style=flat-square)
![mc](https://img.shields.io/badge/Minecraft-1.21.1%20%7C%20%E4%BB%BB%E6%84%8F%E7%89%88%E6%9C%AC-3C8527?style=flat-square)
![neoforge](https://img.shields.io/badge/NeoForge-21.1.x-DA8335?style=flat-square)
![loader](https://img.shields.io/badge/loader-Forge%20%7C%20Fabric%20%7C%20Quilt%20%7C%20Paper-DA8335?style=flat-square)
![panel](https://img.shields.io/badge/panel-25569-6f42c1?style=flat-square)
![license](https://img.shields.io/badge/license-MIT-lightgrey?style=flat-square)

[下载模组](https://github.com/725361764/xiaoya-link/releases) · [版本历史](CHANGELOG.md) · [问题反馈](https://github.com/725361764/xiaoya-link/issues)

</div>

---

## 目录

- [它能做什么](#它能做什么)
- [两种接入方式](#两种接入方式)
- [RCON 通用模式](#rcon-通用模式任意版本--任意加载器)
- [版本与兼容](#版本与兼容)
- [快速开始](#快速开始)
- [服务端配置](#服务端配置configxiaoya_linkjson)
- [群内指令](#群内指令)
- [Web 控制台](#web-控制台)
- [仓库结构](#仓库结构)
- [构建与发布](#构建与发布)
- [常见问题](#常见问题)

---

## 它能做什么

| 模块 | 能力 |
| --- | --- |
| **双向互通** | 游戏聊天 → 群（带玩家名）；群消息 → 游戏内广播（`[QQ] 昵称: 内容`）；上下线、死亡、开服关服都会推群 |
| **账号绑定** | QQ ↔ 游戏 ID 双向绑定；控制台按**游戏玩家**列人（在线优先 + 进服历史），搜索、点行就地绑 QQ，一个玩家只挂一个 QQ |
| **每日签到** | 玩家发 `签到` 从奖池领奖励：按权重随机、可一次抽 N 种、数量可设上限随机；人不在线自动寄存，上线补发 |
| **背包发放** | 模组开出物品清单接口，控制台列出整合包全部物品（内置 1.7 万条中文名，支持中文/英文/ID 搜索），可设数量、加附魔，直接 `give` 给指定玩家 |
| **登录验证** | 玩家自助开关：开启后每次进服前要在群里发 `登录` 领一张通行证（默认 5 分钟、进一次即作废），没登录 3 秒后被踢并在群里通知 |
| **群归属** | 群必须**手动绑定**到某台服务器，未绑定的群完全静默，不学习不放行 |
| **Web 控制台** | 独立端口（默认 25569），9 个页签：概览 / 服务器 / 指令与消息 / 群管理 / 绑定 / 签到 / 背包 / 配置 / 日志，密码校验，支持多服切换 |

---

## 两种接入方式

| | 模组模式 | RCON 通用模式 |
| --- | --- | --- |
| 适用服务端 | NeoForge 1.21.1（21.1.x） | **任意 MC 版本 + Forge / Fabric / Quilt / Paper / 原版** |
| 要装东西 | 服务端 `mods/xiaoya_link-1.0.6.jar` | 不装模组，服务端开 `enable-rcon=true` |
| 通信 | 模组 HTTP（`listenPort`）+ token | RCON 指令 + 跟随 `logs/latest.log` |
| 聊天/上下线/死亡同步 | ✅ 事件级 | ✅ 日志解析（需插件能读到日志文件） |
| 群消息进游戏 / `#指令` | ✅ | ✅ `say` / 原样透传 |
| 签到、背包 `give` | ✅ | ✅ |
| 登录验证 | ✅ **进服前拦截**（延后 60 tick 判定） | ⚠️ 进服后 5 秒再校验，未登录 `kick` |
| TPS / MSPT / 进程 CPU / 内存 | ✅ 模组直读 | ❌ 只能试 `tps` 指令，无则不给 |
| 物品清单 | 模组注册表（13,723 项，含整合包自定义） | 内置中文词典反推 ID（约 1.68 万条） |

一句话：**能装模组就用模组模式**，功能最全、拦截最干净；**换版本/换加载器/不想装模组就用 RCON 模式**，功能少一点但哪都能跑。

---

## RCON 通用模式（任意版本 / 任意加载器）

模组是 Java 代码，编译时绑死 NeoForge 与 MC 版本，换版本就要重写。所以插件侧做了传输抽象：同一套群同步、绑定、签到、背包、登录验证，下层可以换成 RCON。

**服务端准备**（`server.properties`）：

```properties
enable-rcon=true
rcon.port=25575
rcon.password=换成一串难猜的
broadcast-rcon-to-ops=false
```

**面板「服务器」页**把「连接方式」选成 `RCON 通用`，填：

| 字段 | 说明 |
| --- | --- |
| 主机 | 服务器地址（同机 `127.0.0.1`） |
| RCON 端口 | 默认 `25575` |
| RCON 密码 | 同上 `rcon.password` |
| 服务器日志路径 | 填了才有聊天/上下线/死亡同步；例 `/vol2/.../server/logs/latest.log`。插件必须能读到此文件（同机或挂载） |

填完点「测试 RCON」，通了会直接回显 `list` 结果。保存后立即生效，不用重载插件。

**能力边界（说清楚，免得踩坑）**：
- 能做：`say` 进游戏、`#指令` 透传、`list` 在线玩家、`give` 发放、进服 5 秒未登录 `kick`、日志驱动的聊天与上下线死亡同步
- 做不到：模组级 TPS / MSPT / 进程 CPU 内存、事件级精确拦截（只能“进服后再踢”，不是“门口挡住”）
- `give` / `tps` 这类指令依赖服务端支持；原版服没有 `tps`，状态里就不显示 TPS

---

## 版本与兼容

| 组件 | 当前版本 | 说明 |
| --- | --- | --- |
| 服务端模组 `xiaoya_link-1.0.6.jar` | 1.0.6 | 只装**服务端** `mods/`，客户端无需安装 |
| AstrBot 插件 `xiaoya_link_plugin_v1.8.0.zip` | 1.8.0 | 装进 AstrBot 插件目录，独立起 HTTP 与面板；含 RCON 通用模式 |
| Minecraft / NeoForge（模组模式） | 1.21.1 / 21.1.x | 模组基于 NeoForge 21.1.72 编译，向下兼容 21.1.x |
| Minecraft + 任意加载器（RCON 模式） | 任意版本 | 不需要模组，Forge / Fabric / Quilt / Paper / 原版均可 |
| AstrBot | 4.x | 需要 4.x 的插件 API |

**配套关系**：模组决定“能不能拦住人”“物品表给不给”，插件决定“谁绑了谁、签到奖池、面板”；两边都升级到下表版本才能用对应功能。

| 功能 | 需要模组 | 需要插件 |
| --- | --- | --- |
| 聊天/上下线互通、群指令 | 1.0.0+ | 1.5.x+ |
| 物品清单接口、背包发放 | 1.0.4+ | 1.6.0+ |
| 物品中文名 | 1.0.5+ | 1.6.2+ |
| 登录验证（进服拦截） | **1.0.6+** | **1.7.0+** |
| 签到一次抽多种 | — | 1.6.3+ |
| 群手动绑定、未绑定群静默 | — | **1.7.2+** |
| **RCON 通用模式（任意版本/加载器）** | **不需要** | **1.8.0+** |

---

## 快速开始

**1. 服务端**

- 模组模式：把 `xiaoya_link-1.0.6.jar` 放进服务端 `mods/`，重启一次，首次启动自动生成 `config/xiaoya_link.json`
- RCON 模式：`server.properties` 打开 `enable-rcon` 并设密码，记下 `logs/latest.log` 路径

**2. AstrBot 装插件**

AstrBot 里安装 `xiaoya_link_plugin_v1.8.0.zip`。模组模式填 token（两端必须一致）与服务器地址；RCON 模式在面板「服务器」页选 `RCON 通用` 再填端口、密码、日志路径。

**3. 面板绑群、绑人**

浏览器打开 `http://<NAS地址>:25569/`：
1. 「群管理」填群 ID + 选服务器 → 绑定（群 ID 可在「日志」页看到未绑定群的提示）
2. 「绑定」页点玩家 → 选 QQ → 保存
3. 「签到」「背包」页按需配置奖品和发放物品

---

## 服务端配置（`config/xiaoya_link.json`）

改完在控制台执行 `/xiaoyalink reload` 热重载，不用重启服务器。

| 字段 | 默认值 | 说明 |
| --- | --- | --- |
| `astrbotUrl` | `http://127.0.0.1:25567` | 插件 HTTP 地址，跨机填内网 IP |
| `token` | `xiaoya-change-me` | 与插件里完全一致，防伪造请求 |
| `listenHost` / `listenPort` | `0.0.0.0` / `25566` | 模组 HTTP 服务（插件连这里） |
| `itemPort` | `0` | 物品清单接口端口，0 = 自动用 `listenPort + 1` |
| `heartbeatSeconds` | `30` | 心跳间隔，插件靠它判断在线 |
| `syncChat` / `syncJoinQuit` / `syncDeath` | `true` | 聊天 / 上下线 / 死亡同步到群 |
| `announceStartStop` | `true` | 开服关服推群 |
| `loginGate` | `true` | 登录验证总闸，关掉则所有人直连进服 |
| `loginGraceTicks` | `60` | 进服后等多少 tick 再校验（60 ≈ 3 秒） |
| `loginKickMessage` | 请先在 QQ 群发送「登录」… | 未通过验证时踢人提示 |
| `serverName` | `Minecraft 服务器` | 通知与日志里显示的名字 |

---

## 群内指令

前缀可换（插件配置 `mc_cmd_prefix`，默认 `#` 用于透传原版指令）。

| 指令 | 作用 |
| --- | --- |
| `绑定 <游戏ID>` / `解绑` / `我的绑定` | 账号绑定管理（解绑会顺带清掉登录验证，避免锁死） |
| `签到` / `我的签到` | 每日奖励、连胜与累计、上次奖励 |
| `登录验证` | 查看自己的验证开关与通行证状态 |
| `开启登录验证` / `关闭登录验证` | 自助开关；开启后每次进服要先发 `登录` |
| `登录` | 领通行证（默认 5 分钟、进服一次作废，退出重进要再发） |
| `状态` / `在线` | TPS、MSPT、CPU、内存、天数、在线玩家 |
| `公告 <内容>` | 全服公告（仅 OP） |
| `帮助` / `面板` | 指令总览 / 控制台地址 |
| `#<原版指令>` | 透传到服务器控制台，例 `#list`（危险指令默认拦截，仅 OP） |

---

## Web 控制台

| 页签 | 内容 |
| --- | --- |
| 概览 | 在线玩家、TPS、CPU、内存、游戏天数、存档与运行时长 |
| 服务器 | 增加/修改/删除服务器：连接方式（模组/RCON）、端口、token 或 RCON 密码、日志路径、绑定群与 OP |
| 指令与消息 | 手动执行指令、发公告、发群消息 |
| 群管理 | 手动绑定群 → 服务器；未绑定群静默 |
| 绑定 | **玩家视角**列人 + 登录验证开关/放行/解绑 |
| 签到 | 奖池（物品 / 数量 / 权重）、每次抽几种、签到记录、离线寄存 |
| 背包 | 全物品中文搜索、数量、附魔、发给已绑定玩家 |
| 配置 | 插件主要配置项，保存即生效（服务器/token 改动需重载） |
| 日志 | 最近 200 条事件，含未绑定群提示 |

---

## 仓库结构

```
xiaoya-link/
├── src/main/java/com/xiaoya/link/   # 模组源码
│   ├── XiaoyaLink.java              # 模组入口、热重载、指令
│   ├── HttpBridge.java              # 模组侧 HTTP 服务 + 向插件推送事件
│   ├── BridgeConfig.java            # config/xiaoya_link.json 读写
│   ├── ChatSync.java                # 游戏事件 → 插件；群消息 → 游戏广播
│   ├── QqCommand.java               # 群指令在服务端执行
│   ├── ItemApi.java                 # 独立物品清单接口（给面板「背包」用）
│   ├── LangDict.java                # 扫描整合包 lang/zh_cn.json 提供中文名
│   └── LoginGate.java               # 登录验证门（v1.0.6 新增）
├── src/main/resources/META-INF/     # neoforge.mods.toml
├── .github/workflows/build.yml       # 推 main 自动构建 → Release
├── build.gradle / settings.gradle
├── gradle.properties                 # mod_version / neo_version
├── CHANGELOG.md                      # 版本历史
└── README.md
```

AstrBot 插件（`main.py` / `webui.py` / `rcon_mc.py` / `zh_cn.json` / `metadata.yaml`）以 zip 形式交付，不放进本仓库，避免与模组 Gradle 构建互相干扰——你要装的是插件 zip，不是这个仓库的 jar。

---

## 构建与发布

仓库已接好 GitHub Actions：**推送到 `main` 即自动编译**，并把 jar 与 `build.log` 发布到 Release。

```bash
# 本地构建（需 JDK 21）
./gradlew build          # 产物：build/libs/xiaoya_link-<版本>.jar
```

发版流程：改 `gradle.properties` 的 `mod_version` → 同步改 `.github/workflows/build.yml` 里的 tag（两处）→ 推 main → 等 Actions 出 jar。

---

## 常见问题

**插件状态页显示连不上服务器？**
模组没启、`listenPort` 与插件 `mc_port` 不一致、`token` 两边不同，三者占一个就会这样。

**换了 MC 版本 / 用 Forge / Fabric / Paper，模组装不上怎么办？**
改用 RCON 通用模式：面板把连接方式切成 `RCON 通用`，服务端开 `enable-rcon` 即可，不用模组。

**RCON 模式群里没同步聊天和上下线？**
日志路径没填或插件读不到（跨机、路径写错、权限不足）。只填 RCON 的三项也能用指令、签到、背包，只是没有实时事件。

**面板「背包」拉不到物品？**
物品接口走 `listenPort + 1`（默认 25567 = 监听+1，可在 `itemPort` 指定），确认端口放行；模组需 1.0.4 以上。

**物品名是英文？**
插件需要 1.6.2+ 的内置中文词典（1.7 万条，从整合包汉化 + 原版语言表提取）。整合包本身没翻译的冷门变体仍会回落英文。

**开了登录验证，玩家进不去？**
先让玩家在群里发 `登录`；若被锁在门外，控制台「绑定」页点该玩家「放行」一次即可。插件彻底连不上时模组默认放行，不会把整服人挡在外面。

**群里说话没反应？**
该群未绑定。面板「群管理」手动绑定后才收发消息，未绑定群完全静默。

---

<div align="center"><sub>小雅互联 · 服务端模组与 AstrBot 插件同源维护，版本以 Release 为准</sub></div>
