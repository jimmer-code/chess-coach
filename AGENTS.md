# chess-coach（App 名 Chessy）

单机安卓国际象棋 App（小米 18 Fold）：和像真人的电脑（Maia-3）对下，Stockfish 当教练，把开局、对手意图、下一步和原因直接画在棋盘上。自用侧载，AGPL-3.0。

- 状态：0.4.3 已发布（2026-11-13）。M0～M2 完成，M3（猜一猜、幽灵预演、复盘）未开始。
- 需求与方案的唯一来源：[`PLAN.md`](PLAN.md)。需求变更先改 PLAN.md 再改代码。
- 任何 API Key 都不进代码、测试、日志和 Git。LLM 网关的客户端 key 放 `local.properties`，构建时注入 BuildConfig（见 PLAN.md 第 7 节）。

## 开发

- Gradle 多模块，Kotlin 2.3.10，AGP 9.0.0（内置 Kotlin），Compose BOM 2026.01.01，JDK 21。包名前缀 `app.chessy`。
- 模块和依赖方向见 PLAN.md 第 10 节。`:core-chess`、`:openings`、`:coach`、`:llm` 是纯 Kotlin（JVM），`:engine-maia`、`:engine-sf`、`:app` 是安卓模块。
- 检查：`./gradlew assembleDebug test`（需要代理 127.0.0.1:7890 拉依赖，环境变量里已有）。
- 界面测试在模拟器 `emulator-5554` 上跑，先拿锁 `mkdir ~/workspace/sandbox/tasks/chess-coach-tasks/emu.lock`，跑完 `rmdir`：
  - 全量：`./gradlew :app:installDebug :app:installDebugAndroidTest`，再 `adb -s emulator-5554 shell am instrument -w app.chessy.test/androidx.test.runner.AndroidJUnitRunner`。
  - 截图：先 `wm size 1168x1712`（外屏）或 `2364x1672`（内屏）、`wm density 440`，`am instrument` 加 `-e screenshots true -e suffix outer|inner -e class app.chessy.ui.ScreenshotHarness#<用例>`，用 `adb exec-out run-as app.chessy cat files/<名字>_<suffix>.png` 取图；完了 `wm size reset`、`wm density reset`。
- NDK 用 `28.0.13004108`（本机 28.2 目录不完整，别用）。只打 arm64-v8a。
- 模型和引擎网络文件（`*.onnx`、`*.nnue`）不进 Git，由脚本下载并校验 SHA-256。
- 新依赖先核对许可，登记到 `THIRD_PARTY_LICENSES.md`。
- 发版（先给 Jimmy 看过截图、他同意再发）：改 `app/build.gradle.kts` 的 versionCode / versionName，`./gradlew :app:assembleRelease`，然后 `tools/publish_update.sh app/build/outputs/apk/release/app-release.apk "更新说明"`（自动出增量包，见 PLAN.md 第 10 节）。发完核对 `https://update.lemonation.cloud/chessy/<update.secret>/latest.json` 的版本号和 SHA-256。`releases/` 里的旧 APK 是增量包的基准，别删。图标由 `art/icon/make_icon.py` 生成。

## 开发流程

Claude 负责规划和验收；任务按 dispatch-dev-ai 技能派给子 agent。任务单和日志在 `~/workspace/sandbox/tasks/chess-coach-tasks/`，每个任务一个 worktree `~/workspace/sandbox/tasks/chess-coach-t-<编号>/`。

**当前进度和交接说明**：`~/workspace/sandbox/tasks/chess-coach-tasks/PROGRESS.md`。新会话接手先读它。
