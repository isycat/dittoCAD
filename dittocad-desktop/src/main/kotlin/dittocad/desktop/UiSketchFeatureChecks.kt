package dittocad.desktop

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchPlane
import dittocad.ui.Change
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.SizeField
import dittocad.ui.SketchCommands
import dittocad.ui.SketchTool
import dittocad.ui.Target
import dittocad.ui.editSketch
import dittocad.ui.newDocument
import dittocad.ui.newSketch
import dittocad.ui.sketchOf
import kotlin.math.PI
import kotlin.math.abs

internal const val SKETCH_ON_FACE_CHECK = "sketch-on-face"

/**
 * `sketch-on-face` (milestone M3: sketches on faces, extrude from sketches, edited early without rollback): a new
 * document's box, its top picked and Sketch on it; a rectangle drawn on it by two clicks with the rectangle tool; the
 * sketch closed and Extrude, Enter: a boss stands on the top. The box made 10 mm taller, the sketch and the boss rise
 * with its top.
 */
internal fun UiRun.sketchOnFace(): String {
    val (session, box) = boxDocument()
    val top = step("the box's top") { topOf(session, box) } ?: fail("$name: the box has no top")
    step("the top picked") { session.view.select(Selection.Faces(listOf(top))) }
    if (!step("Sketch on it") { workspace.runCommand(SketchCommands.SKETCH_ON) }) fail("$name: Sketch on it is not offered for a top")
    val sketch = step("the sketch open") { session.view.sketch.feature } ?: fail("$name: Sketch on it opened no sketch")
    settles("the view turned to the sketch") { session.view.turning == null }
    val (low, high) = step("the box's size") { bodyOf(session, box).bounds.let { it.min to it.max } }
    fun on(share: Double) = Vec3(low.x + (high.x - low.x) * share, low.y + (high.y - low.y) * share, high.z)
    step("the rectangle tool") { session.view.sketch.use(SketchTool.RECTANGLE) }
    listOf(FIRST_CORNER, SECOND_CORNER).forEach { share ->
        val at = pixelOf(session, on(share)) ?: fail("$name: the top's point at $share is out of view")
        clickAt(at, "a corner of the rectangle")
    }
    if (!settles("the rectangle drawn") { sketchOf(session, sketch)?.curves?.size == RECTANGLE_SIDES }) {
        fail("$name: two clicks with the rectangle tool drew ${sketchOf(session, sketch)?.curves?.size} curves")
    }
    step("closing the sketch, picking it") {
        session.view.sketch.open(null)
        session.view.select(Selection.Feature(sketch))
    }
    val boss = extruded(session, sketch)
    val before = step("the boss's top") { bodiesTop(session) }
    if (before <= high.z) fail("$name: the extrusion of the sketch on the top rises to $before, no higher than the top ${high.z}")
    step("the box made 10 mm taller") {
        session.changeDocument(
            session.document.updatingPart(session.part.id) { p ->
                p.updating(box.creator) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = TALLER)) }
            },
        )
    }
    settled(session, "the box made taller").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val after = step("the boss's top") { bodiesTop(session) }
    if (abs(after - before - RISE) > CLOSE) fail("$name: the box 10 mm taller, the boss's top went from $before to $after")
    return "a rectangle drawn by clicks in a sketch on a box's top, extruded into ${boss.value}; the box made 10 mm taller, " +
        "the boss rose with it"
}

/** Extrude run on [sketch], picked, and the tool it opens confirmed by Enter: the feature it made, reading the sketch. */
private fun UiRun.extruded(session: Session, sketch: FeatureId): FeatureId {
    // An extrusion starts at 0, making nothing: its height typed, as its box is.
    made(session, SketchCommands.EXTRUDE, ExtrudeFeature::class, listOf(Change(Target.Size(SizeField.DISTANCE), BOSS_HEIGHT)))
    val made = step("the extrusion") { session.part.features.last() }
    if (sketch !in made.definition.sketchesRead) fail("$name: the extrusion reads ${made.definition.sketchesRead}, not the sketch")
    return made.id
}

/** How high the boss on the box's top is typed, as the extrusion's 0 is given a height. */
private const val BOSS_HEIGHT = "10 mm"

private fun bodiesTop(session: Session) = session.evaluation.bodies.values.maxOf { it.bounds.max.z }

internal const val REVOLVE_SKETCH_CHECK = "revolve-sketch"

/**
 * `revolve-sketch` (milestone M3: revolve from sketches): a new document, a sketch on the XZ plane holding a closed
 * rectangle 10 to 20 mm out from its upright axis and 15 mm tall; the sketch picked, Revolve and Enter: a ring about the
 * axis, its volume π(20² − 10²)·15 mm³.
 */
internal fun UiRun.revolveSketch(): String {
    val session = step("a new document") {
        workspace.newDocument()
        workspace.front ?: fail("$name: a new document opened no part")
    }
    val sketch = step("a sketch on XZ with a rectangle") {
        session.newSketch(plane = SketchPlane.XZ)
        val sketch = session.view.sketch.feature ?: fail("$name: a new sketch did not open")
        session.editSketch(sketch) { start ->
            val corners = listOf(INNER to 0.0, OUTER to 0.0, OUTER to HEIGHT, INNER to HEIGHT)
            val (withPoints, points) = corners.fold(start to emptyList<dittocad.model.document.SketchPointId>()) { (made, ids), (x, y) ->
                made.addingPoint(x, y).let { (next, id) -> next to ids + id }
            }
            points.indices.fold(withPoints) { made, i ->
                made.addingCurve { SketchCurve.Line(it, points[i], points[(i + 1) % points.size]) }.first
            }
        }
        session.view.sketch.open(null)
        session.view.select(Selection.Feature(sketch))
        sketch
    }
    settled(session, "the sketch made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    made(session, SketchCommands.REVOLVE, RevolveFeature::class)
    val revolve = step("the revolve") { session.part.features.last() }
    val volume = step("the ring's volume") {
        session.evaluation.bodies[BodyId(revolve.id.value)]?.let { MassProperties.of(it).volume }
    } ?: fail("$name: the revolve made no volume")
    val wanted = PI * (OUTER * OUTER - INNER * INNER) * HEIGHT
    if (abs(volume - wanted) > wanted * SHARE_CLOSE) fail("$name: the ring is $volume mm³, not $wanted")
    if (!drawn(pictured("the frame of the ring"))) fail("$name: the ring is not drawn")
    return "a rectangle sketched on XZ revolved about its upright axis: a ring of ${"%.1f".format(volume)} mm³"
}

private const val FIRST_CORNER = 0.3
private const val SECOND_CORNER = 0.6
private const val RECTANGLE_SIDES = 4
private const val TALLER = "30 mm"
private const val RISE = 10.0
private const val CLOSE = 1e-6
private const val INNER = 10.0
private const val OUTER = 20.0
private const val HEIGHT = 15.0
private const val SHARE_CLOSE = 1e-6
