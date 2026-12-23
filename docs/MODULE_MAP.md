# GTNH Flow 模块地图与多 AI 协作禁区（MODULE_MAP）

本文件用于让多个 AI 或开发者在协作时**一眼明确目录职责、改动边界与禁止越界范围**。修改任何模块前，除本表外，还必须先阅读该模块目录下的 `README.md`。

---

## 1. 顶层目录分类

| 目录 | 定位 | 谁可以改 | 严禁放入什么 |
| --- | --- | --- | --- |
| `docs/` | 架构宪法、协作地图、更新日志、路线图 | 仅 `ARCHITECTURE_RULES.md` 锁定禁改；其余按流程更新 | 禁止放业务代码或临时草稿 |
| `specs/` | 各模块/插件独立规格与支持白名单 | 变更白名单需经项目所有者确认 | 禁止与宪法互相冲突 |
| `modules/platform-*` | 6+1 块纯通用底座实现与契约 | 仅做通用平台能力演进 | **严禁出现任何合成、配方、挖矿、农业、建造等业务词或业务判断** |
| `modules/feature-*` | 平级可插拔业务插件（首期：`feature-crafting`） | 负责对应功能的 AI / 开发者 | **严禁跨插件互引、严禁绕过 `platform-api` 直接调用底座实现类** |
| `modules/app-bootstrap` | 模组入口与依赖注入装配胶水 | 新增模块或插件接线时同步修改 | **严禁写任何业务逻辑、算法或 UI 渲染** |

---

## 2. 模块级所有权与依赖矩阵

| 模块路径 | 唯一职责 | 编译期允许依赖 | 绝对禁区（Don't Touch） |
| --- | --- | --- | --- |
| `modules/platform-api` | 全平台纯契约：通用模型、门禁框架、感知/行动/运行时/黑匣子接口、UI 插座与通用控件契约 | 零项目内模块依赖（仅 JDK / 极少通用基础库） | 禁止放任何具体实现、Minecraft 世界逻辑、第三方模组类名或业务概念 |
| `modules/platform-diagnostics` | 两级全量异步黑匣子、环境稀疏快照压缩、外部篡改检测、中文 `summary.md` | 仅 `platform-api` | 禁止修改游戏状态、禁止反向调用业务或寻路 |
| `modules/platform-perception` | 世界感知：WAILA/HoloInventory/FindIt/GT5U 独立适配器、仓储快照、环境拓扑、白名单空间权限 | 仅 `platform-api` | 禁止移动玩家、禁止点击容器、禁止跑配方规划 |
| `modules/platform-motor` | 寻路移动、可达站位与选面、静默容器开窗/点击回执、标准方块与物品交互 | 仅 `platform-api`（通过 DI 使用感知与黑匣子接口） | 禁止理解订单、配方、多方块工艺流程 |
| `modules/platform-runtime` | 任务互斥内核（玩家控制权锁、坐标占用锁、启停急停）+ 分档配置/存档隔离/多语言/按键 | 仅 `platform-api` | 禁止硬编码任何具体插件名或业务逻辑 |
| `modules/platform-ui` | 插槽式 UI 空壳宿主、主题样式 Token 引擎、通用布局与基础控件实现 | 仅 `platform-api` | 禁止硬编码任何具体功能页签；改风格不得触碰插件代码 |
| `modules/platform-mixins` | 极薄字节码注入钩子（如 WAILA 回包拦截、静默容器钩子），仅做事件转发 | 仅 `platform-api` | 禁止在 Mixin 里写业务逻辑或超过必要转发的代码，严禁引用 `feature-*` |
| `modules/feature-crafting` | 1 号插件：自动合成（内部按 `core/`、`fluid/`、`multiblock/`、`adapter/`、`ui/` 分治） | 仅 `platform-api` | 禁止直接引用 `platform-*` 实现类，禁止修改底座绕过限制，禁止被其他插件依赖 |
| `modules/app-bootstrap` | `@Mod("gtnhflow")` 启动入口、创建底座实例、DI 接线、向 UI 插座注册插件 | 全部启用模块（唯一装配点） | 禁止编写任何业务逻辑 |

---

## 3. 多 AI 并行协作防冲突协议

1. **单任务单模块优先**：一次任务尽量聚焦单个模块内部，避免顺手“重构隔壁模块”。
2. **修改 `platform-api` 契约必须先审阅**：因为所有模块都依赖 `platform-api`，改动其中任何接口签名或数据字段前，必须明确列出受影响模块并同步更新对应实现与测试。
3. **跨模块协作靠契约，不靠私下约定**：如果需要另一个模块提供新数据（例如 `feature-crafting` 需要感知层新增字段），按顺序执行：① 在 `platform-api` 增加字段 → ② 在 `platform-perception` 实现并补单测 → ③ 在 `feature-crafting` 消费。
4. **任何改动结束前必改 `docs/CHANGELOG.md`**：让下一个接手的 AI 能在 1 分钟内看清你改了哪几个模块、为什么改、验证了什么。
