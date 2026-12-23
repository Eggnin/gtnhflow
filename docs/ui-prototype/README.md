# GTNH Flow 离线交互原型

在本地用现代浏览器打开 [index.html](index.html)。请保留整个目录，无需安装依赖或启动服务。

## 按游戏窗口调整 NEI 留位

- 拖动终端左右两侧的边框或金属把手，分别给收藏栏和物品栏留出整列空间。向屏幕外沿拖到 0 列即可收起单侧。也可以在设置里逐列增减或恢复默认。
- 点击「铺满」或按 **O** 收起两侧，再按一次恢复之前的布局。在搜索框和数量框里输入时不会触发快捷键。把手获得焦点后可以用左右方向键微调。
- 窗口缩小时会压缩两边的实际留位，优先保留终端可用宽度，放大窗口后恢复。浏览器允许本地存储时会记住布局。
- 两侧是独立的 NEI 模拟区域，可翻页、在底部搜索、点击物品加入或移出收藏。仅供判断占位与操作空间，未读取或修改真实 NEI 收藏、按键和配置。

## 建议体验路径

1. 默认计划生产 8 件进阶电路。点击红石粉查看缺口，点击电子电路切换或钉选路线。选「最大」将数量调到库存允许的 6 件，再预览和提交。
2. 进入「订单队列」，点「推进一步」观察已核实产量和底部状态栏。按 **F8** 急停，复位后手动恢复。用「待核对资源」比较预期和实测并确认解除。
3. 按 **/** 搜索铝锭，尝试预览。进入「仓室绑定」按编号确认电力高炉的四个仓室，再切换机器停用状态观察拦截提示。
4. 在设置中更换主题，停用「自动合成」检查四类插座的移除。通过顶部日志图标查看目录示例、中文首因和本页时间线，模拟写入故障与恢复。
5. 拖动画布平移，用滚轮或画布按钮缩放。**Esc** 可关闭弹窗。窄屏下合成计划排在画布下方。

## 范围与结构

- `index.html` 组装原型。`shell.js` 与 `shell.css` 管理通用布局、插座和平台演示状态。`tokens.css` 定义主题，`kit.*` 提供基础控件。
- `workspace.*` 负责游戏窗口和边缘调整，`nei-preview.js` 绘制终端之外的模拟栏。切换插件不会移除这些外部区域。
- `crafting/model.js` 提供演示数据和命令，`crafting/view.js` 根据只读快照生成界面，`items.js` 和 `furnace.js` 绘制像素物品和仓室示意。
- 仅供界面评审。配方、库存、时间、能耗、机器、回执与任务均为示例，不连接游戏，不执行真实门禁或跨订单扣料。日志目录在页面内模拟，不访问游戏文件，也不上传数据。
- 浏览器允许本地存储时，主题、钉选和绑定会保留在演示档案中。刷新可重置任务、核对状态、故障和时间线。

## 背景素材

[工厂背景](workshop.png) 使用内置 imagegen 生成。提示词如下。

> Wide 16:9 first-person view inside an original voxel factory, with chunky pixel-textured steel machines, overhead copper pipes, amber lamps and a tiled stone floor. Eye-level perspective down a narrow aisle. Retro block game screenshot, crisp square pixels, modest ambient light, no text, HUD, characters or hands.
