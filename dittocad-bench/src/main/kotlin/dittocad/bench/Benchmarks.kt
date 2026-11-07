package dittocad.bench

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
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeOperation
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.viewport.Camera
import dittocad.viewport.Rasterizer
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import java.io.File
import kotlin.random.Random

/** One timed operation: the median and the fastest of its runs, after warm-up runs the JIT compiles on. */
private class Timing(val name: String, val runs: Int, val medianMillis: Double, val bestMillis: Double)

private fun time(name: String, warmups: Int = 10, runs: Int = 30, block: () -> Unit): Timing {
    repeat(warmups) { block() }
    val samples = List(runs) {
        val start = System.nanoTime()
        block()
        (System.nanoTime() - start) / NANOS_PER_MILLI
    }.sorted()
    return Timing(name, runs, samples[runs / 2], samples.first())
}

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
            for ((a, b) in pairs) {
                Booleans.union(a, b).orThrow()
                Booleans.intersect(a, b).orThrow()
                Booleans.subtract(a, b).orThrow()
            }
        },
        time("mesh drilled plate, 0.02 mm chord") { Tessellator(CHORD).mesh(drilled).orThrow() },
    )
}

/** Two blocks and one hole through both, as the scenario test checks. */
private fun scenario(hole: String): Document {
    var document = Document().withParameter("hole", hole)
    val block = ProfileDefinition.Rectangle("40 mm", "40 mm")
    document = document.adding("left", FeatureDefinition.Extrude(block, "20 mm")).first
    document =
        document.adding(
            "right",
            FeatureDefinition.Extrude(block, "20 mm", origin = listOf("50 mm", "0 mm", "0 mm")),
        ).first
    val cut = FeatureDefinition.Extrude(
        ProfileDefinition.Circle("hole"),
        "-30 mm",
        origin = listOf("45 mm", "20 mm", "25 mm"),
        operation = ExtrudeOperation.Cut(),
    )
    return document.adding("hole", cut).first
}

private fun modelTimings(): List<Timing> {
    val warm = Evaluator().also { it.evaluate(scenario("6 mm")) }
    var step = 0
    return listOf(
        time("evaluate two blocks and a hole, cold") { Evaluator().evaluate(scenario("6 mm")) },
        time("re-evaluate after changing the hole: the cut alone recomputes") {
            warm.evaluate(scenario("${6.0 + ++step * STEP} mm"))
        },
    )
}

private fun viewportTimings(): List<Timing> {
    val scene =
        Scene(listOf(SceneBody("plate", drilled, Tessellator(CHORD).mesh(drilled).orThrow(), Rgb(150, 160, 175))))
    val camera = Camera.framing(drilled.bounds)
    return listOf(
        time("render 1440 x 900 frame on the CPU", warmups = 3, runs = 10) {
            Rasterizer().render(scene, camera, FRAME_WIDTH, FRAME_HEIGHT)
        },
    )
}

private fun solverTimings(): List<Timing> {
    val base = PartId("base")
    val lid = PartId("lid")
    val tilted = Transform.translation(Vec3(3.0, -2.0, 14.0)).after(Transform.rotation(Vec3(1.0, 1.0, 0.0), 0.2))
    val hinge = Assembly(
        mapOf(base to Transform.IDENTITY, lid to tilted),
        setOf(base),
        listOf(
            Relation.Mate(
                Reference.PlaneFace(base, Vec3(0.0, 0.0, 10.0), Vec3.Z),
                Reference.PlaneFace(lid, Vec3.ZERO, -Vec3.Z),
            ),
            Relation.Concentric(
                Reference.Axis(base, Vec3(5.0, 5.0, 0.0), Vec3.Z),
                Reference.Axis(lid, Vec3(5.0, 5.0, 0.0), Vec3.Z),
            ),
        ),
    )
    return listOf(time("place a hinged lid (6 unknowns)") { AssemblySolver().place(hinge) })
}

/** Times the slice's operations and prints a table; the first argument, if any, is a file to write it to as well. */
fun main(args: Array<String>) {
    val timings = kernelTimings() + modelTimings() + viewportTimings() + solverTimings()
    val report = buildString {
        appendLine("| Operation | Runs | Median ms | Best ms |")
        appendLine("|---|---:|---:|---:|")
        for (t in timings) {
            appendLine(
                "| ${t.name} | ${t.runs} | ${"%.3f".format(t.medianMillis)} | ${"%.3f".format(t.bestMillis)} |",
            )
        }
        appendLine()
        appendLine(
            "JVM ${System.getProperty(
                "java.version",
            )}, ${Runtime.getRuntime().availableProcessors()} logical processors, single thread.",
        )
    }
    print(report)
    args.firstOrNull()?.let { File(it).apply { parentFile.mkdirs() }.writeText(report) }
}

private const val NANOS_PER_MILLI = 1e6
private const val STEP = 1e-3
private const val GRID = 5.0
private const val GRID_CASES = 100
private const val CHORD = 0.02
private const val FRAME_WIDTH = 1440
private const val FRAME_HEIGHT = 900
