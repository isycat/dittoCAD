package dittocad.bench

import dittocad.code.ControlId
import dittocad.code.ControlValue
import dittocad.code.kotlin.KotlinScripts
import dittocad.constraints.Assembly
import dittocad.constraints.AssemblySolver
import dittocad.constraints.PartId
import dittocad.constraints.Reference
import dittocad.constraints.Relation
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.viewport.Camera
import dittocad.viewport.DepthOrder
import dittocad.viewport.Look
import dittocad.viewport.Painter
import dittocad.viewport.Rasterizer
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import java.io.File
import kotlin.random.Random
import kotlin.system.exitProcess

private fun box(x: Double, y: Double, z: Double, at: Vec3 = Vec3.ZERO, name: String = "box"): Body =
    Solids.box(Vec3(x, y, z), name, Frame(at, Vec3.X, Vec3.Y)).orThrow()

private val plate = box(60.0, 40.0, 20.0)
private val drill = Solids.cylinder(6.0, 40.0, "drill", Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow()
private val drilled = Booleans.subtract(plate, drill).orThrow()

private fun kernelTimings(): List<Timing> {
    val random = Random(2026)
    fun gridBox() = box(
        random.nextInt(1, 4) * GRID,
        random.nextInt(1, 4) * GRID,
        random.nextInt(1, 4) * GRID,
        Vec3(random.nextInt(0, 4) * GRID, random.nextInt(0, 4) * GRID, random.nextInt(0, 4) * GRID),
    )
    val pairs = List(GRID_CASES) { gridBox() to gridBox() }
    return listOf(
        time("box minus through cylinder (Boolean)") { Booleans.subtract(plate, drill).orThrow() },
        time("union of two overlapping boxes (Boolean)") {
            Booleans.union(box(10.0, 10.0, 10.0), box(10.0, 10.0, 10.0, Vec3(5.0, 5.0, 5.0))).orThrow()
        },
        time("$GRID_CASES grid box pairs: union, intersection, subtraction", warmups = 2, runs = 5) {
            pairs.forEach { (a, b) ->
                Booleans.union(a, b).orThrow()
                Booleans.intersect(a, b).orThrow()
                Booleans.subtract(a, b).orThrow()
            }
        },
        time("mesh drilled plate, 0.02 mm chord") { Tessellator(CHORD).mesh(drilled).orThrow() },
    )
}

/** Two blocks and one hole through both, as the scenario test checks. */
private fun scenario(hole: String): Part {
    val block = ProfileDefinition.Rectangle("40 mm", "40 mm")
    val cut = ExtrudeFeature(
        ProfileDefinition.Circle("hole"),
        "-30 mm",
        origin = listOf("45 mm", "20 mm", "25 mm"),
        operation = Operation.Cut(),
    )
    return Part()
        .withParameter("hole", hole)
        .adding("left", ExtrudeFeature(block, "20 mm")).first
        .adding("right", ExtrudeFeature(block, "20 mm", origin = listOf("50 mm", "0 mm", "0 mm"))).first
        .adding("hole", cut).first
}

private fun modelTimings(): List<Timing> {
    val warm = Evaluator().also { it.evaluate(scenario("6 mm")) }
    val holes = generateSequence(1) { it + 1 }.map { "${6.0 + it * STEP} mm" }.iterator()
    return listOf(
        time("evaluate two blocks and a hole, cold") { Evaluator().evaluate(scenario("6 mm")) },
        time("re-evaluate after changing the hole: the cut alone recomputes") { warm.evaluate(scenario(holes.next())) },
    )
}

/** How far, in radians, a view is turned between paints, so each paints afresh. */
private const val TURN = 1e-3

private const val BLOCK_SCRIPT = "val size by param(40.mm)\nvolume(\"block\", box(size, size, 20.mm).move(70.mm, 0.mm, 0.mm))\n"

private const val COMB_SCRIPT = "val pitch by param(12.mm)\n" +
    "volume(\"comb\", union((0 until 4).map { i -> box(8.mm, 30.mm, 10.mm).move(pitch * i, 0.mm, 0.mm) }))\n"

/** A block whose size is read from the model's parameter `thickness`. */
private const val READING_SCRIPT = "volume(\"block\", box(thickness * 2, thickness * 2, 20.mm).move(70.mm, 0.mm, 0.mm))\n"

/** The app's sample: a plate drawn in the window, a block written as a script, one hole through both. */
private fun sample(block: String, thickness: String = "20 mm"): Part = Part()
    .withParameter("thickness", thickness)
    .withParameter("hole", "8 mm")
    .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
    .adding("block", CodeFeature(block)).first
    .adding(
        "through hole",
        ExtrudeFeature(
            ProfileDefinition.Circle("hole"),
            "-40 mm",
            origin = listOf("70 mm", "20 mm", "30 mm"),
            operation = Operation.Cut(),
        ),
    ).first

/** The first script run in the process: the interpreter's and the modelling API's code loaded and run cold. */
private fun coldScriptTiming(): Timing = once("run the sample block script, first in the process") {
    KotlinScripts().run(BLOCK_SCRIPT, emptyMap())
}

/**
 * A script is compiled once per edit to its structure; every other run reuses the compilation: evaluating again, a
 * parameter changing, and a number edited, as a control's edit or drag edits it.
 */
private fun scriptTimings(): List<Timing> {
    val scripts = KotlinScripts()
    val evaluator = Evaluator(scripts = scripts).also { it.evaluate(sample(BLOCK_SCRIPT)) }
    val reading = Evaluator(scripts = scripts).also { it.evaluate(sample(READING_SCRIPT)) }
    val counter = generateSequence(41) { it + 1 }.iterator()
    val unchanged = sample(BLOCK_SCRIPT).also { evaluator.evaluate(it) }
    return listOf(
        time("compile and run the sample block script, new to the front end") {
            KotlinScripts().run(BLOCK_SCRIPT, emptyMap())
        },
        time("run the sample block script, compiled") { scripts.run(BLOCK_SCRIPT, emptyMap()) },
        time("run the sample block script with a number edited, compiled") {
            scripts.run(BLOCK_SCRIPT.replace("40.mm", "${counter.next()}.mm"), emptyMap())
        },
        time("run the comb script (a loop of four teeth), compiled") { scripts.run(COMB_SCRIPT, emptyMap()) },
        time("re-evaluate the sample after an edit to its script's structure: compiled, run, the block and the cut rebuilt") {
            evaluator.evaluate(sample("// edit ${counter.next()}\n$BLOCK_SCRIPT"))
        },
        time("re-evaluate the sample after a control edit, the rewrite included") {
            val value = checkNotNull(ControlValue.parse("${counter.next()} mm"))
            val source = checkNotNull(scripts.withControl(BLOCK_SCRIPT, ControlId("size"), value).valueOrNull())
            evaluator.evaluate(sample(source))
        },
        time("re-evaluate the sample after changing a parameter its script reads") {
            reading.evaluate(sample(READING_SCRIPT, thickness = "${counter.next()} mm"))
        },
        time("re-evaluate the sample with its script unchanged") { evaluator.evaluate(unchanged) },
    ) + listOf(true, false).map { code ->
        val many = Evaluator(scripts = KotlinScripts()).also { it.evaluate(blocks(MANY_BLOCKS, code, "1 mm")) }
        val radii = generateSequence(2) { it + 1 }.map { "${1.0 + it * STEP} mm" }.iterator()
        val kind = if (code) "code features" else "extrusions"
        time("re-evaluate $MANY_BLOCKS blocks written as $kind after changing a hole through the first", warmups = 3, runs = 10) {
            many.evaluate(blocks(MANY_BLOCKS, code, radii.next()))
        }
    }
}

private const val MANY_BLOCKS = 1000

/** One computation, the sum of the squares of the even numbers below 2000, in each style a script may write it. */
private val STYLES = mapOf(
    "a while loop" to "var s = 0\nvar i = 0\nwhile (i < 2000) {\n    if (i % 2 == 0) s += i * i\n    i++\n}",
    "a for loop over a range" to "var s = 0\nfor (i in 0 until 2000) {\n    if (i % 2 == 0) s += i * i\n}",
    "forEach" to "var s = 0\n(0 until 2000).forEach { if (it % 2 == 0) s += it * it }",
    "filter, map and fold" to "val s = (0 until 2000).filter { it % 2 == 0 }.map { it * it }.fold(0) { a, b -> a + b }",
)

/** What each style costs a compiled script, so functional code stays near a hand-written loop. */
private fun styleTimings(): List<Timing> {
    val scripts = KotlinScripts()
    return STYLES.map { (style, source) ->
        scripts.run(source, emptyMap())
        time("run the sum of 1000 squares, written as $style, compiled") { scripts.run(source, emptyMap()) }
    }
}

/** Scripts as the tests write them: classes, smart casts, data classes, objects, maths, sequences and builders. */
private val RICH_SCRIPTS = mapOf(
    "declarations" to """
        data class Hole(val x: Int, val depth: Int)
        sealed class Part
        class Peg(val height: Int) : Part()
        object Plate {
            val thickness = 4
        }
        val Int.doubled: Int get() = this * 2
        fun heightOf(p: Part?): Int {
            if (p == null) return 0
            return if (p is Peg) p.height else 1
        }
        val (x, depth) = Hole(3, 10).copy(depth = 12)
        volume("b", box((x + depth).mm, heightOf(Peg(7)).doubled.mm, Plate.thickness.mm))
    """.trimIndent(),
    "maths" to """
        val diagonal = hypot(3.mm, 4.mm)
        val ratio = diagonal / 5.mm
        val side by param(10.mm * sin(30.deg))
        volume("b", box(side, diagonal * ratio, sqrt(2.0).mm + 2.0.pow(3).mm).rotateZ(atan2(3.mm, 4.mm) + PI.rad))
    """.trimIndent(),
    "collections" to """
        val counts = listOf(3, 1, 2)
        val widest = counts.sortedWith(compareByDescending { it }).first()
        val steps = counts.runningFold(0) { acc, n -> acc + n }
        val sizes = buildList { for (i in 1..3) add((i * 10).mm) }
        val seq = generateSequence(10) { it * 2 }.takeWhile { it < 100 }.toList()
        volume("b", box(counts.sum().mm, sizes.last(), (steps.last() + seq.size + widest).mm))
    """.trimIndent(),
)

/**
 * Compiling a script: the richer scripts the tests write, and scripts of growing size, to see how the parse and the
 * type check scale. Each run is a structure new to the front end's cache, so each is compiled.
 */
private fun compileTimings(): List<Timing> {
    val scripts = KotlinScripts()
    val salts = generateSequence(1) { it + 1 }.iterator()
    fun fresh(source: String) = "val salt${salts.next()} = 0\n$source"
    return RICH_SCRIPTS.map { (name, source) ->
        scripts.run(fresh(source), emptyMap())
        time("compile and run the $name script, a structure new to the front end", warmups = 5, runs = 15) {
            scripts.run(fresh(source), emptyMap())
        }
    } + RICH_SCRIPTS.map { (name, source) ->
        scripts.run(source, emptyMap())
        time("run the $name script, compiled") { scripts.run(source, emptyMap()) }
    } + listOf(25, 100, 400).map { size ->
        time("compile and run a script of $size functions and values, new to the front end", warmups = 3, runs = 9) {
            scripts.run(fresh(generated(size)), emptyMap())
        }
    }
}

/** [size] small functions and values that call them, as a long script writes them. */
private fun generated(size: Int): String = (0 until size).joinToString("\n") { i ->
    "fun step$i(x: Int): Int = x * ${i + 1} + 1\nval value$i = listOf(1, 2, 3).map { step$i(it) }.sum()"
} + "\nvolume(\"b\", box(value0.mm, 1.mm, 1.mm))"

/** [count] blocks in a row, written as code or drawn as extrusions, and a hole of [radius] through the first. */
private fun blocks(count: Int, code: Boolean, radius: String): Part = (0 until count).fold(Part()) { document, i ->
    val definition = if (code) {
        CodeFeature("volume(\"b\", box(8.mm, 8.mm, 8.mm).move(${i * 10}.mm, 0.mm, 0.mm))")
    } else {
        ExtrudeFeature(ProfileDefinition.Rectangle("8 mm", "8 mm"), "8 mm", origin = listOf("${i * 10} mm", "0 mm", "0 mm"))
    }
    document.adding("block $i", definition).first
}.adding(
    "hole",
    ExtrudeFeature(
        ProfileDefinition.Circle(radius),
        "-20 mm",
        origin = listOf("4 mm", "4 mm", "10 mm"),
        operation = Operation.Cut(),
    ),
).first

private fun viewportTimings(): List<Timing> {
    val mesh = Tessellator(CHORD).mesh(drilled).orThrow()
    val scene = Scene(listOf(SceneBody("plate", drilled, mesh, Rgb(150, 160, 175))))
    val camera = Camera.framing(drilled.bounds)
    // A grid of drilled plates, each its own body, for a scene of some size.
    val grid = Scene(
        List(GRID_PLATES * GRID_PLATES) { index ->
            val at = Vec3((index % GRID_PLATES) * GRID_PITCH, (index / GRID_PLATES) * GRID_PITCH, 0.0)
            val moved = drilled.transformed(Transform.translation(at))
            SceneBody("plate$index", moved, Tessellator(CHORD).mesh(moved).orThrow(), Rgb(150, 160, 175))
        },
    )
    val gridCamera = Camera.framing(grid.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
    val look = Look(emptyList(), Rgb(14, 15, 18), 1.1)
    val order = DepthOrder.of(scene)
    val gridOrder = DepthOrder.of(grid)
    val painter = Painter(order)
    val gridPainter = Painter(gridOrder)
    // A painter gives the frame it painted last for the same view: each run turns the view a hair, so each paints.
    var turns = 0
    fun turned(camera: Camera) = camera.copy(yaw = camera.yaw + TURN * (++turns % 2))
    return listOf(
        time("render 1440 x 900 frame on the CPU", warmups = 3, runs = 10) {
            Rasterizer().render(scene, camera, FRAME_WIDTH, FRAME_HEIGHT)
        },
        time("order the drilled plate for painting (${order.triangleCount} triangles)") { DepthOrder.of(scene) },
        time("paint a 1440 x 900 view of the drilled plate for the GPU", warmups = 20, runs = 200) {
            painter.paint(turned(camera), FRAME_WIDTH, FRAME_HEIGHT, look)
        },
        time("order $GRID_PLATES x $GRID_PLATES drilled plates (${gridOrder.triangleCount} triangles)", warmups = 2, runs = 5) {
            DepthOrder.of(grid)
        },
        // One plate meshed anew, as an edit leaves it: only its group is ordered again, the rest kept from before.
        time("order $GRID_PLATES x $GRID_PLATES drilled plates again, one of them changed", warmups = 2, runs = 10) {
            val first = grid.bodies.first()
            val remeshed = SceneBody(first.id, first.body, Tessellator(CHORD).mesh(first.body).orThrow(), first.color)
            DepthOrder.of(Scene(listOf(remeshed) + grid.bodies.drop(1)), previous = gridOrder)
        },
        time("paint a 1440 x 900 view of $GRID_PLATES x $GRID_PLATES drilled plates for the GPU", warmups = 10, runs = 50) {
            gridPainter.paint(turned(gridCamera), FRAME_WIDTH, FRAME_HEIGHT, look)
        },
    )
}

private fun solverTimings(): List<Timing> {
    val base = PartId("base")
    val lid = PartId("lid")
    val tilted = Transform.translation(Vec3(3.0, -2.0, 14.0)) after Transform.rotation(Vec3(1.0, 1.0, 0.0), 0.2)
    val hinge = Assembly(
        mapOf(base to Transform.IDENTITY, lid to tilted),
        setOf(base),
        listOf(
            Relation.Mate(Reference.PlaneFace(base, Vec3(0.0, 0.0, 10.0), Vec3.Z), Reference.PlaneFace(lid, Vec3.ZERO, -Vec3.Z)),
            Relation.Concentric(Reference.Axis(base, Vec3(5.0, 5.0, 0.0), Vec3.Z), Reference.Axis(lid, Vec3(5.0, 5.0, 0.0), Vec3.Z)),
        ),
    )
    return listOf(time("place a hinged lid (6 unknowns)") { AssemblySolver().place(hinge) })
}

/**
 * Times the slice's operations and prints a table; the first argument, if any, is a file to write it to as well, and a
 * second argument `scripts` times the scripts alone, `kernel` the kernel's operations and the scale cases, `plates` the
 * 25-plate part alone.
 */
fun main(args: Array<String>) {
    stepReportFor(args)?.let { report ->
        print(report)
        File(args[0]).apply { parentFile.mkdirs() }.writeText(report)
        exitProcess(0)
    }
    val timings = when (args.getOrNull(1)) {
        "scripts" -> listOf(coldScriptTiming()) + scriptTimings() + styleTimings() + compileTimings()
        "kernel" -> kernelTimings() + scaleTimings()
        "plates" -> {
            // The part itself, beside the timings, for opening in the app or for another bench.
            args.firstOrNull()?.let { File(it).resolveSibling("plates.dittocad").apply { parentFile.mkdirs() }.writeText(platesFile()) }
            platesTimings()
        }
        else -> {
            val cold = coldScriptTiming()
            kernelTimings() + modelTimings() + scaleTimings() + platesTimings() + listOf(cold) + scriptTimings() + styleTimings() +
                compileTimings() + viewportTimings() + solverTimings() + numberTimings()
        }
    }
    val report = buildString {
        appendLine("| Operation | Runs | Median ms | Best ms | Work | Most work |")
        appendLine("|---|---:|---:|---:|---|---:|")
        timings.forEach {
            val work = it.work?.let { counted -> "${counted.count} ${counted.what}" }.orEmpty()
            val most = it.work?.let { counted -> "${counted.ceiling}" + if (it.over) " OVER" else "" }.orEmpty()
            appendLine("| ${it.name} | ${it.runs} | ${"%.3f".format(it.medianMillis)} | ${"%.3f".format(it.bestMillis)} | $work | $most |")
        }
        appendLine()
        val processors = Runtime.getRuntime().availableProcessors()
        appendLine("JVM ${System.getProperty("java.version")}, $processors logical processors, single thread.")
    }
    print(report)
    args.firstOrNull()?.let { File(it).apply { parentFile.mkdirs() }.writeText(report) }
    // Work past its ceiling has grown back: the run fails, so it is seen.
    val over = timings.filter { it.over }
    if (over.isNotEmpty()) {
        System.err.println("More work than allowed: ${over.joinToString { "${it.name} (${it.work?.count} of ${it.work?.ceiling})" }}")
        exitProcess(1)
    }
}

private const val STEP = 1e-3
private const val GRID = 5.0
private const val GRID_CASES = 100
private const val CHORD = 0.02
private const val FRAME_WIDTH = 1440
private const val FRAME_HEIGHT = 900
private const val GRID_PLATES = 5
private const val GRID_PITCH = 80.0
