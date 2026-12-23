# `platform-mixins` · 极薄字节码注入转发层

- **唯一职责**：仅在必要注入点（WAILA 回包拦截、静默窗口辅助）提取并复制最少值，转发至 `platform-api` 受限钩子契约并应用即时返回值。
- **允许依赖**：仅 `platform-api`（必要公共值 + 受限钩子契约）与 `compileOnly` 目标类。
- **核心禁区**：严禁写缓存策略、业务判断、任务状态或插件引用；网络回调不得访问世界或 GUI 对象；未绑定或目标缺失时保留玩家原行为。
- **主规格与验收**：[specs/platform-core.md](../../specs/platform-core.md) · [specs/platform-perception.md](../../specs/platform-perception.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)
