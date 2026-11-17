package dittocad.model

import dittocad.constraints.SketchSolver
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.conflict
import dittocad.model.evaluation.solveSketch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A sketch whose solving does not settle from where it is drawn is shown where it was drawn, the constraints that did
 * not settle named as a conflict's are, with what to do: never a sketch that fails whole without saying where.
 */
class SketchUnsettledTest {
    private val a = SketchPointId("P1")
    private val b = SketchPointId("P2")

    // Three distances that need a triangle, drawn nearly in a line from the origin.
    private val sketch = SketchDefinition(
        points = listOf(SketchPoint(a, 1.0, 0.0), SketchPoint(b, 2.0, 0.1)),
        constraints = listOf(
            SketchConstraint.Distance(SketchPointId.ORIGIN, a, "50 mm"),
            SketchConstraint.Distance(a, b, "50 mm"),
            SketchConstraint.Distance(SketchPointId.ORIGIN, b, "70 mm"),
        ),
        nextId = 3,
    )

    @Test
    fun aSketchThatDoesNotSettleNamesItsConstraintsAndStaysWhereDrawn() {
        // Solving given one step for each unknown, and one more: too few to settle these.
        val solve = solveSketch(sketch, emptyMap(), solver = SketchSolver(stepsPerUnknown = 1))
        assertTrue(solve.unsettled, "said not to settle")
        assertEquals(setOf(0, 1, 2), solve.conflicting, "the three distances that did not settle")
        assertEquals(Vec2(2.0, 0.1), solve.geometry.points.getValue(b), "its points where they were drawn")
        val problem = checkNotNull(conflict(solve))
        assertEquals("solving constraints #1, #2, #3 did not settle from where the sketch is drawn", problem.message)
        assertTrue(solve.on(Frame.WORLD).problem?.remedy.orEmpty().startsWith("drag their points nearer"))
        // With the steps a sketch is given, the same sketch settles into its triangle.
        assertTrue(solveSketch(sketch, emptyMap()).conflicting.isEmpty())
    }
}
