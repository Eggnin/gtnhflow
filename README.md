# GTNH Flow

面向 **Minecraft 1.7.10 · GregTech New Horizons (GTNH 2.9.x)** 的模块化纯客户端自动化平台（`modId: gtnhflow`）。

- **底层平台（`modules/platform-*`）**：纯通用底座，不含任何合成、挖矿、农业或建造业务概念。
- **业务插件（`modules/feature-*`）**：平级独立插件，彼此零依赖；1 号插件为自动合成（`feature-crafting`）。
- **唯一装配点（`modules/app-bootstrap`）**：负责生命周期接线、依赖注入与插件注册；零插件也能正常启动、急停与诊断。

> **当前进度**　阶段 2 正在联调真实感知、客户端钩子与动作回执。运行时及黑匣子已有模拟测试。原版单箱取物仍需完成窗口身份核验和 GTNH 2.9.2 实机验收。详见[验收清单](docs/ACCEPTANCE.md)。
>
> [离线交互原型](docs/ui-prototype/README.md)使用模拟数据。游戏内 UI 和自动合成插件尚未实现。

## 本地检查

在仓库根目录用 PowerShell 分别检查默认装配与零插件装配。构建环境和模组版本见 [gradle.properties](gradle.properties)。

```powershell
.\gradlew.bat verifyModuleBoundaries check
.\gradlew.bat -PgtnhflowEnableCraftingPlugin=false verifyModuleBoundaries check
```

各 Gradle 子项目将 JUnit 报告写入各自的 `build/reports/tests/test/`。以上命令不部署游戏，也不代表已通过实机验收。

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
