plugins { alias(libs.plugins.kotlin.jvm) }

kotlin { jvmToolchain(21) }

dependencies {
    implementation(project(":core-chess"))
    implementation(project(":openings"))
    testImplementation(libs.kotlin.test)
}
