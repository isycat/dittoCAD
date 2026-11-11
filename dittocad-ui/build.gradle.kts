import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

// The interface, common to every platform: the desktop (dittocad-desktop) and the browser each wrap it thinly.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    jvmToolchain(21)
    jvm()

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        d8()
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":dittocad-model"))
            api(project(":dittocad-code-kotlin"))
            api(project(":dittocad-viewport"))
            api(project(":dittocad-constraints"))
            api(libs.compose.foundation)
            api(libs.compose.material3)
            api(libs.compose.lib)
            implementation(libs.compose.icons)
        }
        jvmTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.compose.ui.test)
            implementation(libs.kotlinx.coroutines.swing)
            runtimeOnly(libs.skiko.windows)
            runtimeOnly(libs.skiko.linux)
            runtimeOnly(libs.skiko.macos.x64)
            runtimeOnly(libs.skiko.macos.arm64)
        }
    }
}

// Tests never open a window or touch the machine's keyboard and mouse.
// The interface's tests are the build's slowest on the JVM (about 450 s of test time): four forks rather than two.
tasks.named<Test>("jvmTest") {
    systemProperty("java.awt.headless", "true")
    maxParallelForks = 4
}
