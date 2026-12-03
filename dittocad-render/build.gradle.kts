import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
    jvm()

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        d8()
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":dittocad-viewport"))
            implementation("de.fabmax.kool:kool-core:0.20.0-SNAPSHOT")
        }
        jvmMain.dependencies {
            // WebGPU on the desktop, through wgpu: D3D12, Vulkan or Metal underneath.
            implementation("de.fabmax.kool:kool-backend-wgpu4k:0.20.0-SNAPSHOT")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:${libs.versions.kotlinx.coroutines.get()}")
            // Skia, as the app draws with it: frames read back are shown as its images.
            api("org.jetbrains.skiko:skiko-awt:${libs.versions.skiko.get()}")
        }
        // Tests check solids where they stand and meshes where they are drawn ([InPart], [MeshPlacing]).
        jvmTest.languageSettings {
            optIn("dittocad.viewport.InPart")
            optIn("dittocad.viewport.MeshPlacing")
        }
        jvmTest.dependencies {
            runtimeOnly(libs.skiko.windows)
            runtimeOnly(libs.skiko.linux)
            runtimeOnly(libs.skiko.macos.x64)
            runtimeOnly(libs.skiko.macos.arm64)
            implementation(kotlin("test"))
            // Compose's snapshots, as the app writes them, to check kool never sends them on from its thread.
            implementation("org.jetbrains.compose.runtime:runtime:${libs.versions.compose.get()}")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:${libs.versions.kotlinx.coroutines.get()}")
        }
    }
}

tasks.named<Test>("jvmTest") {
    systemProperty("java.awt.headless", "true")
    // As the app runs: a test JVM has assertions on, and with them coroutines name every thread they resume on, which
    // FrameAllocationTest would count as a frame's own allocation.
    systemProperty("kotlinx.coroutines.debug", "off")
    // kool extracts its native libraries here rather than the machine's temp folder.
    systemProperty("org.lwjgl.system.SharedLibraryExtractPath", layout.buildDirectory.dir("native").get().asFile.path)
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    // wgpu's native library as the root build makes it, put once for every test JVM (wgpuLibrary) and ahead of
    // wgpu4k's own copy on the classpath (wgpuLibraryJar).
    dependsOn(rootProject.tasks.named("wgpuLibrary"))
    systemProperty("java.library.path", rootProject.layout.buildDirectory.dir("native/wgpu").get().asFile.path)
    classpath = rootProject.files(rootProject.tasks.named("wgpuLibraryJar")) + classpath
}
