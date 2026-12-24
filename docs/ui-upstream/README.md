# UI 底座与上游源码

这一轮只改 `platform-ui` 的绘制、布局和输入基础。原有四个主入口和四类插件插座保持不变。本文区分完整源码、实际编译的代码和后续接线。

## 完整源码

三个目录均为固定提交的 Git 子模块。可以直接从本地打开和检索。其他开发者可在仓库根目录执行 `git submodule update --init --depth 1 -- docs/ui-upstream`。普通克隆也能编译，Gradle 不读取这些上游工程。避免把上游独立模组的注册、Mixin、网络和游戏依赖合并进宿主。

| 目录 | 固定版本及许可 | 在本项目中的用途 |
| --- | --- | --- |
| [ModularUI2](https://github.com/GTNewHorizons/ModularUI2/tree/befd43b8778e2f300f8ec8fffeeb8e1feacead9a) | GTNH `2.3.97-1.7.10`，LGPL 3.0 | 在适配层调用 `GuiDraw.drawTexture`。沿用整合包提供的库，避免重复加载。 |
| [ApricityUI](https://github.com/Tower-of-Sighs/AUI/tree/69f7225747aebeb587ac80520957bd0a6878d8b0) | Tower of Sighs `1.3.3-fix.1`，LGPL 2.1 | 提取 `Flex.java` 的伸展、收缩算法，保留上下限约束。此提交的构建目标不含 1.7.10，不加载网页、脚本或原生库。 |
| [LDLib2](https://github.com/Low-Drag-MC/LDLib2/tree/909b571e31ccdf4220bdb3e1e3e0379f5a19892a) | Low-Drag-MC `v2.2.52`，LGPL 3.0 | 将 `VirtualHeightIndex` 移植至 Java 8，固定行高免数组，可变行高按实际像素建立索引。保留现代版本编辑器和图形库源码供对照。 |

上游文件保留原许可。直接移植的两个类位于 [adapter/layout](../../modules/platform-ui/src/main/java/com/gtnhflow/platform/ui/adapter/layout)。[来源、修改说明和许可](../../modules/platform-ui/src/main/resources/META-INF/gtnhflow/ui/NOTICE.txt)与这两个类的源码通过 `processResources` 放入模块归档的 `META-INF/gtnhflow/ui/`。后续分发时保留这些文件及对应版本的可重建源码。

## 开发新控件时从哪里开始

以下均是 [platform-ui 内部组件](../../modules/platform-ui/src/main/java/com/gtnhflow/platform/ui)，插件不得依赖这个实现模块。

| 场景 | 使用方式 | 现有接入点 |
| --- | --- | --- |
| 横排、纵排、分隔条 | `PanelFlex.columns/rows` 按最小、首选、最大尺寸及伸缩权重分配像素。空间不足以放下最小值时，调用方先切换紧凑布局。 | `ConsoleLayout`、`PanelDrag` |
| 滚动列表 | 固定行高用 `PanelRows.centered`。不等高列表保留一个 `VirtualHeightIndex`，测量变化后重建可见区，只画 `[first,end)`。 | `ConsoleSelection.list` |
| 局部视口和输入 | `PanelWidgets.within` 支持多层裁剪，填色、图标、悬停和点击共用边界。部分遮挡的文字和原生图标整项隐藏。重叠时最后绘制的控件优先，确认框隔离后层输入。 | `ConsoleRenderer`、`PanelInput` |
| 主题 | 颜色从 `UiThemeTokens` 读取，允许覆盖深色画布和状态色，边框使用主题宽度。 | `ConsoleThemes`、`PanelWidgets` |
| 树和缩放 | `PanelTree` 输入为父节点下标数组，父在子前，根为 -1。支持多个根、整棵子树聚焦、位集折叠、向下和向右排布。数据或折叠变化后重建布局，平移和锚点缩放只换 `PanelCamera`。屏幕外的节点不绘制，横穿视口的边仍可见。 | `TaskLinks` 复用树布局，未给玩家新增缩放控件。 |
| 物品图标 | `PanelWidgets.item` 只接受不可变 `ItemKey`，简单单层图标从客户端图集绘制。NBT、复杂多层或缺失的图标回退到通用符号，数量与身份独立。 | `StoragePanel.Entry`、`GameCanvas` |
| 拖放接收区 | `itemTarget` 声明区域。收到明确的查看器拖放事件时，`viewerDrop` 先核对当前画面、急停、弹窗、遮挡和落点，再读取左右栏。结果只含目标标识和物品身份。不会修改拖动栈、下发操作或自动选取物品。 | 接收逻辑已离线测试，当前普通 `GuiScreen` 还没有外部事件注册和实际接收控件。 |

可选适配按窗口隔离。当前基线为 ModularUI2 2.3.97-1.7.10、NEI 2.8.176-GTNH。只在客户端线程按需调用，缺失、版本不符或链接异常时单独关闭对应能力并上报。未能精确表示的 NBT、通配 meta 和同时存在两个拖动源的情况一律不接收。

## 后续交接

1. 在 `platform-api` 检查 `UiPanelModel`、`UiKit`。现有插件只能提交版本、文本和按钮。下一步单独设计通用的不可变布局、节点、物品格和投放声明，保持入口、版本、命令隔离。不要借文本字段传表达式、脚本或命令。
2. 在实际查看器宿主中核对事件来源、有效窗口和两侧留位。接入后才可把一次明确投放交给声明目标的插件。不得在每帧轮询全局拖放，也不能依靠展示栈推断库存。用真实实例核验左右栏、界面切换、遮挡、急停和无依赖降级。
3. 具体页面由插件消费公开契约后实现。压力数据只在测试中生成，未加入实际游戏画面。

## 核验

执行 `gradlew.bat --offline :platform-ui:test --rerun`。布局与命中测试见 `PanelFoundationTest`，包含 254 节点 36 层、5 万层单链、超大虚拟列表、裁剪与旧帧拒绝。库隔离测试见 `ClientUiLibrariesTest`。测试不建立 OpenGL 上下文，图集渲染与实际查看器事件仍需实机核验。
