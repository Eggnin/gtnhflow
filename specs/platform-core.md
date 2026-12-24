# 平台核心规格书（`platform-api` / `platform-runtime` / `platform-ui` / 编译隔离）

本文件是共享契约、统一门禁（`G01–G07`）、运行时会话与锁、插槽 UI 及编译隔离的**唯一权威规格**。

---

## 1. 公共契约 vs 受限端口（依赖倒置与最小可见性）

| 契约分组 | 内容 | 可见方 |
| --- | --- | --- |
| **公共契约（`api-public`）** | 不可变值（`BlockPos3`、`ItemKey`、`FluidKey`、`SlotSnapshot`）、身份对象、`TaskKernel`、`FlowTask`、`ActionRequest`、`GateCheck/Decision/Reason`、`WorldPerception`（只读）、`DiagnosticsSink`、`ConfigService`、`I18nService`、`UiSlotRegistry`、`UiKit`、`UiThemeTokens` | 所有底座模块与业务插件 |
| **受限执行端口（`api-internal`）** | 物理执行端口（`MotorService` 执行端）、主动探测发送端口、`ActionPermit` / `ControlLease` 签发接口、Mixin 转发钩子契约 | 仅 `platform-runtime`、对应执行模块、`platform-mixins` 与 `app-bootstrap`；**插件与 UI 严禁可见** |

### 核心身份与值约束
- **`WorldKey`**：单机按存档身份+玩家、多人按服务器档案+玩家稳定隔离持久化；仅用于配置存储，不可作执行凭据。
- **`SessionId` / `DimensionId`**：每次进世界、重连、切维度、重生或玩家实体替换分配新会话，旧会话与旧缓存立即失效。
- **`TaskId` + `generation`**：暂停、取消、急停或失效时废止旧代次，恢复使用新代次。
- **`StepId` / `ActionId`**：每次原子尝试分配唯一 `ActionId`（重试另分配并关联前次），禁止用时间戳替代唯一号。
- **`TargetRef` / `ResourceKey`**：`TargetRef` 绑定会话、维度、坐标/端点与实例版本；`ResourceKey` 归并共享物理资源（如大箱两半共用同一 `ResourceKey`）用于锁与未决限制。
- **`ContainerSessionId`**：开窗确认后分配，绑定任务、目标、`windowId` 与本次开窗序号；换窗立即作废，防止服务器复用 `windowId`。
- **窗口身份交接**　任务通过 `TaskExecutionView.lastOutcome()` 读取 `ActionOutcome.containerSessionId()`。只有已确认且仍与当前任务和目标匹配的有效窗口才能随结果返回。关窗或未确认的结果不提供窗口身份。后续点击、关窗仍须用该身份重新过门，历史回执不授予下一次操作权限。
- **`ItemKey` / `FluidKey`**：按注册名 + meta + 影响等价性的 NBT 精确比较（未知标签按全内容比对，禁止按显示名合并）；数量与身份分离，非负防溢出，严格区分未知、空槽与零数量。
- **异步计算版本号**：规划、索引等后台异步计算必须携带单调请求号，旧版本结果返回时一律丢弃，严禁反盖最新 UI 或状态。

---

## 2. 两类受控执行模型与五态动作结果

### 2.1 原子离散动作 vs 连续控制租约
为适配 Minecraft 1.7.10 实时交互并避免每 tick 刷爆门禁与日志，执行授权明确分为两类：

| 执行类型 | 适用行为 | 授权与消费方式 |
| --- | --- | --- |
| **原子离散许可（`ActionPermit`）** | 开窗、单次点击、关窗、右键交互、单次原生转移、快捷栏切槽、单次主动探测 | 由 `G07` 在主线程签发一次性许可并当次消费，不可缓存或重放，绑定目标、参数与动作号 |
| **连续控制租约（`ControlLease`）** | 寻路步行/梯子/飞行、视角平滑转向、未来插件的持续左键挖掘 | 过一次完整门禁签发短周期租约（如 10～20 tick 或至下一路点，带明确截止时刻与停止条件）；租约到期续签时轻量复核会话、急停、路径有效性，不每 tick 分配新 `ActionId` 或重走 7 门；急停、玩家按键接管或偏离条件时即时撤销 |

### 2.2 原子动作五态结果（严禁合并或猜想）
| 状态 | 含义 | 允许后续 |
| --- | --- | --- |
| `NOT_SENT` | 确认未发出（如门禁拒绝或发送前中止） | 按需另建新 `ActionId` 重新过门 |
| `PENDING` | 已发出，等待协议确认证据 | 只等待证据，**严禁重发** |
| `CONFIRMED` | 已按对应协议核实本次动作的实际效果 | 按 `ActionId` 只结算一次，仅当前有效步骤可据实推进 |
| `REJECTED` | 收到明确拒绝且排除生效 | 同步现场后重新决策 |
| `UNKNOWN` | 超时、抛错且发送边界不明、或观察证据冲突 | **严禁自动重发、假定回滚或盲目补偿**；仅对受影响 `ResourceKey` 挂起未决限制 |

一次许可只允许发起一次独立操作。包数不能证明整步完成。若协议允许部分完成，且本次操作引起的变化均可核实、符合授权和预期，则只确认实际完成量。调用方据此判断步骤是否完成，剩余工作须重新过门，禁止整批重放。

---

## 3. 统一显式门禁流水线（`G01–G07`）

`platform-runtime` 持有唯一门禁执行器，按固定顺序执行，拒绝即短路并仅上报一条主 `GATE_REJECT`：

| 门号 | 核验内容与事实提供方 | 典型拒绝原因码 |
| --- | --- | --- |
| `G01` | `runtime`：会话、维度、任务代次、期限、急停与玩家接管状态 | `SESSION_STALE`、`TASK_REVOKED`、`EMERGENCY_STOPPED` |
| `G02` | `runtime`：诊断健康与队列预留、动作已注册、插件白名单、玩家对该目标及动作的授权 | `DIAGNOSTICS_DEGRADED`、`ACTION_UNSUPPORTED`、`ACCESS_DENIED` |
| `G03` | `runtime`：资源别名归并、锁互斥、受影响 `ResourceKey` 无未决限制；首次通过 `G01–G02` 后整组全有或全无取锁 | `RESOURCE_BUSY`、`UNRESOLVED_EFFECT` |
| `G04` | `perception`：区块已加载、目标实例未变、仅核验本动作必需且适用的证据来源、时效和版本 | `CHUNK_UNLOADED`、`TARGET_CHANGED`、`EVIDENCE_STALE`、`EVIDENCE_UNKNOWN` |
| `G05` | 插件贡献的纯业务只读检查（如工艺条件、余量去向），只可收紧不得覆盖前序拒绝 | `插件ID.规则名` |
| `G06` | `motor`（或 `perception` 探测限额）：物理可达站位、距离、可点击面、当前窗口与光标、或探测频控/并发配额 | `NAV_HIGH_ALTITUDE`、`NAV_ALL_FACES_BLOCKED`、`WINDOW_CHANGED`、`PROBE_LIMIT` |
| `G07` | `runtime`：主线程最终复用校验易变前提、核对绑定参数与诊断预算，签发 `ActionPermit` 或 `ControlLease` | `PERMIT_INVALID`、`REQUEST_CHANGED` |

### 缺少证据时如何处理

1. **先判断能否补齐。** 明确不适用的字段不参与检查，缺失的必需字段仍记为未知。仅当必需遥测过期或未知、允许查看且有可用来源时，`runtime` 才安排刷新。无法获取时在 `G04` 拒绝并说明缺少的字段和原因。
2. **先释放，再等待。** 原动作保持 `NOT_SENT`，原步骤进入 `WAITING`，保留任务代次。先释放本次申请的整组锁和未用诊断预留，再按[感知规格](platform-perception.md)复用被动刷新或派生一次只读探测。主动探测有独立 `ActionId`，完整经过 `G01–G07`，不要求预先持有待查数据，也不得再派生探测。
3. **限定次数和期限。** 同一代次、同一步骤最多自动补查一次，重检不重置次数或期限。刷新结束先释放探测锁和未用预留。只有证据可归属、满足要求且原会话和代次有效时，才唤醒一次，以新 `ActionId` 从 `G01` 重检。探测被拒、必需字段仍缺失或超时均结束等待并报因。玩家暂停进入 `PAUSED`，与取消、急停或会话失效一样废止旧代次，迟到结果不得唤醒旧步骤。

### 预览与清理

- UI 预览和规划可复用 `G04/G05` 纯检查，只返回候选与淘汰理由，不取锁、不触发探测、不签发许可。
- 任何门禁拒绝时，释放本次新取得的整组锁及未用诊断预留。等待锁时禁止持有部分锁。等待、拒绝、超时和唤醒均通过 `DiagnosticsSink` 留痕。

---

## 4. 任务状态机、撤销顺序与未决限制解除

- **任务状态**：`QUEUED` → `RUNNING` ⇄ `WAITING` / `PAUSED` / `RECONCILING` → 终态（`SUCCEEDED` / `FAILED` / `CANCELLED`）。终态只结算一次，迟到回执仅追加世界日志，绝不复活旧任务。
- **撤销顺序（急停 / 玩家接管 / 切世界）**：
  1. 立即废止任务代次、停止新派发、撤销活动 `ControlLease` 并释放全部本模组模拟输入（保留玩家真实按键）；
  2. 不代为点击、不丢弃光标持物、不关闭归属不明的窗口；
  3. 已发送未确认操作记录边界并挂起精确 `ResourceKey` 未决限制，随后释放任务锁；
  4. 急停与释放输入绝不依赖磁盘、日志或网络健康。
- **未决限制（精准隔离 + UI 明确出口）**：
  - 锁释放不代表未决限制解除；未决限制**仅隔离受影响的精确 `ResourceKey` 及其物理别名**（不轻易扩散为整档只读，除非无法界定任何资源边界）；
  - 解除方式：① 收到后续可信同步证据确认现场一致自动解除；② 在 `platform-ui` 顶部工具栏/状态插座提供**「待核对资源」弹窗**（定位目标坐标、展示预期 vs 实测、由玩家确认现场后一键解除）。
- **插件拔插与分档存储**：配置带格式版本号，异步原子落盘；拔掉插件时**保留其原有持久化文件原件不删除**，重装后先核对现场再允许恢复。

---

## 5. 插槽式 UI 契约（`platform-ui`）

- 暴露 4 大标准插座：**导航入口**、**状态/HUD 卡片**（含未决限制告警）、**快捷工具栏**（含急停、打开本地黑匣子日志目录、待核对资源入口）、**设置分区**。
- 插件按 `(pluginId, entryId)` 注册与注销，重复 ID 报冲突，注销时彻底清理视图与订阅。
- 主题 Token（配色、字体、圆角、间距、边框、动效）与布局容器、通用控件三分离；所有关键交互上报 `UI_ACTION`。
- 插件通过 `UiViewHandle.panel()` 提供带单调版本号的不可变 `UiPanelModel`。按钮按声明顺序展示，命令只送回当前挂载的同一入口。卸载、重新注册或内容变化后，旧画面的点击失效。插件不能借界面通道复位急停或解除资源限制。
- 打开平台面板时，运行时继续接收回执、检查超时与释放控制，暂缓新动作及刷新唤醒。普通排队任务保留。玩家接管和急停规则始终优先。操作与验证方法见[游戏内控制台](../docs/in-game-ui.md)。

---

## 6. 编译隔离与架构验收（适配 1.7.10 RFG）

为兼顾 Minecraft 1.7.10 `gtnhconvention` / RetroFuturaGradle（RFG）工程稳定性与零漏网之鱼的强隔离，采用**双保险策略**：

1. **Gradle 粗粒度物理隔离**（保持 Mixin `refmap`、`reobfJar` 与 Jabel 降级编译稳定）：
   - `platform-api-public`（零项目内依赖，零 MC/第三方依赖）
   - `platform-api-internal`（仅依赖 `platform-api-public`）
   - 6 个底座实现模块（`platform-diagnostics`、`platform-ui` 仅依赖 `api-public`；`platform-runtime`、`platform-perception`、`platform-motor`、`platform-mixins` 依赖 `api-public` + `api-internal`，彼此实现互不可见）
   - `feature-crafting`（仅依赖 `api-public`，看不见任何 `api-internal` 与平台实现）
   - `app-bootstrap`（唯一可见全部启用模块的装配点）
2. **自动化字节码架构测试（JUnit 阶段 100% 强制校验）**：
   - 在 `test` 任务中通过字节码依赖扫描校验更细粒度的禁边：插件 `core/` 不引用 `ui/` 或 `adapter/` 实现、第三方模组类名不逃出 `adapter/` 与 `platform-mixins`、不存在静态全局服务定位器、依赖图绝对无环，并配齐反例验证（`B01`）。
3. **工程基线登记**：阶段 1 首次构建前记录目标 GTNH 2.9 版本、Forge 版本、构建/运行 JDK、Gradle 插件版本与已实测的外部模组版本清单。
