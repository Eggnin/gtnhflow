# `feature-crafting` · 1 号插件：自动合成

- **唯一职责**：在白名单边界内实现配方规划（规则清单 + 数据驱动成本表 + 守恒预留）、订单编排、流体子引擎、显式绑定多方块子引擎、单方块子引擎、NEI/GT5U 专属适配与插槽 UI 页面。
- **内部强制分包**：`core/planner`、`core/executor`、`core/fluid`、`core/multiblock`、`core/singleblock`、`adapter/`、`ui/`（`core/` 禁引 `ui/` 与 `adapter/` 实现，第三方类名禁出 `adapter/`）。
- **允许依赖**：仅 `platform-api`（`api-public`）；`adapter/` 内 `compileOnly` 目标配方接口。
- **核心禁区**：严禁接触受限执行端口、平台实现类或其他插件；严禁私自扩大支持白名单或绕过门禁调用第三方多连点点击。
- **主规格与验收**：[specs/feature-crafting.md](../../specs/feature-crafting.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)
- **界面**　[合成终端](../../docs/in-game-ui.md#合成终端)将目录关系图和实际加工预览分开。目录估算不能提交任务。
- **当前进度**　[`/flowcraft` 单机下单](../../docs/crafting.md#单机下单)、[自动备料](../../docs/crafting.md#自动备料)及[单方块多批加工与换机交接](../../docs/crafting.md#单方块从投料到收货)。自动命令限单台直接配方，可按缺口取料并分批加工，游戏内验收待完成。
