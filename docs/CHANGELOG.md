# GTNH Flow 更新日志（CHANGELOG）

> **强制使用说明**
> - 本文件记录 **GTNH Flow** 的每一次架构演进、规格变更、模块实现、UI 迭代与 Bug 修复。
> - 任何 AI 代理或开发者开始工作前，必须先阅读 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)、[MODULE_MAP.md](MODULE_MAP.md) 及本文件最新条目。
> - 任何实质改动结束前，**必须**按下方模板在最顶部追加记录（最新置顶）。

---

## 记录模板

```markdown
## [YYYY-MM-DD] <简短标题>
- **提交 / 分支**：`<branch>` / `<commit-hash 或 待提交>`
- **涉及模块**：`<platform-api | platform-runtime | platform-perception | platform-motor | platform-diagnostics | platform-ui | platform-mixins | feature-crafting | app-bootstrap | docs | specs>`
- **变更类型**：`<文档治理 | 规格变更 | 新建模块 | 功能实现 | 新UI | Bug修复 | 清理旧代码>`
- **变更摘要**：
  - （清晰说明做了什么、为什么这样做、关键路径）
- **前置门禁链排查结论（修 Bug 必填，非修 Bug 写“不适用”）**：
  - 上游门禁链在哪个门号被拦住或误放行？修正了哪个上游守卫而非下游叠补丁？
- **清理/删除的旧代码或死逻辑**：
  - （列出删掉的冗余判断、死代码或重复文档；若无写“无”）
- **宪法与边界自检**：
  - [ ] 未违背 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)
  - [ ] 未超出 `specs/` 白名单与刻意限制边界
  - [ ] 职责单一，关键拒绝/失败/异常已接入 `DiagnosticsSink`
- **验证结果**：
  - （分开标注：文档审查 / 编译与字节码测试 / 模拟单测 / GTNH 2.9 实机结果）
```

---

## 更新记录

## [2026-12-24] 游戏控制台改用原型四枚侧栏图标并移除地图
- **提交 / 分支**　`main` / 待提交
- **涉及模块**　`platform-ui`、`docs`
- **变更类型**　新UI、清理旧代码
- **变更摘要**
  - 左栏只显示压机、箱子、剪贴板和设备屏。各尺寸均保留队列角标，图标点击与 Tab 正反向切换共用同一顺序。设置、诊断、日志与布局控制保留在底部。
  - 工作终端直接展示任务关系。仓库摘要及完整页只读已获查看权限的当前会话和维度快照。设备管理以列表展示已知交互点，只在设备页请求拓扑。合成与订单仍待插件接入。
  - 交接见[游戏内控制台说明](in-game-ui.md)。装配模块的零插件测试仍使用旧的附近目标命令。旧入口兼容到设备列表，保留坐标选择，后续由装配模块迁移用例。
- **前置门禁链排查结论**　不适用。本次变更只读快照及导航，不触发物理动作或主动探测。
- **清理/删除的旧代码或死逻辑**　删除分层地图渲染、缩略图、图例、高度切换、现场方块索引及主视图切换开关。移除插件列表在侧栏中的占位，保留四类插座和插件页返回入口。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，只改 UI 模块与相关说明，未修改装配模块或浏览器原型。
  - [x] 未扩大白名单，库存来源分别展示，未从交互点推断机器身份或绑定关系。
  - [x] 保留 `UI_ACTION`、急停与待核对资源。未引入全局可变注册表、容器访问或受限端口。
- **验证结果**
  - 文档与边界已复核。默认与 `-PgtnhflowEnableCraftingPlugin=false` 两种配置的 `gradlew.bat --offline verifyModuleBoundaries check --rerun-tasks` 均通过编译、字节码检查和离线模拟测试，各 335/335 通过，含 UI 33 项。
  - 三种 GUI 尺寸各生成 19 张离线预览，检查文字边界、四图标命中、键盘循环、查看权限、旧会话隔离和设备位置筛选。本地浏览器预览验证 57 张画面加载和 12 次侧栏切页。
  - GTNH 2.9.2 实机未执行，未打正式包、修改正式版本号或部署。

## [2026-12-24] 按横向原型重做游戏内控制台与布局操作
- **提交 / 分支**　`main` / 待提交
- **涉及模块**　`platform-ui`、`docs`
- **变更类型**　新UI、Bug修复
- **变更摘要**
  - 对照 `db3db6e` 的 Java 画面和 HTML 原型，默认使用合金灰、侧挂像素图标、深色中心画布及右下角工具。支持拖动内部分隔条、左右外框留位、铺满、锁定、恢复默认布局和直接选主题。
  - 总览使用已有不可变快照，提供现场索引分页、地图联动、任务与未决限制跳转及任务关系图。无数据时保留空态。写入恢复后仍显示已有日志缺口。
  - 核实合成插件尚无 Java 页面，现有面板契约仅有文字与按钮。与原型的差异、复现和后续模块工作见[控制台交接说明](in-game-ui.md)。
- **前置门禁链排查结论**
  - 追踪客户端输入、`FlowScreen`、`FlowConsole` 至运行时。旧列表选择仅校验索引边界，旧地图点击可能套用新位置。已在 UI 命令路由复核列表对象、代次、玩家位置、层级和布局。浏览操作不提交物理动作，不涉及 G01–G07 误放行。确认、急停和派发暂停路径沿用原契约。
- **清理/删除的旧代码或死逻辑**　移除重复的七项宽导航、顶部整行工具、装饰通风格和旧单色图标。页面、主题及四类插座均保留。
- **宪法与边界自检**
  - [x] 未修改[架构宪法](ARCHITECTURE_RULES.md)、其他代码模块或原型，底座不含合成数据、受限端口或容器访问。
  - [x] 不扩展业务白名单，地图与关系图只读，控制台不模拟真实库存、工时或耗电。
  - [x] 布局提交、选择和拒绝继续通过 `DiagnosticsSink` 留痕。拖动仅预览，松开时提交一次。
- **验证结果**
  - 文档与边界复核通过。默认及 `-PgtnhflowEnableCraftingPlugin=false` 两种配置的 `gradlew.bat --offline verifyModuleBoundaries check --rerun-tasks` 均通过编译与字节码检查。
  - 离线模拟单测两种配置各 334/334 通过，含 UI 32 项。三个分辨率各生成 18 张预览，检查越界、文字重叠、点击目标、旧帧、布局锁和弹窗隔离。
  - GTNH 2.9.2 实机未执行。未打正式包、递增正式版本号或部署。

## [2026-12-24] 登记游戏内控制台操作说明和双配置验收
- **提交 / 分支**　`main` / 待提交
- **涉及模块**　`docs`
- **变更类型**　文档治理
- **变更摘要**
  - 更新[使用说明](in-game-ui.md)、项目首页与[验收记录](ACCEPTANCE.md)，区分游戏内控制台和浏览器合成原型。
  - 按所有者请求先行开发界面，保持阶段 2 实机验收和自动取物限制。主题及状态提示设置目前只保留到客户端退出。
- **前置门禁链排查结论**　不适用。
- **清理/删除的旧代码或死逻辑**　修正首页中游戏内界面尚未实现的描述，回填本次各模块提交号。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，保持编译和字节码检查强度。
  - [x] 不扩大业务白名单，不开放未经实机验证的物理操作。
  - [x] 记录本地日志、确认操作和输入优先级的复核步骤。
- **验证结果**
  - 文档及模块边界已复核，编译和 B01 字节码检查通过。
  - 代码版本 `46a6c21`，默认与零插件各 43 个测试类、329/329 通过，零失败、零错误、零跳过。另检查不同尺寸和主题的离线画面。
  - GTNH 2.9.2 实机未执行，未打正式包、修改正式版本号或部署。

## [2026-12-24] 接入控制台按键、本地命令、HUD 及跨模块回归
- **提交 / 分支**　`main` / `46a6c21`
- **涉及模块**　`app-bootstrap`
- **变更类型**　新UI、功能实现
- **变更摘要**
  - 在客户端接入真实面板与世界生命周期，提供可改键入口和本地命令 `/gtnhflow`。检测已占用按键，保留第三方界面和玩家输入，换世界撤销旧面板。
  - 使用真实任务、动作、感知和黑匣子组件验证界面命令，覆盖零插件、暂停派发、急停、错误回执和资源核对。
- **前置门禁链排查结论**　检查从事件总线、输入路由到 G01–G07 的实际调用。避免打开面板时任务趁切换界面派发，已接管的操作按原规则撤销。
- **清理/删除的旧代码或死逻辑**　移除 `UnavailableUi` 和空插座接线。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，保持编译和字节码检查强度。
  - [x] 不扩大业务白名单，不开放未经实机验证的物理操作。
  - [x] 装配只转发事件及构造依赖，插件收不到平台控制台或执行端口。
- **验证结果**
  - 文档及模块边界已复核，编译和 B01 字节码检查通过。
  - 装配模块 57/57 通过，含 B01 12 项、客户端入口 3 项和控制台联调 7 项。另核对本机 GTNH 2.9.2 的按键占用情况，未修改其配置。
  - GTNH 2.9.2 实机未执行，未打正式包、修改正式版本号或部署。

## [2026-12-24] 实现游戏内控制台、分层地图与状态提示
- **提交 / 分支**　`main` / `019cb94`
- **涉及模块**　`platform-ui`
- **变更类型**　新UI、功能实现
- **变更摘要**
  - 实现七个页面和四类插件插座。界面读取不可变快照，以 13 × 13 格分层显示已加载现场。支持选择坐标、查看任务、现场核对和查看诊断。
  - 增加工业橙、合金灰、冷却蓝、石英白主题，键鼠和 HUD 适配，异步打开本地日志目录。取消、解除和复位必须核对当前对象并在 30 秒内确认。
- **前置门禁链排查结论**　不适用。只通过命令请求状态变更，无权执行物理动作。
- **清理/删除的旧代码或死逻辑**　无旧游戏页面。开发期间将绘制适配器更名为 GameCanvas，遵守 B01 标识符检查。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，保持编译和字节码检查强度。
  - [x] 不扩大业务白名单，不开放未经实机验证的物理操作。
  - [x] 主题、布局与控件分离。急停不依赖日志健康。旧画面、错维度、失效插件与过期确认均不得触发操作。
- **验证结果**
  - 文档及模块边界已复核，编译和 B01 字节码检查通过。
  - UI 27/27 通过，含真实目录联接越界拒绝、插件故障隔离、文字范围和点击检测。使用正式绘制代码输出 3 种尺寸共 39 张离线预览，数据和字体由测试提供。
  - GTNH 2.9.2 实机未执行，未打正式包、修改正式版本号或部署。

## [2026-12-24] 隔离插件界面权限并在控制台占用期间暂缓新动作
- **提交 / 分支**　`main` / `29cc623`
- **涉及模块**　`platform-runtime`
- **变更类型**　功能实现、Bug 修复
- **变更摘要**
  - 为每次插件启用创建独立的注册表门面。限定视图所有者和双向命令来源，插件卸载或启用失败后旧入口失效。
  - 面板占用期间继续处理超时、回执和感知更新，保留普通排队任务。暂停活动租约和等待刷新的步骤，关闭后仍需显式恢复被暂停的任务。
- **前置门禁链排查结论**　原全局注册表允许插件操作其他插件的入口。仅跳过普通调度还会遗漏 G04 的自动唤醒，现同步阻止迟到刷新进入派发。
- **清理/删除的旧代码或死逻辑**　不再把宿主原始注册表直接交给插件。保留原无参 tick 入口。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，保持编译和字节码检查强度。
  - [x] 不扩大业务白名单，不开放未经实机验证的物理操作。
  - [x] 插件操作失败记录 UI_ACTION，急停及玩家接管仍优先。
- **验证结果**
  - 文档及模块边界已复核，编译和 B01 字节码检查通过。
  - 运行时 70/70 通过，含卸载重装、冒用入口、命令身份、探测回包和恢复调度。
  - GTNH 2.9.2 实机未执行，未打正式包、修改正式版本号或部署。

## [2026-12-24] 为插件插座提供带版本的只读面板与命令
- **提交 / 分支**　`main` / `ea3ba19`
- **涉及模块**　`platform-api`
- **变更类型**　功能实现
- **变更摘要**
  - 加入 `UiPanelModel`，以不可变文本行和有序按钮描述面板。`UiViewHandle` 的默认方法让旧视图保持兼容。核对插件上下文、运行时门面、UI 宿主及装配测试的使用方式。
- **前置门禁链排查结论**　不适用，仅补齐显示与命令契约。
- **清理/删除的旧代码或死逻辑**　无。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，保持编译和字节码检查强度。
  - [x] 不扩大业务白名单，不开放未经实机验证的物理操作。
  - [x] 只使用公共值，不暴露游戏对象和受限执行端口，拒绝非法按钮声明。
- **验证结果**
  - 文档及模块边界已复核，编译和 B01 字节码检查通过。
  - 公共契约 12/12、受限契约 5/5 通过，含防御性复制、顺序和旧实现兼容。
  - GTNH 2.9.2 实机未执行，未打正式包、修改正式版本号或部署。

## [2026-12-24] 登记首次试机流程与被动观察的验证范围
- **提交 / 分支**　`main` / 待提交
- **涉及模块**　`docs`
- **变更类型**　文档治理
- **变更摘要**
  - 更新[验收清单](ACCEPTANCE.md)和[本地诊断规格](../specs/platform-diagnostics.md)，列出手动开箱、查看机器和退出后读取中文报告的步骤。
  - 只读核对 GTNH 2.9.2 的本地模组与原版代码。开箱动画事件没有玩家和窗口绑定信息，其他模组还可能改变收到的槽位数据。实际兼容性仍待验证。
- **前置门禁链排查结论**　不适用。记录手动观察与真实执行的区别，保留 M01 受阻状态。
- **清理/删除的旧代码或死逻辑**　更新已修复的空库存自动解除问题及过期测试数字。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，模块依赖保持隔离。
  - [x] 未扩大白名单，不授权真实开窗、点击或取物。
  - [x] 不记录或上传个人存档、聊天、账号凭据等内容。
- **验证结果**
  - 规格与边界复核、离线编译和 B01 字节码检查通过。
  - 代码版本 `bf86767`，默认和零插件分别离线强制重跑 33 个测试类、282/282 通过，零错误、失败或跳过。独立复跑手动开箱用例并检查生成的本地样例。
  - GTNH 2.9.2 实机未执行，未打正式包、升级版本或部署。

## [2026-12-24] 把玩家手动开箱过程接入本地检查单
- **提交 / 分支**　`main` / `bf86767`
- **涉及模块**　`app-bootstrap`
- **变更类型**　功能实现、联调测试
- **变更摘要**
  - 将五个被动回调转交动作模块，用 MC 1.7.10 的原版包类依次模拟右键、开窗、初始槽位、点击、光标、交易回复与关闭。封存后复核中文报告。
  - 两只同名、同库存的箱子复用相同窗口号，第一轮迟到回执未被第二轮匹配。换世界后旧观察失效。
- **前置门禁链排查结论**　不适用。手动开箱未创建自动任务、锁、可信库存或执行权限，原版窗口的自动操作仍在 G06 拒绝。
- **清理/删除的旧代码或死逻辑**　无。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，模块依赖保持隔离。
  - [x] 未扩大白名单，不授权真实开窗、点击或取物。
  - [x] 验证合成的测试聊天、标题与物品标签内容不会出现在观察报告和时间线。
- **验证结果**
  - 规格与边界复核、离线编译和 B01 字节码检查通过。
  - 装配检查 47/47 通过，含阶段 2 联调 27 项。实际调用原版数据包和本地写盘，网络与世界事件用测试输入。
  - GTNH 2.9.2 实机未执行，未打正式包、升级版本或部署。

## [2026-12-24] 世界会话封存时写入中文试机检查单
- **提交 / 分支**　`main` / `03f108d`
- **涉及模块**　`platform-diagnostics`
- **变更类型**　功能实现
- **变更摘要**
  - 正常退出、切换世界或进程关闭时，由写盘线程在每个世界日志目录生成 `observation.md`。先概述看到的方块信息、开窗、点击和服务器回复，再列同轮比对、首包格数和日志缺口。
- **前置门禁链排查结论**　不适用。报告只统计已写入的事实，不能核实目标或自动取物结果。
- **清理/删除的旧代码或死逻辑**　无。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，模块依赖保持隔离。
  - [x] 未扩大白名单，不授权真实开窗、点击或取物。
  - [x] 计数按世界隔离，日志缺口打断关联。只输出固定文字和数字，不回写用户文本。
- **验证结果**
  - 规格与边界复核、离线编译和 B01 字节码检查通过。
  - 诊断 25/25 通过，覆盖退出、切换、缺口、无数据、错窗与异常回复。
  - GTNH 2.9.2 实机未执行，未打正式包、升级版本或部署。

## [2026-12-24] 阻止空快照或无法证明结果的同步解除未决限制
- **提交 / 分支**　`main` / `3b3dd17`
- **涉及模块**　`platform-runtime`
- **变更类型**　Bug 修复
- **变更摘要**
  - 保留内核核对入口并区分八类拒绝，记录资源、来源、采样时间和原动作号。玩家显式核对后仍可解除。
- **前置门禁链排查结论**　原自动解除只比对来源、会话和资源，空槽位列表也能清掉限制并让下一次请求通过 G03。现有快照无法证明开窗轮次和动作后的预期结果，即使非空也不得据此解锁。
- **清理/删除的旧代码或死逻辑**　移除旧的直接清除方法和不可达的成功分支。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，模块依赖保持隔离。
  - [x] 未扩大白名单，不授权真实开窗、点击或取物。
  - [x] 自动核对拒绝带中文说明，不会清除原限制或重发动作。
- **验证结果**
  - 规格与边界复核、离线编译和 B01 字节码检查通过。
  - 运行时 63/63 通过。经完整门禁复现原错误，覆盖旧采样、错误资源、无效来源及玩家确认。
  - GTNH 2.9.2 实机未执行，未打正式包、升级版本或部署。

## [2026-12-24] 仅将核验并保存的被动回包计入试机报告
- **提交 / 分支**　`main` / `d682490`
- **涉及模块**　`platform-perception`
- **变更类型**　功能实现、Bug 修复
- **变更摘要**
  - 每个会话首次保存有效被动遥测后记录 `WAILA_PASSIVE_VERIFIED`。仅保留版本号，不采集回包原文。
- **前置门禁链排查结论**　G04 刷新等待可能将证据库未接收的旧回包报告为新鲜结果。现在拒绝旧包后按原期限等待，不重发也不唤醒。
- **清理/删除的旧代码或死逻辑**　清除忽略存储结果的完成路径，去掉异常事件内的外部类型名称。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，模块依赖保持隔离。
  - [x] 未扩大白名单，不授权真实开窗、点击或取物。
  - [x] 收到有效主动探测回包不能代替被动核验。
- **验证结果**
  - 规格与边界复核、离线编译和 B01 字节码检查通过。
  - 模块 40/40 通过，覆盖新旧包、主动与被动区分、会话更换和原期限超时。
  - GTNH 2.9.2 实机未执行，未打正式包、升级版本或部署。

## [2026-12-24] 按开窗轮次记录手动操作与交易回复
- **提交 / 分支**　`main` / `0d9ffb9`
- **涉及模块**　`platform-motor`
- **变更类型**　功能实现
- **变更摘要**
  - 观察器向世界时间线写入请求坐标、窗口轮次、槽位数量统计、光标与交易号。每轮最多跟踪 64 个待比对点击，重复窗口号和交易号组合按有歧义处理。
  - 槽位分类统计覆盖整个包，前 90 格保留数量，较大的窗口标明截断。交易回复的匹配只用于复盘。
- **前置门禁链排查结论**　不适用。被动观察不申请 G07 许可，不创建任务，不改变原有动作核对。
- **清理/删除的旧代码或死逻辑**　无。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，模块依赖保持隔离。
  - [x] 未扩大白名单，不授权真实开窗、点击或取物。
  - [x] 诊断失败不阻断原有关闭与交易处理，后续成功观察会标出先前失败次数。
- **验证结果**
  - 规格与边界复核、离线编译和 B01 字节码检查通过。
  - 模块 60/60 通过，含快速连续点击、重复回包、换窗、换会话和写入异常。
  - GTNH 2.9.2 实机未执行，未打正式包、升级版本或部署。

## [2026-12-24] 观察玩家原有的方块交互、开窗、同步与点击
- **提交 / 分支**　`main` / `96a3c4a`
- **涉及模块**　`platform-mixins`
- **变更类型**　功能实现
- **变更摘要**
  - 对照本机 MC 1.7.10 与前身 `MixinNasaClickReceipt`。在发送入口只读取方块交互与窗口点击意图，接收开窗处理返回后读取服务端窗口号，槽位写入前复制数量。
- **前置门禁链排查结论**　不适用。既不发包也不改变玩家原有处理，不以发送意图或收到的槽位包证明物品已到账。
- **清理/删除的旧代码或死逻辑**　无。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，模块依赖保持隔离。
  - [x] 未扩大白名单，不授权真实开窗、点击或取物。
  - [x] 未绑定时透传，其他包先过滤再检查线程。回调错误隔离并记录异常类型。
- **验证结果**
  - 规格与边界复核、离线编译和 B01 字节码检查通过。
  - 模块 33/33 通过，核对新注入点及 refmap，覆盖异线程心跳、聊天、旧绑定与数量副本。
  - GTNH 2.9.2 实机未执行，未打正式包、升级版本或部署。

## [2026-12-24] 增加受限的被动窗口观察契约
- **提交 / 分支**　`main` / `c3953a3`
- **涉及模块**　`platform-api`
- **变更类型**　功能实现
- **变更摘要**
  - 核对注入、动作、装配与诊断受影响路径。`ContainerWindowHook` 增加五个只读通知，旧实现默认不处理。`WindowItemCounts` 复制每格数量，区分未知、空槽和实际零数量。
- **前置门禁链排查结论**　不适用。观察回调不返回许可、窗口归属或结算结果。
- **清理/删除的旧代码或死逻辑**　无。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，模块依赖保持隔离。
  - [x] 未扩大白名单，不授权真实开窗、点击或取物。
  - [x] 不传递游戏对象、聊天、物品名或附加标签。诊断由接收方提交。
- **验证结果**
  - 规格与边界复核、离线编译和 B01 字节码检查通过。
  - 受限接口 5/5、公共接口 9/9 通过，覆盖不可变性与旧回调兼容。
  - GTNH 2.9.2 实机未执行，未打正式包、升级版本或部署。

## [2026-12-24] 记录前身算法复用及无需启动游戏的验证范围
- **提交 / 分支**　`main` / 待提交
- **涉及模块**　`docs`
- **变更类型**　文档治理、验收记录
- **变更摘要**
  - 在[验收清单](ACCEPTANCE.md)区分原版代码、模拟数据和必须进入 GTNH 的验证，登记快速测试入口和三项模块提交。
- **前置门禁链排查结论**　不适用。原版箱开窗身份仍待实测，模拟服务器的确认结果不作为实机证据。
- **清理/删除的旧代码或死逻辑**　刷新测试分布，保留前轮验收记录。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，保持模块隔离。
  - [x] 未扩大白名单或开放真实窗口操作。
  - [x] 仅记录检查结果，不上传游戏日志。
- **验证结果**
  - 文档审查、编译、模块边界及 B01 字节码测试通过。
  - 代码版本 `5cc76f5` 在无图形界面模式下离线强制重跑。默认与零插件配置各 31 个测试类、259/259 通过，零失败、错误或跳过。
  - GTNH 2.9.2 实机未执行，未打正式包、升级版本或部署。

## [2026-12-24] 用原版容器代码在不开游戏时测试取物
- **提交 / 分支**　`main` / `5cc76f5`
- **涉及模块**　`app-bootstrap`
- **变更类型**　联调测试
- **变更摘要**
  - 沿用 [GTNHRTS 的离线容器测试方法](https://github.com/2941037313/gtnhrts/blob/08c8fb45b37482251c61da26895e9f05ef14f511/src/minecraftTest/java/com/gtnhrts/production/execution/actions/FurnaceContainerSyncTest.java)，运行 MC 1.7.10 的箱子、背包、槽位、交易号和快速转移逻辑。单箱、双箱各验证 36 个主背包格。
  - 世界、玩家身份、开窗目标、物品注册和服务器回执仍由测试提供。模拟错误确认号不推进，匹配后仅结算一件并关窗。
- **前置门禁链排查结论**　在完整处理流程验证无方块通知的目标更换在 G04 阻断，门口不能提前判定到达，G07 后仍须匹配回执。
- **清理/删除的旧代码或死逻辑**　去掉固定背包索引到第 54 号槽的假映射和独立自增的模拟交易号。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，保持模块隔离。
  - [x] 未扩大白名单或开放真实窗口操作。
  - [x] 测试核对拒绝、发包次数与黑匣子记录，未修改生产装配。
- **验证结果**
  - 文档审查、编译、模块边界及 B01 字节码测试通过。
  - 装配离线测试 44/44，含阶段 2 联调 24 项。两种配置均执行原版容器方法，无需启动客户端。
  - GTNH 2.9.2 实机未执行，未打正式包、升级版本或部署。

## [2026-12-24] 统一寻路停靠检查并按真实窗口解析主背包格
- **提交 / 分支**　`main` / `a5cb41f`
- **涉及模块**　`platform-motor`
- **变更类型**　Bug 修复、功能实现
- **变更摘要**
  - 参考 [GTNHRTS v0.1.16 的寻路修复](https://github.com/2941037313/gtnhrts/blob/08c8fb45b37482251c61da26895e9f05ef14f511/docs/releases/v0.1.16.md)与 `PathExecutor`，统一起点、候选站位、寻路终点和实际停靠检查。跳起或下落时不提前完成，保留合法飞行、梯子与静水判断。
  - 借鉴 [HeadlessContainerHelper 的背包查找](https://github.com/2941037313/gtnhrts/blob/08c8fb45b37482251c61da26895e9f05ef14f511/src/main/java/com/gtnhrts/production/execution/HeadlessContainerHelper.java)。只读核对窗口号、槽位归属和玩家主背包实际范围，拒绝重复、越界或缺失的映射。
- **前置门禁链排查结论**　G06 可能接受门内起点和仅在假想格心才够得着的目标。执行期间终点支撑消失或玩家腾空时也可能提前结算。复现 6 个场景后统一修复。
- **清理/删除的旧代码或死逻辑**　去掉只凭起点位置返回成功的捷径、重复站位规则及扫描扩展背包全部格子的逻辑。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，保持模块隔离。
  - [x] 未扩大白名单或开放真实窗口操作。
  - [x] 无法确认站位或映射时拒绝并记录原因，未移植猜测槽号或重发点击的逻辑。
- **验证结果**
  - 文档审查、编译、模块边界及 B01 字节码测试通过。
  - 离线动作测试 55/55，涵盖门洞、遮挡、支撑变化、落地、合法飞行及槽位失效。
  - GTNH 2.9.2 实机未执行，未打正式包、升级版本或部署。

## [2026-12-24] 识别同一方块外壳内的机器更换
- **提交 / 分支**　`main` / `1a2715d`
- **涉及模块**　`platform-perception`
- **变更类型**　Bug 修复
- **变更摘要**
  - 参考 [GTNHRTS 的机器识别](https://github.com/2941037313/gtnhrts/blob/08c8fb45b37482251c61da26895e9f05ef14f511/src/main/java/com/gtnhrts/world/GtMachineInspector.java)，在已有方块和外层实体身份之外，核对机型编号与内部实例。用弱引用区分同型实例，避免长期持有已卸载的机器。
- **前置门禁链排查结论**　G04 复核当前目标时，外壳未变、未收到方块事件的替换可能仍沿用旧目标。现在从主线程采样入口区分内部变化，废止旧引用与遥测。
- **清理/删除的旧代码或死逻辑**　替换仅凭外壳生成实例标识的逻辑。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，保持模块隔离。
  - [x] 未扩大白名单或开放真实窗口操作。
  - [x] 沿用适配器失效报告和目标变化拒绝记录。客户端标识只用于区分实例。
- **验证结果**
  - 文档审查、编译、模块边界及 B01 字节码测试通过。
  - 感知离线单测 37/37，核对 GT5U 5.09.54.277 本地依赖中的机型与实例访问方法。另由装配测试覆盖无方块通知时 G04 拒绝且零开窗。
  - GTNH 2.9.2 实机未执行，未打正式包、升级版本或部署。

## [2026-12-24] 阶段 2 并行复审与双配置验证
- **提交 / 分支**　`main` / 待提交
- **涉及模块**　`docs`、`README.md`
- **变更类型**　文档治理、验收记录
- **变更摘要**
  - 更新[项目入口](../README.md)与[验收记录](ACCEPTANCE.md)，按实际提交回填本轮各模块记录。列出自动检查、实机阻断与跨模块复现步骤。
  - 本轮以阶段 2 为界。保留原有动作和 Mixin 草稿并在其基础上整改，未进入阶段 3 或阶段 4。
- **前置门禁链排查结论**　汇总各模块记录。真实开窗证据不完整时 G06 必须拒绝，模拟链路不能解锁生产动作。
- **清理/删除的旧代码或死逻辑**　替换首页和验收清单中“尚未开始编写代码”和“尚未编译”的过期说明。
- **宪法与边界自检**
  - [x] 未改动[架构宪法](ARCHITECTURE_RULES.md)。
  - [x] 保留白名单、权限、玩家接管与实机准出要求。
  - [x] 记录诊断缺口与后续交接，未上传游戏日志。
- **验证结果**
  - 复核 5 份主规格、9 张模块边界卡和文档链接。验证代码提交 `20216bd`。
  - Gradle 9.7.1 离线强制重跑 `verifyModuleBoundaries check --rerun-tasks`，默认及零插件各 30 个测试类、240/240 通过，含 B01、B02 和全链模拟，无失败、错误或跳过。Node 离线原型 8/8 通过，未进行浏览器复测。
  - GTNH 2.9.2 实机未执行。未打正式包、变更正式版本号或部署。

## [2026-12-24] 从 Forge 客户端生命周期接入平台并验证完整门禁链
- **提交 / 分支**　`main` / `20216bd`
- **涉及模块**　`app-bootstrap`
- **变更类型**　功能实现、Bug 修复、联调
- **变更摘要**
  - 接入早期加载清单与客户端生命周期。按当前世界和玩家实例订阅变更，共用时钟、物品身份解析器与诊断器，绑定遥测和窗口通知。断线结束会话，进程退出由独立钩子排空黑匣子。
  - 新增真实运行时、感知、动作、钩子及异步写盘联调。模拟游戏提供窗口证据，任务只能读取公共回执，再逐次申请点击和关窗。
- **前置门禁链排查结论**　旧入口仅记录生命周期。新增联调发现过期 S32 在回调中撤销窗口后，tick 观察不到先前绑定，G04 仍可能读取旧库存。回调返回前立即清除失效窗口证据。
- **清理/删除的旧代码或死逻辑**　替换仅打印日志的客户端入口，删除依赖前一 tick 记录判断窗口是否失效的逻辑。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，仅装配模块引用实现，未增加插件、业务规则或默认授权。
  - [x] 真实开窗能力不足时 G06 拒绝，不使用模拟数据解锁生产控制。
  - [x] 按键接管与急停独立处理，门禁拒绝、未知结果与会话变更均有记录。
- **验证结果**
  - 复核 Forge 与原版开窗源码。默认及零插件装配均通过编译、格式检查和 B01 12/12。
  - `:app-bootstrap:check` 两种配置各 39/39 通过，含 19 项阶段 2 联调，覆盖 G01–G07、错窗、超时、重复及否定回执、急停隔离和移动租约。
  - GTNH 2.9.2 实机未执行。未打正式包、变更正式版本号或部署。

## [2026-12-24] 统一窗口核对、动作回执与连续控制租约
- **提交 / 分支**　`main` / `95f47e9`
- **涉及模块**　`platform-motor`
- **变更类型**　功能实现、Bug 修复
- **变更摘要**
  - 接手未提交的动作草稿，按任务、代次、窗口轮次、目标和时间窗核对。校验整堆数量、背包位置及光标归属。否定回执后等待可信重同步，冲突和超时按未知处理。
  - 移动与窗口互斥，沿已加载区块的地形副本寻路，动态障碍、卸载、玩家接管和同步撤销均停止模拟输入。续租只持有专用回调。物品身份由装配注入。
- **前置门禁链排查结论**　G06 原先允许无效槽号、调用方扩大触距和自报协议已验证。G07 后本地自增交易号无法代表服务端确认，重复回执还可能覆盖先前的否定。统一派发前检查并限制同一窗口单次在途。
- **清理/删除的旧代码或死逻辑**　删除反射修改第三方状态、虚构交易号、伪发送、借客户端预测确认和静默替换租约的逻辑。修正流体槽容量和诊断测试签名。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，无跨实现依赖，不缓存执行许可。
  - [x] 未经验证的真实窗口、自定义协议及持续交互不开放，禁止自动补偿。
  - [x] 窗口偏差、租约中断与超时均向运行时报告。
- **验证结果**
  - 复核动作规格、原版回执与区块缓存。模块编译和 B01 通过。
  - `:platform-motor:test` 43/43 通过。模拟覆盖 M01–M06 相关路径和 49 格步行续租。自定义及直接交互仅验证模拟证据与拒绝条件，不代表生产可用。
  - GTNH 2.9.2 实机未执行。未打正式包、变更正式版本号或部署。

## [2026-12-24] 按世界和任务记录黑匣子缺口，修复错误封存
- **提交 / 分支**　`main` / `8864252`
- **涉及模块**　`platform-diagnostics`
- **变更类型**　Bug 修复
- **变更摘要**
  - 写盘线程按队列顺序分配会话序号，按世界和任务归档分别记录被拒收的数据。缓冲区溢出时区分估算区间与实际条数。
  - 恢复通知追加成功后才确认缺口，超大单条事件不再使空队列永久熔断。进程退出时未结任务标为不完整，故障中保留启动扫描线索。
  - 队列为回执及急停保留空间。控制请求严重积压时只保留最后一个待开启世界，显式记录缺口，避免积压无界增长。
- **前置门禁链排查结论**　运行时已在 G02/G07 核对诊断健康。旧写盘入口只记录全局丢失，导致受影响任务误标完整，跨会话积压还可能出现序号倒置。
- **清理/删除的旧代码或死逻辑**　去掉入队前重置跨线程共享序号及恢复前先清空缺口的逻辑。
- **宪法与边界自检**
  - [x] 未改[架构宪法](ARCHITECTURE_RULES.md)，写盘和压缩仍由后台线程执行。
  - [x] 仅保存本地诊断，未增加上传、自动恢复任务或业务能力。
  - [x] 写盘故障和缺口保留告警及可核实标记。
- **验证结果**
  - 文档审查、模块编译与 `verifyModuleBoundaries` 通过。
  - `:platform-diagnostics:test` 21/21 通过。交错丢失时两个任务各记录 10 条，世界归档记录 20 条，另测补写再次失败及退出重启。
  - GTNH 2.9.2 实机未执行。未打正式包、变更正式版本号或部署。

## [2026-12-24] 收紧任务身份、白名单、回执交付及续租期限
- **提交 / 分支**　`main` / `991e253`
- **涉及模块**　`platform-runtime`
- **变更类型**　Bug 修复
- **变更摘要**
  - 按实际调度任务核对插件和动作号。拒绝重复动作号、伪造探测和不匹配的操作权限。卸载时废止旧插件入口，插件不能代替玩家复位急停或解除未决。
  - 主动与被动刷新在唤醒前核对期限和目标。仅将仍有效的已确认窗口身份交给任务。原请求截止时间同时限制首次租约和续租。
- **前置门禁链排查结论**　G01 原先按请求声明查找其他任务。G02 原先缺少白名单仍放行，异常可能泄漏诊断预留。G04 旧回包能在超时后唤醒，G05 规则读取抛错会中断同帧调度，G06/G07 对身份及租约期限复核不足。
- **清理/删除的旧代码或死逻辑**　取消缺省白名单放行和只比较实例版本的判断。已打断的在途记录不再由迟到回执重复释放或重新挂起。
- **宪法与边界自检**
  - [x] 未改[架构宪法](ARCHITECTURE_RULES.md)及模块依赖。
  - [x] 真实调度、派生刷新和续租均由运行时控制。
  - [x] 首个拒绝留痕，清理整组锁和诊断预留，玩家显式确认仍可用。
- **验证结果**
  - 文档审查与模块编译、`verifyModuleBoundaries` 通过。
  - 最初 8 个运行时回归场景在旧实现上均失败。修复后 `:platform-runtime:test` 62/62 通过，覆盖身份冒用、超时、窗口、序号碰撞、卸载和玩家接管。
  - GTNH 2.9.2 实机未执行。未打正式包、变更正式版本号或部署。

## [2026-12-24] 阻止旧遥测跨实例复用，按会话核实 WAILA 回包能力
- **提交 / 分支**　`main` / `f98cbdc`
- **涉及模块**　`platform-perception`
- **变更类型**　Bug 修复
- **变更摘要**
  - 客户端按回包采样时刻与近期方块、区块变更记录核对证据。双箱只解析过一侧时，另一侧替换或卸载也会废止旧证据。
  - 真实主动发包前先确认本次会话收到过可信的被动回包，并检查服务端同步标记。准星被动刷新可与其他目标的在途请求并存。补充实际能量字段和温度原值。
- **前置门禁链排查结论**　G04 原先可能用到替换前的同类型目标证据。G06 仅凭发送适配器可用就允许主动探测，还会用单发限制挡住无须发包的被动刷新。
- **清理/删除的旧代码或死逻辑**　移除仅按已索引坐标处理双箱失效和无条件优先拒绝被动复用的路径。
- **宪法与边界自检**
  - [x] 未改[架构宪法](ARCHITECTURE_RULES.md)，保持网络线程与客户端主线程隔离。
  - [x] 不扩大白名单，未核验回包能力前不主动发包。
  - [x] 失效、超时与拒绝留痕，归属不明确时保留原版 HUD。
- **验证结果**
  - 文档及本地依赖字段审查、模块编译与 `verifyModuleBoundaries` 通过。
  - `:platform-perception:test` 35/35 通过，含先取时间后入队、跨区块双箱、准星变化和别名冲突。
  - GTNH 2.9.2 实机未执行。未打正式包、变更正式版本号或部署。

## [2026-12-24] 接入客户端窗口通知与 WAILA 回包钩子
- **提交 / 分支**　`main` / `01ca018`
- **涉及模块**　`platform-mixins`
- **变更类型**　功能实现、Bug 修复
- **变更摘要**
  - 接手本地注入草稿，确认早期和晚期加载配置，窗口切换只通知已观察事实。对应真实 S32 的响应仍由原版处理，返回后转发不可变参数。
  - 仅在匹配的客户端版本拦截 WAILA 的 HUD 写入点。保留 `Eu`、`MaxEu`、`temperature` 原始字段，未绑定、钩子抛错、跨线程窗口回调或版本不匹配均保留玩家行为。
- **前置门禁链排查结论**　原 `MixinMinecraft` 命中 B01 禁词。按职责更名并修正加载声明。S2D 在 GUI 回调后才赋窗口号且不提供箱子坐标，不能作为 G06 所需的完整绑定证据。
- **清理/删除的旧代码或死逻辑**　删除未核实的 GUI 抑制和容器接管，移除通过通用 NBT 猜测坐标、展开无关数据的旧路径。
- **宪法与边界自检**
  - [x] 未改[架构宪法](ARCHITECTURE_RULES.md)或降低 B01 检查强度。
  - [x] 钩子不接管探测或执行授权。
  - [x] 只有目标方法和字段匹配才处理通知，钩子异常隔离并报告。
- **验证结果**
  - 复核 MC 1.7.10、UniMixins 0.3.1、WAILA 1.19.36 的本地依赖与注入点。模块编译、字节码及 refmap 映射检查通过。
  - `:platform-mixins:test` 28/28，B01 12/12 通过。仍需实机验证实际加载、其他注入的影响及 HUD。
  - GTNH 2.9.2 实机未执行。未打正式包、变更正式版本号或部署。

## [2026-12-24] 修复原型的仓库缺料、设备电压与订单复核
- **提交 / 分支**　`main` / `8cbf5f5`
- **涉及模块**　`docs/ui-prototype`
- **变更类型**　Bug 修复、离线测试
- **变更摘要**
  - 仓库和配方页共享当前示例，切换场景时清除旧筛选。按工序所需电压选择同名设备。明确指定的低压设备不能执行高压工序。
  - 修复失效偏好、插件重装后队列停滞及窄屏返回入口，加入[可重复的离线测试](ui-prototype/tests/prototype.test.cjs)。
- **前置门禁链排查结论**　原型没有真实门禁。追踪至仓库绑定时误用了普通配方的需求表、设备目录只保留同名首个电压档，以及同一实例后续工序覆盖先前拒绝。
- **清理/删除的旧代码或死逻辑**　移除按设备名确定唯一电压的逻辑和重复电压推算。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，本次仅改原型及说明。
  - [x] 保留原有模拟数据和玩法边界。
  - [x] 拒绝停留在模拟页面，不触发游戏操作。
- **验证结果**
  - 复核体验说明与功能规格。Node.js 24.22.1 语法检查 21 个脚本通过。
  - `node --test docs/ui-prototype/tests/prototype.test.cjs` 8/8 通过，覆盖 254 个节点、36 层、6 处缺料及普通配方最大 6 件。未复测浏览器布局，本项不涉及 Java 编译或字节码。
  - GTNH 2.9.2 实机未执行。未打正式包、变更正式版本号或部署。

## [2026-12-24] 在装配联调夹具中显式登记测试插件白名单
- **提交 / 分支**　`main` / `5ce0564`
- **涉及模块**　`app-bootstrap`（仅阶段 1 测试夹具）
- **变更类型**　测试准备
- **变更摘要**
  - 在 `Stage1IntegrationTestHarness` 注册测试插件时显式注入测试白名单。零插件路径不注册，生产装配不授予任何权限。
- **前置门禁链排查结论**　G02 将在缺少插件白名单时拒绝执行，原夹具只模拟插件注册，未声明测试白名单。
- **清理/删除的旧代码或死逻辑**　消除测试对缺省放行的依赖。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)，未改架构测试。
  - [x] 仅作用于测试插件，不扩大生产白名单。
  - [x] 继续使用真实门禁和诊断器。
- **验证结果**
  - 复核核心规格与 B02，工作区装配编译及 B01 的 12 项检查通过。
  - 阶段 1 运行时与诊断联调、零插件测试共 8/8 通过。
  - GTNH 2.9.2 实机未执行。未打正式包、变更正式版本号或部署。

## [2026-12-24] 向任务交付已确认窗口的身份
- **提交 / 分支**　`main` / `e8cf1fb`
- **涉及模块**　`platform-api`、`specs`
- **变更类型**　契约补全、Bug 修复
- **变更摘要**
  - `ActionOutcome` 新增可选 `ContainerSessionId`，原七参构造器仍然可用。窗口身份参与值比较，未确认的四种状态禁止携带窗口身份。
  - 核对动作回执、任务视图、运行时及装配测试后，补充[窗口身份交接约定](../specs/platform-core.md)。运行时传递与联调由各自模块接续。
- **前置门禁链排查结论**　动作端确认开窗后已有身份，原公共结果缺少该字段，任务无法据实填写下一次请求，导致 G06 无法核对。
- **清理/删除的旧代码或死逻辑**　保留兼容构造器，统一到一处校验。
- **宪法与边界自检**
  - [x] 遵守[架构宪法](ARCHITECTURE_RULES.md)。仅返回不可变公共身份，不泄漏受限端口。
  - [x] 不增加动作权限，不扩大白名单。
  - [x] 状态与字段冲突在构造时拒绝，API 不接管诊断。
- **验证结果**
  - 文档与影响方审查通过。模块边界、编译与 B01 字节码检查通过。
  - API 单测 12/12 通过，含复用窗口号、不同开窗轮次和非法状态。
  - GTNH 2.9.2 实机未执行。未打正式包、变更正式版本号或部署。

## [2026-12-24] 合成原型恢复能耗与工时，支持分支展开、可调面板和目标分类
- **提交 / 分支**　`main` / 待提交
- **涉及模块**　`docs`（`platform-ui` 与 `feature-crafting` 视觉评审）
- **变更类型**　新UI
- **变更摘要**
  - [HTML 原型](ui-prototype/index.html)右栏常驻模拟总工时与总耗电，选中工序后显示机器、电压等级、功率、工时与耗电。复杂示例可切换纵向树、横向树和工序表，按所选分支展开 1、3、5 层或整支。
  - 仓库、订单、详情和小地图可拖动调节。增加右下角布局锁与本地偏好，目标选择支持分类、分页、星标与最近使用。导航和安全工具图标拆为可替换像素图标包，见[体验说明](ui-prototype/README.md)。
- **前置门禁链排查结论**　不适用，仅调整原型展示。
- **清理/删除的旧代码或死逻辑**　取消紧凑队列只显示前两项的截断，移除旧长列表选择器与控件内嵌图标模板。
- **宪法与边界自检**
  - [x] 未修改[架构宪法](ARCHITECTURE_RULES.md)、Java 模块、接口或构建配置。
  - [x] 只使用模拟数据，不新增执行能力，不扩展白名单。
  - [x] 面板调整和锁定写入原型内的交互记录，未调用真实 `DiagnosticsSink`。
- **验证结果**
  - 文档复核、JavaScript 语法与 Chrome 离线交互检查通过。核验 254 个节点、36 层示例的横竖布局、分支展开、工序表、缺料定位、分隔条与锁定恢复、目标选择、NEI 拖放、插件启停和急停。
  - 未执行 Java 编译、字节码测试、模拟内核单测或 GTNH 实机验证。

## [2026-12-24] 阶段 2 接手世界感知模块，修复回包线程、目标失效和库存去重
- **提交 / 分支**　`main` / 待提交
- **涉及模块**　`platform-perception`、`docs`、`AGENTS.md`
- **变更类型**　功能实现、Bug 修复、文档治理
- **变更摘要**
  - 接手本地未提交的感知草稿，完成分层证据、可选适配器、分项授权、单发 WAILA 探测和分帧拓扑采样。新增[装配交接说明](../modules/platform-perception/README.md)。项目入口明确每个聊天只负责一个模块。
  - 网络线程只排队不可变回包，按主线程发布的探测目标、时间窗、类型和准星快照决定 HUD 行为。主线程核对会话、区块、实例和字段冲突。发送边界不明时返回 `UNKNOWN` 并保留单发限制。
  - 区块卸载、双箱任一半替换或换会话时废止旧引用。换档先清授权，窗口失效时清可信槽位。未知网络的终端分别保留，按物品和流体取保守数量，避免重复计数或漏掉独有条目。
- **前置门禁链排查结论**
  - 从运行时提交入口追至 `G02` 的授权视图、`G04` 的目标与证据查询、`G06` 的探测配额和 `G07` 后的许可消费。修复旧档授权复用、目标版本重置、过期回包误认和网络线程读世界。MC 1.7.10 客户端的 `chunkExists` 恒真，改查客户端缓存已加载的实际区块。
- **清理/删除的旧代码或死逻辑**
  - 移除草稿中的 FindIt 直接发包及清除玩家高亮入口、GT5U 猜测式反射读取、JABBA 反射调用和按整份未知网络快照覆盖其他候选的逻辑。修正 HoloInventory 模组 ID 与测试夹具签名。
- **宪法与边界自检**
  - [x] 保持[架构宪法](ARCHITECTURE_RULES.md)、公共契约和架构检查不变，未提交其他模块或 UI 原型。
  - [x] 生产依赖仅含 API 和隔离的 `compileOnly` 依赖。未扩大白名单，未增加插件或执行能力。
  - [x] 探测拒绝、超时、滞留包、队列溢出、配置错误、适配器失效和拓扑降级通过 `DiagnosticsSink` 留痕。
- **验证结果**
  - 文档审查通过。复核核心、感知、动作规格，结合本地 GTNH 2.9.2 依赖和 MC 1.7.10 客户端源码检查适配路径。
  - 编译与字节码测试通过。在 `a6a73e9` 加本次改动的独立目录执行 `gradlew.bat --offline verifyModuleBoundaries check --rerun-tasks`，启用及禁用插件各 **81/81** 通过，含 B01。报告位于各模块 `build/test-results/test/`。
  - 模拟单测通过。感知模块 **24/24**。另用仓库外临时夹具连接真实运行时和感知服务，模拟世界和动作端，**6/6** 通过，覆盖缺授权、目标替换、冲突遥测、等待期间撤权、探测中替换和重复回包单次唤醒。临时联调未计入上述 81 项。
  - GTNH 2.9 实机未执行。尚需在装配模块接入游戏事件并实测 P01–P03。未打正式包、未升级版本、未部署。
- **独立聊天交接**　下列问题出现在本地未提交草稿。保留全部草稿运行 `gradlew.bat verifyModuleBoundaries check --continue` 仍失败。
  - `platform-motor`　先运行 `gradlew.bat :platform-motor:test`。修正 `MotorM02ReceiptsAndProtocolsTest.java` 第 264、281 行的流体槽容量参数和 `MotorTestHarness.java` 第 728 行的健康快照签名，再独立验证动作回执。
  - `platform-mixins`　运行 `gradlew.bat :app-bootstrap:test --tests "*ArchitectureBoundaryB01Test"`。`MixinMinecraft` 命中 B01 禁词 `craft`，须同步修正类名、加载配置和测试，保持检查强度。

## [2026-12-24] 增加 254 节点、36 层配方图浏览示例，次级工具移到底部
- **提交 / 分支**　`main` / 待提交
- **涉及模块**　`docs`（`platform-ui` 和 `feature-crafting` 界面评审）
- **变更类型**　新UI
- **变更摘要**
  - [离线原型](ui-prototype/index.html)默认进入量子阵列主机模拟图。支持智能折叠、逐支展开、双击聚焦、路径返回、缺料跳转、搜索、指针缩放和小地图。保留普通配方与 NEI 拖放，详见[体验说明](ui-prototype/README.md)。
  - 左侧仅保留四个页面入口，黑匣子、设置、铺满收至右下角。急停与待核对资源仍独立可见。
- **前置门禁链排查结论**　不适用。
- **清理/删除的旧代码或死逻辑**　移除与页面导航混排的三个大工具按钮，合并重复的黑匣子入口。
- **宪法与边界自检**
  - [x] 未改动[架构宪法](ARCHITECTURE_RULES.md)、模块代码、公共契约和构建配置。
  - [x] 仅使用前端静态样例，不新增真实配方、白名单或执行能力。
  - [x] 关键按钮沿用模拟交互记录，未接入真实 `DiagnosticsSink`。
- **验证结果**
  - 文档复核、JavaScript 语法、Chrome 离线检查通过。核验 254 个节点、253 条连线、最大 36 层及 6 处缺料，覆盖视口恢复、折叠、聚焦、路径和搜索跳转、全图与小地图、工具入口及普通配方切换。
  - 未执行 Java 编译、字节码测试、模拟内核单测和 GTNH 实机验收。

## [2026-12-24] 完成阶段 1 端到端联调封板与阶段 2 MC 1.7.10 多模块构建/合包铺路
- **提交 / 分支**：`main` / 待提交
- **涉及模块**：`platform-perception`、`platform-motor`、`platform-mixins`、`platform-ui`、`feature-crafting`、`app-bootstrap`、`docs`（`CHANGELOG.md`）及根构建脚本（`build.gradle.kts`、`gradle.properties`）
- **变更类型**：`功能实现`、`新建模块`（构建基建与联调验证）
- **变更摘要**：
  - **纯 Java 底座零污染保持 + 5 个游戏交互子模块 MC 1.7.10 `compileOnly` 类路径就绪**：`platform-api-public`、`platform-api-internal`、`platform-runtime`、`platform-diagnostics` 维持纯 Java（零 MC/第三方模组依赖）不变；在 `gradle.properties` 锁定 GTNH 2.9.2 实测版本基线（UniMixins `0.3.1`、GTNHLib `0.11.58`、Waila `1.19.36`、HoloInventory `2.5.18-GTNH`、FindIt `1.4.8`、GT5U `5.09.54.277`、AE2 `rv3-beta-1104-GTNH`、AE2FC `1.6.0-gtnh`、StorageDrawers `2.2.31-GTNH`、JABBA `1.5.25`、ModularUI `1.3.4`、ModularUI2 `2.3.97-1.7.10`、NEI `2.8.176-GTNH`、CodeChickenCore `1.4.24`、StructureLib `1.4.47`），通过复用 `:app-bootstrap` 的 RFG `packagePatchedMc` / `patchedMinecraft` / `lwjgl2Classpath` 产物与 GTNH Maven `:dev` 制品为 `platform-perception`、`platform-motor`、`platform-mixins`、`platform-ui`、`feature-crafting` 按最小权限配好 `compileOnly` 类路径（无循环项目依赖）；为 `platform-mixins` 配好 UniMixins 注解处理器参数（`reobfSrgFile`、`outRefMapFile=mixins.gtnhflow.refmap.json`、`outSrgFile=mixins.gtnhflow.srg`、`defaultObfuscationEnv=searge`）。
  - **`:app-bootstrap` 多模块合包与 RFG `reobfJar` 接线**：新增非传递 `bundleModules` 配置与配置缓存安全的 `jar` 合包流程，将所有启用子模块的类与资源（含未来 `platform-mixins` 生成的 `*.refmap.json` 与 mixin 配置）先合入 `:app-bootstrap` 再送入 RFG `reobfJar`（并挂载 `platform-mixins` 生成的 `*.srg` 至 `extraSrgFiles`、修正 Gradle 9 `reobfJarInputConfiguration` 的 `LibraryElements.JAR` 变体歧义、保持 `gson` 不被重复打包）；完整支持 `-PgtnhflowEnableCraftingPlugin=false` 零插件构建。
  - **强化 `verifyModuleBoundaries` 物理边界校验**：在不放松任何既有禁边与无环约束的前提下，补充校验 `annotationProcessor`/`bundleModules` 项目依赖、`:app-bootstrap` 启用模块与零插件开关一致性、`platform-api-*`/`platform-runtime`/`platform-diagnostics` 纯 Java 洁净度，以及 5 个游戏交互子模块的外部依赖严格限制于 `compileOnly`（及 `:platform-mixins` 的 `annotationProcessor`）。
  - **新增阶段 1 真实端到端联调与 B02 零插件测试**（`modules/app-bootstrap/src/test/java/com/gtnhflow/bootstrap/`）：新增 `Stage1IntegrationTestHarness`、`Stage1RuntimeDiagnosticsIntegrationTest`（4 项：真 `PlatformRuntime` + 真 `BlackBoxDiagnosticsSink` 验证会话开关无双目录与单调权威序号、阶段 1 连续租约+G04 自动探测+原子许可完整闭环及 `permitToken`/`holderTokenId` 原样落盘、5 轮 `PENDING` 原子中断无诊断预算预留泄漏、磁盘写失败触发 `G02 DIAGNOSTICS_DEGRADED` 熔断且不阻塞急停并可探测恢复）与 `ZeroPluginAssemblyB02Test`（4 项：零插件启停急停闭环、未注册插件 `G02 PLUGIN_UNREGISTERED` 拦截留痕、缺失可选模组适配器 `G04` 隔离不发包、未绑定 `MixinHookBinding` 透传保原版行为）。
- **前置门禁链排查结论**：不适用（阶段 1 联调封板与阶段 2 构建铺路，未写 perception/motor/mixins 业务逻辑）。
- **清理/删除的旧代码或死逻辑**：无。
- **宪法与边界自检**：
  - [x] 未修改锁定的 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)，未触碰 `docs/ui-prototype/` 中的改动，未向 `platform-perception`/`platform-motor`/`platform-mixins` 写入业务逻辑
  - [x] `platform-api-public`、`platform-api-internal`、`platform-runtime`、`platform-diagnostics` 维持纯 Java 零 MC/第三方模组依赖；外部模组依赖严格隔离在游戏交互子模块的 `compileOnly` 中，通过 `verifyModuleBoundaries` 与 `B01` 字节码校验
  - [x] `Stage1RuntimeDiagnosticsIntegrationTest` 与 `ZeroPluginAssemblyB02Test` 零业务词汇、零静态全局服务定位器，严格穿过 `G01–G07` 与真实异步黑匣子落盘核验
- **验证结果**：
  - **文档审查**：已按 `AGENTS.md` 顺序复核 `ARCHITECTURE_RULES.md`、`MODULE_MAP.md`、`ROADMAP.md`、`ACCEPTANCE.md`（B01–B03）、`specs/platform-core.md` §6、`D:\GTNHRTS` 构建配置与本地 GTNH 2.9.2 `mods/` 基线。
  - **编译与字节码测试（`B01` / `B02` 通过，含配置缓存）**：`GRADLE_USER_HOME=D:\Antigravity\cache\gradle .\gradlew.bat verifyModuleBoundaries check --rerun-tasks` 与 `-PgtnhflowEnableCraftingPlugin=false` 零插件模式全量通过；`reobfJar` 在默认与零插件模式下均配置缓存通过并验证合入 `platform-api-*`、`platform-runtime`、`platform-diagnostics`、`app-bootstrap` 类与 `mcmod.info` 且零 `gson` 泄漏（已清理本地临时测试 JAR，未打正式发布包、未部署游戏目录）。
  - **模拟与端到端单测（57/57 通过）**：全仓库 JUnit 5 合计 **57/57 通过**（0 失败 / 0 错误 / 0 跳过），其中 `:app-bootstrap` 20/20（`ArchitectureBoundaryB01Test` 12/12、`Stage1RuntimeDiagnosticsIntegrationTest` 4/4、`ZeroPluginAssemblyB02Test` 4/4）、`platform-runtime` 14/14、`platform-diagnostics` 13/13、`platform-api-public` 7/7、`platform-api-internal` 3/3。
  - **GTNH 2.9 实机结果**：未执行（按规范未打正式发布包、未部署到游戏目录）。

## [2026-12-24] 修复 `platform-diagnostics` 交叉审查发现的 3 项清洗/序号/首因归因缺陷
- **提交 / 分支**：`main` / 待提交
- **涉及模块**：`platform-diagnostics`、`docs`（`CHANGELOG.md`）
- **变更类型**：`Bug修复`、`清理旧代码`
- **变更摘要**：
  - **移除事件/快照字段宽泛子串清洗，仅保留路径安全清洗**（新增 `ArchivePathSanitizer` 替换 `PrivacySanitizer`；更新 `DiagnosticsJsonCodec`、`SummaryMarkdownRenderer`、`DiagnosticsWriteWorker`、`BlackBoxDiagnosticsSink`）：不再按 `token`/`auth`/`chat` 等子串删改已上报的 `DiagnosticsEvent` 或 `FieldSnapshotRequest` 字段，确保 `permitToken`、`holderTokenId` 等排障关键字段与原始坐标原样落盘；仅清洗归档目录与快照文件名字符以防止非法路径或路径穿越。
  - **统一由 `BlackBoxDiagnosticsSink` 分配会话内单调递增权威序号**（`BlackBoxDiagnosticsSink`、`DiagnosticsWriteWorker`、`FaultGapBuffer`、`ArchiveMetadata`）：所有外部上报事件、黑匣子内部事件（会话/任务启停、软预算降级、缺口恢复）与现场快照均从唯一 `sessionSequence` 分配单调递增的权威 `sequenceNumber`（外部调用方自带序号保留于可选 `callerSequenceNumber`），并在切会话时标记 `FaultGapBuffer` 边界，彻底消除序号碰撞与缺口区间污染。
  - **修正 `RootCauseAnalyzer` 门号映射并清理底座业务倾向词**（`RootCauseAnalyzer`、`RootCauseBucket`）：移除对 `gateId=G02/G03/G05` 的粗暴兜底归类，确保 `G03` 资源锁冲突（`RESOURCE_BUSY`/`UNRESOLVED_EFFECT`）不再错归 `[超出白名单边界]`、`G02` 的 `DIAGNOSTICS_DEGRADED` 不再错归 `[玩家环境/摆法问题]`；清理底座常量表中偏向 GT5U/合成业务的具体词（`MUFFLER_BLOCKED`、`EXHAUST_BLOCKED`、`MAINTENANCE`、`UNFORMED`、`UNBOUND_HATCH`、`UNBOUND_CHAMBER`、`AMBIGUOUS_ROUTE` 等），改为优先由 `causeCategory` 与通用平台原因码驱动归因。
- **前置门禁链排查结论**：
  - 分别定位并根治诊断模块上游问题：载荷字段误删位于 `PrivacySanitizer.sanitizeMap/sanitizeFreeText`；序号碰撞位于 `BlackBoxDiagnosticsSink.recordInternal` 混用外部 `event.sequenceNumber()` 与内部计数器及 `DiagnosticsWriteWorker.writeGapRecoveryNotice` 复用归档序号；首因误判位于 `RootCauseAnalyzer.classify` 对 `G02/G03` 的硬编码门号回退与含领域词的常量表。均从源头修正并清理冗余清洗代码。
- **清理/删除的旧代码或死逻辑**：删除 `PrivacySanitizer.java` 及其中按子串删改载荷与正则替换逻辑；移除 `RootCauseAnalyzer` 中 `G02/G03/G05` 硬编码门号回退、自由文本关键词猜测及 GT5U/业务倾向词常量。
- **宪法与边界自检**：
  - [x] 未修改锁定的 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)，仅改动 `modules/platform-diagnostics/` 与 `docs/CHANGELOG.md`，未触碰 `docs/ui-prototype/` 与其他模块
  - [x] 保持纯 Java 8、零 MC/第三方依赖、零业务词、零 `static` 可变容器，通过 `B01` 字节码校验
  - [x] 职责单一，黑匣子仅本地原样保存已上报排障字段与原始坐标，不主动采集凭据与聊天
- **验证结果**：
  - **文档审查**：已复核 `ARCHITECTURE_RULES.md`、`specs/platform-diagnostics.md` 与 `specs/platform-core.md` §3。
  - **编译与字节码测试（`B01` 通过）**：`GRADLE_USER_HOME=D:\Antigravity\cache\gradle .\gradlew.bat verifyModuleBoundaries check --rerun-tasks --no-configuration-cache` 全量通过（10 模块物理边界与无环检查通过，`ArchitectureBoundaryB01Test` 12/12 通过）。
  - **模拟单测（`platform-diagnostics` 13/13 通过）**：`DiagnosticsD01WorldAndSummaryTest` 4/4（新增 `G03 RESOURCE_BUSY`、`G02 DIAGNOSTICS_DEGRADED` 与 `causeCategory` 归因单测）、`DiagnosticsD02SnapshotBudgetThrottleTest` 3/3、`DiagnosticsD03FaultCircuitAndCrashTest` 5/5（新增外部碰撞序号下的单调权威序号与缺口区间校验）、`DiagnosticsU02PrivacyAndLayoutTest` 1/1（验证 `permitToken`/`holderTokenId`/原始坐标原样落盘与路径清洗）；全仓库 JUnit 5 合计 **49/49 通过**（0 失败 / 0 错误 / 0 跳过）。
  - **GTNH 2.9 实机结果**：未执行（按规范未打正式包、未部署）。

## [2026-12-24] 修复 `platform-runtime` 交叉审查发现的 4 项预留/租约/同步探测/会话去重缺陷
- **提交 / 分支**：`main` / 待提交
- **涉及模块**：`platform-runtime`、`docs`（`CHANGELOG.md`）
- **变更类型**：`Bug修复`
- **变更摘要**：
  - **修复 `PENDING` 原子动作中断时的诊断预算预留泄漏**（`RuntimeTaskKernel.revokeInFlightExecutionForTask`）：在急停、取消、玩家接管或切维度中断在途 `PENDING` 原子动作时，释放资源锁后同步调用 `safeReleaseDiagnosticsReservation(pending.request.actionId())`，避免无迟到回执时永久占用诊断队列预算。
  - **修复 `ControlLease` 续签权限硬编码与撤销时内核状态残留**（`RuntimePermitIssuer`、`RuntimeTaskKernel`）：在 `LeaseRecord` 记录签发时的真实 `AccessCapability`（不再在续签时硬编码只校验 `VIEW`，确保 `CONTINUOUS_INTERACT` 等租约复核对应权限）；新增 `RuntimeAuthorizationView.onLeaseRevoked` 回调，在 `renewLease` / `revokeLease` / `expireOverdueLeases` / `revokeAll` 触发撤销时同步清理 `RuntimeTaskKernel.activeLeases`、`task.activeLeaseId`、资源锁句柄与未用诊断预留。
  - **修复同步 `CONFIRMED` 主动探测未触发回调时的挂起与泄漏**（`RuntimeTaskKernel.beginBoundedAutoRefresh`）：当 `ActiveProbePort.dispatchProbe` 同步返回 `CONFIRMED` 且未回调 `onProbeCompleted` 时，读取最新遥测快照构造同步完成事件并统一经 `onProbeCompleted` 结算，立即释放探测锁与诊断预留并按证据满足情况执行单次唤醒或立刻报因，避免残留 `pendingProbes` 直到超时。
  - **防止同一 `DiagnosticsSink` 实例兼任 `SessionLifecycleListener` 时双开世界日志目录**（`SessionManager`）：在 `addListener` 及会话启停分发时对 `diagnosticsSink` 引用去重，保证 `openWorldSession` / `closeWorldSession` 每次会话切换仅触发一次。
- **前置门禁链排查结论**：
  - 分别定位并根治上游守卫与状态机源头：`G02` 预算预留释放缺失位于任务撤销出口 `revokeInFlightExecutionForTask`；`G07` 租约续签权限失真位于 `RuntimePermitIssuer.LeaseRecord` 未保留 `request.requiredCapability()` 且撤销缺少内核清理回调；`G04` 同步探测确认分支遗漏于 `beginBoundedAutoRefresh` 结算分派；会话生命周期双触发位于 `SessionManager` 监听器注册与分发边界。均在上游直接修正，未在下游叠补丁。
- **清理/删除的旧代码或死逻辑**：移除 `RuntimeTaskKernel.onClientTick` 中与 `onLeaseRevoked` 回调重复的过期租约手动清理循环，统一由撤销回调单一路径清理。
- **宪法与边界自检**：
  - [x] 未修改锁定的 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)，仅改动 `modules/platform-runtime/` 与 `docs/CHANGELOG.md`，未触碰 `docs/ui-prototype/` 与其他模块
  - [x] 保持纯 Java 8、零 MC/IO/第三方依赖、零业务词、零 `static` 可变容器，通过 `B01` 字节码校验
  - [x] 职责单一，关键拒绝/撤销/超时均接入 `DiagnosticsSink` 且不阻塞急停
- **验证结果**：
  - **文档审查**：已复核 `ARCHITECTURE_RULES.md` 与 `specs/platform-core.md` 第 1–4 节。
  - **编译与字节码测试（`B01` 通过）**：`GRADLE_USER_HOME=D:\Antigravity\cache\gradle .\gradlew.bat verifyModuleBoundaries check --rerun-tasks` 全量通过（10 模块物理边界与无环检查通过，`ArchitectureBoundaryB01Test` 12/12 通过）。
  - **模拟单测（新增回归 4/4 通过）**：新增 `RuntimeReviewRegressionTest` 4/4 覆盖全部 4 项修复；`platform-runtime` JUnit 5 共 **14/14 通过**（`GatePipelineAcceptanceTest` 5/5、`RuntimeLifecycleAcceptanceTest` 5/5、`RuntimeReviewRegressionTest` 4/4），全仓库合计 **49/49 通过**（0 失败 / 0 错误 / 0 跳过）。
  - **GTNH 2.9 实机结果**：未执行（按规范未打正式包、未部署）。

## [2026-12-24] 修订宪法第八条第 2 款：允许复用/抄写成熟开源与前身已验证代码（获项目所有者明确书面授权）
- **提交 / 分支**：`main`
- **涉及模块**：`docs`（`ARCHITECTURE_RULES.md`、`CHANGELOG.md`）
- **变更类型**：`文档治理`
- **变更摘要**：
  - 经项目所有者明确书面授权，修改 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md) 第八条第 2 款，将“严禁抄源码”调整为“允许直接复用或抄写成熟开源项目与前身模组的已验证代码及算法（须满足本仓库分层隔离、无业务污染与门禁契约）”，其余宪法条款维持锁定不变。
- **前置门禁链排查结论**：不适用（经授权的治理规则定向修订）。
- **清理/删除的旧代码或死逻辑**：移除“严禁抄源码”限制表述。
- **宪法与边界自检**：
  - [x] 本次宪法修订仅限项目所有者当次明确书面授权范围，后续继续锁定
  - [x] 未改动任何代码模块与并行 UI 原型
- **验证结果**：
  - 已核对全仓库文档仅此一处相关条款，格式无误。

## [2026-12-24] 实现 `platform-runtime` 会话、唯一门禁流水线（G01–G07）、许可租约与锁/未决限制内核
- **提交 / 分支**：`main` / 待提交
- **涉及模块**：`platform-runtime`、`docs`（`CHANGELOG.md`）
- **变更类型**：`功能实现`
- **变更摘要**：
  - **实现会话/代次管理与单调身份分配**（`SessionManager`、`RuntimeClock`、`RuntimeIdGenerator`、`RuntimeConfig`）：进世界、重连、切维度、重生与玩家实体替换立即分配新 `SessionId`，先撤销活动任务/租约/模拟输入/在途探测并通知 `SessionLifecycleListener`、`ActiveProbePort.invalidateForSessionChange` 与 `DiagnosticsSink` 世界会话开闭；提供异步计算版本与会话一致性校验（`isAsyncResultValid`）。
  - **实现唯一显式门禁流水线（G01–G07）**（`GatePipeline`、`GateEvaluationResult`、`ActionSupportPolicy`）：按固定顺序 `G01→G07` 执行、首次拒绝立即短路并仅上报一条主 `GATE_REJECT`（含门号、原因码与实测值），拒绝或 `G04` 延后刷新时立即释放本次取得的整组锁及未用诊断预留；`G02` 强制拦截诊断降级、未注册插件、不可核对批量点击与空间未授权；`G04` 跳过 `NOT_APPLICABLE` 字段，遇必需遥测缺失/过期且有可用适配器与 `VIEW` 权限时先释放锁与预留再进入 `WAITING`，支持准星被动复用（零主动发包）或派生带独立 `ActionId` 的单次只读 `ACTIVE_PROBE` 完整过 `G01–G07`，同一代次同一步骤最多补查一次且最多唤醒一次以新 `ActionId` 从 `G01` 重检；`G05` 拦截重复规则与异常并留痕；`G07` 在主线程复核易变权限、目标实例版本、窗口绑定与锁/未决状态后签发许可或租约；`previewGates` 仅复用 `G04/G05` 纯检查，不取锁、不探测、不签发许可。
  - **实现原子许可与连续租约签发/撤销**（`RuntimePermitIssuer` 实现 `PermitIssuer`）：`ActionPermit` 严格一次性消费，拦截重放/过期/已撤许可并在 `G07` 留痕；`ControlLease` 支持轻量周期续签与到期自动回收，急停、玩家接管、会话变更或条件偏离时立即撤销并释放全部模拟输入。
  - **实现整组资源锁与精准 `ResourceKey` 未决限制**（`ResourceLockManager`、`ResourceLockHandle`、`UnresolvedRestrictionRegistry`）：结合 `WorldPerception.canonicalResourceKey` 与别名表归并大箱两半等共享物理资源，全有或全无申请避免部分占锁死锁，采用令牌 ID 守卫释放防止旧持有者迟到释放新锁；动作结果 `UNKNOWN` 或 `PENDING` 被中断时仅隔离受影响精确 `ResourceKey`，支持运行时显式核对解除与可信 `CONTAINER_SYNC` 自动核对解除。
  - **实现任务内核、急停/接管/复位、插件宿主与分档配置/多语言/快捷键**（`RuntimeTaskKernel`、`RuntimePluginHost`、`ScopedConfigService`、`RuntimeI18nService`、`RuntimeShortcutRegistry`、`PlatformRuntime`）：严格遵循撤销顺序，急停与释放输入绝不依赖诊断/磁盘健康，`resetEmergencyStop` 需显式确认且不自动续跑旧任务；暂停废止旧代次、恢复分配更高代次重过完整门禁；`RuntimePluginHost` 仅向插件暴露严格隔离的公共 `FlowPluginContext`（包装只读 `TaskKernel` 视图，零 `api-internal` 泄漏），注销时移除全部 UI 插座并取消活动任务，同时完整保留 `ConfigService` 分档持久化配置原件。
- **前置门禁链排查结论**：不适用（新建运行时内核实现，未修改已有业务或门禁外补丁）。
- **清理/删除的旧代码或死逻辑**：无。
- **宪法与边界自检**：
  - [x] 未修改锁定的 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)，未改动 `platform-api` 或其他模块，仅修改 `modules/platform-runtime/` 与 `docs/CHANGELOG.md`
  - [x] 纯 Java 8 字节码实现（`major=52`），零 MC/IO/第三方模组依赖、零业务词汇、零 `static` 可变字段/集合/服务定位器，通过 `B01` 字节码校验
  - [x] 职责单一，所有门禁拒绝、规则异常、超时、撤销与未决限制均接入 `DiagnosticsSink` 且急停不依赖诊断健康
- **验证结果**：
  - **文档审查**：已按 `AGENTS.md` 顺序核对 `ARCHITECTURE_RULES.md`、`MODULE_MAP.md`、`modules/platform-runtime/README.md`、`specs/platform-core.md`（1–4 节）、`docs/ACCEPTANCE.md`（A01–A05、R01–R04、B03）及 `platform-api` 公共/内部契约。
  - **编译与字节码测试（`B01` 通过）**：`GRADLE_USER_HOME=D:\Antigravity\cache\gradle .\gradlew.bat verifyModuleBoundaries check :platform-runtime:test :app-bootstrap:test --rerun-tasks` 全量通过（10 模块物理依赖边界与无环检查通过；`PlatformRuntime.class` 为 Java 8 字节码 `major=52`；`ArchitectureBoundaryB01Test` 12/12 通过）。
  - **模拟单测（`A01`–`A05`、`R01`–`R04`、`B03` 通过）**：`platform-runtime` 新增 JUnit 5 单测 **10/10 通过**（`GatePipelineAcceptanceTest` 5/5、`RuntimeLifecycleAcceptanceTest` 5/5）；全仓库 JUnit 5 合计 43/43 通过（0 失败 / 0 错误 / 0 跳过）。
  - **GTNH 2.9 实机结果**：未执行（按规范未打正式包、未部署）。

## [2026-12-24] 实现 `platform-diagnostics` 两级异步黑匣子并通过 D01–D03 / U02 / B01 验证
- **提交 / 分支**：`main` / 待提交
- **涉及模块**：`platform-diagnostics`、`docs`（`CHANGELOG.md`）
- **变更类型**：`功能实现`
- **变更摘要**：
  - **实现 `DiagnosticsSink` 与 `SessionLifecycleListener` 两级异步黑匣子**（`BlackBoxDiagnosticsSink`、`DiagnosticsWriteWorker`）：主线程仅做 O(1) 校验、节流判定与不可变入队，零同步写盘/压缩；后台单线程借助 `Gson 2.2.4`（兼容 MC 1.7.10 运行时）与 JDK `GZIPOutputStream` 异步落盘 `world-sessions/<时间>_<SessionId>/` 与 `sessions/<时间>_<TaskId>/` 时间线及压缩现场快照；已封存任务的迟到回执仅追加至当前世界会话日志并引用原 ID，不改写旧结论。
  - **实现一页纸中文首因摘要**（`RootCauseAnalyzer`、`RootCauseBucket`、`SummaryMarkdownRenderer`）：沿关联事件锁定首个决定性故障并隔离后续关窗/收尾次生异常；覆盖 `[玩家环境/摆法问题]`、`[机器自身故障]`、`[外部管道或模组干扰]`、`[超出白名单边界]`、`[模组内部逻辑异常]`、`[待确认]` 六类归因（`MUTATION_UNRESOLVED` 严格归 `[待确认]`）。
  - **实现节流复用、5 ms 软预算降级与分帧全区导出**（`SnapshotThrottleTracker`、`FieldSnapshotCaptureController`）：5 秒内同目标重复 `GATE_REJECT` 复用拓扑快照引用不爆队列；超 5 ms 软预算自动降级立即入队核心证据、外围拓扑跨帧分片补采并记录耗时（不误判系统失败）；支持可配置抓拍半径与玩家主动分帧全加载区块导出。
  - **实现有界队列高水位、写盘故障熔断、崩溃残缺识别与滚动保护**（`FaultGapBuffer`、`ArchiveRetentionManager`、`NioDiagnosticsFileSystem`）：队列按条数/字节数设上限并预留尾部通道，高水位或写盘失败时独立告警、停止接纳新动作并记录缺失序号区间，**绝不阻塞急停**，恢复后补记缺口且不自动续跑旧任务；重启自动识别未正常封存的残缺归档并标 `INCOMPLETE` 且禁止续写；滚动保留（默认 20 任务 / 100 MB）严格保护活动、导出中与未结故障/残缺目录。
  - **落实本地留存与隐私边界**（`PrivacySanitizer`）：目录名仅使用本地安全时间戳与清洗 ID；不采集凭据/令牌/玩家聊天内容，原始坐标原样保存在本地且零网络依赖。
- **前置门禁链排查结论**：不适用（新建诊断模块实现，未修改门禁或运行时逻辑）。
- **清理/删除的旧代码或死逻辑**：无。
- **宪法与边界自检**：
  - [x] 未修改锁定的 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)，仅修改 `modules/platform-diagnostics/` 与 `docs/CHANGELOG.md`
  - [x] `platform-diagnostics` 仅依赖 `platform-api-public` 与 `gson:2.2.4`，零游戏对象、零业务词、零 `static` 可变集合/定位器，通过 `B01` 字节码校验
  - [x] 职责单一，关键高水位、软预算降级与写盘故障均通过 `DIAGNOSTICS_HEALTH` 与独立健康告警留痕且不阻塞急停
- **验证结果**：
  - **文档审查**：已按 `AGENTS.md` 顺序核对 `ARCHITECTURE_RULES.md`、`MODULE_MAP.md`、`modules/platform-diagnostics/README.md`、`specs/platform-diagnostics.md`、`docs/ACCEPTANCE.md`（D01–D03、U02）及 `platform-api-public` 契约。
  - **编译与字节码测试（`B01` 通过）**：`GRADLE_USER_HOME=D:\Antigravity\cache\gradle .\gradlew.bat verifyModuleBoundaries :platform-diagnostics:test :app-bootstrap:test check --rerun-tasks` 全量通过（10 模块物理依赖边界与无环检查通过；`BlackBoxDiagnosticsSink.class` 为 Java 8 字节码 `major=52`；`ArchitectureBoundaryB01Test` 12/12 通过）。
  - **模拟单测（`D01`–`D03`、`U02` 通过）**：`platform-diagnostics` 新增 JUnit 5 单测 **11/11 通过**（`DiagnosticsD01WorldAndSummaryTest` 3/3、`DiagnosticsD02SnapshotBudgetThrottleTest` 3/3、`DiagnosticsD03FaultCircuitAndCrashTest` 4/4、`DiagnosticsU02PrivacyAndLayoutTest` 1/1）；全仓库 JUnit 5 合计 33/33 通过（0 失败 / 0 错误 / 0 跳过）。
  - **GTNH 2.9 实机结果**：未执行（按规范未打正式包、未部署）。

## [2026-12-24] 离线原型改为横向合成工作区，补充仓库和设备视图
- **提交 / 分支**　`main` / 待提交
- **涉及模块**　`docs`（`platform-ui` 与 `feature-crafting` 界面评审）
- **变更类型**　新UI
- **变更摘要**
  - [原型](ui-prototype/index.html)采用合金灰主题和像素工具条。宽屏并列显示库存与订单、配方树、合成计划。收窄 NEI 或铺满后可见更多库存列、节点工艺信息和物料来源。
  - 纳入此前完成的 NEI 拖放、仓库终端和设备管理演示，支持查看同型设备的独立实例、多个同类仓室及只读库存。见[体验说明](ui-prototype/README.md)。
- **前置门禁链排查结论**　不适用。
- **清理/删除的旧代码或死逻辑**　移除固定单台高炉与固定四仓视图，替换顶部横向工具栏，取消试排中的人物、装备及背包区。
- **宪法与边界自检**
  - [x] 未改动[架构宪法](ARCHITECTURE_RULES.md)、Java 模块和构建依赖。原型沿用四类插座与只读视图。
  - [x] 未扩大白名单，不连接真实设备、NEI 或执行端口。
  - [x] 关键交互写入模拟时间线，未接入真实 `DiagnosticsSink`。
- **验证结果**
  - 文档复核、JS 语法和 Chrome 离线检查通过。覆盖左右留位、铺满恢复、NEI 及仓库拖放、搜索、设备切换、订单预览、急停、资源核对和插件开关。1440 × 900 下仓库随两侧 NEI 从各 4 列、各 2 列到隐藏，依次显示 5、6、7 列。
  - 未执行 Java 编译、字节码测试、模拟内核单测及 GTNH 2.9 实机验证。

## [2026-12-24] 补齐 `platform-api` 四处异步/诊断/模式契约缺口并收紧 `B01` 架构规则
- **提交 / 分支**：`main` / 待提交
- **涉及模块**：`platform-api`（`api-public` / `api-internal`）、`app-bootstrap`（`B01` 测试）、`docs`（`CHANGELOG.md`）
- **变更类型**：`规格变更`、`新建模块`
- **变更摘要**：
  - **补齐 `MotorService` 异步回执与连续租约上报通道**（`platform-api-internal`）：新增 `ControlLeaseState`、`ControlLeaseReport`（含起终点、最近点、高度差与 6 面实测遮挡）、`MotorReportListener`（`onAtomicExecutionReport` / `onControlLeaseReport`）；在 `MotorService` 增加 `setReportListener`、`onClientTick` 并将 `startOrContinueLease` 返回即时 `ControlLeaseReport`。
  - **补齐 `ActiveProbePort` 异步完成/超时唤醒通道**（`platform-api-internal`）：新增 `ProbeCompletionState`、`ProbeCompletionEvent`、`ProbeCompletionListener`；扩展 `ProbeQuotaDecision` 显式区分 `adapterAvailable` 与 `passiveCrosshairMatch`；在 `ActiveProbePort` 增加 `setCompletionListener` 与 `onClientTick`。
  - **补齐 `DiagnosticsSink` 两级归档生命周期、本地日志目录查询与结构化现场快照**（`platform-api-public`）：将 `SessionLifecycleListener` 从 `api-internal` 迁至 `api-public`（`com.gtnhflow.api.publicapi.service`）供 `platform-diagnostics` 等全员统一监听；为 `DiagnosticsSink` 增加 `openWorldSession`/`closeWorldSession`、`openTaskArchive`/`closeTaskArchive`、`activeLogDirectoryPath`/`taskArchiveDirectoryPath`（纯 `String`，保持零 IO）；新增 `PlayerFieldState` 与 `OpenWindowFieldState` 并将 `FieldSnapshotRequest` 升级为带结构化背包/装备/光标/窗口/目标遥测/已知库存及分帧补采时间窗的 `Builder` 模型。
  - **补齐 `TaskKernel` 急停复位与 `ActionRequest`/`ActionPermit`/`ControlLease` 一致性约束**：在 `TaskKernel` 新增 `resetEmergencyStop(confirmationNote)`；为 `ActionKind` 绑定规范 `requiredExecutionMode()` 并在 `ActionRequest`/`ActionPermit`/`ControlLease` 构造期强制校验；在 `ActionRequest` 与 `ActionPermit` 新增显式可选 `ContainerSessionId`，并在 `ActionRequest` 新增 `EvidenceRequirement`（强制拦截 `ACTIVE_PROBE` 允许递归自动补查）。
  - **收紧 `B01` 字节码架构测试（P2）**：`ArchitectureRulesSuite` 的 `noStaticMutableGlobalServiceLocators` 同步拦截 `static final AtomicReference/Collection/Map/ThreadLocal` 等可变静态容器；`platformAndApiMustBeFreeOfBusinessVocabulary` 扩展扫描字段、枚举常量与方法名，并补齐对应反例单测。
- **前置门禁链排查结论**：不适用（阶段 1 契约层定型补齐，未进入具体模块实现）。
- **清理/删除的旧代码或死逻辑**：删除迁往 `api-public` 后的旧 `api-internal/.../lifecycle/SessionLifecycleListener.java`，保持单一事实源。
- **宪法与边界自检**：
  - [x] 未修改锁定的 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)，严格维持 `api-public` 零依赖/零 IO/零业务词与 `api-internal` 隔离
  - [x] 未触碰并行开发中的 `docs/ui-prototype/` 目录
  - [x] 全部跨模块异步回调、归档边界与结构化证据契约已定型，可供各模块独立并行开发
- **验证结果**：
  - **编译与字节码测试（`B01` 通过）**：`GRADLE_USER_HOME=D:\Antigravity\cache\gradle .\gradlew.bat verifyModuleBoundaries check` 全量通过（10 模块物理依赖精确校验与无环检查、`:app-bootstrap:spotlessCheck`、`checkWildcardImportsMain/Test` 全绿）。
  - **JUnit 5 共 22/22 通过（0 失败 / 0 错误 / 0 跳过）**：`PlatformApiPublicContractTest` 7/7、`PlatformApiInternalContractTest` 3/3、`ArchitectureBoundaryB01Test` 12/12；零插件编译 `-PgtnhflowEnableCraftingPlugin=false :app-bootstrap:compileJava` 通过。
  - **模拟单测 / GTNH 2.9 实机结果**：未执行（契约层定型，未打正式包、未部署）。

## [2026-12-24] 搭建 GTNH 2.9.2 多模块 RFG 工程骨架、`platform-api` 纯契约层与 `B01` 架构测试
- **提交 / 分支**：`main` / 待提交
- **涉及模块**：根目录构建文件、`platform-api`（`api-public` / `api-internal`）、`app-bootstrap`、其余 7 个模块的空壳 `build.gradle.kts`、`docs`（`CHANGELOG.md`）
- **变更类型**：`新建模块`
- **变更摘要**：
  - **锁定目标 GTNH 2.9.2 构建基线**（实测自本地 `GTNH-2.9.2` 实例并记录于 `gradle.properties`）：Minecraft `1.7.10`、Forge `10.13.4.1614`（Forge-LWJGL3）、LWJGL3ify `3.1.0`（LWJGL `3.4.3`）、UniMixins `0.3.1`、GTNHLib `0.11.58`；构建采用官方 `GTNewHorizons/ExampleMod1.7.10` 体系（Gradle `9.7.1`、`com.gtnewhorizons.gtnhsettingsconvention 2.0.37` / `gtnhconvention` + RFG `2.0.10`、Gradle Daemon JDK `25.0.5.1`、Jabel / `--release 8` 输出 Java 8 字节码 `major=52`）；同时登记了 GTNH 2.9.2 关键外部模组版本清单（Waila `1.19.36`、HoloInventory `2.5.18-GTNH`、FindIt `1.4.8`、NEI `2.8.176-GTNH`、GT5U `5.09.54.277`、AE2 `rv3-beta-1104-GTNH`、ModularUI `1.3.4` / ModularUI2 `2.3.97-1.7.10`、StorageDrawers `2.2.31-GTNH`、JABBA `1.5.25`）。
  - **落地 9 模块（10 Gradle 子项目）物理依赖隔离**（`specs/platform-core.md` §6）：`platform-api-public` 零项目依赖与零外部主依赖；`platform-api-internal` 仅依赖 `platform-api-public`；`platform-diagnostics` / `platform-ui` / `feature-crafting` 仅依赖 `platform-api-public`（物理不可见 `api-internal`）；`platform-runtime` / `platform-perception` / `platform-motor` / `platform-mixins` 仅依赖 `platform-api-public` + `platform-api-internal` 且彼此互不可见；`app-bootstrap` 作为唯一装配点启用 `gtnhconvention` 并提供 `-PgtnhflowEnableCraftingPlugin=false` 零插件开关；根目录提供 `verifyModuleBoundaries` 任务校验物理依赖图与无环约束。
  - **完成 `platform-api` 纯契约层（零实现、零游戏对象、零 IO、零业务词汇）**：
    - `platform-api-public`（74 个文件）：`id/`（`WorldKey`、`SessionId`、`DimensionId`、`TaskId`、`TaskGeneration`、`StepId`、`ActionId`、`ResourceKey`、`TargetRef`、`ContainerSessionId`、`AsyncRequestVersion`）、`model/`（`BlockPos3`、`BlockFace`、`NbtDigest`、`ItemKey`、`FluidKey`、`SlotPresence`、`SlotSnapshot`、`FluidSlotSnapshot`、`EvidenceState`、`EvidenceValue`、`TelemetrySource`、`SnapshotStamp`）、`action/`（`ActionKind`、`ExecutionMode`、`ActionOutcomeState`、`AccessCapability`、`ActionRequest`、`ActionOutcome`、`UnresolvedRestriction`）、`gate/`（`GateId`、`GateDecisionStatus`、`GateReason`、`GateDecision`、`GateCheckContext`、`GateCheck`、`CostComponent`、`CostVector`）、`perception/`、`diagnostics/`（含 10 类 `DiagCategory` 与健康预算接口）、`service/`（`ConfigService`、`I18nService`）、`task/`（`TaskKernel`、`FlowTask`、`FlowPlugin`、`FlowPluginContext`）、`ui/`（4 大插座、`UiThemeTokens`、`UiCommand`、`UiViewModel`、`UiSlotRegistry`、`UiKit`）。
    - `platform-api-internal`（19 个文件）：`permit/`（`ActionPermit`、`ControlLease`、`LeaseRenewalStatus`、`PermitIssuer`）、`motor/`（`MotorService`、`MotorPrecheckResult`、`MotorExecutionReport`）、`probe/`（`ActiveProbePort`、`ProbeQuotaDecision`、`ProbeDispatchResult`）、`hook/`（`TelemetryPacketHook`、`ContainerWindowHook`、`MixinHookBinding` 等纯值载荷与转发决策）、`lifecycle/`（`PluginLifecycleHost`、`SessionLifecycleListener`）。
  - **建立最小可启动空壳 `app-bootstrap`**（`GtnhFlowMod` `@Mod("gtnhflow")` + `mcmod.info`），仅保留 Forge 生命周期日志回调，不含业务逻辑、调度决策、渲染或静态全局服务定位器。
  - **接入 ArchUnit `1.5.1` 跑通 `B01` 架构测试正反例**：`ArchitectureRulesSuite` 与 `ArchitectureBoundaryB01Test` 同时覆盖生产字节码合法对照与全部禁边反例（API 引 MC/IO、公共 API 泄漏内部端口、底座出现业务词、`motor` 引 `perception`、`runtime`/`ui`/`mixins` 引插件、跨插件互引、插件 `core/` 引 `ui/`/`adapter/`/第三方类、第三方类逃出 `adapter/`、插件与 UI 触碰 `api-internal`、静态可变服务定位器、模块循环依赖）。
- **前置门禁链排查结论**：不适用（阶段 1 工程骨架与纯契约层初始化，未编写运行时/执行实现）。
- **清理/删除的旧代码或死逻辑**：无。
- **宪法与边界自检**：
  - [x] 未修改锁定的 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)，严格遵守两层世界、物理隔离、契约纯洁与零业务污染
  - [x] 未触碰并行开发中的 `docs/ui-prototype/` 目录，未编写任何具体实现代码
  - [x] 职责单一，`DiagnosticsSink` 契约与 `GATE_REJECT` 等 10 类事件模型已就位
- **验证结果**：
  - **文档审查**：已核对 `AGENTS.md`、`docs/ARCHITECTURE_RULES.md`、`docs/MODULE_MAP.md`、`docs/ROADMAP.md`、`docs/ACCEPTANCE.md`（B01–B03）与 `specs/platform-core.md`（1/2/3/6 节）。
  - **编译与字节码测试（`B01` 通过）**：
    - `.\gradlew.bat verifyModuleBoundaries check` 全量通过（10 模块物理依赖边界与无环检查通过；`:app-bootstrap:spotlessCheck` 与 `checkWildcardImports*` 通过；`TaskKernel`/`ActionPermit`/`GtnhFlowMod` 编译产物均为 Java 8 字节码 `major=52`）。
    - JUnit 5 共 20 项测试全部通过（0 失败 / 0 错误 / 0 跳过）：`PlatformApiPublicContractTest` 6/6、`PlatformApiInternalContractTest` 2/2、`ArchitectureBoundaryB01Test` 12/12（1 项全量生产字节码正例 + 11 项全禁边反例）。
    - 零插件装配编译验证 `.\gradlew.bat -PgtnhflowEnableCraftingPlugin=false :app-bootstrap:compileJava` 通过。
  - **模拟单测**：`A/R/D` 组尚未开始（待阶段 1 后续实现 `platform-runtime` / `platform-diagnostics` 后执行）。
  - **GTNH 2.9 实机结果**：未执行（本次仅骨架与契约层，按规范未打正式包、未部署至本地实例）。

## [2026-12-24] 游戏内终端布局与左右 NEI 留位
- **提交 / 分支**　`main` / 待提交
- **涉及模块**　`docs`（`platform-ui` 与 `feature-crafting` 界面评审）
- **变更类型**　新UI
- **变更摘要**
  - [离线原型](ui-prototype/index.html)采用游戏场景上的金属面板，左右分别模拟 NEI 收藏和物品栏。支持拖动边框、按列微调、单侧收起、铺满与恢复，保留上次布局。
  - 配方树与控制区随实际面板尺寸调整。外侧模拟栏支持搜索、翻页和切换收藏，操作见[体验说明](ui-prototype/README.md)。
- **前置门禁链排查结论**　不适用。
- **清理/删除的旧代码或死逻辑**　替换固定占满浏览器的外壳与仅按浏览器宽度切换的布局规则。
- **宪法与边界自检**
  - [x] 未修改[架构宪法](ARCHITECTURE_RULES.md)。外侧栏与插件分离，不接入真实 NEI、游戏对象或执行端口。
  - [x] 未扩大白名单，保留四类插座和零插件模式。
  - [x] 布局变更记入模拟 `UI_ACTION`，未调用真实 `DiagnosticsSink`。
- **验证结果**
  - 文档复核、JavaScript 语法与 Chrome 离线测试通过。检查了左右独立拖动、单侧隐藏、铺满后刷新恢复、窗口缩放、搜索输入、收藏及翻页，并回归下单、仓室绑定、插件停用、急停和资源核对。
  - 仅涉及 HTML 视觉原型，未执行 Java 编译、字节码测试、模拟内核单测或 GTNH 2.9 实机验证。

## [2026-12-23] 新增 GTNH Flow 离线交互原型
- **提交 / 分支**　`main` / 待提交
- **涉及模块**　`docs`（`platform-ui` 与 `feature-crafting` 界面评审）
- **变更类型**　新UI
- **变更摘要**
  - 新增[原型入口](ui-prototype/index.html)与[体验说明](ui-prototype/README.md)。演示四类插座、三套主题、插件启停、急停复位和待核对资源解除。
  - 配方树与物料表联动，支持选路、钉选、缺料调整、订单进度及电力高炉四个仓室的显式绑定。黑匣子演示本地目录、中文首因、交互时间线及写入故障。
- **前置门禁链排查结论**　不适用。
- **清理/删除的旧代码或死逻辑**　无。
- **宪法与边界自检**
  - [x] 未修改[架构宪法](ARCHITECTURE_RULES.md)。装配、通用外壳和插件视图分离，支持零插件状态。
  - [x] 未扩大白名单。仅使用模拟数据，无游戏连接、真实执行端口或网络上传。
  - [x] 关键交互与模拟异常写入页面内时间线，未接入真实 `DiagnosticsSink`。
- **验证结果**
  - 文档审查通过，按 `218259a` 的本地日志规则检查。Java 编译、字节码测试及模拟内核单测未执行。
  - JavaScript 语法检查通过。Chrome 离线交互测试覆盖桌面及窄屏布局、搜索、改量、钉选、下单、暂停恢复、仓室绑定、急停、故障、核对解除及插件插拔。未执行 GTNH 2.9 实机验证。

## [2026-12-23] 砍掉多余的脱敏坐标平移导出，阶段 0 正式封板（获项目所有者书面授权）
- **提交 / 分支**：`main`
- **涉及模块**：`docs`、`specs`、`AGENTS.md`、`README.md`、`modules/platform-diagnostics/README.md`
- **变更类型**：`文档治理`、`规格变更`
- **变更摘要**：
  - 经项目所有者明确授权，从 [docs/ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)、[specs/platform-diagnostics.md](../specs/platform-diagnostics.md)、[docs/ACCEPTANCE.md](ACCEPTANCE.md) 等全部文档中移除多余的“分享脱敏导出与 16 格坐标平移”设计，收敛为极简本地保存原则：不采集账号凭据与聊天内容，按原始坐标保存在本地硬盘、绝不自动上传。
  - 阶段 0 文档基线至此正式封板，停止纯文档循环推演，转入阶段 1 工程开发与真机验证。
- **前置门禁链排查结论**：不适用（阶段 0 封板减法）。
- **清理/删除的旧代码或死逻辑**：移除全部脱敏坐标平移与脱敏导出弹窗相关需求描述。
- **宪法与边界自检**：
  - [x] 本次宪法修订已获项目所有者授权，后续继续锁定
  - [x] 全部相对链接与残留词检查清零
- **验证结果**：
  - 文档静态扫描零残留、零断链，阶段 0 正式封板，准备进入阶段 1。

## [2026-12-23] 明确证据刷新、动作核对与部分填格的处理规则
- **提交 / 分支**　`main`
- **涉及模块**　`platform-api`、`platform-runtime`、`platform-perception`、`platform-motor`、`feature-crafting`、`specs`、`docs`
- **变更类型**　规格变更、文档治理
- **变更摘要**
  - `G04` 按动作检查必需证据，区分等待与暂停，明确补查次数、释放锁和唤醒条件。
  - 按实际效果核对回执，记录无关库存变化，原生填格只结算已核实的部分。
  - 新增 `A05`、`M06`、`F06`，补充共享库存、并发补货场景，按阶段验收解除命令、UI 弹窗和真实配方页面。
- **前置门禁链排查结论**　规格复审发现 `G03` 取锁后等待 `G04` 补查可能阻挡同目标探测，已明确先释放再探测。`G07` 签发一次许可只确定操作次数，结果另行核对。
- **清理/删除的旧代码或死逻辑**　移除否定回执直接判定未生效、无关槽位变化一律停手、单包必定填满九格的表述。无代码变更。
- **宪法与边界自检**
  - [x] 未修改[架构宪法](ARCHITECTURE_RULES.md)，保留七道门禁、五态结果和模块边界。
  - [x] 未扩大插件白名单，保留 `DiagnosticsSink` 留痕要求。
- **验证结果**　文档静态检查覆盖相对链接、表格、32 个验收编号及路线图。未执行编译、字节码测试、模拟单测或 GTNH 实机验收。

## [2026-12-23] 补充“先改本地、自动同步 GitHub”协作流程规范
- **提交 / 分支**：`main`
- **涉及模块**：`docs`（根目录 `AGENTS.md`）
- **变更类型**：`文档治理`
- **变更摘要**：
  - 在 [AGENTS.md](../AGENTS.md) 补充同步规范：修改先在本地工作区完成验证并登记日志，随后自动提交并同步推送到 GitHub 远端（严禁强推，遇冲突停止汇报）。
- **前置门禁链排查结论**：不适用（工作流规范补充）。
- **清理/删除的旧代码或死逻辑**：无。
- **宪法与边界自检**：
  - [x] 未修改锁定的 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)
  - [x] 未引入任何业务或实现代码
- **验证结果**：
  - 已校验格式并同步至 GitHub。

## [2026-12-23] 综合两轮独立复审定版全套架构宪法与核心规格（获项目所有者明确书面授权）
- **提交 / 分支**：`main`
- **涉及模块**：`docs`、`specs`、根目录 `AGENTS.md` / `README.md`、全部 9 个模块 `README.md`
- **变更类型**：`文档治理`、`规格变更`
- **变更摘要**：
  - 经项目所有者明确书面授权修订全部文档（含 [docs/ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)），吸收上一轮外部 AI 协议加固精华（公共/受限 API 分离、会话/代次/窗口身份隔离、动作五态、`G01–G07` 显式门禁、锁与未决限制分离、诊断故障熔断与全量验收清单），同时一次性修复独立复审发现的全部 **P0/P1/P2 问题**：
    1. **修复 P0-1**：拆分两类受控执行模型——**原子离散动作（单次许可）**与**有截止租约的连续控制（寻路移动/转向/未来持续挖掘）**；按 MC 1.7.10 真实协议写清三套容器回执模型（原版 `S32PacketConfirmTransaction(true)`、AE2/MUI 自定义包、抽屉方块交互净增量）。
    2. **修复 P0-2**：明确 `G04` 遇缺新鲜遥测时由 `runtime` 自动派生短生命周期只读探测并唤醒原步骤；采用现实可落地的 WAILA 归属策略（单连接串行单发 + 切维度静默丢弃 + `WailaX/Y/Z` 与 `WailaID` 双校验 + 准星命中复用）。
    3. **修复 P0-3**：在 [specs/feature-crafting.md](../specs/feature-crafting.md) 明确纯客户端下多方块仓室归属的唯一合法来源为**玩家显式手动绑定 + 执行前逐仓核验**。
    4. **修复 P0-4**：黑匣子快照增加高频同目标拒绝节流与 5 ms 软预算自动降级；`UNKNOWN` 未决限制限定于精确受影响 `ResourceKey`，并在 `platform-ui` 补齐玩家核对解除入口。
    5. **修复 P1-1 / P1-2**：将 17+ 细碎编译单元收敛为 **RFG 1.7.10 友好的粗粒度 Gradle 模块隔离 + 自动化字节码架构测试**；按单一事实源合并冗余文档（精简为 5 份高内聚主规格 + 极简 10 行边界卡），避免 6 处重复抄写导致文档漂移。
    6. **修复 P1-3 / P1-4 / P2-1 / P2-2**：允许 NEI 单包原子配方转移或 `motor` 托管逐格点击；脱敏导出明确采用 **水平 16 格整区块对齐平移 + 保留真实绝对 `Y`**；规定 GT 单方块流体交互首期只走实机验证后的单一标准路径；统一 `world-sessions/<时间>_<SessionId>/timeline.jsonl + snapshots/` 目录格式。
  - 新增 [docs/ACCEPTANCE.md](ACCEPTANCE.md) 及整合规格 [specs/platform-core.md](../specs/platform-core.md)、[specs/platform-perception.md](../specs/platform-perception.md)、[specs/platform-motor.md](../specs/platform-motor.md)。
- **前置门禁链排查结论**：不适用（阶段 0 开工前文档定稿，无实现代码）。
- **清理/删除的旧代码或死逻辑**：删除旧版中多处跨文件重复叙述、无法落地的 WAILA 请求号假设、会误杀原版单箱与 NEI 填格的过严条款、以及 17+ 细碎编译单元设计。
- **宪法与边界自检**：
  - [x] 本次宪法修订已获项目所有者明确书面授权，后续继续锁定
  - [x] 保持两层隔离、DI 依赖倒置、主线程不可变快照、刻意白名单与零代码状态
  - [x] 全部相对链接、模块名、路径与验收编号交叉核对一致
- **验证结果**：
  - 文档静态交叉审计完成；尚未建立 Gradle 工程或运行编译/模拟/实机验证，已具备进入阶段 1 工程开发条件。

## [2026-12-23] 初始化 GTNH Flow 新仓库与治理文档体系（仅文档与目录边界，尚未编写代码）
- **提交 / 分支**：`main` / `4e8d9f0`
- **涉及模块**：`docs`、`specs`、根目录 `AGENTS.md` / `README.md`、全部 9 个模块 `README.md`
- **变更类型**：`文档治理`
- **变更摘要**：
  - 创建公有新仓库 `Eggnin/gtnhflow`，建立首版底层宪法、模块地图、黑匣子与合成插件规格及 9 张模块边界卡。
- **前置门禁链排查结论**：不适用（基线初始化）。
- **清理/删除的旧代码或死逻辑**：脱离旧单体仓库包袱。
- **宪法与边界自检**：
  - [x] 首版基线就绪，已交由外部 AI 完成独立复审。
- **验证结果**：
  - 首版文档提交成功，并以此为基础完成本轮全面修订。
