# `platform-api` — 平台纯通用契约层

## 唯一职责
定义 **GTNH Flow** 全平台所有模块共享的纯数据模型与服务接口：
- `model/`：不可变基础值对象（`BlockPos3`、`ItemKey`、`FluidKey`、`SlotSnapshot`）
- `gate/`：显式门禁流水线接口（`GateCheck`、`GateDecision`、`GatePipeline`、`GateReason`）
- `diagnostics/`：黑匣子上报契约（`DiagnosticsSink`、`DiagEvent`、`DiagCategory`、`RootCauseClass`）
- `perception/`：世界感知接口与不可变快照（`WorldPerception`、`MachineSnapshot`、`TelemetrySource`、`StorageSnapshot`、`AreaTopologySnapshot`）
- `motor/`：寻路与交互底座接口（`MotorService`、`MoveResult`、`ContainerSession`、`ActionResult`）
- `runtime/`：任务互斥内核与分档配置接口（`TaskKernel`、`FlowTask`、`ResourceLock`、`ConfigService`、`I18nService`）
- `ui/`：插槽式 UI 注册契约与通用控件/样式契约（`UiSlotRegistry`、`UiPageEntry`、`UiStatusEntry`、`UiToolbarEntry`、`UiSettingsEntry`、`UiThemeTokens`、`UiKit`）
- `mixin/`：供 `platform-mixins` 转发事件的极薄回调钩子接口

## 允许依赖
- **零项目内模块依赖**（仅标准 JDK 与极少数无状态通用工具类型）。

## 严禁事项（AI 红线）
- 严禁出现任何合成、配方、原料、订单、挖矿、农业、养蜂、建造等具体业务词或业务类；
- 严禁放任何具体实现代码、IO 读写或 Minecraft 世界状态操作；
- 严禁泄露任何第三方模组（GT5U / WAILA / NEI / AE2 / HoloInventory / FindIt）的类名；
- 修改任何已有接口签名时，必须同步评估并通知所有实现方与消费方。
