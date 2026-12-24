# GTNH Flow 模块地图与协作边界（MODULE_MAP）

遵循 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)。修改任意模块前，必须先读该模块目录下的 `README.md` 边界卡及对应主规格。

---

## 1. 各模块及唯一责任

| 模块 | 唯一职责 | 严禁承担 | 主规格 |
| --- | --- | --- | --- |
| [platform-api](../modules/platform-api/README.md) | 公共与受限契约、不可变模型、门禁/UI/钩子接口 | 实现类、游戏对象、IO、业务概念 | [platform-core.md](../specs/platform-core.md) |
| [platform-runtime](../modules/platform-runtime/README.md) | 会话、代次、唯一门禁执行器、锁与未决限制、共享按量取物步骤、分档配置/语言/按键 | 具体业务判断、发包点击 | [platform-core.md](../specs/platform-core.md) |
| [platform-perception](../modules/platform-perception/README.md) | 被动证据、受控探测、WAILA/仓储适配、空间权限事实、稀疏拓扑 | 控制玩家、点击容器、选配方 | [platform-perception.md](../specs/platform-perception.md) |
| [platform-motor](../modules/platform-motor/README.md) | 连续控制租约（寻路/转向）、原子交互、静默窗口核对、差异即停 | 自行授权、业务重试、主观归因 | [platform-motor.md](../specs/platform-motor.md) |
| [platform-diagnostics](../modules/platform-diagnostics/README.md) | 两级异步黑匣子、分级快照压缩、证据归因、健康告警、中文摘要 | 读写游戏世界、调度或恢复任务 | [platform-diagnostics.md](../specs/platform-diagnostics.md) |
| [platform-ui](../modules/platform-ui/README.md) | 四大插座宿主、独立主题 Token、布局容器、基础控件，未决限制解除入口待接入 | 硬编码具体插件页、持有执行端口 | [platform-core.md](../specs/platform-core.md) |
| [platform-mixins](../modules/platform-mixins/README.md) | 必要注入点的参数提取与受限钩子即时转发 | 缓存策略、业务逻辑、插件引用 | [platform-core.md](../specs/platform-core.md) |
| [feature-crafting](../modules/feature-crafting/README.md) | 1 号插件：白名单内自动合成规划、预留、子引擎、专属适配与 UI 页面 | 直接操作游戏、调用平台实现、跨插件 | [feature-crafting.md](../specs/feature-crafting.md) |
| [feature-storage](../modules/feature-storage/README.md) | 按玩家指定的来源、物品数量或流体量请求移动、瞄准、开窗、分步转移及关窗 | 修改授权、操作游戏、持有受限端口或调用其他插件 | [feature-storage.md](../specs/feature-storage.md) |
| [app-bootstrap](../modules/app-bootstrap/README.md) | `@Mod("gtnhflow")` 入口、DI 构造接线、钩子绑定与插件注册 | 业务逻辑、调度决策、渲染 | [platform-core.md](../specs/platform-core.md) |

---

## 2. 跨模块交接表（避免扯皮与重复造轮子）

| 问题 | 唯一责任流转 |
| --- | --- |
| 谁能操作什么 | `runtime` 持有玩家分档授权 → `perception` 解析目标与区域事实 → 插件提供白名单 → `runtime` 在 `G02` 裁决 |
| 缺少新鲜机器遥测怎么办 | `G04` 报 `EVIDENCE_STALE/UNKNOWN` → `runtime` 自动派生短生命周期只读探测步骤 → `perception` 消费探测许可完成后唤醒原步骤重过 `G01` |
| 谁能发出物理动作 | `runtime` 在 `G07` 签发原子许可或连续租约 → `motor` 执行物理动作；`perception` 受限端口仅执行主动探测 |
| 多个插件如何按量取物 | 插件选择已授权入口、数量及可选的背包落点 → `FlowPluginContext.withdrawals()` 按注册身份构造共享步骤 → 由原任务逐笔过门，核实实收后再交接 |
| 槽位变化与预期不符 | `motor` 立即停手并提交前后事实 → `runtime` 挂起精确资源未决限制并处置任务 → `diagnostics` 仅用于复盘报告归因 |
| UI 怎么触发动作与解除限制 | 当前没有游戏页面。未来由插件页面发 Command，插件向 `runtime` 提交意图。未决限制须由宿主工具栏或状态插槽向 `runtime` 发起显式核对与解除 |

---

当前装配不注册面板按键。`platform-runtime` 的 `RuntimeShortcutRegistry` 仍保留旧 G、R 逻辑默认值，不会触发游戏操作。后续重新接入按键时，应先核对 `platform.shortcuts` 里的既有玩家配置与新入口含义。

## 3. 多 AI 协作防冲突协议

1. 按任务需要跨模块协作，遵守各模块的职责和依赖边界，不修改无关模块。
2. **先契约后实现**：需跨模块新增字段时，按 `platform-api` → 生产者实现 + 单测 → 消费者 + 回归测试 顺序推进，并同步登记 [CHANGELOG.md](CHANGELOG.md)。
3. **单一事实源**：规则写主规格，边界卡 `README.md` 严禁重复抄写大段规则正文，避免修改漂移。
