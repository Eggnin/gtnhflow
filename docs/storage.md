# 共享仓储底层

## 调用与边界

本次只交付底层接口、采样、授权及门禁联调，不修改页面。正式装配不自动授权，也没有绑定取出执行插件。没有可核实的目标身份时，不能凭准星、开窗请求或等待时间自动点击。

1. 可信宿主可通过 changeStorageView 对已解析目标申请或撤销当次查看。原版大箱两半分别授权，区域拒绝和权限交集优先。授权绑定会话、维度、资源与当前实例，不授予打开、取出或放入权限。插件拿不到授权写入回调。
2. 插件通过注入的 WorldPerception 按目标查询或枚举来源。普通箱需要授权后收到新的 HoloInventory 展示数据。没有数据时不自动开箱、不发搜索包、不把未知当空箱。
3. 对选中的物品创建 StorageWithdrawalRequest。提交前用 matchesSelection 复查当前可见快照。开窗后仅用 uniqueWholeStackSlot 从新鲜、可信的同步中寻找数量恰好相等的唯一候选栈。无匹配、歧义、未知槽或重复槽都不能据此点击。拆堆、跨来源凑数和流体转移不在此路径内。
4. 每次动作仍需独立的已批准插件、目标与操作授权、服务端许可和 G01–G07。按实际回执报告入包量。未知结果保持受限，不自动补发。

## 来源与迁移

对照 [GTNHRTS v0.1.16 源码](https://github.com/2941037313/gtnhrts/tree/08c8fb45b37482251c61da26895e9f05ef14f511/src/main/java/com/gtnhrts) 和[原许可 LGPL v3](GTNHRTS-LICENSE.txt)。旧工作树保持只读。以下路径相对旧包根。

| 原文件或调用链 | Flow 处理与原因 |
| --- | --- |
| production/execution/actions/ChestIndexAction → compat/FindItBridge、WalkAndOpenAction → compat/UnifiedStorageBridge | 保留 FindIt 仅作线索的分级，沿用现有 HoloInventory、GT、抽屉与桶适配。把原先无人调用的被动读取接到主线程，查看授权先于内容转换。未接入旧自动索引或主动 FindIt。 |
| compat/UnifiedStorageBridge.StandaloneFluidTankPolicy、compat/GtStorageTankTest | 沿用四类储罐身份和柱状罐单格原则，拆成 LocalStorageTypes、StandaloneTankAdapter。按实例 jar 复核公开签名，取消查找私有字段、遍历相邻罐与通用机器回退。 |
| world/StorageCacheStore、world/Ae2MirrorPolicy | 只用 EvidenceTierStore，沿用 PhysicalContainerResolver，将 ConservativeStockSummary 移到公共 API。无需再落一份旧库存。拒用库存相似度证明网络身份，未知代理与网络同键取最大值，再与独立本地合计取最大值，标注潜在重叠。 |
| production/execution/actions/StorageFetchAction、WalkAndOpenAction、production/execution/HeadlessContainerHelper、gui/ContainerSlotAdapter | 公共契约以 StorageWithdrawalRequest 表达选择。沿用 Flow 的窗口归属、真实槽位、单次点击和回执核对。旧的时间窗、按显示顺序选槽和自动重试均未迁入。 |
| compat/Ae2TerminalLocation、Ae2Withdrawal、production/execution/actions/Ae2SyncWindow、Ae2PickBlockFetchAction | 保留终端身份与真实物品键必须分开的约束。未沿用准星兜底、等待列表稳定、无线取物或用总量差认定入包。 |

插件通过注入的 WorldPerception 获取 knownInventories、latestInventory 和 summarizeConservativeStock。读取和汇总在去重前核对 VIEW。指定最低证据等级和正数毫秒上限可排除过期证据，非正上限沿用原逻辑不按年龄筛选。重复轮询相同客户端字段不刷新时间。数量按注册名、meta 和等价 NBT 摘要分组。缓存估算不代表可取量。StorageWithdrawalRequest 只携带目标、采样标记、物品键和数量，不包含槽号或执行许可。

## GTNH 2.9.2 支持矩阵

以下是本机 mods 目录和字节码核查、离线测试所支持的范围。发现指已加载区域中的候选或可识别类型。所有行均未实机验证。正式客户端均不能自动取出。

| 类型 | 发现与查看 | 精确计数与安全取出 |
| --- | --- | --- |
| 普通、陷阱、同类大箱 | 识别方块，HoloInventory 2.5.18-GTNH 新缓存可估算；异类不拼，大箱按一个资源处理 | 仅可信开窗后可确认映射槽位。单箱已模拟整堆转入背包。纯客户端开窗无目标坐标，G06 拒绝。 |
| IronChest 6.1.13 | 识别安装包的 11 种箱体类，依赖同一展示缓存 | 无可信专用槽位协议，不能据展示序号点击。 |
| StorageDrawers 2.2.31-GTNH | 独立抽屉读客户端原型与数量。控制器/从属端不单独统计，无限供应标未知 | 展示值，无服务端取出回执。压缩抽屉不同形态不可据此推算可同时取出的量。 |
| JABBA 1.5.25 | 普通桶读客户端数量，链接、创造或无存储的桶标未知 | 无独立来源或取出确认时不承诺可用量。 |
| GregTech 5.09.54.277 超级箱、量子箱 | 数字箱主存及物理输入输出，排除虚拟展示槽。盖板仍需对应端点授权 | 客户端读数，未确认完整服务端库存与点击协议。 |
| GT 数字罐、分级罐 | 沿用直显适配，分开数量与容量 | 无可信流体转移回执。 |
| BuildCraft 7.1.66、Iron Tanks 1.4.7 | 只读公开的单节 tank，避开整柱 getTankInfo | 仅展示单格读数，不能取液。 |
| Extra Utilities 1.2.12 鼓、Ender IO 2.10.55 罐 | 仅匹配独立罐的单个 Forge 流体视图 | 仅展示客户端读数，不模拟排液。 |
| AE2 rv3-beta-1104-GTNH 有线终端、存储总线、共享网络 | 可识别部分线缆终端与相邻总线。真实网络 ID 和完整库存未接入，多个入口去重只在注入证据的测试中验证 | 缺少可归属的完整网络基线与精确取出回执。 |
| 无线终端、AE2FC 1.6.0、EnderStorage 1.8.9、背包、矿车、其他机器或多方块 | 部分方块可显示为交互点，未识别独立存储时中文拒绝。无手持终端或实体索引，不读取私人物品 | 缺少范围授权、独立身份、同步或回执，不把通用 IInventory 当仓库。 |

## 验收交接

装配测试使用测试专用接收器。展示第 0 行合并 3 件，测试插件请求 1 件。开窗后真实同步显示槽 0 有 2 件，槽 17 有 1 件。只对唯一匹配的槽 17 点击一次，核对事务回执、背包、光标并关窗。该例从触距内开始，未验证从远处寻路。另测错序、迟到、取消、急停、跨目标光标隔离与无权查看。

实机下一步需分别验证被动缓存能否到达、各模组客户端字段是否完整，并找到能独立证明窗口目标、轮次、槽位及操作结果的合法协议。未满足时保持拒绝。任何实际执行插件须先独立确认白名单，装配只接线。


## 并行契约交接

46acb35 新增的 MotorTaskRevocation 和 AtomicResourceScope 仍需由运行时与动作模块配套迁移。当前按任务检查在途动作或窗口后使用既有释放入口，尚未证明多任务并行撤销完全隔离。后续应同时运行不同目标的控制租约与待开窗动作，取消后者并注入迟到窗口，核对前者仍在、本次窗口未接管，且 UNKNOWN 只保护未排除的真实影响范围。完成前不启用实机自动取出。
