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
            api(project(":dittocad-kernel"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

// The STEP samples tools/step-check reads with another kernel: written on asking, not in every test run, which they slow by minutes.
val samples = "dittocad.exchange.step.StepSamplesTest"

tasks.named<Test>("jvmTest") { filter { excludeTestsMatching(samples) } }

tasks.register<Test>("stepSamples") {
    description = "Writes the STEP samples tools/step-check reads with another kernel into build/step-samples."
    group = "verification"
    val jvmTest = tasks.named<Test>("jvmTest")
    testClassesDirs = jvmTest.get().testClassesDirs
    classpath = jvmTest.get().classpath
    useJUnitPlatform()
    filter { includeTestsMatching(samples) }
    outputs.upToDateWhen { false }
}
