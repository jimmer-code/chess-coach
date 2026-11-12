# ONNX Runtime：JNI 代码按名字查找 Java 类和方法（OnnxTensor、OrtSession$Result 等），
# R8 改名或删掉后会在第一次推理时 SIGABRT（"JNI DETECTED ERROR ... java_class == null"）。
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
