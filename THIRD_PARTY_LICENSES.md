# 第三方组件与许可

整个 App 按 AGPL-3.0 处理（见 PLAN.md 第 11 节）。新增依赖时在这里加一行。

| 组件 | 用途 | 许可 | 来源 |
|---|---|---|---|
| AndroidX / Jetpack Compose | 界面 | Apache-2.0 | Google Maven |
| kotlinx.coroutines | 并发 | Apache-2.0 | Maven Central |
| ONNX Runtime (onnxruntime-android / onnxruntime) | Maia-3 端侧推理 | MIT | Maven Central |
| Maia-3 代码与权重 (CSSLab/maia3, UofTCSSLab/Maia3-79M) | 对手模型参考实现与权重 | AGPL-3.0 | GitHub / Hugging Face |
| bqrio/maia3-onnx | Maia-3 ONNX 转换（fp16 history） | AGPL-3.0（随上游 Maia-3） | Hugging Face |
| Lichess chess-openings 数据 | 开局名称、ECO、着法线路（`openings/src/main/resources/openings/openings.json`） | CC0-1.0 | https://github.com/lichess-org/chess-openings |
| Lichess 谜题库 | 练习题库（`app/src/main/assets/puzzles/puzzles.db`，由 `tools/puzzles/build.py` 抽样生成） | CC0-1.0 | https://database.lichess.org/#puzzles |
| python-chess | 仅开发期数据生成用（`tools/openings/build.py`），不进入 App | GPL-3.0 | https://github.com/niklasf/python-chess |
| Stockfish（sf_19） | 教练引擎 | GPL-3.0 | github.com/official-stockfish/Stockfish |
| Stockfish NNUE 网络（nn-1a298aa575a0.nnue） | 局面评估权重 | GPL-3.0 | tests.stockfishchess.org |
| AndroidX Room（room-runtime / room-ktx） | 对局与等级分本地存档 | Apache-2.0 | Google Maven |
| AndroidX Test（runner / ext.junit）、kotlinx-coroutines-test | 仅测试用，不进安装包 | Apache-2.0 | Google Maven / Maven Central |

## art/ 用到的美术素材（离线渲染，不进 App 安装包）

全部来自 [Poly Haven](https://polyhaven.com)，许可 **CC0 1.0 Universal**。
明细见 `art/SOURCES.md`。

| 素材 | 用途 | 许可 | 来源 |
|---|---|---|---|
| Poly Haven `chess_set`（模型 + 贴图） | 12 个棋子的模型，方向 A 的棋子材质 | CC0 | https://polyhaven.com/a/chess_set |
| Poly Haven `white_maple_veneer` | 方向 A 浅色格 | CC0 | https://polyhaven.com/a/white_maple_veneer |
| Poly Haven `american_walnut_veneer` | 方向 A 深色格 | CC0 | https://polyhaven.com/a/american_walnut_veneer |
| Poly Haven `black_walnut_veneer_01` | 方向 C 棋盘 | CC0 | https://polyhaven.com/a/black_walnut_veneer_01 |
| Poly Haven HDRI `studio_small_09` / `studio_kontrast_03` / `studio_kontrast_01` | 三个方向的环境光 | CC0 | https://polyhaven.com/a/studio_small_09 等 |
| Kenney Impact Sounds / Interface Sounds / Music Jingles | App 音效（落子、吃子、将军、胜负等） | CC0 | https://kenney.nl/assets/impact-sounds 等，见 `art/SOURCES.md` |
| kotlinx.serialization（JSON） | `:app` 设置与素材解析、`:llm` 请求和 SSE 解析 | Apache-2.0 | https://github.com/Kotlin/kotlinx.serialization |
