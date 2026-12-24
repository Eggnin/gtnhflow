# AGENTS.md — GTNH Flow AI 协作强制入口

> **每个新任务都必须先复述需求，等项目所有者明确确认后才动手。即使是看起来很清楚的小改动也不例外。** 具体要求见[开工前必须确认需求](docs/ARCHITECTURE_RULES.md#开工前必须确认需求)。

> **任何 AI 代理或开发者在评审、设计、开发或修 Bug 前，必须按以下顺序阅读：**

1. **[docs/ARCHITECTURE_RULES.md](docs/ARCHITECTURE_RULES.md)** —— 底层架构宪法（锁定；未经项目所有者本次明确书面授权，严禁修改、删除、弱化或绕过其中任何条款，历史授权不延续）。
2. **[docs/MODULE_MAP.md](docs/MODULE_MAP.md)** —— 各模块的责任归属、跨模块交接与协作约定。
3. **[docs/CHANGELOG.md](docs/CHANGELOG.md)** —— 最近更新记录（任何实质改动结束前，必须按模板在顶部追加记录）。
4. **本次涉及的主规格与对应模块边界卡**：
   - 契约 / 门禁 / 运行时 / 编译边界：[specs/platform-core.md](specs/platform-core.md)
   - 世界感知 / WAILA / 权限：[specs/platform-perception.md](specs/platform-perception.md)
   - 寻路 / 物理交互 / 容器回执：[specs/platform-motor.md](specs/platform-motor.md)
   - 黑匣子日志 / 快照 / 本地保存：[specs/platform-diagnostics.md](specs/platform-diagnostics.md)
   - 1 号插件（自动合成白名单与规划）：[specs/feature-crafting.md](specs/feature-crafting.md)
   - 按量取物插件：[specs/feature-storage.md](specs/feature-storage.md)
   - 改动任意模块前，必读该目录下 `modules/<module>/README.md`。

## 同步与交付规范
- 接手时先核对已有改动。可在同一聊天中修改任务涉及的多个模块，保留无关的本地改动，只暂存本次任务的变更。
- **先改本地，再自动同步 GitHub**：在本地工作区完成修改、通过对应检查并在 [docs/CHANGELOG.md](docs/CHANGELOG.md) 登记后，自动 `git add` / `git commit` 并同步推送到 GitHub 远端（推送前若远端有新提交先 `git pull --rebase`；遇冲突立即停止并汇报，**严禁 `git push --force` 强推**）。
- 日常改文档、写代码、编译或跑单测时，**不打正式包、不递增正式版本号、不自动部署**。
- 仅在项目所有者明确要求打包并部署时，再构建正式包并部署到其指定的本地 GTNH 测试实例 `mods/` 目录，保持目录内仅启用一个 `gtnhflow` 版本并核对 SHA-256。
