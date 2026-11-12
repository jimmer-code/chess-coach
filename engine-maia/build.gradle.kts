plugins { alias(libs.plugins.android.library) }

android {
    namespace = "app.chessy.maia"
    compileSdk = 36
    defaultConfig {
        minSdk = 33
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    implementation(project(":core-chess"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.kotlin.test)
}
