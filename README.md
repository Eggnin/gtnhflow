# GTNH Flow

**GTNH Flow**（`modId: gtnhflow`）是面向 **Minecraft 1.7.10 · GregTech New Horizons (GTNH)** 的新一代**模块化纯客户端自动化平台**。

它不再绑定俯视建造或单一巨型单体架构，而是彻底拆分为 **「纯通用平台底座（Platform）」** 与 **「可插拔业务功能（Features）」** 两层世界：
- **底层平台**：只负责世界感知（复用 WAILA / HoloInventory / FindIt）、寻路与静默交互、任务互斥与分档运行时、全量异步黑匣子诊断、以及插槽式可换皮 UI 外壳——完全不懂任何具体业务。
- **上层插件**：自动合成（`feature-crafting`）作为 1 号独立插件挂载到底座上；未来新增任何功能均以独立插件插拔，零修改底座与 UI 底层。

## 仓库目录总览

```text
gtnhflow/
├── AGENTS.md                   # AI 代理强制前置阅读入口
├── README.md                   # 本文件
├── docs/                       # 治理宪法、模块分工地图、更新日志与路线图
│   ├── ARCHITECTURE_RULES.md   # ⚠️ 底层架构宪法（锁定，非授权禁改）
│   ├── MODULE_MAP.md           # 目录分类、所有权边界与多 AI 协作规范
│   ├── CHANGELOG.md            # 结构化变更日志（最新置顶）
│   └── ROADMAP.md              # 阶段性推进路线（可随进度演进）
├── specs/                      # 各模块/插件独立规格与刻意限制白名单
│   ├── platform-diagnostics.md # 全量黑匣子日志格式、快照与原因码规范
│   └── feature-crafting.md     # 合成插件支持白名单与拒绝边界
└── modules/                    # 物理隔离的代码模块（每目录内含 README.md 边界卡）
    ├── platform-api/           # 底座 1：纯通用契约层（含 UI 控件契约与门禁协议）
    ├── platform-diagnostics/   # 底座 2：全量异步黑匣子与中文根因摘要
    ├── platform-perception/    # 底座 3：世界感知（WAILA / 仓储 / 拓扑 / 权限）
    ├── platform-motor/         # 底座 4：寻路移动与静默容器交互
    ├── platform-runtime/       # 底座 5：任务互斥内核 + 分档配置/多语言/按键
    ├── platform-ui/            # 底座 6：插槽式全新 UI 外壳 + 独立主题样式
    ├── platform-mixins/        # 底座 7（极薄）：纯事件转发 Mixin 钩子层
    ├── feature-crafting/       # 插件 1：自动合成（配方规划 + 液体/多方块子引擎 + UI 插件）
    └── app-bootstrap/          # 顶层装配胶水（@Mod("gtnhflow")，仅接线不写业务）
```

> **当前仓库阶段**：治理文档与模块目录契约审阅期（尚未开始编写实现代码，欢迎多方架构评审）。
