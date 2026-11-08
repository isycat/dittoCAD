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
