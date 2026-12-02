pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        id("com.android.application") version "8.7.3"
        id("org.jetbrains.kotlin.android") version "2.1.0"
        id("org.jetbrains.kotlin.jvm") version "2.1.0"
        id("org.jetbrains.kotlin.plugin.compose") version "2.1.0"
        id("org.jetbrains.kotlin.plugin.serialization") version "2.1.0"
        id("org.jetbrains.compose") version "1.7.3"
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "CryptarabiaDashboard"
include(":core")
// CORE_ONLY=1 builds and tests the pure-Kotlin :core module alone (no Android SDK, no Compose).
// SKIP_ANDROID=1 leaves out the Android app (used by the Windows build).
if (System.getenv("CORE_ONLY") != "1") {
    if (System.getenv("SKIP_ANDROID") != "1") include(":app")
    include(":desktop")
}
