# `platform-ui` — 插槽式全新 UI 外壳与样式引擎

## 唯一职责
实现 `platform-api` 中的 `UiSlotRegistry` 与 `UiKit`：
- `shell/`：完全不懂业务的空壳主窗口与 4 大标准扩展插座宿主（导航入口、状态/HUD 卡片、快捷工具栏、设置分区）；
- `theme/`：独立视觉样式 Token（配色、字体、圆角、间距、阴影、动效），支持整套 UI 零业务改动换皮；
- `widgets/`：可组合布局容器与标准化基础控件（按钮、列表、进度条、卡片、弹窗、搜索框）。

## 允许依赖
- 仅 `modules/platform-api`。

## 严禁事项（AI 红线）
- 严禁在 UI 外壳中硬编码任何具体业务页签（如“合成页”“挖矿页”）；
- 严禁直接引用任何规划器、执行器、世界扫描器、Minecraft `TileEntity` / `Container` 或 `feature-*` 插件；
- 严禁在巨型单文件里手算满屏魔法像素坐标；
- 所有关键用户交互必须通过 `DiagnosticsSink` 上报 `UI_ACTION`。
