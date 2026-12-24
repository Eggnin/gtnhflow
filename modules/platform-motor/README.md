# `platform-motor` · 寻路租约与物理交互

- **唯一职责**：在客户端主线程消费 `ControlLease`（寻路步行/梯子/飞行、转向、未来持续输入）与 `ActionPermit`（开关窗、单次点击、原子转移、切槽、右键），执行四重窗口核验、MC 1.7.10 三类协议回执核对与前后槽位比对，偏差立即停手。
- **允许依赖**：仅 `platform-api`（`api-public` + 物理执行/钩子受限契约）。
- **核心禁区**：严禁自行授权、业务重试、主观外因归因或伪造位置包；严禁丢弃玩家持物、关闭归属不明窗口或直接引用其他实现模块。
- **主规格与验收**：[specs/platform-motor.md](../../specs/platform-motor.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)

## 装配与验证边界

- 装配在客户端主线程接入会话生命周期、回执、同步和 tick。向 `PlatformMotorService` 只注入续租回调 `BiFunction<ControlLease, Long, LeaseRenewalStatus>`，向 `Mc1710MotorPlayerController` 注入与感知共用的 `Function<ItemStack, Optional<ItemKey>>`。解析失败保留未知槽位。
- `PlatformMotorService` 实现受限的 `MotorTaskRevocation`。主线程仅撤销匹配会话、任务和代次的控制，保留玩家窗口和持物。生产动作端继续让窗口操作与移动互斥。
- G07 后按协议核对 `AtomicResourceScope`。光标指容器交易中的临时持物栈。整堆快速转移按真实槽号发起一次模式 1 操作，核对空光标和背包变化，不移动鼠标。原生转移暂无更窄的证据，须显式覆盖设备和全部 36 个候选背包槽，缺少范围时拒绝发送。
- `capturePlayerFieldState` 只向现场诊断提供主线程复制的玩家状态，不能作为交易回执。维度不符或玩家不可用时返回空。
- G06 根据请求方向核对权限。箱内拾取、整堆取出和将已确认持物放入玩家背包都要求 `EXTRACT`。背包索引必须映射到真实窗口槽号。窗口操作、未确认操作和连续控制互斥。
- 真实客户端尚无可核验的开窗目标、完整同步与交易号来源，`supportsVerifiedWindowProtocol()` 与默认协议适配器均拒绝执行。请求参数不能自行解锁。不要从准星、最近请求或同名容器推断身份。流体交互还缺少手持物与实际流体变化的对应证据。
- `onWindowItemsSynced` 只接收本轮可信全量快照，包括真实容器槽号、玩家主背包 0–35 和光标。单槽包不能直接当作完整重同步。窗口身份、重复回执和槽位变化的测试使用模拟控制器。GTNH 2.9 实机仍需独立验收。
- 移动规划只读主线程复制的有限拓扑，逐 tick 复核玩家、下一步和目标。只使用玩家已开启且获准的原生飞行。未实测的持续攻击和使用动作保持禁用。
