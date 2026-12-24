# 共享仓储底层

## 调用与边界

当前只提供底层接口、采样、授权及门禁联调，游戏内没有仓库页面。正式装配不自动授权，也没有绑定取出执行插件。没有可核实的目标身份时，不能凭准星、开窗请求或等待时间自动点击。

1. 可信宿主可通过 changeStorageView 对已解析目标申请或撤销当次查看。原版大箱两半分别授权，区域拒绝和权限交集优先。授权绑定会话、维度、资源与当前实例，不授予打开、取出或放入权限。插件拿不到授权写入回调。
2. 插件通过注入的 WorldPerception 按目标查询或枚举来源。普通箱需要授权后收到新的 HoloInventory 展示数据。没有数据时不自动开箱、不发搜索包、不把未知当空箱。
3. 可信宿主可调用 `WorldPerceptionService.windowWithdrawalCandidates(item, quantity, maxAgeMs)`。该查询先按入口筛选查看、打开和取出权限，再归并库存。每个 `StorageWithdrawalRequest` 是一项备选，数量按请求值填写。例如需要 5 件，甲箱有 4 件，乙终端显示 9 件，只返回乙的 5 件候选。若两处都只有 4 件，返回空列表。宿主查询尚未加入插件公共接口。
4. 提交前用 `matchesSelection` 复查当前可见快照。原版开窗后仅用 `uniqueWholeStackSlot` 从新鲜、可信的同步中寻找数量恰好相等的唯一候选栈。无匹配、歧义、未知槽或重复槽都不能据此点击。拆堆、跨来源凑数和流体转移不在此路径内。
5. 每次动作仍需独立的已批准插件、目标与操作授权、服务端许可和 G01–G07。按实际回执报告入包量。未知结果保持受限，不自动补发。

## 玩家打开窗口时的采样

授权后手动打开对应窗口，感知模块会在客户端主线程核对窗口及实际目标。铁箱与终端的读数均为 `CLIENT_WORLD` 估算，关窗后保留原采样时间。目标替换、区块卸载、换会话都会使旧证据失效。未获查看权限时不转换物品。按住 Shift 暂停终端排序不影响库存读取。

AE2 的展示列表受搜索、筛选和置顶影响。适配器只读已核对版本的 `GuiMEMonitorable.repo`、`ItemRepo.list`、`IAEStackList.lists`、`ItemList.setRecords` 和 `FluidList.records`，避开会删除记录的列表迭代器。字段签名不符时仅停用终端库存读取并报告。每次最多解码 256 个新键，全部就绪后在同一 tick 读取数量，正常每 10 tick 复查。数量来自 `getStackSize()`，流体单位为 mB，容量字段 0 表示未提供网络容量。两类列表末尾的未知项保留未收齐的可能。不可据此推算空余容量或入包量。

## 整堆转移和临时持物

这里的“光标持物”指容器界面里已经拿起、还没放下的那叠物品。它保存在玩家背包的临时持物位 `InventoryPlayer.getItemStack()` 中。换一只箱子仍共用这个位置。屏幕指针可以自由移动。

原版容器通过窗口号、槽号、按钮、点击模式和交易号处理请求。取物不需要移动屏幕指针或模拟鼠标按键。开窗和关窗分别过门，下表仅计取物步骤。

| 取物方式 | 请求和核对 |
| --- | --- |
| 整堆快速转移 | 对已核验的源槽发起一次 `SHIFT_TRANSFER`（模式 1）。容器选择背包目标格，临时持物位保持为空。收到匹配回执后核对来源和背包的实际变化。 |
| 拾取再放下 | 先从源槽拿到临时持物位，再放入指定背包格（两次模式 0）。两次操作各自过门和核对。中途急停时保留持物，若结果未明，后续任务不能复用该位置。 |

仓储选择的离线联调走整堆路径。分步操作另用于验证暂停、急停和迟到回执。模拟控制器没有向服务器发包，正式客户端仍因缺少可确认的开窗目标等证据，在 G06 拒绝自动开窗。转动视角、普通按键或滚轮不会取消取物。若实际窗口被替换、物品发生冲突或超出触距，仍按实际证据停下相关操作。Esc 或全局暂停按钮会暂停所有现有任务，随后由玩家手动恢复。

## 来源与迁移

对照 [GTNHRTS v0.1.16 源码](https://github.com/2941037313/gtnhrts/tree/08c8fb45b37482251c61da26895e9f05ef14f511/src/main/java/com/gtnhrts) 和[原许可 LGPL v3](GTNHRTS-LICENSE.txt)。旧工作树保持只读。以下路径相对旧包根。

| 原文件或调用链 | Flow 处理与原因 |
| --- | --- |
| production/execution/actions/ChestIndexAction → compat/FindItBridge、WalkAndOpenAction → compat/UnifiedStorageBridge | 保留 FindIt 仅作线索的分级，沿用现有 HoloInventory、GT、抽屉与桶适配。把原先无人调用的被动读取接到主线程，查看授权先于内容转换。未接入旧自动索引或主动 FindIt。 |
| compat/UnifiedStorageBridge.StandaloneFluidTankPolicy、compat/GtStorageTankTest | 沿用四类储罐身份和柱状罐单格原则，拆成 LocalStorageTypes、StandaloneTankAdapter。按实例 jar 复核公开签名，取消查找私有字段、遍历相邻罐与通用机器回退。 |
| world/StorageCacheStore、world/Ae2MirrorPolicy | 只用 EvidenceTierStore，沿用 PhysicalContainerResolver，将 ConservativeStockSummary 移到公共 API。无需再落一份旧库存。拒用库存相似度证明网络身份，未知代理与网络同键取最大值，再与独立本地合计取最大值，标注潜在重叠。 |
| production/execution/actions/StorageFetchAction、WalkAndOpenAction、production/execution/HeadlessContainerHelper、gui/ContainerSlotAdapter | 公共契约以 StorageWithdrawalRequest 表达选择。沿用 Flow 的窗口归属、真实槽位、单次点击和回执核对。旧的时间窗、按显示顺序选槽和自动重试均未迁入。 |
| compat/UnifiedStorageBridge.openedTerminal、readOpenAe2GuiRepo、Ae2TerminalLocation、Ae2Withdrawal、production/execution/actions/Ae2SyncWindow | 沿用实际目标定位、仓库原始列表、实存数量与真实物品键的读取思路。保留长整数，物品和流体分开。未沿用准星兜底、等待列表稳定、无线取物或用总量差认定入包。 |
| compat/GtItemHolder、world/ItemHolderStock | 沿用按面识别、核对槽数和独立计数的逻辑。盖板实例纳入宿主身份，仍共用宿主的物理锁。 |

插件通过注入的 WorldPerception 获取 knownInventories、latestInventory 和 summarizeConservativeStock。读取和汇总在去重前核对 VIEW。指定最低证据等级和正数毫秒上限可排除过期证据，非正上限沿用原逻辑不按年龄筛选。重复轮询相同客户端字段不刷新时间。数量按注册名、meta 和等价 NBT 摘要分组。缓存估算不代表可取量。StorageWithdrawalRequest 只携带目标、采样标记、物品键和数量，不包含槽号或执行许可。

## GTNH 2.9.2 支持矩阵

以下是本机 mods 目录和字节码核查、离线测试所支持的范围。发现指已加载区域中的候选或可识别类型。所有行均未实机验证。正式客户端均不能自动取出。

| 类型 | 发现与查看 | 精确计数与安全取出 |
| --- | --- | --- |
| 普通、陷阱、同类大箱 | 识别方块，HoloInventory 2.5.18-GTNH 新缓存可估算；异类不拼，大箱按一个资源处理 | 仅可信开窗后可确认映射槽位。单箱已模拟整堆转入背包。纯客户端开窗无目标坐标，G06 拒绝。 |
| IronChest 6.1.13 | 识别 11 种箱体类，可读取展示缓存或核实箱体归属的前台窗口。排除背包 36 格 | 取较新的可见估算。没有可信专用槽位回执，不能据展示序号点击。 |
| StorageDrawers 2.2.31-GTNH | 独立抽屉读客户端原型与数量。控制器/从属端不单独统计，无限供应标未知 | 展示值，无服务端取出回执。压缩抽屉不同形态不可据此推算可同时取出的量。 |
| JABBA 1.5.25 | 普通桶读客户端数量，链接、创造或无存储的桶标未知 | 无独立来源或取出确认时不承诺可用量。 |
| GregTech 5.09.54.277 超级箱、量子箱及储物盖板 | 数字箱主存及物理输入输出，排除虚拟展示槽。盖板按 `gt_cover_side_0` 至 `gt_cover_side_5` 各自核验授权，独立于主存 | 客户端读数，未确认完整服务端库存与点击协议。 |
| GT 数字罐、分级罐 | 沿用直显适配，分开数量与容量 | 无可信流体转移回执。 |
| BuildCraft 7.1.66、Iron Tanks 1.4.7 | 只读公开的单节 tank，避开整柱 getTankInfo | 仅展示单格读数，不能取液。 |
| Extra Utilities 1.2.12 鼓、Ender IO 2.10.55 罐 | 仅匹配独立罐的单个 Forge 流体视图 | 仅展示客户端读数，不模拟排液。 |
| AE2 rv3-beta-1104-GTNH 有线终端、ME 箱 | 单终端线缆或 ME 箱可按窗口实际绑定目标读取已到达的物品与流体。多个终端共用同一方块时不采样。相邻总线仅作线索 | 无可信网络 ID、完整性标记或取出回执。未知网络的同键数量取最大值，与本地合计再取最大值。 |
| 无线终端、AE2FC 1.6.0、EnderStorage 1.8.9、背包、矿车、其他机器或多方块 | 部分方块可识别为交互点，未识别独立存储时中文拒绝。无手持终端或实体索引，不读取私人物品 | 缺少范围授权、独立身份、同步或回执，不把通用 IInventory 当仓库。 |

## 验收交接

装配测试使用测试专用接收器。展示第 0 行合并 3 件，测试插件请求 1 件。模拟同步显示槽 0 有 2 件，槽 17 有 1 件。只对唯一匹配的槽 17 点击一次，核对事务回执、背包、光标并关窗。仓库内用例从触距内开始。另用临时离线夹具从 X = −12.5 模拟前进，移动租约结束后复查同一候选，再执行上述取物。另测整堆 64 件、G06 不可验证窗口、G07 目标替换。

跨模块交接时，`platform-api` 可将宿主的按量查询纳入只读契约，随后由 `platform-runtime` 的受限视图转发。动作模块可复跑 `g06LiveTransportCapabilityDisablesUnverifiableOpen`，核对真实传输能否独立证明开窗轮次和目标。装配模块后续须使用获批的请求接收器复查选择、处理移动与回执。当前感知模块没有绑定执行入口。

实机下一步需分别验证被动缓存能否到达、各模组客户端字段是否完整，并找到能独立证明窗口目标、轮次、槽位及操作结果的合法协议。未满足时保持拒绝。任何实际执行插件须先独立确认白名单，装配只接线。

## 资源核对和取消

运行时在 G03 取得整组锁，G07 将物理键和可能影响的资源写入 `AtomicResourceScope`。动作端在发送之前核对协议需要的资源。普通整堆快速转移覆盖来源与背包 0–35 格，只有核实结果后才能排除未变化的背包格。分步拾取会影响来源和临时持物位。放入指定背包格时，窗口只用于互斥，变化范围是临时持物位和目标格。

取消时，`MotorTaskRevocation` 只撤销会话、任务和代次全都匹配的控制。迟到窗口不能再被认领，不代玩家关窗、点击或丢弃持物。真实动作端仍保持窗口操作与移动互斥。并发隔离通过运行时模拟端口测试和动作模块的独立撤销测试核对。

原生转移适配器在能证明更小的影响范围前，许可必须覆盖目标及所有可能参与的背包格。仅声明目标时，动作端会以 `RESOURCE_SCOPE_INVALID` 拒绝发送。启用这类路径前，仍需核对 G03 的实际资源声明、授权和回执。
