package dittocad.ui

import dittocad.kernel.math.Vec2
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Patterns in a sketch as a user makes them (the another app comparison, docs/sketch-flows-vs-other.md): pick what to
 * copy, the pattern's command, and type how many and how far apart; the copies stay linked to what they copy.
 */
class SketchPatternFlowTest {
    private val part = Session(Part(), "plate")
    private val workspace = Workspace(part)
    private val sketch = FeatureId("F1")

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun solved() = part.evaluation.sketches.getValue(sketch)

    private fun circles() = definition().curves.filterIsInstance<SketchCurve.Circle>()

    private fun centres() = circles().map { solved().geometry.points.getValue(it.centre) }

    /** A circle of radius 3 about a centre held [x] across and [y] up from the origin, picked. */
    private fun heldCircle(x: String, y: String): SketchCurve.Circle {
        part.newSketch()
        part.editSketch(sketch) { it.withCircle(Placed.Free(Vec2(9.0, 1.0)), Vec2(12.0, 1.0)) }
        val circle = circles().single()
        part.editSketch(sketch) {
            it.constrained(SketchConstraint.HorizontalDistance(SketchPointId.ORIGIN, circle.centre, x))
                .constrained(SketchConstraint.VerticalDistance(SketchPointId.ORIGIN, circle.centre, y))
                .constrained(SketchConstraint.Radius(circle.id, "3 mm"))
        }
        part.view.sketch.pick(SketchItem.Curve(circle.id), adding = false)
        return circle
    }

    /** Types [text] as the keys type it, and Enter. */
    private fun type(text: String) {
        text.forEach { assertTrue(part.typeSize(it), "'$it' types") }
        assertTrue(part.placeTyped(), "'$text' is taken")
    }

    private fun assertNear(expected: Vec2, actual: Vec2, what: String) =
        assertTrue(actual.distanceTo(expected) < 1e-6, "$what at $actual, not $expected")

    private fun setValue(change: (SketchConstraint) -> SketchConstraint?) = part.editSketch(sketch) { definition ->
        definition.copy(constraints = definition.constraints.map { change(it) ?: it })
    }

    @Test
    fun fourCirclesTwentyApartAreThreeActionsAndFollowTheCircleTheyCopy() {
        heldCircle("10 mm", "10 mm")
        // Picked (1), P (2), "4, 20" and Enter (3).
        assertTrue(workspace.runKeys("P"), "a circle picked is patterned in a row with P")
        type("4, 20")
        assertEquals(4, circles().size)
        centres().sortedBy { it.x }.forEachIndexed { n, at -> assertNear(Vec2(10.0 + 20.0 * n, 10.0), at, "centre ${n + 1}") }
        assertEquals(0, solved().freedom.count, "every copy is held")
        assertTrue(solved().geometry.radii.values.all { abs(it - 3.0) < 1e-9 }, "as round as the circle: ${solved().geometry.radii}")
        assertTrue(sketchSizesShown(definition(), solved(), emptyMap()).any { it.shown.expression == "20 mm" }, "the spacing is shown")
        // The circle moved and the spacing changed: every copy follows.
        setValue { (it as? SketchConstraint.HorizontalDistance)?.copy(value = "30 mm") }
        setValue { (it as? SketchConstraint.LinearPattern)?.copy(value = "12 mm") }
        centres().sortedBy { it.x }.forEachIndexed { n, at -> assertNear(Vec2(30.0 + 12.0 * n, 10.0), at, "centre ${n + 1}") }
    }

    @Test
    fun sixHolesRoundTheOriginAreThreeActionsAndGoOnceRound() {
        heldCircle("20 mm", "0 mm")
        assertTrue(workspace.runKeys("Shift+P"), "and round with Shift+P")
        type("6")
        val expected = (0 until 6).map { Vec2(20 * cos(PI / 3 * it), 20 * sin(PI / 3 * it)) }
        expected.forEach { at -> assertTrue(centres().any { it.distanceTo(at) < 1e-6 }, "a hole at $at: ${centres()}") }
        assertEquals(6, circles().size)
        assertEquals(0, solved().freedom.count)
        // Turned further apart, they follow round.
        setValue { (it as? SketchConstraint.CircularPattern)?.copy(value = "30 deg") }
        (0 until 6).map { Vec2(20 * cos(PI / 6 * it), 20 * sin(PI / 6 * it)) }.forEach { at ->
            assertTrue(centres().any { it.distanceTo(at) < 1e-6 }, "a hole at $at: ${centres()}")
        }
    }

    @Test
    fun holesRoundAPointPickedTurnAboutItAndFollowItWhenItMoves() {
        val circle = heldCircle("30 mm", "10 mm")
        part.editSketch(sketch) { it.addingPoint(19.0, 11.0).first }
        val centre = definition().points.last().id
        part.editSketch(sketch) {
            it.constrained(SketchConstraint.HorizontalDistance(SketchPointId.ORIGIN, centre, "20 mm"))
                .constrained(SketchConstraint.VerticalDistance(SketchPointId.ORIGIN, centre, "10 mm"))
        }
        // The circle, then the point to turn about (1, 2), Shift+P (3), "4" and Enter (4).
        part.view.sketch.pick(SketchItem.Curve(circle.id), adding = false)
        part.view.sketch.pick(SketchItem.Point(centre), adding = true)
        assertTrue(workspace.runKeys("Shift+P"))
        type("4")
        val pattern = definition().constraints.filterIsInstance<SketchConstraint.CircularPattern>().single()
        assertEquals(centre, pattern.centre, "round the point picked, not the origin")
        fun expected(x: Double, y: Double) = (0 until 4).map { n -> Vec2(x + 10 * cos(PI / 2 * n), y + 10 * sin(PI / 2 * n)) }
        expected(20.0, 10.0).forEach { at -> assertTrue(centres().any { it.distanceTo(at) < 1e-6 }, "a hole at $at: ${centres()}") }
        assertEquals(0, solved().freedom.count)
        // The centre moved: the original keeps its own place, and every copy turns about the centre where it is now.
        setValue { if (it is SketchConstraint.VerticalDistance && it.b == centre) it.copy(value = "0 mm") else null }
        val now = Vec2(20.0, 0.0)
        val from = Vec2(30.0, 10.0) - now
        (0 until 4).map { n -> now + turned(from, PI / 2 * n) }.forEach { at ->
            assertTrue(centres().any { it.distanceTo(at) < 1e-6 }, "a hole at $at: ${centres()}")
        }
    }

    @Test
    fun aPatternPickedTakesANewCountAndStepTyped() {
        heldCircle("0 mm", "0 mm")
        assertTrue(workspace.runCommand(SketchCommands.LINEAR_PATTERN))
        type("3, 10")
        val index = definition().constraints.indexOfFirst { it is SketchConstraint.LinearPattern }
        part.view.sketch.pick(SketchItem.Constraint(index), adding = false)
        type("5, 8")
        assertEquals(5, circles().size)
        centres().sortedBy { it.x }.forEachIndexed { n, at -> assertNear(Vec2(8.0 * n, 0.0), at, "centre ${n + 1}") }
        part.view.sketch.pick(SketchItem.Constraint(index), adding = false)
        type("2")
        assertEquals(2, circles().size, "fewer: the last copies go, their points with them")
        assertEquals(2, definition().points.size, "the circle's centre and its copy's: ${definition().points}")
        assertEquals(0, solved().freedom.count)
    }

    @Test
    fun aCopyDeletedLeavesTheOthersWhereTheyStand() {
        heldCircle("0 mm", "0 mm")
        assertTrue(workspace.runCommand(SketchCommands.LINEAR_PATTERN))
        type("4, 10")
        val second = circles().first { abs(solved().geometry.points.getValue(it.centre).x - 10.0) < 1e-6 }
        part.editSketch(sketch) { it.without(listOf(SketchItem.Curve(second.id), SketchItem.Point(second.centre))) }
        val pattern = definition().constraints.filterIsInstance<SketchConstraint.LinearPattern>().single()
        assertEquals(listOf(0, 1, 1), pattern.copies.map { it.size }, "the copy's place is left empty")
        setValue { (it as? SketchConstraint.LinearPattern)?.copy(value = "15 mm") }
        assertEquals(listOf(0.0, 30.0, 45.0), centres().map { it.x }.sorted().map { Math.round(it * 1e6) / 1e6 })
    }

    @Test
    fun nothingPickedMakesNoPatternAndTypingDoesNothing() {
        part.newSketch()
        assertFalse(workspace.runCommand(SketchCommands.LINEAR_PATTERN))
        assertFalse(part.typeSize('4'), "nothing is waiting for a count")
    }
}
