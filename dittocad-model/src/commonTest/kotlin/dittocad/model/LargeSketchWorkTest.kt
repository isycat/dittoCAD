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
    fun squaresSideBySideAreStillUnitedIntoOne() {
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
        assertEquals(9L, Booleans.runs - before, "each square united with the bar so far")
    }
}
