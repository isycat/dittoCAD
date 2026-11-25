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
            api(project(":dittocad-numbers"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

// What a test counts of the bytes a thread allocates turns on how the JIT compiled the code it runs, and every test run
// before it in the same JVM shapes that: a test whose solid's feet are carried past a patch's side left the dip search
// 2,558 bytes a point rather than 976. Those tests run in a JVM of their own, all of them after the rest whatever tests
// were asked for: they take seconds.
val allocationTests = listOf("**/*GarbageJvmTest*", "**/EvaluationScratchJvmTest*", "**/TraceKeptJvmTest*")
val jvmTest = tasks.named<Test>("jvmTest")
val jvmAllocationTest = tasks.register<Test>("jvmAllocationTest") {
    description = "Runs the JVM tests that count the bytes allocated, in a JVM of their own."
    group = "verification"
    testClassesDirs = jvmTest.get().testClassesDirs
    classpath = jvmTest.get().classpath
    javaLauncher = jvmTest.get().javaLauncher
    useJUnitPlatform()
    include(allocationTests)
    filter.isFailOnNoMatchingTests = false
}
jvmTest.configure {
    exclude(allocationTests)
    filter.isFailOnNoMatchingTests = false
    finalizedBy(jvmAllocationTest)
}
