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

// F3D archives others published, kept out of the repository: every entry of each read and checked, on asking.
val f3dSamples = "dittocad.exchange.archive.F3dArchivesCheck"
val supportWall = "dittocad.exchange.step.SupportWallCheck"

tasks.named<Test>("jvmTest") {
    filter {
        excludeTestsMatching(samples)
        excludeTestsMatching(f3dSamples)
        excludeTestsMatching(supportWall)
    }
}

tasks.register<Test>("supportWall") {
    description = "Checks the four walls of the hollow drill support in -Psupport=<wabeco_009.step>."
    group = "verification"
    val jvmTest = tasks.named<Test>("jvmTest")
    testClassesDirs = jvmTest.get().testClassesDirs
    classpath = jvmTest.get().classpath
    useJUnitPlatform()
    filter { includeTestsMatching(supportWall) }
    val support = rootProject.file(providers.gradleProperty("support").getOrElse("build/wabeco_009.step"))
    inputs.file(support)
    systemProperty("dittocad.support", support.absolutePath)
}

tasks.register<Test>("f3dSamples") {
    description = "Reads every .f3d in -Pf3d=<folder> (default build/f3d-samples) and checks each entry against its CRC-32."
    group = "verification"
    val jvmTest = tasks.named<Test>("jvmTest")
    testClassesDirs = jvmTest.get().testClassesDirs
    classpath = jvmTest.get().classpath
    useJUnitPlatform()
    filter { includeTestsMatching(f3dSamples) }
    systemProperty("dittocad.f3d.samples", providers.gradleProperty("f3d").getOrElse("build/f3d-samples"))
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
}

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
