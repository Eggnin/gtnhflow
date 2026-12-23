# AGENTS.md — GTNH Flow AI 协作强制入口

> **任何 AI 代理或开发者在本仓库中阅读、评审、修改代码或设计功能前，必须先按顺序阅读以下文档：**

1. **[docs/ARCHITECTURE_RULES.md](docs/ARCHITECTURE_RULES.md)** —— 底层架构宪法（不可违背；未经项目所有者本人明确书面授权，任何 AI 严禁修改、删除、弱化或绕过其中任何条款）。
2. **[docs/MODULE_MAP.md](docs/MODULE_MAP.md)** —— 模块目录地图与多 AI 协作禁区（动任何目录前，先读对应目录里的 `README.md` 边界卡）。
3. **[docs/CHANGELOG.md](docs/CHANGELOG.md)** —— 最近更新日志（接手上下文；任何实质改动结束前必须按模板在顶部登记）。
4. **对应插件规格书**（如涉及合成插件，必读 [specs/feature-crafting.md](specs/feature-crafting.md)；涉及黑匣子日志，必读 [specs/platform-diagnostics.md](specs/platform-diagnostics.md)）。

---

## 快速铁律提醒（完整条文见 `docs/ARCHITECTURE_RULES.md`）

- **严禁污染底座**：`modules/platform-*` 内严禁出现任何合成、配方、挖矿、农业、建造等业务概念。
- **严禁越界互调**：各实现模块间只能通过 `modules/platform-api` 的契约接口（依赖倒置注入）协作，禁止跨模块直接引用实现类，严禁循环依赖。
- **严禁“进门前已被拦死却在屋里写脱鞋”**：修任何 Bug 必须先沿显式门禁流水线（Gate Pipeline）查清上游拦截点，根治上游并清理失效旧判断，严禁下游叠补丁。
- **严禁静默失败**：所有门禁拒绝、跳过、重试、超时与外部干扰必须带原因码上报 `DiagnosticsSink`。
- **严禁修改宪法**：未经项目所有者明确书面授权，不得修改 `docs/ARCHITECTURE_RULES.md`。

---

## 本机测试实例交付规范（仅在明确要求打包时执行）

- 日常改文档、改代码、编译或跑单测时，不打正式包、不递增正式版本号、不自动部署。
- 仅在项目所有者明确要求打包并部署时，再执行正式构建、递增版本号并部署到其指定的本地 GTNH 测试实例 `mods/` 目录，保持目录内仅启用一个 `gtnhflow` 版本并核对 SHA-256。
