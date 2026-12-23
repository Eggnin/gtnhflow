# 黑匣子诊断系统规格书（`platform-diagnostics`）

本规格书定义 **GTNH Flow** 全链路黑匣子日志的目录结构、两级记录机制、环境快照采集策略、标准原因码与中文摘要格式。

---

## 1. 两级归档目录结构

所有诊断数据输出至 `<gameDir>/logs/gtnhflow/`，并按两级自动归档与滚动清理（默认保留最近 20 个任务会话或 100 MB）：

```text
logs/gtnhflow/
├── world-sessions/
│   └── 2026-12-23_13-30-00_<worldKey>.jsonl       # 进世界即开的连续轻日志（覆盖尚未下单前的 UI 点击、感知异常、规划失败）
└── tasks/
    └── 2026-12-23_13-35-12_<taskId>_<label>/      # 每次执行任务的独立完整诊断包
        ├── summary.md                             # 一页纸中文根因摘要（人/AI 首看）
        ├── timeline.jsonl                         # 100% 全量异步流式动作流水（精确到 ms + clientTick）
        └── snapshots/
            ├── 001_start.json.gz                  # 任务启动时的初始现场快照
            ├── 002_incident_gate_reject.json.gz   # 异常/门禁拦截/超时瞬间的全量现场快照
            └── 003_end.json.gz                    # 任务结束/中止快照
```

---

## 2. 必须记录的事件类别（`DiagCategory`）

| 类别 | 触发时机 | 必须携带的核心字段 |
| --- | --- | --- |
| `UI_ACTION` | 玩家在 UI 中的关键点击、切页、表单提交、配置修改 | 页面 ID、控件 ID、动作参数、当前维度与玩家坐标 |
| `GATE_REJECT` | 显式门禁流水线任意一道门返回拒绝 | `gateId`、`reasonCode`、目标坐标、门禁实测现场值 |
| `PERCEPTION_EVENT` | 感知层机器状态变更、WAILA 回包解析、仓储变更、数据源降级 | 目标坐标、`telemetrySource`、`freshnessMs`、前后差异 |
| `NAV_TRACE` | 寻路发起、到达、重算、卡死、不可达失败 | 起点、终点、最接近点、高度差、可用点击面、失败原因码 |
| `CONTAINER_OP` | 静默开窗、窗口点击、关窗、服务端回执校验 | `windowId`、容器类型、点击前/后槽位摘要、服务端是否拒收 |
| `EXTERNAL_MUTATION` | **非本模组操作引起的槽位突变**（其他模组管道/漏斗/他人塞入或抽走物品） | 容器坐标、预期槽位 vs 实际槽位、多出/少掉的物品清单 |
| `TASK_LIFECYCLE` | 任务创建、锁申请/冲突、暂停、恢复、完成、失败中止 | 任务 ID、持锁情况、当前阶段、终止原因码 |
| `UNCAUGHT_ERROR` | 任何未预期异常 | 完整异常堆栈 + 当前任务上下文 |

---

## 3. 现场快照策略（最大信息量 + 零主线程卡顿）

1. **主线程极速采样 + 后台线程异步压缩落盘**：
   - 主线程只复制不可变数据结构并入队（目标耗时 ≤ 3 ms），JSON 序列化与 GZIP 压缩全部在后台单线程执行。
2. **快照必含内容**：
   - 玩家位置、朝向、维度、36 格完整背包（含物品注册名、meta、数量、NBT 摘要）；
   - 当前打开容器的全部槽位内容（若有）；
   - 任务涉及的箱子/仓储快照与目标机器的客户端 `TileEntity` + WAILA 完整解析字段；
   - **稀疏非空气方块环境拓扑**：
     - 默认范围：覆盖玩家与目标的包围盒向外扩展 **±16 格**，垂直方向**向下探底至实心落脚地面、向上 +6 格**（采用方块调色板 + 稀疏坐标编码，只记录非空气方块）；
     - 同时在设置中支持自定义抓拍半径，并提供**一键手动分帧导出全加载区块快照**（跨多帧分批采样，绝不卡死游戏）。
3. **强制脱敏/安全约束**：快照只记录游戏内方块、物品与机器状态，绝不记录本地账号令牌或敏感凭据。

---

## 4. `summary.md` 自动根因初判分类

每个任务会话结束或异常中止时，系统基于最后关键事件自动生成一页纸中文 `summary.md`，第一行明确给出初判标签：

- **`[玩家环境/摆法问题]`**：例如 `NAV_HIGH_ALTITUDE`（目标悬空高出地面 N 格且无梯子/垫脚）、`NAV_ALL_FACES_BLOCKED`（6 面全被管道/方块遮挡）；
- **`[机器自身故障]`**：例如 `MACHINE_DISABLED_BY_MALLET`（软锤关闭）、`MACHINE_STUTTERING_NO_POWER`（缺电卡顿）、`MACHINE_VENT_BLOCKED`（蒸汽排气口被堵）、`MACHINE_INCOMPLETE_STRUCTURE`（多方块未成型）、`MACHINE_MAINTENANCE_ERROR`（需维护）；
- **`[外部管道或模组干扰]`**：例如 `EXTERNAL_INVENTORY_MUTATION`（其他模组往仓库/输入口塞满杂物或抽走物品）、`CONTAINER_FULL_BLOCKED`；
- **`[超出白名单边界]`**：例如 `UNSUPPORTED_CONTAINER`、`UNSUPPORTED_FLUID_CARRIER`；
- **`[模组内部逻辑异常]`**：例如 `CLICK_RECEIPT_MISMATCH`、`STATE_TIMEOUT`、`UNCAUGHT_ERROR`。
