import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

// Kotlin scripts: the front end that reads them with kotl, the Kotlin interpreter, and turns what they declare into the
// boundary's structures. Common code, so scripts run in the app itself on the desktop and in the browser alike.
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
            api(project(":dittocad-code"))
            implementation(libs.kotl.interpreter)
            implementation(libs.kotl.stdlib)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(project(":dittocad-model"))
            // The model's serializable types, which the tests name, are read with their serializers' supertypes.
            implementation(libs.kotlinx.serialization.json)
        }
    }
}
