# `app-bootstrap` — 顶层极薄装配入口

## 唯一职责
作为 `@Mod(modid = "gtnhflow")` 的唯一装配胶水层：
1. 在 Forge 生命周期（`preInit` / `init` / `postInit`）中依次实例化 6 个底座模块实现并完成构造函数依赖注入（DI）；
2. 将 `platform-mixins` 的转发钩子绑定到对应底座实现；
3. 向 `platform-runtime` 与 `platform-ui` 的标准插座注册启用的功能插件（首期仅注册 `feature-crafting`）。

## 允许依赖
- 全部启用模块（本模块是全仓库唯一允许同时看见各模块实现类的装配点）。

## 严禁事项（AI 红线）
- 严禁编写任何业务逻辑、配方逻辑、寻路算法、状态机或 UI 绘制代码；
- 新增或下线功能插件时，此处应只需增删对应的插件实例化与注册代码。
