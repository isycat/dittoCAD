import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

// Exact numbers and the one formatter, common to every platform: the kernel, the model, the viewport and the interface
// all use it, and it uses nothing of dittoCAD.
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

    // dittoTRACE's kernel runs without a virtual machine on every desktop.
    linuxX64()
    linuxArm64()
    mingwX64()
    macosArm64()

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
