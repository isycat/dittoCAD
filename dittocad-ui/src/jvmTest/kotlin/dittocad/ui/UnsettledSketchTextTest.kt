package dittocad.ui

import dittocad.constraints.SketchSolver
import dittocad.kernel.math.Frame
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.solveSketch
import kotlin.test.Test
import kotlin.test.assertEquals

/** A sketch whose solving does not settle says so where its freedom is shown, and how many constraints it names. */
class UnsettledSketchTextTest {
    @Test
    fun aSketchThatDoesNotSettleSaysSoNotThatItIsOverConstrained() {
        val (a, b) = SketchPointId("P1") to SketchPointId("P2")
        val sketch = SketchDefinition(
            points = listOf(SketchPoint(a, 1.0, 0.0), SketchPoint(b, 2.0, 0.1)),
            constraints = listOf(
                SketchConstraint.Distance(SketchPointId.ORIGIN, a, "50 mm"),
                SketchConstraint.Distance(a, b, "50 mm"),
                SketchConstraint.Distance(SketchPointId.ORIGIN, b, "70 mm"),
            ),
            nextId = 3,
        )
        val solved = solveSketch(sketch, emptyMap(), solver = SketchSolver(stepsPerUnknown = 1)).on(Frame.WORLD)
        assertEquals("Does not settle: 3 constraints cannot be met from where it is drawn", freedomText(solved))
    }
}
