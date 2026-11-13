import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

// Personal sideload build: LLM gateway client keys come from local.properties (never committed).
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun lp(key: String) = (localProps.getProperty(key) ?: "").trim()

android {
    namespace = "app.chessy"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.chessy"
        minSdk = 33
        targetSdk = 36
        versionCode = 14
        versionName = "0.6.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += "arm64-v8a" }
        buildConfigField("String", "CMD_GATEWAY_KEY", "\"${lp("cmd.key")}\"")
        buildConfigField("String", "OPENCODE_GATEWAY_KEY", "\"${lp("opencode.key")}\"")
        // 在线更新地址里的随机目录（tools/publish_update.sh 发布到同一个目录）；空 = 不检查更新
        buildConfigField("String", "UPDATE_PATH", "\"${lp("update.secret")}\"")
        manifestPlaceholders["appLabel"] = "@string/app_name"
        // 视角对比用的测试版：-Pchessy.testLabel=xxx 会装成另一个 App（包名加后缀、不检查在线更新），
        // 能和正式版并排装在手机上
        (findProperty("chessy.testLabel") as String?)?.let { label ->
            applicationIdSuffix = ".test"
            manifestPlaceholders["appLabel"] = label
            buildConfigField("String", "UPDATE_PATH", "\"\"")
        }
    }
    signingConfigs {
        create("release") {
            storeFile = file(System.getProperty("user.home") + "/.android/debug.keystore")
            storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android"
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    // Stockfish 是打包成 libstockfish.so 的可执行文件，要从 nativeLibraryDir 启动，所以原生库必须解压到磁盘。
    packaging { jniLibs.useLegacyPackaging = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    implementation(project(":core-chess"))
    implementation(project(":openings"))
    implementation(project(":coach"))
    implementation(project(":llm"))
    implementation(project(":puzzles"))
    implementation(project(":engine-maia"))
    implementation(project(":engine-sf"))

    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.compose.material.icons.extended)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.kotlin.test)
    debugImplementation(libs.compose.ui.test.manifest)
}

// Room schema 导出到 app/schemas/（进 Git，审查表结构用）
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
