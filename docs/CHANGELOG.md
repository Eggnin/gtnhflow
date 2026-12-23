# GTNH Flow 更新日志（CHANGELOG）

> **强制使用说明**
> - 本文件记录 **GTNH Flow** 的每一次架构演进、规格变更、模块实现、UI 迭代与 Bug 修复。
> - 任何 AI 代理或开发者开始工作前，必须先阅读 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)、[MODULE_MAP.md](MODULE_MAP.md) 及本文件最新条目。
> - 任何实质改动结束前，**必须**按下方模板在最顶部追加记录（最新置顶）。

---

## 记录模板

```markdown
## [YYYY-MM-DD] <简短标题>
- **提交 / 分支**：`<branch>` / `<commit-hash 或 待提交>`
- **涉及模块**：`<platform-api | platform-runtime | platform-perception | platform-motor | platform-diagnostics | platform-ui | platform-mixins | feature-crafting | app-bootstrap | docs | specs>`
- **变更类型**：`<文档治理 | 规格变更 | 新建模块 | 功能实现 | 新UI | Bug修复 | 清理旧代码>`
- **变更摘要**：
  - （清晰说明做了什么、为什么这样做、关键路径）
- **前置门禁链排查结论（修 Bug 必填，非修 Bug 写“不适用”）**：
  - 上游门禁链在哪个门号被拦住或误放行？修正了哪个上游守卫而非下游叠补丁？
- **清理/删除的旧代码或死逻辑**：
  - （列出删掉的冗余判断、死代码或重复文档；若无写“无”）
- **宪法与边界自检**：
  - [ ] 未违背 [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)
  - [ ] 未超出 `specs/` 白名单与刻意限制边界
  - [ ] 职责单一，关键拒绝/失败/异常已接入 `DiagnosticsSink`
- **验证结果**：
  - （分开标注：文档审查 / 编译与字节码测试 / 模拟单测 / GTNH 2.9 实机结果）
```

---

## 更新记录

## [2026-12-23] 综合两轮独立复审定版全套架构宪法与核心规格（获项目所有者明确书面授权）
- **提交 / 分支**：`main`
- **涉及模块**：`docs`、`specs`、根目录 `AGENTS.md` / `README.md`、全部 9 个模块 `README.md`
- **变更类型**：`文档治理`、`规格变更`
- **变更摘要**：
  - 经项目所有者明确书面授权修订全部文档（含 [docs/ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md)），吸收上一轮外部 AI 协议加固精华（公共/受限 API 分离、会话/代次/窗口身份隔离、动作五态、`G01–G07` 显式门禁、锁与未决限制分离、诊断故障熔断与全量验收清单），同时一次性修复独立复审发现的全部 **P0/P1/P2 问题**：
    1. **修复 P0-1**：拆分两类受控执行模型——**原子离散动作（单次许可）**与**有截止租约的连续控制（寻路移动/转向/未来持续挖掘）**；按 MC 1.7.10 真实协议写清三套容器回执模型（原版 `S32PacketConfirmTransaction(true)`、AE2/MUI 自定义包、抽屉方块交互净增量）。
    2. **修复 P0-2**：明确 `G04` 遇缺新鲜遥测时由 `runtime` 自动派生短生命周期只读探测并唤醒原步骤；采用现实可落地的 WAILA 归属策略（单连接串行单发 + 切维度静默丢弃 + `WailaX/Y/Z` 与 `WailaID` 双校验 + 准星命中复用）。
    3. **修复 P0-3**：在 [specs/feature-crafting.md](../specs/feature-crafting.md) 明确纯客户端下多方块仓室归属的唯一合法来源为**玩家显式手动绑定 + 执行前逐仓核验**。
    4. **修复 P0-4**：黑匣子快照增加高频同目标拒绝节流与 5 ms 软预算自动降级；`UNKNOWN` 未决限制限定于精确受影响 `ResourceKey`，并在 `platform-ui` 补齐玩家核对解除入口。
    5. **修复 P1-1 / P1-2**：将 17+ 细碎编译单元收敛为 **RFG 1.7.10 友好的粗粒度 Gradle 模块隔离 + 自动化字节码架构测试**；按单一事实源合并冗余文档（精简为 5 份高内聚主规格 + 极简 10 行边界卡），避免 6 处重复抄写导致文档漂移。
    6. **修复 P1-3 / P1-4 / P2-1 / P2-2**：允许 NEI 单包原子配方转移或 `motor` 托管逐格点击；脱敏导出明确采用 **水平 16 格整区块对齐平移 + 保留真实绝对 `Y`**；规定 GT 单方块流体交互首期只走实机验证后的单一标准路径；统一 `world-sessions/<时间>_<SessionId>/timeline.jsonl + snapshots/` 目录格式。
  - 新增 [docs/ACCEPTANCE.md](ACCEPTANCE.md) 及整合规格 [specs/platform-core.md](../specs/platform-core.md)、[specs/platform-perception.md](../specs/platform-perception.md)、[specs/platform-motor.md](../specs/platform-motor.md)。
- **前置门禁链排查结论**：不适用（阶段 0 开工前文档定稿，无实现代码）。
- **清理/删除的旧代码或死逻辑**：删除旧版中多处跨文件重复叙述、无法落地的 WAILA 请求号假设、会误杀原版单箱与 NEI 填格的过严条款、以及 17+ 细碎编译单元设计。
- **宪法与边界自检**：
  - [x] 本次宪法修订已获项目所有者明确书面授权，后续继续锁定
  - [x] 保持两层隔离、DI 依赖倒置、主线程不可变快照、刻意白名单与零代码状态
  - [x] 全部相对链接、模块名、路径与验收编号交叉核对一致
- **验证结果**：
  - 文档静态交叉审计完成；尚未建立 Gradle 工程或运行编译/模拟/实机验证，已具备进入阶段 1 工程开发条件。

## [2026-12-23] 初始化 GTNH Flow 新仓库与治理文档体系（仅文档与目录边界，尚未编写代码）
- **提交 / 分支**：`main` / `4e8d9f0`
- **涉及模块**：`docs`、`specs`、根目录 `AGENTS.md` / `README.md`、全部 9 个模块 `README.md`
- **变更类型**：`文档治理`
- **变更摘要**：
  - 创建公有新仓库 `Eggnin/gtnhflow`，建立首版底层宪法、模块地图、黑匣子与合成插件规格及 9 张模块边界卡。
- **前置门禁链排查结论**：不适用（基线初始化）。
- **清理/删除的旧代码或死逻辑**：脱离旧单体仓库包袱。
- **宪法与边界自检**：
  - [x] 首版基线就绪，已交由外部 AI 完成独立复审。
- **验证结果**：
  - 首版文档提交成功，并以此为基础完成本轮全面修订。
