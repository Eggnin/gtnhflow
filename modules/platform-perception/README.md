# `platform-perception` · 世界感知与证据源

- **唯一职责**：实现 `WorldPerception`，在主线程发布带 `telemetrySource`、`freshnessMs` 与版本的不可变快照；通过独立 `adapter/` 隔离 WAILA（单发串行）、HoloInventory、FindIt、GT5U 与仓储接入；提供稀疏拓扑缓存、双箱/陷阱箱物理归并与分项空间权限事实。
- **允许依赖**：仅 `platform-api`（`api-public` + 探测/钩子受限契约）；适配器内 `compileOnly` 隔离目标模组。
- **核心禁区**：严禁控制玩家、点击容器或做业务规划；第三方类名禁出 `adapter/`；严禁在网络/后台线程访问世界对象或把展示缓存冒充服务端确认。
- **主规格与验收**：[specs/platform-perception.md](../../specs/platform-perception.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)
