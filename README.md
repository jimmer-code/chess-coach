# Chessy · 国际象棋教练

[![License: AGPL-3.0](https://img.shields.io/badge/license-AGPL--3.0-lightgrey)](LICENSE) ![Android](https://img.shields.io/badge/platform-Android-3ddc84)

![Chessy](art/previews/a/inner.png)

单机安卓国际象棋 App，为折叠屏（小米 18 Fold）设计。对手是下得像真人的 Maia，教练是 Stockfish。开局名称、对手的意图、下一步怎么走、为什么这么走，都直接画在棋盘上讲给你听。

## 有什么

- **像真人的对手**：Maia-3 神经网络模仿特定等级的人类棋手，会犯真人会犯的错，不像普通引擎那样冷冰冰。
- **棋盘上的教练**：Stockfish 分析局面，用箭头和高亮标出威胁和好棋，再用一两句中文讲清道理。
- **开局地图**：实时显示你在走哪个开局、哪个变例，以及这条线的胜率。
- **开局练习与谜题**：按路线练开局，答错有讲解；内置战术谜题库。
- **折叠屏适配**：外屏单栏，内屏左边棋盘、右边讲解。
- **对弈和讲解默认离线**。联网时可以用 LLM 把讲解写得更像真人教练，但着法和评估都由引擎先算好，回复里出现的每一步着法都要通过合法性检查，查不过就丢掉，退回离线讲解。

## 技术

- Kotlin 2.3 + Jetpack Compose，Gradle 多模块：`:core-chess`、`:openings`、`:coach`、`:llm` 是纯 JVM 模块，`:engine-maia`（ONNX）、`:engine-sf`（NDK 编译的 Stockfish）和 `:app` 是安卓模块。
- 模型和引擎网络文件不进 Git，由脚本下载并校验 SHA-256。

## 构建

```bash
./gradlew assembleDebug test
```

需要 JDK 21 和 Android SDK（NDK 28.0）。LLM 网关等私有配置放在 `local.properties`，不进仓库。需求与方案见 [`PLAN.md`](PLAN.md)。

---

## English

**Chessy** is an offline Android chess app built for foldables. You play a human-like opponent (Maia-3) while a Stockfish-powered coach draws the opening name, the opponent's idea, the next move and the reason for it right on the board. It also has an opening explorer with win rates, opening drills and a tactics puzzle set. Two-pane layout on the inner screen.

Kotlin + Jetpack Compose, multi-module Gradle: pure-JVM chess and coaching modules, an ONNX Maia engine and an NDK-built Stockfish.

## License

[AGPL-3.0](LICENSE). Third-party components are listed in [`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md).
