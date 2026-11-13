plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
}

dependencies {
    implementation(project(":dittocad-numbers"))
    implementation(project(":dittocad-model"))
    implementation(project(":dittocad-exchange"))
    implementation(project(":dittocad-drawing"))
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

/**
 * Times opening, editing, undoing and drawing the 25-plate part alone: `gradlew :dittocad-bench:platesBench`. Results go
 * to build/bench, with the part itself as build/bench/plates.dittocad.
 */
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

/**
 * Times opening one STEP file, solid by solid: `gradlew :dittocad-bench:stepBench -Pstep=<file> [-PstepLimit=<seconds>]`.
 * The file is only read. Results go to build/bench/step.md.
 */
val stepBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Times reading a STEP file's solids one by one and writes build/bench/step.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step.md").get().asFile
    val file = providers.gradleProperty("step")
    val limit = providers.gradleProperty("stepLimit").orElse("120")
    argumentProviders.add(CommandLineArgumentProvider { listOf(output.path, "step", file.get(), limit.get()) })
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/**
 * Times opening one STEP file whole, as the app opens it, its pieces side by side and one after another:
 * `gradlew :dittocad-bench:stepOpenBench -Pstep=<file> [-PstepChord=<mm>]`.
 * The file is only read. Results go to build/bench/step-open.md.
 */
val stepOpenBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Times opening a STEP file whole, side by side and one after another, and writes build/bench/step-open.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-open.md").get().asFile
    val file = providers.gradleProperty("step")
    val chord = providers.gradleProperty("stepChord").orElse("0.02")
    argumentProviders.add(CommandLineArgumentProvider { listOf(output.path, "stepOpen", file.get(), chord.get()) })
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/**
 * Counts the work of drawing one STEP file's first part, its standard views made, made again unchanged and made again with
 * its first solid moved: `gradlew :dittocad-bench:stepDrawingBench -Pstep=<file> [-PstepMoved=<length>]`.
 * The file is only read. Results go to build/bench/step-drawing.md.
 */
val stepDrawingBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Counts the work of drawing a STEP file's first part and writes build/bench/step-drawing.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-drawing.md").get().asFile
    val file = providers.gradleProperty("step")
    val moved = providers.gradleProperty("stepMoved").orElse("1 mm")
    argumentProviders.add(CommandLineArgumentProvider { listOf(output.path, "stepDrawing", file.get(), moved.get()) })
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/**
 * Moves a face of each kind of each solid of one STEP file that has a B-spline face, and finds how far it goes:
 * `gradlew :dittocad-bench:stepMoveBench -Pstep=<file> [-PstepLimit=<seconds>] [-PstepOnly=4,16]`.
 * The file is only read. Results go to build/bench/step-move.md.
 */
val stepMoveBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Moves faces of a STEP file's solids with B-spline faces and writes build/bench/step-move.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-move.md").get().asFile
    val file = providers.gradleProperty("step")
    val limit = providers.gradleProperty("stepLimit").orElse("60")
    val only = providers.gradleProperty("stepOnly").orElse("")
    argumentProviders.add(CommandLineArgumentProvider { listOf(output.path, "stepMove", file.get(), limit.get(), only.get()) })
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/**
 * Says, curve by curve, what the two faces a failed cut of a STEP file's solid names meet in:
 * `gradlew :dittocad-bench:stepMeetBench -Pstep=<file> [-PstepLimit=<seconds>] [-PstepOnly=4,16]`.
 * The file is only read. Results go to build/bench/step-meet.md.
 */
val stepMeetBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Says what the faces a failed cut of a STEP file's solid names meet in and writes build/bench/step-meet.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-meet.md").get().asFile
    val file = providers.gradleProperty("step")
    val limit = providers.gradleProperty("stepLimit").orElse("60")
    val only = providers.gradleProperty("stepOnly").orElse("")
    argumentProviders.add(CommandLineArgumentProvider { listOf(output.path, "stepMeet", file.get(), limit.get(), only.get()) })
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/**
 * Says where the kernel is while a STEP file's solids are cut or their faces moved, by looking at its threads:
 * `gradlew :dittocad-bench:stepProfileBench -Pstep=<file> [-PstepAsk=stepCut|stepMove] [-PstepLimit=<seconds>] [-PstepOnly=4,16]`.
 * The file is only read. Results go to build/bench/step-profile.md.
 */
val stepProfileBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Says where the kernel works while a STEP file's solids are cut or moved and writes build/bench/step-profile.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-profile.md").get().asFile
    val file = providers.gradleProperty("step")
    val limit = providers.gradleProperty("stepLimit").orElse("60")
    val only = providers.gradleProperty("stepOnly").orElse("")
    val ask = providers.gradleProperty("stepAsk").orElse("stepCut")
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(output.path, "stepProfile", file.get(), limit.get(), only.get(), ask.get())
        },
    )
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/**
 * Counts one STEP file's B-spline faces by kind and cuts each solid that has one in two, three ways:
 * `gradlew :dittocad-bench:stepCutBench -Pstep=<file> [-PstepLimit=<seconds>] [-PstepOnly=4,16]`.
 * The file is only read. Results go to build/bench/step-cut.md.
 */
val stepCutBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Cuts a STEP file's solids with B-spline faces in two and writes build/bench/step-cut.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-cut.md").get().asFile
    val file = providers.gradleProperty("step")
    val limit = providers.gradleProperty("stepLimit").orElse("60")
    val only = providers.gradleProperty("stepOnly").orElse("")
    argumentProviders.add(CommandLineArgumentProvider { listOf(output.path, "stepCut", file.get(), limit.get(), only.get()) })
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/**
 * Times meshing one STEP file's solids one by one:
 * `gradlew :dittocad-bench:stepMeshBench -Pstep=<file> [-PstepLimit=<seconds>] [-PstepChord=<mm>] [-PstepOnly=4,16]`.
 * The file is only read. Results go to build/bench/step-mesh.md.
 */
val stepMeshBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Times meshing a STEP file's solids one by one and writes build/bench/step-mesh.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-mesh.md").get().asFile
    val file = providers.gradleProperty("step")
    val limit = providers.gradleProperty("stepLimit").orElse("60")
    val chord = providers.gradleProperty("stepChord").orElse("0.02")
    val only = providers.gradleProperty("stepOnly").orElse("")
    val faces = providers.gradleProperty("stepFaces").orElse("")
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(output.path, "stepMesh", file.get(), limit.get(), chord.get(), only.get(), faces.get())
        },
    )
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}
