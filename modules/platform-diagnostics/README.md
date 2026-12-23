# `platform-diagnostics` — 全量异步黑匣子诊断模块

## 唯一职责
实现 `platform-api` 中的 `DiagnosticsSink`：
- 维护世界会话级连续轻日志与任务级独立归档目录（`logs/gtnhflow/`）；
- 独立后台线程流式写入 `timeline.jsonl` 与异步 GZIP 压缩落盘 `snapshots/*.json.gz`；
- 检测外部管道/模组引起的容器槽位突变（`EXTERNAL_INVENTORY_MUTATION`）；
- 自动生成一页纸中文根因摘要 `summary.md`（区分环境/机器/外部干扰/超出白名单/模组异常）。

详细格式见 [specs/platform-diagnostics.md](../../specs/platform-diagnostics.md)。

## 允许依赖
- 仅 `modules/platform-api`。

## 严禁事项（AI 红线）
- 严禁修改任何游戏世界、背包或业务状态；
- 严禁在客户端主线程执行同步磁盘写入或大体积 JSON 压缩；
- 严禁直接依赖任何 `feature-*` 插件或其他 `platform-*` 实现模块。
