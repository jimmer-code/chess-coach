plugins { alias(libs.plugins.android.library) }

android {
    namespace = "app.chessy.maia"
    compileSdk = 36
    defaultConfig {
        minSdk = 33
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    // 模型 onnx 体积大，不打进压缩产物（ORT 直接 mmap 读，省一次解压）
    androidResources { noCompress += "onnx" }
}

dependencies {
    implementation(libs.onnxruntime.android)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.serialization.json)
    // JVM 单元测试用桌面版 ORT 跑同一个 ONNX 文件（经 URLClassLoader 隔离，避免与安卓 AAR 类冲突）
    testImplementation(libs.onnxruntime.desktop)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

// 对齐测试在运行时按路径读取模型文件：把它声明为测试输入，避免构建缓存在模型缺失时复用旧结果。
tasks.withType<Test>().configureEach {
    inputs.files(fileTree("src/main/assets/maia")).withPropertyName("maiaModel").optional()
}
