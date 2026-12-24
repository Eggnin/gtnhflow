# `platform-ui` · 插槽式 UI 底座与主题引擎

- **唯一职责**　实现 `UiSlotRegistry` 与 `UiKit`，提供导航、状态/HUD、快捷工具栏及设置四类插槽，维护主题、布局、控件和输入处理。
- **当前状态**　[游戏内终端](../../docs/in-game-ui.md)提供黑白两种外观。`UiClient` 负责开窗、按键和 HUD，`UiHost` 管理插槽，`PanelSurface` 统筹绘制与输入。宿主命令与插件命令分离。
- **允许依赖**：仅 `platform-api`（`api-public`）。
- **核心禁区**：严禁硬编码任何插件页面、持有受限执行端口或访问游戏容器对象；严禁在巨型渲染文件堆砌像素坐标；关键交互须上报 `UI_ACTION`。
- **主规格与验收**：[specs/platform-core.md](../../specs/platform-core.md) · [specs/platform-diagnostics.md](../../specs/platform-diagnostics.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)
- **内嵌实现**　UniGUI v1.8.1 的 Java 8 子集位于 [adapter/unigui](src/main/java/com/gtnhflow/platform/ui/adapter/unigui)。控件、分栏、虚拟列表和图视口通过适配器接入。玩家无需安装额外的 UniGUI 模组。运行 `:platform-ui:check` 同时核验合并开发包。
- **布局、输入、图集和上游源码**　见[底座开发说明](../../docs/ui-upstream/README.md)。上游完整源码独立检出，编译和运行只使用列明的适配与移植部分。
