# `app-bootstrap` · 唯一装配入口

- **唯一职责**：承载 `@Mod(modid = "gtnhflow")` 入口，在 Forge 生命周期内构造各平台实现、完成 DI 依赖注入、绑定 `platform-mixins` 钩子、将启用插件注册到 `platform-runtime` 与 `platform-ui` 插座。
- **当前 UI 装配**　接线[终端](../../docs/in-game-ui.md)的快捷键、会话、HUD 和玩家专属控制。按插件开关分别注册页面、进度、本地命令和受控授权入口。Esc 独立进入运行时的全部暂停逻辑。
- **允许依赖**：全部启用模块（全仓库唯一装配点；零插件配置下须能移除插件依赖并正常启停）。
- **核心禁区**：严禁编写业务逻辑、调度算法、渲染代码或充当全局静态服务定位器；严禁将 `api-internal` 受限端口透传给插件。
- **主规格与验收**：[specs/platform-core.md](../../specs/platform-core.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)
