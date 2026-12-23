# `platform-mixins` — 极薄字节码注入转发层

## 唯一职责
承载 GTNH / Minecraft 1.7.10 必须使用的极少量客户端 Mixin（例如 WAILA `Message0x02TENBTData` 回包拦截、静默容器开窗辅助），仅将拦截到的事件转发至 `platform-api` 定义的监听钩子接口。

## 允许依赖
- 仅 `modules/platform-api`（以及编译期 `compileOnly` 目标类）。

## 严禁事项（AI 红线）
- 每个 Mixin 注入方法只允许做极薄的参数提取与事件转发，**严禁在 Mixin 中编写任何业务逻辑、缓存策略或状态机**；
- 严禁直接引用任何 `feature-*` 插件或其他 `platform-*` 实现类；
- 严禁修改第三方模组原有正常行为（例如非玩家准星目标的 WAILA 包只拦截覆写 HUD，不得破坏玩家正常看准星提示）。
