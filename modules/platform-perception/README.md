# `platform-perception` — 世界感知底座模块

## 唯一职责
实现 `platform-api` 中的 `WorldPerception`（单一可信感知源）：
- `adapter/waila/`：WAILA 机器遥测适配器（被动蹭包 + 限频主动探测 + 非准星不覆写原版 HUD），输出带 `telemetrySource` 与 `freshnessMs` 的不可变 `MachineSnapshot`；
- `adapter/holoinventory/`、`adapter/findit/`、`adapter/storage/`：标准白名单容器与免开箱缓存读取；
- `topology/`：按需读取客户端已加载世界方块，支持快速抓取 ±16 格探底稀疏拓扑及分帧全加载区导出；
- `access/`：通用空间权限与白名单箱子/区域访问校验。

## 允许依赖
- 仅 `modules/platform-api`（需要上报诊断或读写配置时通过 DI 注入 `platform-api` 接口）。

## 严禁事项（AI 红线）
- 严禁控制玩家移动、严禁发送容器点击包、严禁执行配方规划；
- 第三方模组类名（WAILA / GT5U / HoloInventory / FindIt / AE2）严禁逃出本模块 `adapter/` 目录；
- 严禁在 Netty 网络线程直接读写 Minecraft `WorldClient` 或非线程安全容器；
- 严禁把客户端估算数据伪装成服务端权威真值（必须如实标注 `telemetrySource`）。
