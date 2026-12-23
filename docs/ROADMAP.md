# GTNH Flow 演进路线图（ROADMAP）

> 本文件属于**可随阶段演进的计划文档**（不属于锁定的底层宪法），在文档评审通过后按以下阶段逐步编码落地。

---

## 阶段 0：治理文档与目录契约评审（当前阶段）
- 完成底层宪法、模块地图、黑匣子规格、合成插件白名单与各模块 `README.md` 边界卡。
- 引入多方 AI 交叉评审，确认无逻辑漏洞、无过度设计、无依赖死角后再开始写第一行代码。

## 阶段 1：构建工程与纯平台底座骨架
- 搭建 GTNH 1.7.10 Gradle 构建工程与**编译期独立 SourceSet 边界**（反向引用直接编译报错）。
- 实现 `platform-api` 纯通用契约与显式门禁流水线（Gate Pipeline）。
- 实现 `platform-diagnostics` 两级异步黑匣子与中文 `summary.md` 生成器。
- 实现 `platform-runtime`（互斥内核、分档配置/存档隔离、多语言、按键）。

## 阶段 2：感知底座与寻路交互底座
- 实现 `platform-perception` + `platform-mixins`：
  - `WailaTelemetryAdapter`（被动蹭包 + 限频主动探测 + 防覆写玩家 WAILA HUD）；
  - `HoloInventoryAdapter`、`FindItAdapter`、标准白名单仓储快照；
  - 周边环境稀疏拓扑采样器（支持默认 ±16 格探底 + 手动分帧大范围导出）。
- 实现 `platform-motor`：
  - 寻路与站位/选面评估（带明确不可达原因码）；
  - 后台静默容器开窗、点击回执与外部篡改检测（`EXTERNAL_INVENTORY_MUTATION`）。

## 阶段 3：全新插槽式 UI 外壳（先出视觉原型，再落代码）
- 先做可交互视觉原型，确认全新风格、配色、信息层级和美观度。
- 实现 `platform-ui` 空壳、独立主题 Token 引擎、通用控件与 4 大标准插座（导航、状态/HUD、快捷工具栏、设置）。
- 接入黑匣子日志一键打开/导出按钮，验证“换皮零改业务、加页签零改 UI 底层”。

## 阶段 4：1 号业务插件 `feature-crafting`
- 严格遵循 [specs/feature-crafting.md](../specs/feature-crafting.md) 白名单，按独立子域实现：
  - `planner/`（独立筛选规则清单 + 数据驱动数字成本表，支持 NEI 收藏/书签链）；
  - `executor/`（显式门禁驱动的订单状态机）；
  - `fluid/`（仅通用流体单元 + 水桶取水 + 标准储罐）；
  - `multiblock/`（仅 WAILA 确认健康成型的多方块）；
  - `ui/`（注册到 `platform-ui` 插座的合成页面插件）。
- 每个高危子域配齐**穿过完整门禁链的端到端回归测试**。
