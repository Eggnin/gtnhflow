# `platform-runtime` · 会话、门禁与互斥内核

- **唯一职责**：实现 `TaskKernel`、`ConfigService`、`I18nService`，持有唯一门禁流水线（`G01–G07`），管理会话/代次、整组资源锁、精准未决限制、分档持久化、多语言、快捷键与急停，以及 `G04` 缺遥测时的自动只读探测派生。
- **允许依赖**：仅 `platform-api`（`api-public` + `api-internal`）。
- **核心禁区**：严禁硬编码具体插件或业务状态机、严禁直接发包点击、严禁引用其他实现模块；急停与释放输入不得依赖磁盘或日志健康。
- **主规格与验收**：[specs/platform-core.md](../../specs/platform-core.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)

按本次会话、目标实例和入口保管临时取物授权。锁定实际设备和可能变化的背包格、临时持物位。插件只拿到可撤销的查询视图。

`withdrawal/` 提供[共享按量取物步骤](../../docs/storage.md#共享按量取物服务)，只生成调用插件名下的动作意图。选用哪种物品、需要多少、如何使用实收结果仍由各插件决定。
