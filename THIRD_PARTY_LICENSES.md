# 第三方组件与许可

整个 App 按 AGPL-3.0 处理（见 PLAN.md 第 11 节）。新增依赖时在这里加一行。

| 组件 | 用途 | 许可 | 来源 |
|---|---|---|---|
| AndroidX / Jetpack Compose | 界面 | Apache-2.0 | Google Maven |
| kotlinx.coroutines | 并发 | Apache-2.0 | Maven Central |
| ONNX Runtime (onnxruntime-android / onnxruntime) | Maia-3 端侧推理 | MIT | Maven Central |
| Maia-3 代码与权重 (CSSLab/maia3, UofTCSSLab/Maia3-79M) | 对手模型参考实现与权重 | AGPL-3.0 | GitHub / Hugging Face |
| bqrio/maia3-onnx | Maia-3 ONNX 转换（fp16 history） | AGPL-3.0（随上游 Maia-3） | Hugging Face |
