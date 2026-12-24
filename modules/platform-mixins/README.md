# `platform-mixins` · 极薄字节码注入转发层

- **唯一职责**：仅在必要注入点（WAILA 回包拦截、静默窗口辅助）提取并复制最少值，转发至 `platform-api` 受限钩子契约并应用即时返回值。
- **允许依赖**：仅 `platform-api`（必要公共值 + 受限钩子契约）与 `compileOnly` 目标类。
- **核心禁区**：严禁写缓存策略、业务判断、任务状态或插件引用；网络回调不得访问世界或 GUI 对象；未绑定或目标缺失时保留玩家原行为。
- **主规格与验收**：[specs/platform-core.md](../../specs/platform-core.md) · [specs/platform-perception.md](../../specs/platform-perception.md) · [docs/ACCEPTANCE.md](../../docs/ACCEPTANCE.md)

## 接线与验证

- 装配在客户端主线程构造 `PlatformMixinHookBinding(diagnostics::record)`，进入会话时绑定，退出或更换会话先解绑。诊断接收端须能从网络线程接收不可变事件。早期加载器由装配清单声明，晚期加载器由 UniMixins 的 `@LateMixin` 发现。
- MC 1.7.10 的 `displayGuiScreen` 在 Forge 事件通过后才写入 `currentScreen`。原版箱的 S2D 不带坐标，窗口号在显示返回后才赋值。该写入点只有在动作端接受并挂载本轮候选后才取消界面显示。窗口号仍由游戏写入。S32 只在原处理返回后转交。
- `addToSendQueue` 入口仅观察 C08 方块使用和 C0E 点击参数，按包型排除聊天、心跳等无关流量后才检查绑定线程。S2D 在处理返回时读取包内窗口号、类型和槽数。S30、S2F 在原版接管物品栈引用前复制数量。以上观察仅供诊断，不能证明发包成功、窗口归属或动作结果。
- 在 S2D 处理结束、S30 写入活动容器、S2F 写入临时持物或槽位、S23 和 S24 处理结束后分别转发即时通知。动作端独立核验真实窗口和物品，不能把单独通知当作完整同步。玩家另行使用方块或点击窗口可使未完成的自动操作失去归属。
- WAILA 仅在客户端匹配已核验版本时加载。只对 `Message0x02TENBTData` 的单次 `setNBTData` 写入应用即时决定，字段归属和证据判定由感知模块负责。版本变更须复核发送端字段和回包写入点。
- 运行 `gradlew.bat --offline :platform-mixins:test` 检查钩子、依赖字节码及生成的 refmap 和 SRG。再运行 `gradlew.bat --offline :app-bootstrap:test --tests "*ArchitectureBoundaryB01Test"` 检查模块边界。整合包中的实际加载、其他注入的影响和 HUD 显示仍需实机验证。

仓储只转发实际槽位和窗口写入完成事件。终端持物回包及库存接收者适配仅在匹配版本的客户端启用。库存更新只改变当前方法的局部接收者，保留已有的前台界面。动作端核验任务归属。
