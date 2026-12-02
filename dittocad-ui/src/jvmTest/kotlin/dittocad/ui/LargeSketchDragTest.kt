package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.viewport.Camera
import java.util.concurrent.Executor
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Dragging a point of an open sketch of 50 squares, 400 entities, extruded: each step solves the sketch on the UI thread
 * once, moving the dragged square alone, and sweeps, meshes and unites nothing there; the extrude follows off it, from
 * the newest step each time the engine is free, one at a time (owner, performance: a drag step well inside a frame, the
 * solid following live; counted, never timed).
 */
class LargeSketchDragTest {
    private val camera = Camera(Vec3(150.0, 75.0, 0.0), 600.0, -PI / 2, PI / 2 - 0.01)
    private val size = 1600 to 1000

    private fun pixel(x: Double, y: Double): Offset =
        camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    /** The sketch, and each square's corners. */
    private fun squares(): Pair<SketchDefinition, List<List<SketchPointId>>> {
        var sketch = SketchDefinition()
        val all = (0 until 50).map { i ->
            val (x, y) = (i % 10) * 30.0 to (i / 10) * 30.0
            val corners = listOf(x to y, x + 10 to y, x + 10 to y + 10, x to y + 10).map { (px, py) ->
                sketch.addingPoint(px, py).also { sketch = it.first }.second
            }
            corners.indices.forEach { k ->
                val (next, line) = sketch.addingCurve { SketchCurve.Line(it, corners[k], corners[(k + 1) % 4]) }
                sketch = next.constrained(if (k % 2 == 0) SketchConstraint.Horizontal(line) else SketchConstraint.Vertical(line))
            }
            sketch = sketch.constrained(SketchConstraint.Distance(corners[0], corners[1], "10 mm"))
            corners
        }
        return sketch to all
    }

    // The engine's work not yet run, and what it hands to the UI thread: each runs when the test says.
    private val waiting = ArrayDeque<Runnable>()
    private val handed = ArrayDeque<() -> Unit>()
    private val engine = EngineThread(deliver = handed::addLast, engine = Executor(waiting::addLast))

    @AfterTest
    fun closeEngine() = engine.close()

    private fun runEngine() {
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
        while (handed.isNotEmpty()) handed.removeFirst()()
    }

    /** A session of the squares' sketch, open, and the blocks extruded from it, on the stepped engine. */
    private class Squares(val session: Session, val sketch: FeatureId, val blocks: FeatureId, val corners: List<List<SketchPointId>>)

    private fun session(): Squares {
        val (sketch, corners) = squares()
        val (withSketch, id) = Part().adding("squares", SketchFeature(sketch))
        val (part, blocks) = withSketch.adding("blocks", ExtrudeFeature(ProfileDefinition.Sketched(id), "5 mm"))
        val session = Session(part, "squares", evaluations = engine)
        runEngine()
        session.view.sketch.open(id)
        return Squares(session, id, blocks, corners)
    }

    /** The blocks' volume as shown, and as the sketch shown makes them: 49 squares of 100 and the third as it is. */
    private fun Squares.volumes(): Pair<Double, Double> {
        val points = session.evaluation.sketches.getValue(sketch).geometry.points
        val corners = this.corners[2].map { points.getValue(it) }
        val area = abs((corners[1].x - corners[0].x) * (corners[3].y - corners[0].y))
        val shown = MassProperties.of(session.evaluation.bodies.getValue(BodyId(blocks.value))).volume
        return shown to 5 * (49 * 100.0 + area)
    }

    @Test
    fun eachStepOfADragSolvesTheSketchAtOnceAndItsExtrudeFollowsFromTheNewestStep() {
        val squares = session()
        val (session, id, corners) = Triple(squares.session, squares.sketch, squares.corners)
        val pointer = SketchPointer(session, id, camera, size, reach = 8f)
        val points = { session.evaluation.sketches.getValue(id).geometry.points }
        val still = points()
        // The third square's top right corner, at (70, 10).
        assertTrue(pointer.grab(pixel(70.0, 10.0)), "the corner is picked up")
        val evaluated = session.partsEvaluated
        val meshed = session.bodiesMeshed
        val unions = Booleans.runs
        val steps = session.sketchSteps
        var corner = points().getValue(corners[2][2])
        repeat(STEPS) { step ->
            pointer.dragTo(pixel(70.0 + step + 1, 10.0 + 0.5 * (step + 1)))
            // On the UI thread, before the engine has run: the sketch solved once, nothing swept, meshed or united.
            val now = points().getValue(corners[2][2])
            assertTrue(now.distanceTo(corner) > 1e-6, "the corner follows the pointer at step $step")
            corner = now
            assertEquals(step + 1, session.sketchSteps - steps, "sketches solved on the UI thread at step $step")
            assertEquals(evaluated, session.partsEvaluated, "parts evaluated on the UI thread at step $step")
            assertEquals(meshed, session.bodiesMeshed, "volumes meshed on the UI thread at step $step")
            assertEquals(unions, Booleans.runs, "unions on the UI thread at step $step")
        }
        val moved = points().filter { (point, at) -> at.distanceTo(still.getValue(point)) > 1e-9 }.keys
        assertTrue(moved.isNotEmpty() && corners[2].containsAll(moved), "only the dragged square's points moved: $moved")
        // The engine, free again, evaluates the newest step alone: the steps it had not started are dropped.
        runEngine()
        assertEquals(1, session.partsEvaluated - evaluated, "solids evaluated for $STEPS steps")
        val (shown, drawn) = squares.volumes()
        assertTrue(abs(shown - drawn) < 1e-6, "the blocks follow the sketch while it is dragged: $shown, $drawn")
        assertTrue(abs(drawn - 5 * 50 * 100.0) > 1.0, "the third square changed: $drawn")
        assertTrue(abs(points().getValue(corners[2][2]).distanceTo(corner)) < 1e-9, "the sketch stays as the newest step left it")
        pointer.drop()
        runEngine()
        val (dropped, left) = squares.volumes()
        assertTrue(abs(dropped - left) < 1e-6, "let go, the blocks are the sketch as it was left: $dropped, $left")
        assertEquals(0L, Booleans.runs - unions, "the squares apart are never united")
    }

    @Test
    fun aSolidUnderWayWhenTheDragMovesOnIsShownWithTheNewestSketch() {
        val squares = session()
        val (session, id, corners) = Triple(squares.session, squares.sketch, squares.corners)
        val pointer = SketchPointer(session, id, camera, size, reach = 8f)
        val points = { session.evaluation.sketches.getValue(id).geometry.points }
        assertTrue(pointer.grab(pixel(70.0, 10.0)))
        val evaluated = session.partsEvaluated
        pointer.dragTo(pixel(72.0, 11.0))
        // The engine makes the first step's solid; two more steps come before the window takes it, and only the newest
        // waits for the engine.
        waiting.removeFirst().run()
        pointer.dragTo(pixel(74.0, 12.0))
        pointer.dragTo(pixel(76.0, 13.0))
        val newest = points().getValue(corners[2][2])
        while (handed.isNotEmpty()) handed.removeFirst()()
        assertEquals(1, session.partsEvaluated - evaluated, "one solid in flight at a time")
        assertTrue(points().getValue(corners[2][2]).distanceTo(newest) < 1e-9, "the older solid shows under the newest sketch")
        runEngine()
        assertEquals(2, session.partsEvaluated - evaluated, "the step between was never evaluated")
        val (shown, drawn) = squares.volumes()
        assertTrue(abs(shown - drawn) < 1e-6, "the newest step's solid: $shown, $drawn")
        pointer.drop()
        runEngine()
    }

    @Test
    fun aDragStepAmongManyPartsSolvesTheOneSketchAndLeavesTheOtherPartsAsTheyWere() {
        val (sketch, _) = squares()
        val (withSketch, id) = Part().adding("squares", SketchFeature(sketch))
        val part = withSketch.adding("blocks", ExtrudeFeature(ProfileDefinition.Sketched(id), "5 mm")).first
        // Every part has a sketch of the same id, and is a block of its own: none of them the part being edited.
        val document = Document(parts = (1..OTHERS + 1).map { part.copy(id = PartId("P$it"), name = "Part $it") }, nextPart = OTHERS + 2)
        val session = Session(document, "many", evaluations = engine)
        runEngine()
        session.view.enterPart(PartId("P1"))
        runEngine()
        session.view.sketch.open(id)
        val others = { (2..OTHERS + 1).map { session.resultOf(PartId("P$it")) } }
        val before = others()
        val pointer = SketchPointer(session, id, camera, size, reach = 8f)
        assertTrue(pointer.grab(pixel(70.0, 10.0)), "the corner is picked up")
        val steps = session.sketchSteps
        repeat(STEPS) { step ->
            pointer.dragTo(pixel(70.0 + step + 1, 10.0))
            assertEquals(step + 1, session.sketchSteps - steps, "sketches solved on the UI thread at step $step, among $OTHERS more parts")
            assertTrue(others().zip(before).all { (now, was) -> now === was }, "the other parts as they were at step $step")
        }
        pointer.drop()
        runEngine()
    }

    private companion object {
        const val STEPS = 10
        const val OTHERS = 30
    }
}
