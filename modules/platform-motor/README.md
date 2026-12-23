# `platform-motor` · 寻路租约与物理交互

- **唯一职责**：在客户端主线程消费 `ControlLease`（寻路步行/梯子/飞行、转向、未来持续输入）与 `ActionPermit`（开关窗、单次点击、原子转移、切槽、右键），执行四重窗口核验、MC 1.7.10 三类协议回执核对与前后槽位比对，偏差立即停手。
- **允许依赖**：仅 `platform-api`（`api-public` + 物理执行/钩子受限契约）。
- **核心禁区**：严禁自行授权、业务重试、主观外因归因或伪造位置包；严禁丢弃玩家持物、关闭归属不明窗口或直接引用其他实现模块。
- **主规格与验收**：[specs/platform-motor.md](../../specs/platform-motor.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)
