import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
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
            api(project(":dittocad-kernel"))
            api(project(":dittocad-exchange"))
            implementation(project(":dittocad-constraints"))
            api(project(":dittocad-code"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.snakeyaml.engine.kmp)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(project(":dittocad-code-kotlin"))
        }
    }
}
