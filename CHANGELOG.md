# 更新日志

## v1.1.0 — 多版本矩阵

**架构重构：一个核心，按 MC 版本分别出包**

- 新增 `common` 共享核心（8 个文件，纯 Java 8，不依赖任何 Minecraft 类）：HTTP 桥、配置、语言词典、物品接口、登录门、平台抽象
- 新增 `mc1.21.1-neoforge` 模块：把原来的单工程收进独立子工程，jar 名 `xiaoya_link-mc1.21.1-neoforge.jar`
- 新增 `mc1.20.1-forge` 模块：Forge 47.x 适配层，jar 名 `xiaoya_link-mc1.20.1-forge.jar`
- CI 改成矩阵构建：每个模块用各自的 JDK（NeoForge 21 / Forge 17），所有 jar 汇总到一个 Release
- 移除根目录旧单版本工程（`build.gradle`、`settings.gradle`、`src/main/java/com/xiaoya/link/*`），避免与模块重复
- 补充 MIT LICENSE 与 `.gitignore`

**说明**：v1.0.x 只有 NeoForge 1.21.1。以后加版本不改核心，只加适配层。

## v1.0.6 — 2026-12-29

- 注册登录验证门监听；`status` 输出增加验证开关状态
- 未在群里发「登录」的玩家进服后被移出

## v1.0.5

- 登录门宽限改为可配置；修正物品接口字段

## v1.0.4

- 物品接口返回附魔清单与中文词条数

## v1.0.3

- 修正 README 端口说明

## v1.0.2

- 支持 `/xiaoyalink reload` 热重载配置

## v1.0.1

- 首次发布：聊天双向同步、上下线 / 死亡播报、群内 OP 指令
