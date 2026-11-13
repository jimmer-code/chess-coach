pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "Chessy"

// Pure Kotlin (JVM) modules
include(":core-chess", ":openings", ":coach", ":llm", ":puzzles")
// Android modules
include(":engine-maia", ":engine-sf", ":app")
