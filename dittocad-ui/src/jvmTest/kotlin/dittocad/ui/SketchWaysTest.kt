package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Report 503: the sketch's tools drawn other ways, from their hold menus. */
@OptIn(ExperimentalTestApi::class)
class SketchWaysTest {
    private val part = Session(Part(), "bracket")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")

    // Looking straight down at the XY plane, 800 by 600 pixels.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun click(x: Double, y: Double) {
        val at = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        pointer().hover(at)
        pointer().click(at, adding = false)
    }

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun solved() = part.evaluation.sketches.getValue(sketch)

    private fun draw(tool: SketchTool, vararg at: Vec2) {
        part.newSketch()
        part.view.sketch.use(tool)
        at.forEach { click(it.x, it.y) }
    }

    private fun centreOf(curve: SketchCurve) = solved().geometry.points.getValue(checkNotNull(curve.centre))

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) < 0.5, "$what: expected about $expected, got $actual")

    @Test
    fun aCircleFromThreePointsRunsThroughAllThree() {
        draw(SketchTool.CIRCLE_3_POINTS, Vec2(10.0, 0.0), Vec2(30.0, 0.0), Vec2(10.0, 20.0))
        val circle = definition().curves.single() as SketchCurve.Circle
        assertNear(20.0, centreOf(circle).x, "centre x")
        assertNear(10.0, centreOf(circle).y, "centre y")
        assertNear(sqrt(200.0), solved().geometry.radii.getValue(circle.id), "radius")
    }

    @Test
    fun aCircleFromTwoPointsHasThemAcrossIt() {
        draw(SketchTool.CIRCLE_2_POINTS, Vec2(10.0, 5.0), Vec2(30.0, 5.0))
        val circle = definition().curves.single() as SketchCurve.Circle
        assertNear(20.0, centreOf(circle).x, "centre x")
        assertNear(10.0, solved().geometry.radii.getValue(circle.id), "radius")
    }

    @Test
    fun aCentreRectangleStaysCentredOnItsCentre() {
        draw(SketchTool.CENTRE_RECTANGLE, Vec2(20.0, 10.0), Vec2(30.0, 15.0))
        val sides = definition().curves.filterIsInstance<SketchCurve.Line>().filterNot { it.construction }
        assertEquals(4, sides.size)
        assertTrue(definition().curves.any { it.construction }, "a construction diagonal")
        assertTrue(definition().constraints.any { it is SketchConstraint.Midpoint }, "its middle held on the centre")
        val corners = sides.flatMap { it.points }.map { solved().geometry.points.getValue(it) }
        assertNear(10.0, corners.minOf { it.x }, "left")
        assertNear(30.0, corners.maxOf { it.x }, "right")
        assertNear(5.0, corners.minOf { it.y }, "bottom")
        assertEquals(emptySet(), solved().conflicting)
    }

    @Test
    fun anArcFromThreePointsGoesRoundThroughTheThird() {
        draw(SketchTool.ARC_3_POINTS, Vec2(30.0, 10.0), Vec2(10.0, 10.0), Vec2(20.0, 20.0))
        val arc = definition().curves.single() as SketchCurve.Arc
        assertNear(20.0, centreOf(arc).x, "centre x")
        assertNear(10.0, centreOf(arc).y, "centre y")
        assertNear(10.0, solved().geometry.radii.getValue(arc.id), "radius")
        // Counterclockwise from its start to its end over the top, through the third point.
        val start = solved().geometry.points.getValue(arc.start)
        assertNear(30.0, start.x, "it starts on the right, going round over the top")
    }

    @Test
    fun aPolygonIsRegularAboutItsCentreWithACornerWherePlaced() {
        draw(SketchTool.POLYGON, Vec2(20.0, 10.0), Vec2(30.0, 10.0))
        val sides = definition().curves.filterIsInstance<SketchCurve.Line>()
        assertEquals(FIRST_SIDES, sides.size)
        val corners = sides.map { solved().geometry.points.getValue(it.start) }
        corners.forEach { assertNear(10.0, it.distanceTo(Vec2(20.0, 10.0)), "each corner on the circle about the centre") }
        val lengths = sides.map { solved().geometry.points.getValue(it.start).distanceTo(solved().geometry.points.getValue(it.end)) }
        lengths.forEach { assertNear(10.0, it, "a hexagon's side is its radius") }
        assertTrue(corners.any { it.distanceTo(Vec2(30.0, 10.0)) < 0.5 }, "a corner where it was placed")
        assertEquals(emptySet(), solved().conflicting)
    }

    @Test
    fun aPolygonsSizeAndSidesAreTyped() {
        part.newSketch()
        part.view.sketch.use(SketchTool.POLYGON)
        click(0.0, 0.0)
        val at = camera.project(Vec3(15.0, 0.0, 0.0), size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        pointer().hover(at)
        "12, 8".forEach { part.typeSize(it) }
        assertTrue(part.placeTyped())
        val sides = definition().curves.filterIsInstance<SketchCurve.Line>()
        assertEquals(8, sides.size, "eight sides, as typed after the size")
        val circle = definition().curves.filterIsInstance<SketchCurve.Circle>().single()
        assertTrue(circle.construction)
        assertNear(12.0, solved().geometry.radii.getValue(circle.id), "its corners 12 from the centre")
        assertEquals(8, part.view.sketch.sides, "the next polygon has as many")
    }

    @Test
    fun aPolygonsAngleTypedThirdHoldsItsFirstCorner() {
        typedPolygon("12, 6, 15")
        val angle = definition().constraints.filterIsInstance<SketchConstraint.Angle>().single()
        assertEquals("15 deg", angle.value, "held at the angle typed, a dimension like any other")
        val corners = definition().curves.filterIsInstance<SketchCurve.Line>().filterNot { it.construction }
            .map { solved().geometry.points.getValue(it.start) }
        val wanted = Vec2(12 * kotlin.math.cos(Math.toRadians(15.0)), 12 * kotlin.math.sin(Math.toRadians(15.0)))
        assertTrue(corners.any { it.distanceTo(wanted) < 1e-6 }, "a corner 15 degrees round from x: $corners")
        assertEquals(emptySet(), solved().conflicting)
        assertEquals(null, part.view.sketch.polygonAngle, "the next polygon turns freely again")
    }

    @Test
    fun aPolygonWithoutAnAngleTakesALevelSideAtOnce() {
        typedPolygon("12, 6")
        assertTrue(definition().constraints.none { it is SketchConstraint.Angle }, "no angle held unless typed")
        val side = definition().curves.filterIsInstance<SketchCurve.Line>().first { !it.construction }
        part.editSketch(checkNotNull(part.view.sketch.feature)) { it.constrained(SketchConstraint.Horizontal(side.id)) }
        val (start, end) = solved().geometry.points.let { it.getValue(side.start) to it.getValue(side.end) }
        assertTrue(abs(start.y - end.y) < 1e-6, "the side held level: $start, $end")
        assertEquals(emptySet(), solved().conflicting)
    }

    private fun typedPolygon(typed: String) {
        part.newSketch()
        part.view.sketch.use(SketchTool.POLYGON)
        click(0.0, 0.0)
        val at = camera.project(Vec3(15.0, 5.0, 0.0), size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        pointer().hover(at)
        typed.forEach { part.typeSize(it) }
        assertTrue(part.placeTyped())
    }

    @Test
    fun theCircleButtonsHoldMenuTakesTheOtherWays() = uiTest {
        part.newSketch()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        val circle = SketchCommands.toolCommand(SketchTool.CIRCLE)
        onNodeWithContentDescription(SketchTool.CIRCLE.title + keysOf(workspace, circle)).performTouchInput { longClick() }
        waitForIdle()
        assertEquals(SketchWays.of(SketchTool.CIRCLE), workspace.holdMenus.open, "a held press opens the circle's ways")
        onNodeWithTag("Circle from 3 points").performClick()
        waitForIdle()
        assertEquals(SketchTool.CIRCLE_3_POINTS, part.view.sketch.tool)
    }
}
