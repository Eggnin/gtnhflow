# 自动合成插件进度与交接

实现位于 [feature-crafting](../modules/feature-crafting/README.md)。[主规格](../specs/feature-crafting.md)决定白名单。启用构建开关时，客户端会注册插件和白名单。单机任务已通过离线联调，尚无游戏内下单、绑定界面或获准实机运行的机器传输协议。

## 从配方到备料

1. 在客户端主线程、配方注册完成后调用 `GtRecipeSource.snapshot`。读取折弯机、压缩机、线材轧机和锻锤的单输出固体配方。跳过隐藏、禁用、展示、通配、带标签、流体、特殊槽和无法确认输入消耗的条目。缺模组、接口失败或超出扫描预算时不发布半份索引。离线测试覆盖接口缺失与线程检查，实际配方覆盖率仍需进游戏确认。
2. `CraftingPlanner.plan` 计算需要**新增**的产量。传入同一会话内可独立计数的库存、精确配方和 `RoutePolicy`。同一台设备须满足全部工艺条件。钉选、收藏、禁用、按设备类型配置的成本和工具可用耐久均由调用方提供。材料件数与 mB 各自比较。搜索预算按候选和原料分支扣减，最多递归 48 层。树上保留候选、成本和拒绝原因。分支按配方输入顺序试算，遇到同分、硬条件不符或截断时不提交该分支。
3. `CraftingPlugin.preview` 在主线程读取感知快照，按保守汇总上限分配原版单箱和大箱库存。跳过过期、未知槽位、冲突来源和未接入容器。展示缓存只提供估算，计划依赖展示数量时会保留采样凭据，账面足够也只标为 `ESTIMATE`。预览不发出动作。`ready()` 仅表示物料账可行，不能证明设备健康、授权或交互可行。
4. `submitPreparation` 仅接受本次启用期间最新的预览一次。重新核对会话、来源实例、库存与打开和取出权限。每种原料仅允许一个来源和唯一匹配的整堆，拆堆、跨来源拼单和流体操作均不派发。由 `TaskKernel` 分别调度开窗、单次快速转移、关窗。展示数据只可用于申请开窗。点击前必须取得开窗后的新同步和真实槽号，G05 再查预留。任务成功只表示材料已收齐。

## 复用依据与取舍

对照 [GTNHRTS 271237f 的 production 源码](https://github.com/2941037313/gtnhrts/tree/271237f9289de83758208c180a1b3b7fc99e3d3d/src/main/java/com/gtnhrts/production) 和 [LGPL v3 许可](GTNHRTS-LICENSE.txt)。旧项目仅作为只读参考。

| 旧实现 | 本轮适配 |
| --- | --- |
| `recipe/GtRecipeReader`、`RecipeSearch` | 读取配方标志、整批向上取整、递归栈防环、试算快照和获胜分支恢复。用平台精确键和成本向量替换宽松匹配与机型特判。 |
| `execution/CraftPlanning`、`JobReservations`、`StageSupplies` | 分开记录现货、确定产出的余量、工具占用和累计磨损。开工前复核，仅移交尚需领取的数量。 |
| `execution/FluidContainers` | 手持搬运单独核算空载体。只接受已识别的整单元或基础用水的原版水桶，未确认返还的空壳不重复分配。不迁移自动造壳或向上取整灌液。 |
| `execution/actions/CraftStationAction` | 单批工作台核对器只比较可信前后快照。初始九格、光标和结果槽必须为空。按指定背包来源逐格核对，保留已填格，重复回执不扣料。未核实的变化冻结为 UNKNOWN。 |

## 机器绑定与单批核对

**当前边界**　整堆备料和单机加工是两个独立任务。单机任务从玩家明确选定的背包格开始。每次处理一台已绑定的普通电力单机、一批确定性固体配方和一个输出槽。每个输入须有数量恰好相等的授权整堆。暂不处理流体、模具、非消耗电路、概率输出、多方块或跨工序接力。

### 使用顺序

1. 宿主在主线程向 `CraftingPlugin` 注入当前世界档案的提供函数。调用 `bindMachine` 时，单机只选机器本体。多方块要选控制器，并逐个指定物品输入总线、物品输出总线、流体输入仓或流体输出仓。只接受能核对实际型号和用途的目标。限制范围只用于排除过远的仓室。相邻、共墙、同名或同型号都不能建立归属。
2. `machines()` 读取本世界、当前维度的选择，`unbindMachine` 删除指定绑定。档案只记坐标、角色和型号。一个仓室只能绑定给一台控制器。保存使用 `ConfigService` 的 `PLUGIN_PROFILE`，保留其他设置。当前正式装配未接入配置落盘端口，只验证了同一配置服务内重载和世界隔离，未验证重启游戏后恢复。
3. `previewBound` 从已绑定的设备中为每种工艺明确选择一台。GT5U 读取的配方要求绑定。每个工序记住对应设备、仓室及采样版本。检查会话、维度、实例、型号、权限、遥测时效、运行状态、结构及维护。提交备料时重新核对，开箱和取料经过 G05 时再次检查。停用只报告停用，卡顿只有在明确上报排气堵塞或储能不足时才说明原因。
4. `MachineCycle` 核对绑定工序中的**一批**确定性固体加工，要求初始输出槽为空。只有匹配任务、代次、目标、窗口、动作号和数量的确认回执才记投料。全部投完后，须观察到更新的运行证据，再观察到空闲。此时还没有收货。核对指定输出槽的精确物品和剩余数量后，以提取回执记实收。缺少启动证据时不会用配方耗时推算完工，超时停止。未决、回执不符和部分转移不自动补投。

### 单方块从投料到收货

调用 `CraftingPlugin.submitSingleMachine`，指定已绑定位置、目标物品、规划偏好、授权背包栈、搜索预算、当前单调时间和截止时间。输入清单只代表选择意图，开窗后才核对真实来源。在无权开窗、投料或收货时拒绝任务。注册不会触发开窗、主动探测或自动授权。

1. **辨认槽位**　沿用 GTNHRTS 的 `GtMachineInspector.inspectSlotLayout` 与 `ContainerSlotAdapter` 的分层思路。按机型读取内部输入和输出范围，排除电路格、特殊格、虚拟格和禁用格。通过本次可信窗口的实际映射取得槽号，禁止以列表顺序替代。已有输入、旧产物、光标持物或授权来源变更时停止。
2. **投料**　开窗及每次整堆转移各自走 G01–G07。G02 只接受此订单当前生成的机器意图。G05 重查设备。动作端核对实际映射、指定背包格和设备格。来源和目标只更新一边时继续等待，错格或数量冲突时进入未决核对。
3. **等待**　使用世界感知层已有的 WAILA 数据，等待投料回执之后的启动和随后的停机。状态轮询不发动作，不重复投料。暂停后须玩家恢复，重新过门、重新开窗并核对已投部分。没有启动证据时，即使看到同名产物也不收货。
4. **收货**　要求输入槽已空，启动之后同步的输出与本批预期完全相符。产物同步先到或停机报告先到均可。核对背包空格、提取回执和实际增量后再关窗。耗时、背包总数、机器停机均不能单独结算。

离线执行 `gradlew.bat --offline :app-bootstrap:test --tests "*SingleMachineFlowTest"`。模拟设备把内部输入 5 映射到窗口 17、输出 6 映射到窗口 8。背包第 7、14 格各有相同的两件原料，只允许使用第 14 格。实际任务内核、WAILA 解析、门禁、动作端和诊断均参与，设备、数据包和传输由测试提供。

### OmniOcular 与 WAILA 的关系

核对了 [CCYF78 的 GTNH 脚本](https://github.com/CCYF78/GTNH_OmniOcular/blob/master/GregTech5U-GTNH.xml)、本机 GTNH 2.9.2 的 OmniOcularUnofficial 1.7.2 和 GT5U 5.09.54.277。仓库和本机的 XML 版本不同。该脚本定义 WAILA 额外显示的内容。本机模组的 `TileEntityHandler.getNBTData` 会在服务端写入方块实体的保存数据，GT 兼容层还可附加 `ooInfo` 等信息。真正能收到哪些字段取决于服务器和目标。Flow 沿用现有 WAILA 回包，不依赖脚本、翻译后的 HUD 文本或额外安装。

- [GT5U 保存逻辑](https://github.com/GTNewHorizons/GT5-Unofficial/blob/5.09.54.277/src/main/java/gregtech/api/metatileentity/BaseMetaTileEntity.java)对工作许可取反后写入 `mWorks`。GT 机器回包中的 0 表示允许工作，1 表示停用。先还原方向再与正向字段核对。真实冲突时停止。电量与蒸汽分别读取。
- 机器型号可用同一实例的本地型号补齐，注明 `CLIENT_WORLD`。与回包不符时拒绝。进度、运行和停用仍由新鲜遥测判定。保存数据里的库存和预计产物无法证明本轮窗口号、槽号、点击归属或实收量。Flow 不复制整份 NBT，也不执行外部脚本。

### 旧实现审查

以下位置见 [GTNHRTS 271237f](https://github.com/2941037313/gtnhrts/tree/271237f9289de83758208c180a1b3b7fc99e3d3d/src/main/java/com/gtnhrts)。列出的是按源码推演的风险，尚未在服务器复现。

| 入口 | 风险与本轮处理 |
| --- | --- |
| `world/MultiblockBinding.complete`、`GtMachineInspector.bindingLive`、`inspectMultiblock` | 旧实现未绑定时允许继续，并可能从控制器列表或周围扫描补仓。两个控制器共墙时无法仅凭距离确认归属。保留手动端口清单和型号复核，每批另按配方检查物品、流体的输入输出方向。 |
| `production/execution/ProductionJob`、`actions/MachineProcessAction.settlePendingSolidInputMove`、`MultiblockProcessAction.confirmBusLoad` | 原来在等待同步后按背包和光标同类物品的减少量扣减待投量。若玩家同时移动同类物品，无法仅凭净差证明投进了指定设备。本轮按单次受控转移的回执记账。 |
| `actions/MachineProcessAction.updateCollectedDelta`、`MultiblockProcessAction.updateCollectedDelta`、`ActiveMachineRun.canCollectWholeStack` | 背包增量可能来自其他来源，原本空的输出总线也可能被其他订单写入。禁止仅按增量记产出，不领取原有物品和超出预期的整堆。实际接线前仍须证明工序独占与输出归属。 |

### 待接入的证据

- **感知**　适配器只识别可确认型号的普通电力单机、工业压缩机、工业锻锤、工业线材轧机及标准物品总线和流体仓。未知子类和网络仓室不参与。用实机逐个确认目标是否提供 `metaTileId`。GT5U 5.09.54.277 多方块提供的 `energyTier` 当前未进入公共遥测快照。缺型号时无法建立绑定，缺电压证据时不能选机开工。复测时先观察同一目标的原始字段与解析快照，再由感知与钩子模块对接，不能借用相邻机器的电压。
- **动作与运行时**　真实客户端未接入获验证的 ModularUI2 传输，G06 在开窗前拒绝。实机前需核验普通面板与设备位置、输入和输出对应关系、服务器操作与槽位更新的关联、自动消耗时的实际接受量，以及其他自动化同时写入时的产物归属。联调用的操作关联号和开窗轮次来自受控测试传输，不能假定游戏包自带这些字段。
- **装配**　已注入当前世界档案查询，仍需异步配置落盘和玩家明确选择的入口。

## 后续交接与复测

- **插件**　运行 `gradlew.bat --offline --no-parallel --no-configuration-cache :feature-crafting:test verifyModuleBoundaries`。以 `CraftingPlannerTest` 检查 F01、F02 和 F03 计算，以 `MachineBindingTest`、`MachineCycleTest` 检查 F04 和单批回执，以 `CraftingPluginTest` 检查备料意图和来源复核，以 `WorktableFillTest` 检查 F06。NEI 收藏与书签、档案偏好、界面、实际生产与工作台填格协议仍待接入。
- **装配**　`gtnhflowEnableCraftingPlugin=false` 排除插件、专属接线和单机联调夹具。启用时只注册服务，首次显式规划才读取该会话的配方。备料回归可对照 `Stage2PlatformIntegrationTest` 的模拟客户端，核对单箱整堆取物和未决限制。
- **仓储**　没有绑定窗口时，客户端每 tick 清除窗口同步。用展示缓存选定目标后必须重新取得真实槽位。`windowWithdrawalCandidates` 已通过公共只读接口提供。按量取物插件的拆堆路径不改变本插件的备料范围。详见[仓储说明](storage.md)。
- **动作与感知**　按[阶段 2 验收条件](ACCEPTANCE.md)复现原版开窗归属问题。未证明窗口与目标、轮次和同步的关系前保持关闭。工作台需额外提供窗口绑定的九格、结果槽、全部背包槽与光标证据。任何真实交互都须逐次经过门禁，不能用模拟窗口结论放行。
