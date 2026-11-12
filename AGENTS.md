# chess-coach

单机安卓国际象棋 App（小米 18 Fold）：和像真人的电脑（Maia-3）对下，Stockfish 当教练，把开局、对手意图、下一步和原因直接画在棋盘上。自用侧载，AGPL-3.0。

- 状态：方案 v0.1 已写，等 Jimmy 确认后开始 M0。
- 需求与方案的唯一来源：[`PLAN.md`](PLAN.md)。需求变更先改 PLAN.md 再改代码。
- 任何 API Key 都不进代码、测试、日志和 Git。LLM 网关的客户端 key 放 `local.properties`，构建时注入 BuildConfig（见 PLAN.md 第 7 节）。

## 开发流程

Claude 负责规划和验收；任务按 dispatch-dev-ai 技能派给子 agent。任务单和日志在 `~/workspace/sandbox/tasks/chess-coach-tasks/`，每个任务一个 worktree `~/workspace/sandbox/tasks/chess-coach-t-<编号>/`。

**当前进度和交接说明**：`~/workspace/sandbox/tasks/chess-coach-tasks/PROGRESS.md`。新会话接手先读它。
