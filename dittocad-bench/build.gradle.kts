plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":dittocad-numbers"))
    implementation(project(":dittocad-model"))
    implementation(project(":dittocad-code-kotlin"))
    implementation(project(":dittocad-viewport"))
    implementation(project(":dittocad-constraints"))
}

application {
    mainClass.set("dittocad.bench.BenchmarksKt")
}

/** Times the slice's operations on this machine: `gradlew :dittocad-bench:bench`. Results go to build/bench. */
val bench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Times kernel, model, viewport and solver operations and writes build/bench/results.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/results.md").get().asFile
    args(output.path)
    maxHeapSize = "1g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/** Times the scripts alone, compiling and running: `gradlew :dittocad-bench:scriptBench`. Results go to build/bench. */
val scriptBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Times compiling and running Kotlin scripts and writes build/bench/scripts.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/scripts.md").get().asFile
    args(output.path, "scripts")
    // `-PbenchJvmArgs=...` passes JVM options, as a flight recording to profile with.
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "1g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/** Times the kernel's operations and the scale cases alone: `gradlew :dittocad-bench:kernelBench`. Results go to build/bench. */
val kernelBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Times Booleans, meshing and the scale cases and writes build/bench/kernel.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/kernel.md").get().asFile
    args(output.path, "kernel")
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "1g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/** Times opening, editing and undoing on the 25-plate part alone: `gradlew :dittocad-bench:platesBench`. Results go to build/bench. */
val platesBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Times the 25-plate part of owner report 276 and writes build/bench/plates.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/plates.md").get().asFile
    args(output.path, "plates")
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "1g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}
