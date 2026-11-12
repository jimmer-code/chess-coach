import java.util.Properties

plugins { alias(libs.plugins.android.library) }

// ---- Stockfish 原生编译 ----
// 源码由 scripts/fetch-stockfish.sh 下载校验到 build-src/（不进 Git），
// 用 Stockfish 自己的 Makefile + NDK 交叉编译成 arm64-v8a 可执行文件，
// 再以 libstockfish.so 的名字放进 jniLibs，安装时被解压到 nativeLibraryDir。
val sfTag = "sf_19"
val sfSourceDir = layout.projectDirectory.dir("build-src/Stockfish-$sfTag/src")
val sfLibName = "libstockfish.so"
val sfArch = "armv8-dotprod"
// 本机 28.2.13676358 目录不完整，固定用这个完整版本
val sfNdkVersion = "28.0.13004108"

val projectProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val androidSdkDir = File(
    projectProps.getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME")
    ?: System.getenv("ANDROID_SDK_ROOT")
    ?: error("找不到 Android SDK：请在 local.properties 里设置 sdk.dir"),
)
val ndkToolchainBin = File(androidSdkDir, "ndk/$sfNdkVersion/toolchains/llvm/prebuilt")
    .listFiles()
    ?.firstOrNull()
    ?.let { File(it, "bin") }
    ?.absolutePath
    ?: error("找不到 NDK $sfNdkVersion 的 llvm 工具链")

val nativeLibOutput = layout.buildDirectory.map { it.file("stockfish-jni/arm64-v8a/$sfLibName") }

android {
    namespace = "app.chessy.sf"
    compileSdk = 36
    ndkVersion = sfNdkVersion
    defaultConfig {
        minSdk = 33
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // 可执行文件必须真的落到 nativeLibraryDir 才能 ProcessBuilder 启动，
    // 所以要求安装时解压原生库（不留在 APK 里直接映射）。
    packaging {
        jniLibs.useLegacyPackaging = true
        jniLibs.keepDebugSymbols += "**/libstockfish.so"
    }
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("stockfish-jni").get().asFile)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

val fetchStockfish = tasks.register<Exec>("fetchStockfish") {
    group = "stockfish"
    description = "下载并校验 Stockfish $sfTag 源码和 NNUE 网络"
    workingDir = layout.projectDirectory.asFile
    commandLine("bash", "scripts/fetch-stockfish.sh")
    inputs.file(layout.projectDirectory.file("scripts/fetch-stockfish.sh"))
    outputs.dir(layout.projectDirectory.dir("build-src/Stockfish-$sfTag/src"))
}

val buildStockfishNative = tasks.register<Exec>("buildStockfishNative") {
    group = "stockfish"
    description = "用 NDK 交叉编译 Stockfish（arm64-v8a, $sfArch），输出 libstockfish.so"
    dependsOn(fetchStockfish)

    workingDir = sfSourceDir.asFile
    // make 自己的增量判断依赖源码和网络文件的 mtime；Gradle 这层再做一次 up-to-date 检查，
    // 源码没变就直接跳过，不重编。
    inputs.dir(sfSourceDir)
    inputs.file(layout.projectDirectory.file("scripts/fetch-stockfish.sh"))
    outputs.file(nativeLibOutput)

    environment("PATH", "$ndkToolchainBin:" + (System.getenv("PATH") ?: ""))
    commandLine(
        "bash",
        "-c",
        "make -j${Runtime.getRuntime().availableProcessors()} build ARCH=$sfArch COMP=ndk" +
            " && make -s strip ARCH=$sfArch COMP=ndk",
    )

    doLast {
        val built = sfSourceDir.file("stockfish").asFile
        check(built.isFile) { "编译成功但没有找到产物：${built.absolutePath}" }
        val target = nativeLibOutput.get().asFile
        target.parentFile.mkdirs()
        built.copyTo(target, overwrite = true)
        // 可执行文件的权限位对打包没影响，APK 里统一是 0755
        target.setExecutable(true, false)
        logger.lifecycle("Stockfish 可执行文件：${target.absolutePath}（${target.length() / 1024 / 1024} MB）")
    }
}

// 打包 APK / AAR 之前必须先把原生库编出来
tasks.named("preBuild") { dependsOn(buildStockfishNative) }
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("JniLibFolders") }
    .configureEach { dependsOn(buildStockfishNative) }

dependencies {
    implementation(project(":core-chess"))
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.kotlin.test)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.kotlin.test)
}
