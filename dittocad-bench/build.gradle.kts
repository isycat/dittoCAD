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
    implementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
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
    providers.gradleProperty("wabeco").orNull?.let { systemProperty("dittocad.wabeco", it) }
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
    description = "Times the 25-plate part of regression case 276 and writes build/bench/plates.md."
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
 * Times opening STEP files stage by stage, the median of several runs, and lists what each read refused, left out or
 * found: `gradlew :dittocad-bench:stepOpenBench "-Pstep=<file>;<file>" [-PstepRuns=7] [-PstepChord=<mm>]`.
 * The files are only read. Results go to build/bench/step-open.md.
 */
val stepOpenBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Times opening STEP files stage by stage and writes build/bench/step-open.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-open.md").get().asFile
    val file = providers.gradleProperty("step")
    val runs = providers.gradleProperty("stepRuns").orElse("7")
    val chord = providers.gradleProperty("stepChord").orElse("0.02")
    argumentProviders.add(CommandLineArgumentProvider { listOf(output.path, "stepOpen", file.get(), runs.get(), chord.get()) })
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
 * Moves every flat face, or every cylinder that is not a fillet, of each solid of one STEP file out and in, by each of a
 * few distances in turn where the longer is refused, and counts the refusals by solid and by kind:
 * `gradlew :dittocad-bench:stepMoveAudit -Pstep=<file> [-PauditKind=plane|cylinder] [-PauditBy=0.5,0.05,0.005]
 * [-PauditSolids=Boitier/25;Ecrou] [-PauditFaces=.face71] [-PauditThreads=4]`.
 * The file is only read. Results go to build/bench/step-move-audit-<kind>.md.
 */
val stepMoveAudit by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Moves every flat face or cylinder of a STEP file's solids and writes build/bench/step-move-audit-<kind>.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val file = providers.gradleProperty("step")
    val kind = providers.gradleProperty("auditKind").orElse("plane")
    val bench = layout.buildDirectory.dir("bench")
    val output = kind.flatMap { named -> bench.map { it.file("step-move-audit-$named.md") } }
    val by = providers.gradleProperty("auditBy").orElse("0.5,0.05,0.005")
    val solids = providers.gradleProperty("auditSolids").orElse("")
    val faces = providers.gradleProperty("auditFaces").orElse("")
    val threads = providers.gradleProperty("auditThreads").orElse("1")
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(output.get().asFile.path, "stepMoveAudit", file.get(), kind.get(), by.get(), solids.get(), faces.get(), threads.get())
        },
    )
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.upToDateWhen { false }
}

/**
 * Deletes every face of each solid of one STEP file on its own, as Delete on a picked face does, and counts what is
 * made and what is refused, by kind:
 * `gradlew :dittocad-bench:stepDeleteAudit -Pstep=<file> [-PauditSolids=Boitier/25;Ecrou] [-PauditFaces=.face71] [-PauditThreads=4]`.
 * The file is only read. Results go to build/bench/step-delete-audit.md.
 */
val stepDeleteAudit by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Deletes every face of a STEP file's solids on its own and writes build/bench/step-delete-audit.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val file = providers.gradleProperty("step")
    val output = layout.buildDirectory.file("bench/step-delete-audit.md")
    val solids = providers.gradleProperty("auditSolids").orElse("")
    val faces = providers.gradleProperty("auditFaces").orElse("")
    val threads = providers.gradleProperty("auditThreads").orElse("1")
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(output.get().asFile.path, "stepDeleteAudit", file.get(), solids.get(), faces.get(), threads.get())
        },
    )
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.upToDateWhen { false }
}

/**
 * Pulls every flat face of the named solids of one STEP file out and in, and counts what each pull says:
 * `gradlew :dittocad-bench:stepPullBench -Pstep=<file> -PstepOnly=2,7 [-PstepLimit=<seconds>]`.
 * The file is only read. Results go to build/bench/step-pull.md.
 */
val stepPullBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Pulls every flat face of a STEP file's named solids and writes build/bench/step-pull.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-pull.md").get().asFile
    val file = providers.gradleProperty("step")
    val limit = providers.gradleProperty("stepLimit").orElse("20")
    val only = providers.gradleProperty("stepOnly").orElse("")
    argumentProviders.add(CommandLineArgumentProvider { listOf(output.path, "stepPull", file.get(), limit.get(), only.get()) })
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/**
 * Lists every flat face of the named solids of one STEP file that a pull does not move, with what the pull said and the
 * faces round it: `gradlew :dittocad-bench:stepRefusedBench -Pstep=<file> -PstepOnly=2,7 [-PstepLimit=<seconds>]
 * [-PstepPull=<millimetres>]`, half a millimetre where no pull is given. The file is only read. Results go to
 * build/bench/step-refused.md.
 */
val stepRefusedBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Lists the flat faces of a STEP file's named solids that a pull does not move and writes build/bench/step-refused.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-refused.md").get().asFile
    val file = providers.gradleProperty("step")
    val limit = providers.gradleProperty("stepLimit").orElse("20")
    val only = providers.gradleProperty("stepOnly").orElse("")
    val pull = providers.gradleProperty("stepPull").orElse("0.5")
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(output.path, "stepRefused", file.get(), limit.get(), only.get(), pull.get())
        },
    )
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/**
 * Moves one face of the named solids of one STEP file a few times over, and counts the time and the bodies built:
 * `gradlew :dittocad-bench:stepFaceBench -Pstep=<file> -PstepOnly=7 -PstepFace=face121 -PstepPull=-0.5 [-PstepLimit=<seconds>]`.
 * The file is only read. Results go to build/bench/step-face.md.
 */
val stepFaceBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Moves one face of a STEP file's named solids a few times over and writes build/bench/step-face.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-face.md").get().asFile
    val file = providers.gradleProperty("step")
    val limit = providers.gradleProperty("stepLimit").orElse("20")
    val only = providers.gradleProperty("stepOnly").orElse("")
    val face = providers.gradleProperty("stepFace")
    val pull = providers.gradleProperty("stepPull").orElse("0.5")
    argumentProviders.add(
        CommandLineArgumentProvider { listOf(output.path, "stepFace", file.get(), limit.get(), only.get(), face.get(), pull.get()) },
    )
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/**
 * Drags a round pocket over the largest face of each kind of the solids of one STEP file, and times each step's cut and
 * mesh, the changed faces meshed whole and patched:
 * `gradlew :dittocad-bench:stepDragBench -Pstep=<file> [-PstepOnly=2,7] [-PstepLimit=<seconds>] [-PstepChord=<mm>]`.
 * The file is only read. Results go to build/bench/step-drag.md.
 */
val stepDragBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Drags a pocket over the faces of a STEP file's solids and writes build/bench/step-drag.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-drag.md").get().asFile
    val file = providers.gradleProperty("step")
    val limit = providers.gradleProperty("stepLimit").orElse("120")
    val only = providers.gradleProperty("stepOnly").orElse("")
    val chord = providers.gradleProperty("stepChord").orElse("0.02")
    argumentProviders.add(CommandLineArgumentProvider { listOf(output.path, "stepDrag", file.get(), limit.get(), only.get(), chord.get()) })
    jvmArgs(providers.gradleProperty("benchJvmArgs").orNull?.split(" ").orEmpty())
    maxHeapSize = "4g"
    outputs.file(output)
    outputs.upToDateWhen { false }
}

/**
 * Asks every face of the named solids of one STEP file how far it goes, and counts the time and the bodies built:
 * `gradlew :dittocad-bench:stepReachBench -Pstep=<file> -PstepOnly=2,7 [-PstepLimit=<seconds>]`.
 * The file is only read. Results go to build/bench/step-reach.md.
 */
val stepReachBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Asks every face of a STEP file's named solids how far it goes and writes build/bench/step-reach.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-reach.md").get().asFile
    val file = providers.gradleProperty("step")
    val limit = providers.gradleProperty("stepLimit").orElse("20")
    val only = providers.gradleProperty("stepOnly").orElse("")
    argumentProviders.add(CommandLineArgumentProvider { listOf(output.path, "stepReach", file.get(), limit.get(), only.get()) })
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
 * `gradlew :dittocad-bench:stepProfileBench -Pstep=<file> [-PstepAsk=stepCut|stepMove] [-PstepLimit=<seconds>] [-PstepOnly=4,16]`,
 * or one face moved with `-PstepAsk=stepFace -PstepOnly=7 -PstepMore=face121,-0.5`: what else the ask takes, between commas.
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
    val more = providers.gradleProperty("stepMore").orElse("")
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(output.path, "stepProfile", file.get(), limit.get(), only.get(), ask.get()) +
                more.get().split(',').filter(String::isNotEmpty)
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
 * Meshes every face of one STEP file and lists those whose mesh area differs from the area their loops enclose:
 * `gradlew :dittocad-bench:stepAuditBench -Pstep=<file> [-PstepLimit=<seconds>] [-PstepChord=<mm>]`.
 * The file is only read. Results go to build/bench/step-audit.md.
 */
val stepAuditBench by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Lists the faces of a STEP file whose mesh does not cover what their loops enclose; writes build/bench/step-audit.md."
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("dittocad.bench.BenchmarksKt")
    val output = layout.buildDirectory.file("bench/step-audit.md").get().asFile
    val file = providers.gradleProperty("step")
    val limit = providers.gradleProperty("stepLimit").orElse("60")
    val chord = providers.gradleProperty("stepChord").orElse("0.02")
    argumentProviders.add(CommandLineArgumentProvider { listOf(output.path, "stepAudit", file.get(), limit.get(), chord.get()) })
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

/**
 * Installs the kernel comparison's dittoCAD runner, its classes and the JVM that runs them, for
 * tools/bench-install/run.ps1 to start once per case: `gradlew :dittocad-bench:benchInstall`. Nothing depends on
 * it; it is run only by hand. Writes build/bench-install/lib and build/bench-install/java.txt.
 */
val benchInstall by tasks.registering(Sync::class) {
    group = "verification"
    description = "Installs the kernel comparison's dittoCAD runner for tools/bench-install/run.ps1."
    from(tasks.named("jar"))
    from(sourceSets["main"].runtimeClasspath.filter { it.isFile })
    into(layout.buildDirectory.dir("bench-install/lib"))
    val launcher = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(libs.versions.jdk.get().toInt())) }
    val java = layout.buildDirectory.file("bench-install/java.txt")
    doLast { java.get().asFile.writeText(launcher.get().executablePath.asFile.absolutePath) }
}
