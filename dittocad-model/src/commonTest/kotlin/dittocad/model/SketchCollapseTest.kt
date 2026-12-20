package dittocad.model

import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.solveSketch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Constraints a sketch meets only by drawing a line down to nothing cannot all hold (regression case 174): a line held
 * level and upright is a conflict to answer, never a rectangle collapsed without a word.
 */
class SketchCollapseTest {
    private val a = SketchPointId("P1")
    private val b = SketchPointId("P2")
    private val line = SketchCurve.Line(SketchCurveId("C3"), a, b)

    private fun drawn(vararg constraints: SketchConstraint) = SketchDefinition(
        points = listOf(SketchPoint(a, 0.0, 0.0), SketchPoint(b, 0.0, 20.0)),
        curves = listOf(line),
        constraints = constraints.toList(),
        nextId = 4,
    )

    @Test
    fun aLineHeldLevelAndUprightCannotHold() {
        val solved = solveSketch(drawn(SketchConstraint.Vertical(line.id), SketchConstraint.Horizontal(line.id)), emptyMap())
        assertEquals(setOf(0, 1), solved.conflicting, "both constraints that hold the line")
    }

    @Test
    fun aLineThatKeepsItsLengthIsNoConflict() {
        assertTrue(solveSketch(drawn(SketchConstraint.Vertical(line.id)), emptyMap()).conflicting.isEmpty())
    }
}
