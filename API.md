# xiaoya_link HTTP 接口速查

模组在服务端开两个端口：

| 端口 | 用途 | 默认值 |
| --- | --- | --- |
| `listenPort` | 主桥（心跳、事件推送、`/api/status`、`/api/push`、`/api/login_check`） | 25566 |
| `listenPort + 1`（可 `itemPort` 覆盖） | 数据接口（物品、时长、背包、图标、地图） | 25567 |

数据接口全部接受 `X-Token` 头或 `?token=`，与配置里的 `token` 一致（留空则不校验）。AstrBot 插件就是打这个端口，不需要你手动调。

## 主桥

- `GET /api/status` — TPS / MSPT / CPU / 内存 / 在线玩家 / 运行时长 / 游戏天数
- `GET /api/login_check?name=` — 登录验证门（返回 `pass`，门禁关或插件不可达时 fail-open）
- `POST /api/event` — 由插件推模组向群里发事件（进服、退服、聊天、死亡、开服关服）
- `POST /api/push` — 插件指令游戏内广播 / 发指令 / 踢人

## 数据接口

### 物品与困魔

- `GET /api/items[?refresh=1]` — 物品注册表 + 困魔注册表（带中文名对照）
- `GET /api/icon?id=minecraft:stone[&kind=block]` — 直接从 mods 里的 jar 取纹理 png，找不到 404

### 玩家时长

- `GET /api/playtime` — 每个玩家的累计时长：
  - `seconds` 累计秒数（读 `world/stats/<uuid>.json` 里的 `minecraft:play_time`，tick / 20，**含本次在线时长**）
  - `online` / `session_seconds` 本次在线
  - 名字通过 `world/usercache.json` 的 uuid 反查

### 在线玩家与坐标（地图标点用）

- `GET /api/players` — `name` / `dim` / `x` / `y` / `z` / `yaw` / `online_seconds`

### 玩家背包

- `GET /api/inventory?player=<名字>[&offline=1]`
  - 在线：在服务端主线程读 `Player.getInventory()`，含快捷栏 9 + 背包 27 + 护甲 + 副手 + Curios 饰品栏（反射，未装就跳过）
  - 离线：直接读 `world/playerdata/<uuid>.dat`（gzip NBT）
  - 容器类物品递归展开：`minecraft:container` / `block_entity_data.Items`（1.21.1 组件）/ NBT `Items`（1.20.1）
  - **精妙背包**：物品本身不带内容，按 `BackpackItem.getContentsUuid(stack)` 拿到 UUID，再到 `world/data/backpackContents.dat` 里查，过滤掉 `*_upgrade`
  - 返回 `{ok, player, source: online|save, inventory:{groups:[{group,label,items:[{id,count,desc,damage,max_damage,enchants,contents}]}], total}}`

### 世界地图

- `GET /api/map` — 扫描进度与地图信息（`status` / `progress` / `chunks_total` / `x0` / `z0` / `step` / `width` / `height` / `has_image`）
- `GET /api/map/scan[?rebuild=1]` — 开始扫描（后台线程，不卡服务器）
- `GET /api/map/image` — 地图 PNG（未就绪 404）

渲染方式：扫 `world/region/*.mca` → 区块 `Heightmaps.MOTION_BLOCKING` 取地表 y → section palette + data 取方块 → 从 jar 里取该方块纹理平均色 → 按高度微调明暗。结果缓存在 `config/xiaoya_link_map.png`，重启不重扫。

## 新增一个 MC 版本 / 加载器

1. 新建 `mc<版本>-<加载器>` 模块，依赖 `:common`
2. 写一个 `Platform` 实现（`players()` 填坐标、`worldDir()`、`inventory()` 读原版槽位 + 容器）
3. 写一个 `@Mod` 入口，把 `ServerStarted / ServerStopping / tick / 事件` 转发给 `Core`
4. CI 矩阵里加一行，发版时自动多一个 jar

核心（HTTP 桥、配置、词典、物品、时长、背包、地图、登录验证）一行不用改。
