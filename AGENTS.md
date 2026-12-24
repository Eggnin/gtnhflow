# AGENTS.md — GTNH Flow AI 协作强制入口

> **任何 AI 代理或开发者在评审、设计、开发或修 Bug 前，必须按以下顺序阅读：**

1. **[docs/ARCHITECTURE_RULES.md](docs/ARCHITECTURE_RULES.md)** —— 底层架构宪法（锁定；未经项目所有者本次明确书面授权，严禁修改、删除、弱化或绕过其中任何条款，历史授权不延续）。
2. **[docs/MODULE_MAP.md](docs/MODULE_MAP.md)** —— 9 个模块的责任归属、跨模块交接与协作约定。
3. **[docs/CHANGELOG.md](docs/CHANGELOG.md)** —— 最近更新记录（任何实质改动结束前，必须按模板在顶部追加记录）。
4. **本次涉及的主规格与对应模块边界卡**：
   - 契约 / 门禁 / 运行时 / 编译边界：[specs/platform-core.md](specs/platform-core.md)
   - 世界感知 / WAILA / 权限：[specs/platform-perception.md](specs/platform-perception.md)
   - 寻路 / 物理交互 / 容器回执：[specs/platform-motor.md](specs/platform-motor.md)
   - 黑匣子日志 / 快照 / 本地保存：[specs/platform-diagnostics.md](specs/platform-diagnostics.md)
   - 1 号插件（自动合成白名单与规划）：[specs/feature-crafting.md](specs/feature-crafting.md)
   - 改动任意模块前，必读该目录下 `modules/<module>/README.md`。

## 同步与交付规范
- **一个聊天只负责一个模块**。接手时先确认本次模块和已有改动。可只读追踪跨模块调用，遇到其他模块的问题须在交接记录中写明复现方式与下一步，留给独立新聊天处理。保留其他模块的本地改动，提交时只暂存本次模块和相关文档。
- **先改本地，再自动同步 GitHub**：在本地工作区完成修改、通过对应检查并在 [docs/CHANGELOG.md](docs/CHANGELOG.md) 登记后，自动 `git add` / `git commit` 并同步推送到 GitHub 远端（推送前若远端有新提交先 `git pull --rebase`；遇冲突立即停止并汇报，**严禁 `git push --force` 强推**）。
- 日常改文档、写代码、编译或跑单测时，**不打正式包、不递增正式版本号、不自动部署**。
- 仅在项目所有者明确要求打包并部署时，再构建正式包并部署到其指定的本地 GTNH 测试实例 `mods/` 目录，保持目录内仅启用一个 `gtnhflow` 版本并核对 SHA-256。
