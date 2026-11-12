package dittocad.bench

import dittocad.kernel.mesh.Tessellator
import dittocad.model.document.Axis
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.viewport.Camera
import dittocad.viewport.DepthOrder
import dittocad.viewport.Look
import dittocad.viewport.Painter
import dittocad.viewport.Picking
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody

/**
 * Owner report 276's part: [plates] plates side by side, each a volume of its own, each with a hole through it and a
 * pattern of that hole, [holes] holes a plate: three features a plate. Plate k is feature 3k + 1, its hole 3k + 2 and
 * its pattern 3k + 3.
 */
internal fun platesPart(plates: Int = PLATES, holes: Int = HOLES): Part = (0 until plates).fold(Part()) { part, k ->
    val across = "${k * PITCH} mm"
    val (plated, _) = part.adding(
        "plate ${k + 1}",
        ExtrudeFeature(
            ProfileDefinition.Rectangle("${holes * 8 + 2} mm", "20 mm"),
            "10 mm",
            origin = listOf("0 mm", across, "0 mm"),
        ),
    )
    val hole = ExtrudeFeature(
        ProfileDefinition.Circle("3 mm"),
        "30 mm",
        origin = listOf("5 mm", "${k * PITCH + 10} mm", "-10 mm"),
        operation = Operation.Cut(),
    )
    val (holed, cut) = plated.adding("hole ${k + 1}", hole)
    holed.adding("holes ${k + 1}", PatternFeature(cut, Placement.Along(Axis.X, "8 mm"), "$holes", Operation.Cut())).first
}

/** The 25-plate part as a dittoCAD file. */
internal fun platesFile(): String = DocumentFormat.encode(Document.of(platesPart()))

private fun Part.withThickness(plate: Int, thickness: String): Part = updating(FeatureId("F${3 * plate + 1}")) {
    it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = thickness))
}

private fun Part.withCount(plate: Int, count: Int): Part = updating(FeatureId("F${3 * plate + 3}")) {
    it.copy(definition = (it.definition as PatternFeature).copy(count = "$count"))
}

/** How many features [change] makes [evaluator], warm on [from], compute anew. */
private fun recomputed(evaluator: Evaluator, from: Part, change: Part): Int {
    evaluator.evaluate(from)
    val before = evaluator.computations
    evaluator.evaluate(change)
    return evaluator.computations - before
}

/** Opening, editing and undoing on the 25-plate part, with how many of its features each edit computes anew. */
internal fun platesTimings(): List<Timing> {
    val part = platesPart()
    val features = part.features.size
    val opened = Evaluator().evaluate(part)
    val warm = Evaluator().also { it.evaluate(part) }
    val thicknesses = generateSequence(1) { it + 1 }.map { "${10.0 + it * STEP} mm" }.iterator()
    val counts = generateSequence(0) { it + 1 }.map { HOLES - 1 - it % COUNTS }.iterator()
    val middle = PLATES / 2
    val thicker = recomputed(Evaluator(), part, part.withThickness(middle, "11 mm"))
    val fewer = recomputed(Evaluator(), part, part.withCount(PLATES - 1, HOLES - 1))
    val undone = Evaluator().let { evaluator ->
        evaluator.evaluate(part)
        evaluator.evaluate(part.withCount(PLATES - 1, HOLES - 1))
        val before = evaluator.computations
        evaluator.evaluate(part)
        evaluator.computations - before
    }
    val meshed = opened.bodies.values.sumOf { body -> Tessellator(CHORD).mesh(body).orThrow().faces.sumOf { it.triangles.size / CORNERS } }
    val computed = { count: Int, most: Long -> Counted("features computed", count.toLong(), most) }
    val opening = "open the $PLATES-plate, ${PLATES * HOLES}-hole part: evaluate its $features features, cold"
    val undoing = "undo an edit of the last pattern's count"
    return listOf(
        time(opening, warmups = 1, runs = 3, work = computed(recomputed(Evaluator(), Part(), part), OPEN_MOST)) {
            Evaluator().evaluate(part)
        },
        time("open it: mesh its ${opened.bodies.size} volumes, 0.02 mm chord", 1, 3, Counted("triangles", meshed.toLong(), MESH_MOST)) {
            opened.bodies.values.forEach { Tessellator(CHORD).mesh(it).orThrow() }
        },
        time("edit one plate's thickness", warmups = 2, runs = 5, work = computed(thicker, THICKER_MOST)) {
            warm.evaluate(part.withThickness(middle, thicknesses.next()))
        },
        time("edit the last pattern's count", warmups = 2, runs = 5, work = computed(fewer, FEWER_MOST)) {
            warm.evaluate(part.withCount(PLATES - 1, counts.next()))
        },
        time(undoing, warmups = 2, runs = 5, work = computed(undone, UNDONE_MOST)) {
            warm.evaluate(part.withCount(PLATES - 1, HOLES - 1))
            warm.evaluate(part)
        },
    ) + platesViewTimings(opened.bodies.values.toList())
}

/**
 * Drawing the 25-plate part: ordering it, painting views of it while it turns, and what picking on it is made of, the
 * scene's indexes included.
 */
private fun platesViewTimings(bodies: List<dittocad.kernel.topology.Body>): List<Timing> {
    val scene = Scene(bodies.mapIndexed { index, body -> SceneBody("V$index", body, Tessellator(CHORD).mesh(body).orThrow(), GREY) })
    val order = DepthOrder.of(scene)
    val painter = Painter(order)
    val camera = Camera.framing(bodies.map { it.bounds }.reduce { a, b -> a.union(b) })
    val look = Look(List(scene.faces.size + 1) { null }, GREY, LINE_WIDTH)
    val turns = generateSequence(camera) { it.orbited(TURN, TURN / 2) }.iterator()
    // The most triangles a frame paints, of the views the timed runs turn through, painted by a painter of their own.
    val painted = Painter(order).let { counting ->
        generateSequence(camera) { it.orbited(TURN, TURN / 2) }.take(PAINT_RUNS)
            .maxOf { counting.paint(it, WIDTH, HEIGHT, look).faces.size }
    }
    val indexed = Scene(scene.bodies).let { fresh ->
        fresh.faces.forEach(fresh::idOf)
        fresh.corners.size + fresh.segments.size
        fresh.work.count
    }
    return listOf(
        time("order it for painting", 1, 3, Counted("triangles ordered", order.triangleCount.toLong(), ORDER_MOST)) {
            DepthOrder.of(scene)
        },
        time("paint a $WIDTH x $HEIGHT view of it as it turns", 10, 30, Counted("triangles painted", painted.toLong(), PAINT_MOST)) {
            painter.paint(turns.next(), WIDTH, HEIGHT, look)
        },
        time("make its picking", 2, 5, Counted("corners bounded", Picking(scene).work.count, PICKING_MOST)) { Picking(scene) },
        time("index its ${scene.faces.size} faces, corners and edges", 2, 5, Counted("items indexed", indexed, INDEX_MOST)) {
            val fresh = Scene(scene.bodies)
            fresh.faces.forEach(fresh::idOf)
            fresh.corners.size + fresh.segments.size
        },
    )
}

private val GREY = Rgb(150, 160, 175)
private const val LINE_WIDTH = 1.5
private const val WIDTH = 1600
private const val HEIGHT = 1000
private const val TURN = 0.01

private const val PLATES = 25
private const val HOLES = 40
private const val PITCH = 30
private const val STEP = 1e-3
private const val CHORD = 0.02
private const val COUNTS = 7
private const val CORNERS = 3
private const val PAINT_RUNS = 40

// The most work each case may do, from the counts it does now with room for small changes: the features an edit
// computes anew exactly, as one more is a dependency gone wrong; triangles and indexes a quarter more.
private const val OPEN_MOST = 75L
private const val MESH_MOST = 145_000L
private const val THICKER_MOST = 3L
private const val FEWER_MOST = 1L
private const val UNDONE_MOST = 0L
private const val ORDER_MOST = 196_000L
private const val PAINT_MOST = 555_000L
private const val PICKING_MOST = 143_000L
private const val INDEX_MOST = 76_000L
