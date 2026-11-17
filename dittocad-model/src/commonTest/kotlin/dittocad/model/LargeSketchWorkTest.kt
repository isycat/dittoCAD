package dittocad.model

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A sketch of 200 lines and more, extruded, does work as the shapes it holds are near each other, never as their number
 * squared (owner, performance): counted, never timed.
 */
class LargeSketchWorkTest {
    /** [count] squares of 10, [gap] apart, each side held level or upright and the first sized: 8 entities each. */
    private fun squares(count: Int, gap: Double): SketchDefinition {
        var sketch = SketchDefinition()
        repeat(count) { i ->
            val (x, y) = (i % 10) * (10.0 + gap) to (i / 10) * (10.0 + gap)
            val corners = listOf(x to y, x + 10 to y, x + 10 to y + 10, x to y + 10).map { (px, py) ->
                sketch.addingPoint(px, py).also { sketch = it.first }.second
            }
            corners.indices.forEach { k ->
                val (next, line) = sketch.addingCurve { SketchCurve.Line(it, corners[k], corners[(k + 1) % 4]) }
                sketch = next.constrained(if (k % 2 == 0) SketchConstraint.Horizontal(line) else SketchConstraint.Vertical(line))
            }
            sketch = sketch.constrained(SketchConstraint.Distance(corners[0], corners[1], "10 mm"))
        }
        return sketch
    }

    private fun extruded(sketch: SketchDefinition): Part {
        val (withSketch, id) = Part().adding("squares", SketchFeature(sketch))
        return withSketch.adding("blocks", ExtrudeFeature(ProfileDefinition.Sketched(id), "5 mm")).first
    }

    @Test
    fun fiftySquaresApartAreExtrudedWithNoBoolean() {
        val before = Booleans.runs
        val evaluation = Evaluator().evaluate(extruded(squares(50, gap = 20.0)))
        assertEquals(emptyList(), evaluation.problems)
        assertEquals(0L, Booleans.runs - before, "squares apart are one body together, with no union run")
        val volume = MassProperties.of(evaluation.bodies.getValue(BodyId("F2"))).volume
        assertTrue(abs(volume - 50 * 500.0) < 1e-6, "every square a block: $volume")
    }

    @Test
    fun squaresSideBySideAreOneWithNoBoolean() {
        // Ten squares in a row, each sharing a side with the next, drawn through shared corners: one bar.
        var sketch = SketchDefinition()
        val (low, high) = listOf(0.0, 10.0).map { y ->
            (0..10).map { x -> sketch.addingPoint(x * 10.0, y).also { sketch = it.first }.second }
        }
        val sides = (0 until 10).flatMap { listOf(low[it] to low[it + 1], high[it] to high[it + 1]) } + (0..10).map { low[it] to high[it] }
        sides.forEach { (a, b) -> sketch = sketch.addingCurve { SketchCurve.Line(it, a, b) }.first }
        val before = Booleans.runs
        val evaluation = Evaluator().evaluate(extruded(sketch))
        assertEquals(emptyList(), evaluation.problems)
        val bar = evaluation.bodies.getValue(BodyId("F2"))
        assertTrue(abs(MassProperties.of(bar).volume - 10 * 500.0) < 1e-6)
        assertEquals(1, bar.shells.size, "one bar")
        assertEquals(0L, Booleans.runs - before, "squares that share whole sides are joined along them, with no union run")
    }

    /** [sketch] with [count] pairs of circles of radius 3 along y = -20, 20 apart, each crossing its partner 4 on. */
    private fun withCircles(sketch: SketchDefinition, count: Int): SketchDefinition = (0 until count).fold(sketch) { next, i ->
        listOf(0.0, 4.0).fold(next) { drawn, along ->
            val (withCentre, centre) = drawn.addingPoint(i * 20.0 + along, -20.0)
            withCentre.addingCurve { SketchCurve.Circle(it, centre, 3.0) }.first
        }
    }

    @Test
    fun aSquareMovedFindsNoMeetingOfTheRoundsItDoesNotReachAgain() {
        // 50 squares and 30 pairs of circles that cross: their meetings are found once, and kept.
        val sketch = withCircles(squares(50, gap = 20.0), 30)
        val evaluator = Evaluator()
        assertEquals(emptyList(), evaluator.evaluate(extruded(sketch)).problems)
        val first = evaluator.meetingsFound
        assertTrue(first > 0, "the crossing circles' meetings are found the first time")
        // The first square moved, as a drag step moves it: its lines meet no circle.
        val corners = sketch.curves.filterIsInstance<SketchCurve.Line>().take(4).flatMap { it.ends }.toSet()
        val moved = sketch.copy(points = sketch.points.map { if (it.id in corners) it.copy(x = it.x + 1.5, y = it.y + 0.5) else it })
        assertEquals(emptyList(), evaluator.evaluate(extruded(moved)).problems)
        assertEquals(first, evaluator.meetingsFound, "no meeting of the circles found again")
        // A circle moved finds again only the meetings it takes part in: with its neighbours, not every circle's.
        val circle = moved.curves.filterIsInstance<SketchCurve.Circle>().first()
        val shifted = moved.copy(points = moved.points.map { if (it.id == circle.centre) it.copy(y = it.y + 0.5) else it })
        assertEquals(emptyList(), evaluator.evaluate(extruded(shifted)).problems)
        val again = evaluator.meetingsFound - first
        assertTrue(again in 1..FEW_MEETINGS, "only the moved circle's meetings found again: $again of $first")
    }

    @Test
    fun aSquareMovedCutsAndLooksRoundItsOwnPartAloneOfAllTheSketch() {
        // 200 squares apart: moving one, as a drag step moves it, writes it out, cuts it and walks its loop again, and no other square.
        val sketch = squares(200, gap = 20.0)
        val evaluator = Evaluator()
        assertEquals(emptyList(), evaluator.evaluate(extruded(sketch)).problems)
        val first = evaluator.sketchPartsFound
        assertEquals(400L, first, "each square cut and looked round once, the first time")
        assertEquals(200L, evaluator.sketchPartsKeyed, "each square written out once, the first time")
        val corners = sketch.curves.filterIsInstance<SketchCurve.Line>().take(4).flatMap { it.ends }.toSet()
        repeat(STEPS) { step ->
            val moved = sketch.copy(points = sketch.points.map { if (it.id in corners) it.copy(x = it.x + 0.1 * (step + 1)) else it })
            val (before, keyed) = evaluator.sketchPartsFound to evaluator.sketchPartsKeyed
            assertEquals(emptyList(), evaluator.evaluate(extruded(moved)).problems)
            assertEquals(2L, evaluator.sketchPartsFound - before, "the moved square's part alone, cut and looked round, at step $step")
            assertEquals(1L, evaluator.sketchPartsKeyed - keyed, "the moved square's part alone written out, at step $step")
        }
    }
}

// Drag steps taken.
private const val STEPS = 5

// The meetings one circle moved takes part in: with its partner as the drawing is cut, then the six pairs of the two
// circles' four arcs as it is checked.
private const val FEW_MEETINGS = 7L
