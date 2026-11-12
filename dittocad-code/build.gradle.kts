import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

// The boundary every language front end builds against: what a script produces (parameters, bodies, the instructions
// the window makes too, controls with their places in the source) and what the model evaluates. Common code.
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
            api(project(":dittocad-numbers"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
