import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
    jvm()
    // The viewport draws and finds keys on meshes: it reads where they are drawn and where their solids stand throughout ([MeshPlacing], [InPart]).
    compilerOptions { optIn.addAll("dittocad.viewport.MeshPlacing", "dittocad.viewport.InPart") }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        d8()
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":dittocad-kernel"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
