pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "racing-game"

// Engine is pure Kotlin. The Android app module arrives with the ui/ work;
// add include(":app") here when ui/ lands (shared file — agree before editing).
include(":engine")
