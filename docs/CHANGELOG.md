# GTNH Flow 更新日志（CHANGELOG）

> **强制使用说明**
> - 本文件记录 **GTNH Flow** 的每一次架构演进、规格变更、模块实现、UI 迭代与 Bug 修复。
> - 任何 AI 代理或开发者开始工作前，必须先阅读 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)、[MODULE_MAP.md](MODULE_MAP.md) 及本文件最新条目。
> - 任何实质改动结束前，**必须**按下方标准模板在最顶部追加一条记录（最新记录置顶）。

---

## 记录模板（每次改动复制使用）

```markdown
## [YYYY-MM-DD] <简短标题>
- **提交 / 分支**：`<branch>` / `<commit-hash 或 待提交>`
- **涉及模块**：`<platform-api | platform-diagnostics | platform-perception | platform-motor | platform-runtime | platform-ui | platform-mixins | feature-crafting | app-bootstrap | docs | specs>`
- **变更类型**：`<文档治理 | 规格变更 | 新建模块 | 功能实现 | 新UI | Bug修复 | 清理旧代码>`
- **变更摘要**：
  - （清晰说明做了什么、为什么这样做、关键文件路径）
- **前置门禁链排查结论（修 Bug 必填，非修 Bug 写“不适用”）**：
  - 从入口到故障点的上游门禁链（Gate Pipeline）是什么？是在哪一道门被拦住的？
  - 修正了哪个上游守卫条件，而非在下游叠补丁？
- **清理/删除的旧代码或死逻辑**：
  - （列出删除的冗余判断、死代码或断开的耦合；若无写“无”）
- **宪法与边界自检**：
  - [ ] 未违背 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)（两层隔离、DI 依赖倒置、线程快照边界、Mixin 极薄）
  - [ ] 未超出 `specs/` 刻意限制的支持白名单（未引入失控特判或硬编码 `if/else` 链）
  - [ ] 新代码职责单一（无多职责混杂或伪拆分坏味道）
  - [ ] 关键门禁拒绝、失败、外部干扰已接入 `DiagnosticsSink` 上报（无静默吞错）
- **验证结果**：
  - （单测命令、编译边界检查或黑匣子实机验证结果）
```

---

## 更新记录

## [2026-12-23] 初始化 GTNH Flow 新仓库与治理文档体系（仅文档与目录边界，尚未编写代码）
- **提交 / 分支**：`main`（初始提交）
- **涉及模块**：`docs`、`specs`、全部模块边界卡 `README.md`
- **变更类型**：`文档治理`
- **变更摘要**：
  - 创建全新公有仓库 `Eggnin/gtnhflow`（模组名 **GTNH Flow**，`modId = gtnhflow`），正式与旧单体仓库 `gtnhrts` 脱钩。
  - 完成底层架构宪法 [docs/ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md) 定稿，修复此前复审发现的全部架构与自相矛盾问题：去除临时分支名与旧项目名、把插件具体白名单剥离到 `specs/`、明确平台间通过 `platform-api` 依赖倒置（DI）协作、补齐 Minecraft 1.7.10 多线程不可变快照红线与极薄 `platform-mixins` 边界、完善两级黑匣子（覆盖下单前失败）、取消机械行数红线改为坏味道驱动拆分。
  - 创建多 AI 协作地图 [docs/MODULE_MAP.md](MODULE_MAP.md)、阶段性路线图 [docs/ROADMAP.md](ROADMAP.md)、黑匣子规格书 [specs/platform-diagnostics.md](specs/platform-diagnostics.md)、合成插件规格与刻意限制白名单 [specs/feature-crafting.md](specs/feature-crafting.md)，并为 `modules/` 下所有 9 个模块目录写入独立 `README.md` 边界卡。
- **前置门禁链排查结论**：不适用（仓库文档基线初始化）
- **清理/删除的旧代码或死逻辑**：彻底脱离旧仓库历史巨无霸文件包袱。
- **宪法与边界自检**：
  - [x] 已完成底层宪法自审与跨模块边界核对
  - [x] 本次提交严格不包含任何业务/实现代码，等待多方 AI 独立评审文档后再启动编码
- **验证结果**：
  - 文档与目录边界结构已就绪，待外部 AI 评审确认。
