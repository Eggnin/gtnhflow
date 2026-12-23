# `platform-diagnostics` · 两级异步黑匣子

- **唯一职责**：实现 `DiagnosticsSink`，异步写入 `world-sessions/<时间>_<SessionId>/` 与 `sessions/<时间>_<TaskId>/` 时间线、节流分级压缩快照与中文 `summary.md`，提供有界队列故障告警；不采集凭据与聊天，按原始坐标本地保存。
- **允许依赖**：仅 `platform-api`（`api-public`）。
- **核心禁区**：严禁访问游戏世界对象、严禁在主线程同步写盘或压缩、严禁调度或恢复任务、严禁因写盘故障阻塞急停。
- **主规格与验收**：[specs/platform-diagnostics.md](../../specs/platform-diagnostics.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)
