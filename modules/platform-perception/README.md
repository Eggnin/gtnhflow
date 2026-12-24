# `platform-perception` · 世界感知与证据源

- **唯一职责**：实现 `WorldPerception`，在主线程发布带 `telemetrySource`、`freshnessMs` 与版本的不可变快照；通过独立 `adapter/` 隔离 WAILA（单发串行）、HoloInventory、FindIt、GT5U 与仓储接入；提供稀疏拓扑缓存、双箱/陷阱箱物理归并与分项空间权限事实。
- **允许依赖**：仅 `platform-api`（`api-public` + 探测/钩子受限契约）；适配器内 `compileOnly` 隔离目标模组。
- **核心禁区**：严禁控制玩家、点击容器或做业务规划；第三方类名禁出 `adapter/`；严禁在网络/后台线程访问世界对象或把展示缓存冒充服务端确认。
- **主规格与验收**：[specs/platform-perception.md](../../specs/platform-perception.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)

## 阶段 2 装配交接

内置 [OmniOcular 预计产出提示](../../docs/omniocular.md) 位于 `adapter/omniocular/`，由客户端接入 WAILA。预计产出沿用原始遥测的归属和时效，不参与库存统计。关闭业务插件也保留此能力。

1. 在客户端主线程构造 `Mc1710WorldProbeAccess` 和 `WorldPerceptionService`，与运行时共用单调时钟和客户端 tick。把同一个服务实例作为只读感知、受限探测端口和遥测钩子注入。运行时已经驱动探测端口的会话切换和 tick，避免重复驱动。
2. 每次会话开始后按当前 `WorldKey` 调用 `reloadSpatialPolicyFromConfig`。新会话默认拒绝，禁止沿用上一存档的授权。网络回调只交给 `onTelemetryPacketReceived`，由主线程核验和发布证据。
3. 在主线程转发方块和区块事件至 `notifyBlockChanged`、`notifyChunkUnloaded`。窗口归属核对后才可交付 `ingestAuthoritativeContainerSync`，关窗、换窗或失去归属时立即调用 `notifyWindowInvalidated`。展示缓存、FindIt 线索和客户端可见库存均不能作为窗口回执。
4. 拓扑快照仅在 `minBound` 到 `maxBound` 内有效。若 `degradedPartial()` 为真，后续 tick 使用相同中心和半径继续采样，禁止将范围外坐标推断为空气。

本模块不包含 Forge 事件注册和游戏启动接线。可在仓库根目录运行 `./gradlew.bat verifyModuleBoundaries :platform-perception:test` 做独立验证，实机 P01–P03 仍需完成装配后复测。

仓储按实际端口、当前授权和实例读取客户端数据。无线终端、网络库存及机器本体与窗口物理槽分开处理。空容器转换只在副本上检查。详见[仓储说明](../../docs/storage.md)。
