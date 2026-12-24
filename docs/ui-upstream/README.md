# UI 底座与上游源码

`platform-api` 定义插件可用的不可变 UI 契约，`platform-ui` 负责布局、渲染与事件分发。[游戏内终端](../in-game-ui.md)使用四类插件插槽、通用组件和客户端输入绑定。

## UniGUI 单包接入

玩家只需原来的 Flow JAR，无须另装 UniGUI。编译直接读取[仓库内的 Java 8 移植源码](../../modules/platform-ui/src/main/java/com/gtnhflow/platform/ui/adapter/unigui)，上游是 Sixik 的 [UniGUI v1.8.1 core](https://github.com/DeusSixik/UniGUI/tree/69030430562ede29894bcf89f46f9c8710e362cc/core/src/main/java/dev/sixik/unigui)，提交 `69030430562ede29894bcf89f46f9c8710e362cc`，LGPL 3.0 或更高版本。只移植当前面板实际需要的部分。没有带入上游模组入口、Minecraft 后端、Mixin、编辑器、XAML、调试服务或完整样式引擎。

| Flow 调用点 | 内嵌源码负责的工作 | 宿主保留的职责 |
| --- | --- | --- |
| `PanelWidgets` → `ControlPainter` | `Label`、`TextWidget`、`TextEngine` 的对齐、省略与按词换行，`Button` 的命中与文字布局，`ProgressBar` 的范围与填充 | 主题、皮肤、纯文本过滤、裁剪、渲染后才发布命令目标 |
| `PanelLayout`、`PanelRenderer` → `WidgetLayout.Split` | `SplitPanel.layoutRects` 按方向、比例、最小尺寸和分隔条厚度分配两个区域 | 窄屏策略、拖动捕获、偏好和松开时提交 |
| `PluginLayout`、`PanelRenderer` → `WidgetLayout.Pages` | `VirtualListView`、`FixedRowVirtualizer` 计算可见行和网格单元，预加载行不绘制也不接收投放 | 按声明顺序取不可变内容，最后一页缩短视口。文本先换行计算总页数，只有可见行进入绘制 |
| `PanelCamera`、`TreeViewport` → `GraphProjection` | `NodeGraph`、`Viewport2D` 计算锚点缩放、平移、投影与端口，`NodeGraphWires` 生成贝塞尔连线 | `PanelTree` 迭代排布、按层索引、折叠、聚焦、裁剪和可读性检查 |

每个文件的头部列出上游相对路径。移植包只使用 JDK，原有 Java 17 语法已转为 Java 8。视口和滚动偏移使用双精度，边界采用左闭右开，缩短连线端头以适应节点间距。通过 `PanelCanvas` 接收宿主的字体度量与绘图，不启动独立事件循环。插件继续只读公共模型、发送命令。字节码测试覆盖原包名和移植包名。

`processResources` 将移植源码、[上游许可](../../modules/platform-ui/src/main/resources/META-INF/gtnhflow/ui/UniGUI-LICENSE.txt)、[署名、修改和重建说明](../../modules/platform-ui/src/main/resources/META-INF/gtnhflow/ui/NOTICE.txt)放入 `META-INF/gtnhflow/ui/`。使用对应 Flow 源码版本替换 `adapter/unigui` 下的文件，执行 `gradlew.bat :platform-ui:check` 即可重建和验证合并开发包。无需检出上游工程。可单独取出归档中 `sources/com/gtnhflow/platform/ui/adapter/unigui/` 的全部 Java 文件，用 JDK 17 的 `javac --release 8 -encoding UTF-8` 一起编译。

## 其他上游源码

三个目录均为固定提交的 Git 子模块。可以直接从本地打开和检索。其他开发者可在仓库根目录执行 `git submodule update --init --depth 1 -- docs/ui-upstream`。普通克隆也能编译，Gradle 不读取这些上游工程。避免把上游独立模组的注册、Mixin、网络和游戏依赖合并进宿主。

| 目录 | 固定版本及许可 | 在本项目中的用途 |
| --- | --- | --- |
| [ModularUI2](https://github.com/GTNewHorizons/ModularUI2/tree/befd43b8778e2f300f8ec8fffeeb8e1feacead9a) | GTNH `2.3.97-1.7.10`，LGPL 3.0 | 在适配层调用 `GuiDraw.drawTexture`。沿用整合包提供的库，避免重复加载。 |
| [ApricityUI](https://github.com/Tower-of-Sighs/AUI/tree/69f7225747aebeb587ac80520957bd0a6878d8b0) | Tower of Sighs `1.3.3-fix.1`，LGPL 2.1 | 提取 `Flex.java` 的伸展、收缩算法，保留上下限约束。此提交的构建目标不含 1.7.10，不加载网页、脚本或原生库。 |
| [LDLib2](https://github.com/Low-Drag-MC/LDLib2/tree/909b571e31ccdf4220bdb3e1e3e0379f5a19892a) | Low-Drag-MC `v2.2.52`，LGPL 3.0 | 将 `VirtualHeightIndex` 移植至 Java 8，固定行高免数组，可变行高按实际像素建立索引。保留现代版本编辑器和图形库源码供对照。 |

上游文件保留原许可。表中后两项的移植代码位于 [adapter/layout](../../modules/platform-ui/src/main/java/com/gtnhflow/platform/ui/adapter/layout)。[来源、修改说明和许可](../../modules/platform-ui/src/main/resources/META-INF/gtnhflow/ui/NOTICE.txt)与这两个类的源码通过 `processResources` 放入模块归档的 `META-INF/gtnhflow/ui/`。后续分发时保留这些文件及对应版本的可重建源码。

## 开发新控件时从哪里开始

以下均是 [platform-ui 内部组件](../../modules/platform-ui/src/main/java/com/gtnhflow/platform/ui)，插件不得依赖这个实现模块。

| 场景 | 使用方式 | 现有接入点 |
| --- | --- | --- |
| 横排、纵排、分隔条 | 两区分割用 `WidgetLayout.Split`。多区域按权重分配像素用 `PanelFlex.columns/rows`。 | `PanelLayout`、`PanelRenderer`、`PanelDrag` |
| 滚动列表 | 等高分页用 `WidgetLayout.Pages`。按选中行居中用 `PanelRows.centered`。不等高列表保留一个 `VirtualHeightIndex`，测量变化后重建可见区，只画 `[first,end)`。 | `PanelRows`、`PanelFoundationTest` |
| 局部视口和输入 | `PanelWidgets.within` 支持多层裁剪，填色、图标、悬停和点击共用边界。部分遮挡的文字和原生图标整项隐藏。重叠时最后绘制的控件优先，模态状态隔离后层输入。 | `PanelRenderer`、`PanelInput` |
| 主题 | 颜色从 `UiThemeTokens` 读取，允许覆盖深色画布和状态色，边框使用主题宽度。 | `ConsoleThemes`、`PanelWidgets` |
| 树和缩放 | `PanelTree` 输入为父节点下标数组，父在子前，根为 -1。支持多个根、整棵子树聚焦、位集折叠、向下和向右排布。数据或折叠变化后重建布局，平移和锚点缩放只换 `PanelCamera`。屏幕外的节点不绘制，横穿视口的边仍可见。 | `TreeViewport`、`PanelSurface` |
| 物品图标 | `PanelWidgets.item` 只接受不可变 `ItemKey`，精确无标签变体优先用匹配版本的 NEI 绘制，简单图集作为回退。标签依赖或无法还原的图标用通用符号，数量与身份独立。 | `PluginLayout.cell`、`GameCanvas` |
| 拖放接收区 | `UiCell.target` 显式声明。拖动仅返回物品身份、来源、面板版本和命令 ID。 | `PluginLayout`、`ViewerRails`、`PanelInput`、`ConsoleSlots` |

## 挂载与输入

`UiHost` 只向运行时交付 `registry()` 和 `kit()` 两个窄接口。注册只保存声明。装配层在进入、离开世界时调用 `sessionChanged`，释放旧视图和命令通道。打开终端按需挂载导航入口，HUD 只在需要时查询任务归属匹配的状态视图。

模块内需要验收某个声明时，用 `mount(key)` 指定入口，向 `PanelSurface` 提供只读物品来源和画布。该组件接收缩放后的坐标，只处理显式转交的输入。调用 `reset()` 取消手势，调用 `unmount()` 释放视图。宿主不持有任务内核、世界感知或容器。离线示例见 `ViewerRailsTest`，不生成页面截图。

## 黑白外观与工作区

黑白共用 `DeskLayout` 的坐标。白色参考本地 AE2 rv3-beta-1104-GTNH 的终端，黑色参考 Shadow UI v5.51 Modernity 版对应终端。外框、凹槽、边缘高光与数量标记由 `DeskPaint` 和 `TerminalSlot` 按主题绘制。槽位为 18 × 18，内区为 16 × 16。没有打包参考贴图，也不读取或改写玩家的资源包选择。

`UiForm` 描述可选行和数字字段。`UiWorkspace` 给一棵有序树附加工具、差额标记和属性，`WorkspaceView` 将选取区、活动列表、画布和详情并列。`UiProgress` 只传指定任务的实收与预期。名称、配色和显示位置均不构成执行权限。无工作区声明的插件保留原有面板路径。

## 插件接入

只依赖[公共 UI 包](../../modules/platform-api/api-public/src/main/java/com/gtnhflow/api/publicapi/ui)。已有 `UiViewHandle` 继续使用原构造器即可。需要接收物品的视图可以按下面的方式构造面板。示例没有注册到正式游戏。

```java
UiLayout layout = UiLayout.grid(2, Arrays.asList(
    UiCell.target("选择物品", SlotSnapshot.empty(0), "select"),
    UiCell.item("参考", displaySlot)));
return new UiPanelModel(version, lines, buttons, layout);
```

- 也可调用 `UiLayout.tree(UiLayout.Direction.DOWN, cells, -1, 0, 0)` 构造三节点树。布局区按可用空间分页，文本与普通按钮保留在后续详情页。每次视图变更应发布新版本。
- 在 `onCommand` 检查 `command.itemDrop()`，从 `command.commandId()` 取得目标 ID。按来源入口和视图版本更新本插件的选择。普通按钮和投放命令使用不同 ID。不得将选择视为真实库存、可操作槽位或动作许可。
- 所有插件入口都经现有注册与生命周期通道。卸载、同名重装、面板版本、控件布局或按钮顺序变化会使旧命令失效。插件自行调用 dispatcher 不能伪装成宿主的物品投放。

## 树视口与布局复核

下表列出终端已转交的手势。只有挂载了树形声明，且宿主把输入交给 `PanelSurface` 后，才会处理这些交互。底座没有注册示例页面，也不推断节点的业务含义。

| 输入 | 结果 |
| --- | --- |
| 树内滚轮 | 以指针为锚点缩放，范围 12.5% 至 250%。概览比例或裁剪边缘上无法完整辨认的节点不接收投放。 |
| 中键拖动 | 平移连续画布。松开时只记录一次操作。 |
| 右键分支 | 折叠或重新展开该分支，保持点击节点在屏幕上的位置。 |
| Shift + 右键 | 聚焦到该子树。再次对焦点操作退出聚焦。 |
| `resetTree()` | 按 Home 恢复初始定位，清除折叠。工作区的「全图」也会重置缩放。 |

分页预览只绘制当前页节点之间的边，连续视口按层和横向跨度查找可见内容。多根树、不同父节点的子项交错排列以及两个端点都在视口外的连线也在回归范围内。视图版本变化会使旧输入失效。同一挂载、布局未变时保留浏览位置，卸载再注册时清除。

调整分隔条只在松开时提交有效位移。窗口变更、切页和锁定会取消拖动。缩放窗口后，左右栏尽量保留原先首项所在页。整栏留白和空格上的滚轮不会切换插件。

## NEI 输入路径

适配器支持 [NEI 2.8.176-GTNH](https://github.com/GTNewHorizons/NotEnoughItems/tree/4f42175b56b7c463207534925379c73d4ced00c5) 的实际列表和物品绘制方法。NEI 的 [原生拖放处理器](https://github.com/GTNewHorizons/NotEnoughItems/blob/4f42175b56b7c463207534925379c73d4ced00c5/src/main/java/codechicken/nei/api/INEIGuiHandler.java) 依赖容器窗口。本项目的适配器按剩余宽度只读绘制两侧列表，独立处理鼠标按下、滚轮和松开。`FlowScreen` 通过 `PanelSurface` 转交输入。

1. 当前可见详情页必须含接收区。没有接收区、已铺满、处于弹窗或急停时均不绘制来源。NEI 隐藏时尊重其设置，空间足够时，非零留位至少容纳一格。主动拖至零可隐藏该侧。
2. 左栏读取当前书签分组所在的活动命名空间，右栏读取当前筛选目录。左右可以独立滚轮翻页，页码仅在 Flow 里有效。不会改变原生 NEI 的搜索词、书签排序或拖动栈。没有复刻原生栏的所有编辑、搜索和特殊手势。
3. 按住左键，从一侧的物品格拖至声明的目标后松开。只在来源索引和完整物品身份一致时交付一次。调用 `reset()`、切换挂载、缩放界面或切换世界均取消拖动。拖放中不读写玩家容器，不发送取物请求。
4. 主线程按精确注册名、meta 和完整规范化 NBT 区分物品，拒绝通配 meta。标签编码与当前感知层一致，不记录原始内容。后续调整任一编码器时需同步核对两边测试用例。
5. 每帧固定读取的列表，渲染结束释放引用。按下和松开时重新查询当前来源。版本不符或库缺失时停用对应能力并报告。单侧读取或渲染故障只停用该侧。关闭窗口或切换世界后旧拖放失效。

## 核验

已有依赖缓存时执行 `gradlew.bat --offline :platform-ui:check`。其中 `:platform-ui:verifyEmbeddedUi` 在单独 JVM 中仅使用测试夹具目录和 `:app-bootstrap:jar` 的合并开发包。它检查字节码版本、内嵌类和源码、模组与 Mixin 入口，挂载面板后绘制网格、翻页、点击按钮、绘制树和卸载。无需游戏或 UniGUI 运行时。该检查不覆盖正式包重映射、OpenGL 或真实客户端加载。

`EmbeddedWidgetsTest` 覆盖十万格、整数上限附近的分页、弯曲连线跨屏、文字、主题和裁剪。布局与命中测试见 `PanelFoundationTest`，包含 254 节点 36 层、5 万层单链、超大虚拟列表、裁剪与旧帧拒绝。索引与完整遍历在 480 组随机视口中逐一比对节点和边。库隔离测试见 `ClientUiLibrariesTest`。

`UiLayoutTest` 校验契约，`ViewerRailsTest` 用模拟左右来源和实际插件宿主验证端到端交付，`ViewerTagTest` 使用游戏 NBT 类型验证身份。测试不建立 OpenGL 上下文。实机验收时使用声明目标的插件，分别验证左右来源、滚轮翻页、遮挡、NEI 隐藏、目标卸载与急停，确认真实背包和光标保持不变。
