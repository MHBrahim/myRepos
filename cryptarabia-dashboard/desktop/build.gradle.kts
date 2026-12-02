import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    // UI, charts and dashboard logic shared with the Android app.
    sourceSets["main"].kotlin.srcDir("../shared-ui/src/main/kotlin")
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
}

compose.desktop {
    application {
        mainClass = "com.cryptarabia.dashboard.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Cryptarabia Live"
            packageVersion = "1.0.0"
            description = "Tableau de bord Facebook en direct pour Cryptarabia"
            vendor = "Cryptarabia"
            includeAllModules = true
            windows {
                iconFile.set(project.file("icon.ico"))
                menuGroup = "Cryptarabia"
                shortcut = true
                menu = true
                perUserInstall = true
                dirChooser = true
                // Fixed so new versions upgrade the installed one instead of installing side by side.
                upgradeUuid = "6f1d1c2e-4b8a-4f0e-9b5e-3c7a2d9e8f41"
            }
        }
    }
}
