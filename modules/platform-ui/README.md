# `platform-ui` · 插槽式 UI 空壳与主题引擎

- **唯一职责**：实现 `UiSlotRegistry` 与 `UiKit`，承载导航、状态/HUD、快捷工具栏（含日志导出、全部暂停与待核对资源解除入口）及设置四大插座；实现独立的主题样式 Token、组合布局与基础控件。
- **允许依赖**：仅 `platform-api`（`api-public`）。
- **核心禁区**：严禁硬编码任何插件页面、持有受限执行端口或访问游戏容器对象；严禁在巨型渲染文件堆砌像素坐标；关键交互须上报 `UI_ACTION`。
- **主规格与验收**：[specs/platform-core.md](../../specs/platform-core.md) · [specs/platform-diagnostics.md](../../specs/platform-diagnostics.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)
- **布局、输入、图集和上游源码**　见[底座开发说明](../../docs/ui-upstream/README.md)。上游完整源码独立检出，编译和运行只使用列明的适配与移植部分。
