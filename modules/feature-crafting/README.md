# `feature-crafting` — 1 号业务插件：自动合成

## 唯一职责
基于 `platform-api` 实现完整的纯客户端自动合成功能插件，严格遵守 [specs/feature-crafting.md](../../specs/feature-crafting.md) 中的刻意限制白名单。

### 内部子域划分（强制分治）
- `planner/`：纯计算配方规划（平铺独立筛选规则清单 + 数据驱动数字成本表，严禁核心排序写 `if/else` 机器特判链）
- `executor/`：显式门禁流水线驱动的订单状态机
- `fluid/`：独立流体单元装卸子引擎（仅通用流体单元 + 水桶取水 + 标准储罐）
- `multiblock/`：独立多方块仓室装卸与健康校验子引擎（仅操作 WAILA 确认健康成型的多方块）
- `singleblock/`：独立单方块机器 / 熔炉 / 工作台子引擎
- `adapter/`：合成专属外部适配（NEI 收藏/书签链/工作台填格、GT5U 配方读取）
- `ui/`：合成 UI 页面插件（通过 `platform-api` 的 `UiSlotRegistry` 与 `UiKit` 向外壳注册入口，仅读取不可变 ViewModel 与发送 Command）

## 允许依赖
- 仅 `modules/platform-api`（外加 `adapter/` 内 `compileOnly` 的 NEI/GT 配方接口）。

## 严禁事项（AI 红线）
- 严禁直接依赖任何 `platform-*` 实现模块或其他 `feature-*` 插件；
- `core` 业务子包（`planner/`、`executor/`、`fluid/`、`multiblock/`、`singleblock/`）严禁反向引用 `ui/`；
- 第三方模组类名严禁逃出 `adapter/` 目录；
- 严禁绕过 `specs/feature-crafting.md` 白名单私自堆砌冷门兼容补丁。
