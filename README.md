# xiaoya_link（小雅互联）

Minecraft NeoForge 1.21.1 **服务端**模组 + AstrBot 插件，实现游戏内与 QQ 群双向互通。

- 游戏内聊天 / 上下线 / 死亡 / 开服关服 → 推送到 AstrBot 插件 → 群里
- 群消息 → 游戏内广播 `[QQ] 昵称: 内容`
- 群内 `#指令`（OP）→ 服务器执行并回传输出
- 配置：`config/xiaoya_link.json`（astrbotUrl / token / listenPort / heartbeatSeconds …）
- 插件端：`astrbot_plugin_xiaoya_link`

构建产物：`build/libs/xiaoya_link-1.0.0.jar`，丢进服务端 `mods/` 即可，客户端无需安装。
