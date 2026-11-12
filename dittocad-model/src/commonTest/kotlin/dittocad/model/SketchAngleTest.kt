package dittocad.model

import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec2
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SketchSetupFailure
import dittocad.model.evaluation.angleArms
import dittocad.model.evaluation.solveSketch
import dittocad.model.evaluation.turnFor
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An angle between two of a sketch's lines, measured between their arms from where they meet. */
class SketchAngleTest {
    /**
     * A level line from the origin 20 mm long and a second line 15 mm long from the origin too, drawn 45 degrees up, or
     * drawn from its far end back to the origin where [reversed]; the angle between them [angle].
     */
    private fun corner(
        angle: String,
        reversed: Boolean = false,
    ): Triple<SketchDefinition, Pair<SketchPointId, SketchPointId>, SketchPointId> {
        val (withEnd, end) = SketchDefinition().addingPoint(19.0, 0.5)
        val (withStart, start) = withEnd.addingPoint(0.2, -0.1)
        val (withTip, tip) = withStart.addingPoint(10.0, 10.0)
        val (withLevel, level) = withTip.addingCurve { SketchCurve.Line(it, start, end) }
        val (withLeaning, leaning) = withLevel.addingCurve {
            if (reversed) SketchCurve.Line(it, tip, start) else SketchCurve.Line(it, start, tip)
        }
        val sketch = listOf(
            SketchConstraint.Coincident(SketchPointId.ORIGIN, start),
            SketchConstraint.Horizontal(level),
            SketchConstraint.Distance(start, end, "20 mm"),
            SketchConstraint.Distance(start, tip, "15 mm"),
            SketchConstraint.Angle(level, leaning, angle),
        ).fold(withLeaning, SketchDefinition::constrained)
        return Triple(sketch, start to end, tip)
    }

    private fun solvedAngle(sketch: SketchDefinition, ends: Pair<SketchPointId, SketchPointId>, tip: SketchPointId): Double {
        val solve = solveSketch(sketch, emptyMap<String, Quantity>())
        assertEquals(emptySet(), solve.conflicting)
        assertEquals(0, solve.freedom.count, "the corner is held")
        val points = solve.geometry.points
        val (start, end) = ends.first to ends.second
        return assertNotNull(angleArms(points.getValue(start), points.getValue(end), points.getValue(start), points.getValue(tip))).between
    }

    @Test
    fun anAngleHoldsTwoLinesThatFarApart() {
        val (sketch, ends, tip) = corner("30 deg")
        assertEquals(PI / 6, solvedAngle(sketch, ends, tip), 1e-9)
        val (obtuse, obtuseEnds, obtuseTip) = corner("120 deg")
        assertEquals(2 * PI / 3, solvedAngle(obtuse, obtuseEnds, obtuseTip), 1e-9)
    }

    @Test
    fun theAngleIsBetweenArmsTowardsEachLinesFarEndWhicheverWayTheLineWasDrawn() {
        val (sketch, ends, tip) = corner("30 deg", reversed = true)
        assertEquals(PI / 6, solvedAngle(sketch, ends, tip), 1e-9)
        val solved = solveSketch(sketch, emptyMap()).geometry.points
        assertTrue(solved.getValue(tip).y > 0, "it keeps to the side it was drawn on")
    }

    @Test
    fun armsRunFromWhereTheLinesMeetTowardsTheirFarEnds() {
        // Two lines that do not reach each other: they meet at (10, 0), where the first's line crosses the second's.
        val arms = assertNotNull(angleArms(Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(10.0, 5.0), Vec2(10.0, 10.0)))
        assertEquals(0.0, assertNotNull(arms.vertex).distanceTo(Vec2(10.0, 0.0)), 1e-12)
        assertEquals(0.0, arms.first.distanceTo(Vec2(-1.0, 0.0)), 1e-12, "back towards its far end, the origin")
        assertEquals(0.0, arms.second.distanceTo(Vec2(0.0, 1.0)), 1e-12)
        assertEquals(PI / 2, arms.between, 1e-12)
        assertNull(
            assertNotNull(angleArms(Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(0.0, 2.0), Vec2(5.0, 2.0))).vertex,
            "parallel lines never meet",
        )
        // The turn asked of the lines, start to end, keeps the arms' way round: here the second turns clockwise.
        assertEquals(-PI / 4 + PI, turnFor(Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(10.0, 5.0), Vec2(10.0, 10.0), PI / 4), 1e-12)
    }

    @Test
    fun anAngleNeedsAnAngleAndTwoLinesAndReadsBackAsWritten() {
        val (sketch, _, _) = corner("5 mm")
        val failure = assertFailsWith<SketchSetupFailure> { solveSketch(sketch, emptyMap()) }
        assertTrue("is a length, not an angle" in failure.problem.message, failure.problem.message)
        val (good, _, _) = corner("30 deg")
        val part = Part().adding("corner", SketchFeature(good)).first
        assertEquals(part, DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single())
        assertTrue("\"angle\"" in DocumentFormat.encode(Document.of(part)))
        val onACircle = good.addingCurve { SketchCurve.Circle(it, SketchPointId.ORIGIN, 3.0) }
            .let { (next, circle) -> next.constrained(SketchConstraint.Angle(SketchCurveId("C4"), circle, "10 deg")) }
        assertFailsWith<SketchSetupFailure> { solveSketch(onACircle, emptyMap()) }
    }
}
