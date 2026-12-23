# `platform-api` · 纯通用契约层

- **唯一职责**：定义深度不可变基础模型与跨模块接口，并物理分为 `api-public`（全员可见的意图、视图、快照、门禁、UI 插座契约）与 `api-internal`（仅运行时、执行端与钩子可见的受限执行/探测/转发契约）。
- **允许依赖**：零项目内模块依赖；仅 JDK 与经审阅的无状态通用类型。
- **核心禁区**：严禁放实现类、IO、Minecraft 世界对象、第三方模组类名或任何业务概念；受限类型不得经公共签名泄漏。
- **主规格与验收**：[specs/platform-core.md](../../specs/platform-core.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)
