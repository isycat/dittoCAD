import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

// The browser's STEP worker: a Web Worker of its own, so reading and writing STEP never holds up the page. Its module is
// the model, the kernel, the exchange and the Kotlin scripts, without Compose; requests and answers cross as text.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("dittocad-exchange-worker")
        d8()
        binaries.executable()
    }

    sourceSets {
        wasmJsMain.dependencies {
            implementation(project(":dittocad-model"))
            implementation(project(":dittocad-code-kotlin"))
        }
    }
}
