# 第三方组件与许可

整个 App 按 AGPL-3.0 处理（见 PLAN.md 第 11 节）。新增依赖时在这里加一行。

| 组件 | 用途 | 许可 | 来源 |
|---|---|---|---|
| AndroidX / Jetpack Compose | 界面 | Apache-2.0 | Google Maven |
| kotlinx.coroutines | 并发 | Apache-2.0 | Maven Central |
| Lichess chess-openings 数据 | 开局名称、ECO、着法线路（`openings/src/main/resources/openings/openings.json`） | CC0-1.0 | https://github.com/lichess-org/chess-openings |
| python-chess | 仅开发期数据生成用（`tools/openings/build.py`），不进入 App | GPL-3.0 | https://github.com/niklasf/python-chess |
