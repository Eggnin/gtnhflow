# GTNH Flow

面向 **Minecraft 1.7.10 · GregTech New Horizons (GTNH 2.9.x)** 的模块化纯客户端自动化平台（`modId: gtnhflow`）。

- **底层平台（`modules/platform-*`）**：纯通用底座，不含任何合成、挖矿、农业或建造业务概念。
- **业务插件（`modules/feature-*`）**：平级独立插件，彼此零依赖；1 号插件为自动合成（`feature-crafting`）。
- **唯一装配点（`modules/app-bootstrap`）**：负责生命周期接线、依赖注入与插件注册；零插件也能正常启动、急停与诊断。

> **当前状态**：阶段 0 文档定稿完成（已吸收两轮独立审查并修复全部 P0/P1 阻断项），尚未开始编写代码。

## 文档导航

| 想了解或核对的问题 | 唯一权威文档 |
| --- | --- |
| 不可违背的底层架构红线 | [docs/ARCHITECTURE_RULES.md](docs/ARCHITECTURE_RULES.md) |
| 9 个模块职责与跨模块交接 | [docs/MODULE_MAP.md](docs/MODULE_MAP.md) |
| 共享契约、统一门禁、运行时、编译隔离 | [specs/platform-core.md](specs/platform-core.md) |
| 世界感知、WAILA 归属、缓存与空间权限 | [specs/platform-perception.md](specs/platform-perception.md) |
| 寻路连续租约、原子动作与 1.7.10 回执 | [specs/platform-motor.md](specs/platform-motor.md) |
| 两级异步黑匣子、分级快照与中文摘要 | [specs/platform-diagnostics.md](specs/platform-diagnostics.md) |
| 1 号插件（自动合成）白名单、规划与子域 | [specs/feature-crafting.md](specs/feature-crafting.md) |
| 开发阶段路线与全量验收清单 | [docs/ROADMAP.md](docs/ROADMAP.md) · [docs/ACCEPTANCE.md](docs/ACCEPTANCE.md) |
| 每次变更与审计记录 | [docs/CHANGELOG.md](docs/CHANGELOG.md) |
