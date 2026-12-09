package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.SolvedSketch
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Every constraint button works in either order (report 351): picks first and then the button, or the button first,
 * which waits for what it needs, adds the constraint once it has it, and waits again for the next until Escape.
 */
@OptIn(ExperimentalTestApi::class)
class ConstraintBothOrdersTest {
    /** A sketch of two slanted lines and two circles, none touching, open with nothing picked. */
    private class Drawing {
        val part = Session(Part(), "bracket")
        val workspace = Workspace(part)
        val sketch = FeatureId("F1")
        private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
        private val size = 800 to 600

        fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

        fun pixel(x: Double, y: Double): Offset = camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let {
            Offset(it.x.toFloat(), it.y.toFloat())
        }

        fun click(at: Pair<Double, Double>, adding: Boolean = false) = pointer().click(pixel(at.first, at.second), adding)

        fun constraints() = (part.part.feature(sketch).definition as SketchFeature).sketch.constraints

        val mode get() = part.view.sketch

        init {
            part.newSketch()
            line(10.0 to 10.0, 50.0 to 20.0)
            line(10.0 to 40.0, 45.0 to 60.0)
            circle(80.0 to 30.0, 90.0 to 30.0)
            circle(80.0 to 70.0, 88.0 to 70.0)
            assertTrue(mode.picked.isEmpty() && mode.tool == SketchTool.SELECT)
        }

        private fun line(from: Pair<Double, Double>, to: Pair<Double, Double>) {
            workspace.runKeys("L")
            click(from)
            click(to)
            workspace.runKeys("Escape")
            workspace.runKeys("Escape")
        }

        private fun circle(centre: Pair<Double, Double>, rim: Pair<Double, Double>) {
            workspace.runKeys("C")
            click(centre)
            click(rim)
        }
    }

    // Where to click on each: a line at its middle, a circle on its rim, a point on itself.
    private val lineA = 30.0 to 15.0
    private val lineB = 27.5 to 50.0
    private val circleC = 80.0 to 40.0
    private val circleD = 88.0 to 70.0
    private val startA = 10.0 to 10.0
    private val endA = 50.0 to 20.0
    private val startB = 10.0 to 40.0
    private val endB = 45.0 to 60.0

    /** What each kind is given, in a meaningful order, and what it makes of it. */
    private val cases: List<Triple<ConstraintKind, List<Pair<Double, Double>>, KClass<out SketchConstraint>>> = listOf(
        Triple(ConstraintKind.HORIZONTAL, listOf(lineA), SketchConstraint.Horizontal::class),
        Triple(ConstraintKind.VERTICAL, listOf(lineA), SketchConstraint.Vertical::class),
        Triple(ConstraintKind.PARALLEL, listOf(lineA, lineB), SketchConstraint.Parallel::class),
        Triple(ConstraintKind.COLLINEAR, listOf(lineA, lineB), SketchConstraint.Collinear::class),
        Triple(ConstraintKind.SYMMETRIC, listOf(startB, endB, lineA), SketchConstraint.Symmetric::class),
        Triple(ConstraintKind.PERPENDICULAR, listOf(lineA, lineB), SketchConstraint.Perpendicular::class),
        Triple(ConstraintKind.EQUAL, listOf(lineA, lineB), SketchConstraint.Equal::class),
        Triple(ConstraintKind.COINCIDENT, listOf(endA, startB), SketchConstraint.Coincident::class),
        Triple(ConstraintKind.TANGENT, listOf(lineA, circleC), SketchConstraint.Tangent::class),
        Triple(ConstraintKind.CONCENTRIC, listOf(circleC, circleD), SketchConstraint.Concentric::class),
        Triple(ConstraintKind.ON_CURVE, listOf(endB, circleC), SketchConstraint.OnCurve::class),
        Triple(ConstraintKind.MIDPOINT, listOf(startB, lineA), SketchConstraint.Midpoint::class),
        Triple(ConstraintKind.FIXED, listOf(startA), SketchConstraint.Fixed::class),
        Triple(ConstraintKind.DIMENSION, listOf(startA, endB), SketchConstraint.Distance::class),
    )

    @Test
    fun everyKindIsCovered() = assertEquals(ConstraintKind.entries.toSet(), cases.map { it.first }.toSet())

    @Test
    fun picksFirstThenTheButtonAddsTheConstraintAtOnce() = cases.forEach { (kind, picks, made) ->
        val drawing = Drawing()
        picks.forEachIndexed { index, at -> drawing.click(at, adding = index > 0) }
        assertEquals(picks.size, drawing.mode.picked.size, "$kind picked")
        assertTrue(drawing.workspace.runCommand(SketchCommands.constraintCommand(kind)), "$kind runs")
        assertTrue(made.isInstance(drawing.constraints().singleOrNull()), "$kind made ${drawing.constraints()}")
        assertNull(drawing.mode.arming, "$kind does not wait after it was made from the picks")
        assertTrue(drawing.mode.picked.isEmpty(), "$kind lets go of its picks")
    }

    @Test
    fun theButtonFirstWaitsTakesThePicksInAnyOrderAndWaitsAgainUntilEscape() = cases.forEach { (kind, picks, made) ->
        val drawing = Drawing()
        assertTrue(drawing.workspace.runCommand(SketchCommands.constraintCommand(kind)), "$kind runs with nothing picked")
        assertEquals(kind, drawing.mode.arming, "$kind waits")
        assertTrue(drawing.constraints().isEmpty(), "$kind makes nothing yet")
        // Last first: the order picked never matters.
        picks.reversed().forEachIndexed { index, at ->
            assertTrue(drawing.constraints().isEmpty(), "$kind waits for all it needs")
            drawing.click(at)
            if (index < picks.size - 1) assertEquals(index + 1, drawing.mode.picked.size, "$kind takes each pick")
        }
        assertTrue(made.isInstance(drawing.constraints().singleOrNull()), "$kind made ${drawing.constraints()}")
        assertEquals(kind, drawing.mode.arming, "$kind still waits for the next")
        assertTrue(drawing.mode.picked.isEmpty(), "$kind lets go of its picks")
        drawing.workspace.runKeys("Escape")
        assertNull(drawing.mode.arming, "Escape ends $kind")
        assertEquals(SketchTool.SELECT, drawing.mode.tool)
    }

    @Test
    fun tooFewPickedThenTheButtonKeepsThemAndWaitsForTheRest() = cases.filter { it.second.size > 1 }.forEach { (kind, picks, made) ->
        val drawing = Drawing()
        drawing.click(picks.first())
        assertTrue(drawing.workspace.runCommand(SketchCommands.constraintCommand(kind)), "$kind runs")
        assertEquals(kind, drawing.mode.arming, "$kind waits")
        assertEquals(1, drawing.mode.picked.size, "$kind keeps the pick")
        picks.drop(1).forEach(drawing::click)
        assertTrue(made.isInstance(drawing.constraints().singleOrNull()), "$kind made ${drawing.constraints()}")
    }

    @Test
    fun aWaitingConstraintIsAppliedAgainAndAgain() {
        val drawing = Drawing()
        drawing.workspace.runCommand(SketchCommands.constraintCommand(ConstraintKind.FIXED))
        drawing.click(startA)
        drawing.click(startB)
        assertEquals(2, drawing.constraints().filterIsInstance<SketchConstraint.Fixed>().size)
        assertEquals(ConstraintKind.FIXED, drawing.mode.arming)
    }

    @Test
    fun whatAWaitingConstraintCannotTakeIsNeitherLitNorPicked() {
        val drawing = Drawing()
        drawing.workspace.runCommand(SketchCommands.constraintCommand(ConstraintKind.PARALLEL))
        drawing.pointer().hover(drawing.pixel(circleC.first, circleC.second))
        assertNull(drawing.mode.hovered, "a circle is never parallel")
        drawing.click(circleC)
        assertTrue(drawing.mode.picked.isEmpty())
        drawing.pointer().hover(drawing.pixel(lineA.first, lineA.second))
        assertTrue(drawing.mode.hovered is SketchItem.Curve, "a line is lit")
        // Near a line's end, the line is taken rather than its point.
        drawing.click(endA.first - 1.0 to endA.second - 0.25)
        assertTrue(drawing.mode.picked.single() is SketchItem.Curve)
    }

    @Test
    fun aLinesLengthIsDimensionedByAClickOnNothingAndItsAngleByASecondLine() {
        val drawing = Drawing()
        drawing.workspace.runKeys("D")
        assertEquals(ConstraintKind.DIMENSION, drawing.mode.arming, "D waits with nothing picked")
        drawing.click(lineA)
        assertTrue(drawing.constraints().isEmpty(), "a second line could make it an angle")
        drawing.click(-40.0 to -40.0)
        assertTrue(drawing.constraints().single() is SketchConstraint.Distance, "a click on nothing takes the length")
        drawing.click(lineA)
        drawing.click(lineB)
        assertTrue(drawing.constraints().last() is SketchConstraint.Angle, "${drawing.constraints()}")
    }

    @Test
    fun aClickOnNothingWithNothingToAddStopsEveryWaitingConstraintAndDraggingWorksAgain() = cases.forEach { (kind, picks, _) ->
        val drawing = Drawing()
        drawing.workspace.runCommand(SketchCommands.constraintCommand(kind))
        // One pick that makes nothing alone, then a click on nothing: the tool stops and lets go of it.
        if (picks.size > 1) drawing.click(picks.first())
        drawing.click(-40.0 to -40.0)
        assertTrue(drawing.constraints().isEmpty(), "$kind adds nothing from a click on nothing")
        assertNull(drawing.mode.arming, "a click on nothing ends $kind")
        assertTrue(drawing.mode.picked.isEmpty(), "$kind lets go of its picks")
        assertTrue(drawing.pointer().grab(drawing.pixel(lineA.first, lineA.second)), "after $kind, a line can be dragged")
        drawing.pointer().drop()
    }

    @Test
    fun whatEveryConstraintHoldsStillDragsWithItHolding() = cases.filter {
        it.first != ConstraintKind.FIXED
    }.forEach { (kind, picks, made) ->
        val drawing = Drawing()
        picks.forEachIndexed { index, at -> drawing.click(at, adding = index > 0) }
        drawing.workspace.runCommand(SketchCommands.constraintCommand(kind))
        drawing.mode.pick(null, adding = false)
        val solved = { drawing.part.evaluation.sketches.getValue(drawing.sketch) }
        // Grabbed where the constraint now puts the first thing picked: a line at its middle, a circle on its rim.
        val sketch = (drawing.part.part.feature(drawing.sketch).definition as SketchFeature).sketch
        val first = itemsOf(drawing.constraints().single()).first()
        val place = placeOf(first, sketch, solved())
        val grabbed = drawing.pointer().grab(drawing.pixel(place.x, place.y))
        assertTrue(grabbed, "after $kind, what it holds can be grabbed")
        drawing.pointer().dragTo(drawing.pixel(place.x + 2.0, place.y + 3.0))
        drawing.pointer().drop()
        assertTrue(drawing.constraints().any(made::isInstance), "$kind is kept through the drag")
        assertTrue(solved().conflicting.isEmpty(), "$kind still holds after the drag")
    }

    /** Where [item] is drawn: a point where it is, a curve halfway along its run. */
    private fun placeOf(item: SketchItem, sketch: SketchDefinition, solved: SolvedSketch): Vec2 = when (item) {
        is SketchItem.Point -> solved.geometry.points.getValue(item.id)
        else -> curvePoints(sketch.curves.first { it.id == (item as SketchItem.Curve).id }, solved).let { it[it.size / 2] }
    }

    @Test
    fun aRightClickStopsAWaitingConstraintOrADrawingTool() {
        val drawing = Drawing()
        drawing.workspace.runCommand(SketchCommands.constraintCommand(ConstraintKind.ON_CURVE))
        drawing.click(endB)
        assertTrue(drawing.mode.stopTool(), "a waiting constraint stops")
        assertNull(drawing.mode.arming)
        assertTrue(drawing.mode.picked.isEmpty())
        drawing.workspace.runKeys("L")
        assertTrue(drawing.mode.stopTool(), "a drawing tool stops")
        assertEquals(SketchTool.SELECT, drawing.mode.tool)
        assertTrue(!drawing.mode.stopTool(), "with no tool in use, the right click opens the menu")
    }

    @Test
    fun aClickOnWhatAWaitingConstraintCannotTakeSaysWhatItTakesAndWaitsOn() {
        val drawing = Drawing()
        drawing.workspace.runCommand(SketchCommands.constraintCommand(ConstraintKind.PARALLEL))
        drawing.click(circleC)
        assertEquals(ConstraintKind.PARALLEL, drawing.mode.arming, "it still waits")
        val said = drawing.part.view.refused?.said?.texts.orEmpty().joinToString("")
        assertTrue("two lines" in said, "it says what it takes: $said")
    }

    @Test
    fun theButtonAgainOrAnotherToolStopsTheWait() {
        val drawing = Drawing()
        val parallel = SketchCommands.constraintCommand(ConstraintKind.PARALLEL)
        drawing.workspace.runCommand(parallel)
        drawing.workspace.runCommand(parallel)
        assertNull(drawing.mode.arming, "the button again")
        drawing.workspace.runCommand(parallel)
        drawing.workspace.runKeys("L")
        assertNull(drawing.mode.arming, "another tool")
        assertEquals(SketchTool.LINE, drawing.mode.tool)
    }

    @Test
    fun theBarsButtonWithNothingPickedIsOfferedAndWaitsLitWithItsNameHeadsUp() = uiTest {
        val drawing = Drawing()
        setContent { DittoScreen(drawing.workspace) }
        onNodeWithContentDescription("Parallel").assertIsEnabled().performClick()
        waitForIdle()
        assertEquals(ConstraintKind.PARALLEL, drawing.mode.arming)
        onNode(hasText("Parallel") and hasAnyAncestor(hasTestTag(HEADS_UP))).assertExists()
    }
}
