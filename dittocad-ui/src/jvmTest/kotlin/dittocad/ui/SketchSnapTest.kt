package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SketchHolds
import dittocad.model.evaluation.solveSketch
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Snapping in a sketch (regression case 431): every tool places on a point, a line's middle or a curve within reach, and a
 * point dragged lands on them too and stays there.
 */
class SketchSnapTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")

    // Looking straight down at the XY plane, 800 by 600 pixels.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
        Offset(it.x.toFloat(), it.y.toFloat())
    }

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun at(x: Double, y: Double) = definition().points.single { point ->
        part.evaluation.sketches.getValue(sketch).geometry.points
            .getValue(point.id).distanceTo(Vec2(x, y)) < NEAR
    }.id

    private fun line(from: Pair<Double, Double>, to: Pair<Double, Double>) {
        workspace.runKeys("L")
        pointer().click(pixel(from.first, from.second), adding = false)
        pointer().click(pixel(to.first, to.second), adding = false)
        workspace.runKeys("Escape")
        workspace.runKeys("Escape")
    }

    private fun where(point: SketchPointId) = part.evaluation.sketches.getValue(sketch).geometry.points.getValue(point)

    private fun draw(tool: SketchTool, vararg clicks: Vec2) {
        part.view.sketch.use(tool)
        clicks.forEach { pointer().click(pixel(it.x, it.y), adding = false) }
    }

    @Test
    fun aCircleThroughTheOriginStillPassesThroughItWhenItsCentreMoves() {
        part.newSketch()
        draw(SketchTool.CIRCLE, Vec2(20.0, 10.0), Vec2(0.2, 0.1))
        val circle = definition().curves.single() as SketchCurve.Circle
        assertEquals(circle.centre, definition().points.single().id)
        assertEquals(SketchConstraint.OnCurve(SketchPointId.ORIGIN, circle.id), definition().constraints.single())
        val holds = SketchHolds(points = mapOf(circle.centre to Vec3(30.0, 40.0, 0.0)))
        val moved = solveSketch(definition(), emptyMap(), holds = holds)
        assertTrue(moved.conflicting.isEmpty() && !moved.unsettled)
        assertEquals(50.0, moved.geometry.radii.getValue(circle.id), 1e-6)
    }

    @Test
    fun theOriginAsCentreNeedsOnlyOneRemovableConstraint() {
        part.newSketch()
        draw(SketchTool.CIRCLE, Vec2(0.0, 0.0), Vec2(0.1, 0.1), Vec2(20.0, 0.0))
        val circle = definition().curves.single() as SketchCurve.Circle
        assertEquals(SketchConstraint.Coincident(circle.centre, SketchPointId.ORIGIN), definition().constraints.single())
        assertTrue(part.evaluation.sketches.getValue(sketch).redundant.isEmpty())
    }

    @Test
    fun aCircleCanStartAtALineEndAndPassThroughAnotherCirclesCentre() {
        part.newSketch()
        line(10.0 to 10.0, 30.0 to 10.0)
        val end = at(30.0, 10.0)
        draw(SketchTool.CIRCLE, Vec2(30.0, 30.0), Vec2(35.0, 30.0))
        val centre = at(30.0, 30.0)
        draw(SketchTool.CIRCLE, Vec2(30.0, 10.0), Vec2(30.0, 30.0))
        val circle = definition().curves.last() as SketchCurve.Circle
        assertTrue(SketchConstraint.Coincident(circle.centre, end) in definition().constraints)
        assertTrue(SketchConstraint.OnCurve(centre, circle.id) in definition().constraints)
    }

    @Test
    fun aThreePointCircleKeepsTheOriginALineEndAndAnotherLinesMiddle() {
        part.newSketch()
        line(0.0 to 0.0, 40.0 to 0.0)
        line(0.0 to 20.0, 40.0 to 20.0)
        val end = at(40.0, 0.0)
        draw(SketchTool.CIRCLE_3_POINTS, Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(20.0, 20.0))
        val circle = definition().curves.last() as SketchCurve.Circle
        val middle = definition().constraints.filterIsInstance<SketchConstraint.Midpoint>().single()
        val on = definition().constraints.filterIsInstance<SketchConstraint.OnCurve>().filter { it.curve == circle.id }
        assertEquals(setOf(SketchPointId.ORIGIN, end, middle.point), on.map { it.point }.toSet())
    }

    @Test
    fun anArcEndsOnTheLineItSnapsTo() {
        part.newSketch()
        line(-10.0 to 20.0, 30.0 to 20.0)
        draw(SketchTool.ARC, Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(0.0, 20.0))
        val arc = definition().curves.last() as SketchCurve.Arc
        assertTrue(SketchConstraint.OnCurve(arc.end, definition().curves.first().id) in definition().constraints)
    }

    @Test
    fun aLineCanEndAtThePointSharedByAnArcAndALine() {
        part.newSketch()
        line(0.0 to 20.0, 40.0 to 20.0)
        draw(SketchTool.ARC_3_POINTS, Vec2(0.0, 0.0), Vec2(20.0, 0.0), Vec2(10.0, 20.0))
        val arc = definition().curves.last() as SketchCurve.Arc
        val on = definition().constraints.filterIsInstance<SketchConstraint.OnCurve>()
        val shared = on.single { it.curve == arc.id }.point
        assertTrue(SketchConstraint.OnCurve(shared, definition().curves.first().id) in on)
        draw(SketchTool.LINE, Vec2(10.0, 35.0), Vec2(10.0, 20.0))
        assertEquals(shared, (definition().curves.last() as SketchCurve.Line).end)
    }

    @Test
    fun aSlotKeepsTheOriginOnTheSideClicked() {
        part.newSketch()
        draw(SketchTool.SLOT, Vec2(-20.0, 10.0), Vec2(20.0, 10.0), Vec2(0.0, 0.0))
        val on = definition().constraints.filterIsInstance<SketchConstraint.OnCurve>().single()
        val side = definition().curvesById.getValue(on.curve) as SketchCurve.Line
        assertEquals(SketchPointId.ORIGIN, on.point)
        assertEquals(0.0, where(side.start).y, NEAR)
    }

    @Test
    fun holdingTheRimOnAPickedPointReadsNoOtherPoints() {
        val at = Vec2(0.0, 20.0)
        val circle = SketchDefinition().withCircle(Placed.Free(Vec2(10.0, 0.0)), at)
        for (count in listOf(10, 1_000)) {
            val others = List(count) { SketchPoint(SketchPointId("other$it"), it.toDouble(), at.y) }
            val all = circle.points + others
            val points = object : AbstractList<SketchPoint>() {
                var reads = 0
                override val size = all.size

                override fun get(index: Int): SketchPoint {
                    reads++
                    return all[index]
                }
            }
            val rim = Placed.OnPoint(others.first().id, at)
            val id = circle.curves.single().id
            val held = circle.copy(points = points).heldOn(rim, id)
            assertEquals(SketchConstraint.OnCurve(rim.id, id), held.constraints.single())
            assertEquals(0, points.reads)
        }
    }

    @Test
    fun aLineStartedOnAnothersMiddleStaysHalfwayAlongIt() {
        part.newSketch()
        line(0.0 to 0.0, 40.0 to 0.0)
        line(20.3 to 0.2, 20.0 to 30.0)
        val (start, end) = (definition().curves.first() as SketchCurve.Line).let { it.start to it.end }
        val middle = at(20.0, 0.0)
        assertTrue(SketchConstraint.Midpoint(middle, definition().curves.first().id) in definition().constraints, "held halfway")
        workspace.runKeys("S")
        assertTrue(pointer().grab(pixel(40.0, 0.0)))
        pointer().dragTo(pixel(60.0, 0.0))
        pointer().drop()
        val points = part.evaluation.sketches.getValue(sketch).geometry.points
        val halfway = (points.getValue(start) + points.getValue(end)) * 0.5
        assertTrue(points.getValue(end).distanceTo(Vec2(40.0, 0.0)) > 1.0, "the end moved")
        assertTrue(points.getValue(middle).distanceTo(halfway) < 1e-6, "halfway still")
    }

    @Test
    fun aPointDraggedOntoAnotherLandsExactlyAndStaysThere() {
        part.newSketch()
        line(10.0 to 10.0, 30.0 to 10.0)
        line(10.0 to 30.0, 30.0 to 40.0)
        workspace.runKeys("S")
        val moved = at(30.0, 40.0)
        val onto = at(30.0, 10.0)
        assertTrue(pointer().grab(pixel(30.0, 40.0)))
        pointer().dragTo(pixel(30.4, 10.3))
        val snap = part.view.sketch.snap
        assertTrue(snap is Placed.OnPoint && snap.id == onto && snap.at.distanceTo(Vec2(30.0, 10.0)) < NEAR, "marked where it lands")
        pointer().drop()
        assertTrue(SketchConstraint.Coincident(moved, onto) in definition().constraints)
        assertTrue(where(onto).distanceTo(where(moved)) < 1e-6, "on it exactly")
        assertEquals(null, part.view.sketch.snap)
    }
}

// How near, in millimetres, a point found by where it was drawn is: a pixel's worth.
private const val NEAR = 0.01
