package dittocad.model

import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec2
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SketchSetupFailure
import dittocad.model.evaluation.solveSketch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Patterns in a sketch: each copy held a set step on from what it copies, so a change to that moves every copy. */
class SketchPatternTest {
    /** A point held [x] across and [y] up from the origin, and [copies] more drawn loosely, none of them held. */
    private fun heldPoint(x: String, y: String, copies: Int): Triple<SketchDefinition, SketchPointId, List<SketchPointId>> {
        val (withPoint, point) = SketchDefinition().addingPoint(9.0, 11.0)
        val held = withPoint
            .constrained(SketchConstraint.HorizontalDistance(SketchPointId.ORIGIN, point, x))
            .constrained(SketchConstraint.VerticalDistance(SketchPointId.ORIGIN, point, y))
        var sketch = held
        val made = (1..copies).map { n -> sketch.addingPoint(5.0 + 17.0 * n, 3.0 * n).also { sketch = it.first }.second }
        return Triple(sketch, point, made)
    }

    private fun solved(sketch: SketchDefinition): Map<SketchPointId, Vec2> {
        val solve = solveSketch(sketch, emptyMap<String, Quantity>())
        assertEquals(emptySet(), solve.conflicting)
        assertEquals(0, solve.freedom.count, "every copy is held by what it copies")
        return solve.geometry.points
    }

    private fun assertAt(expected: Vec2, actual: Vec2?, what: String) =
        assertTrue(actual != null && actual.distanceTo(expected) < 1e-7, "$what at $actual, not $expected")

    @Test
    fun aLinearPatternsCopiesStandItsSpacingApartAndFollowWhatTheyCopy() {
        val (sketch, point, copies) = heldPoint("10 mm", "10 mm", 3)
        val pattern = SketchConstraint.LinearPattern(listOf(point), copies.map(::listOf), "20 mm")
        val patterned = sketch.constrained(pattern)
        val points = solved(patterned)
        copies.forEachIndexed { n, copy -> assertAt(Vec2(10.0 + 20.0 * (n + 1), 10.0), points[copy], "copy ${n + 1}") }
        // The point copied moved, and the spacing changed: every copy follows.
        val moved = patterned.copy(
            constraints = patterned.constraints.map {
                when (it) {
                    is SketchConstraint.HorizontalDistance -> it.copy(value = "15 mm")
                    is SketchConstraint.LinearPattern -> it.copy(value = "8 mm")
                    else -> it
                }
            },
        )
        val after = solved(moved)
        copies.forEachIndexed { n, copy -> assertAt(Vec2(15.0 + 8.0 * (n + 1), 10.0), after[copy], "copy ${n + 1} moved") }
    }

    @Test
    fun aLinearPatternAlongALineStepsTheWayTheLineRunsAndTurnsWithIt() {
        val (sketch, point, copies) = heldPoint("0 mm", "0 mm", 2)
        val (withTip, tip) = sketch.addingPoint(8.0, 6.0)
        val (withLine, line) = withTip.addingCurve { SketchCurve.Line(it, point, tip) }
        val leaning = withLine
            .constrained(SketchConstraint.HorizontalDistance(point, tip, "8 mm"))
            .constrained(SketchConstraint.VerticalDistance(point, tip, "6 mm"))
            .constrained(SketchConstraint.LinearPattern(listOf(tip), copies.map(::listOf), "5 mm", along = line))
        val points = solved(leaning)
        // The line runs 8 across and 6 up, a unit of it 0.8 across and 0.6 up.
        copies.forEachIndexed { n, copy -> assertAt(Vec2(8.0 + 4.0 * (n + 1), 6.0 + 3.0 * (n + 1)), points[copy], "copy ${n + 1}") }
        val upright = leaning.copy(
            constraints = leaning.constraints.map {
                if (it is SketchConstraint.HorizontalDistance && it.a == point) it.copy(value = "0 mm") else it
            },
        )
        val after = solved(upright)
        copies.forEachIndexed { n, copy -> assertAt(Vec2(0.0, 6.0 + 5.0 * (n + 1)), after[copy], "copy ${n + 1} turned with the line") }
    }

    @Test
    fun aCircularPatternsCopiesStandItsAngleApartAboutItsCentre() {
        val (sketch, point, copies) = heldPoint("10 mm", "0 mm", 5)
        val ring = sketch.constrained(SketchConstraint.CircularPattern(listOf(point), copies.map(::listOf), SketchPointId.ORIGIN, "60 deg"))
        val points = solved(ring)
        copies.forEachIndexed { n, copy ->
            val turn = PI / 3 * (n + 1)
            assertAt(Vec2(10 * cos(turn), 10 * sin(turn)), points[copy], "copy ${n + 1}")
        }
    }

    @Test
    fun aPatternsCopiesOfCirclesKeepTheirRadiusWithEqualAndTheWholeReadsBackAsWritten() {
        val (sketch, point, copies) = heldPoint("10 mm", "10 mm", 2)
        val (withCircle, circle) = sketch.addingCurve { SketchCurve.Circle(it, point, 2.5) }
        val sized = withCircle.constrained(SketchConstraint.Radius(circle, "3 mm"))
        val patterned = copies.fold(sized) { next, copy ->
            next.addingCurve {
                SketchCurve.Circle(it, copy, 4.0)
            }.let { (with, round) -> with.constrained(SketchConstraint.Equal(circle, round)) }
        }.constrained(SketchConstraint.LinearPattern(listOf(point), copies.map(::listOf), "20 mm"))
        val solve = solveSketch(patterned, emptyMap())
        assertEquals(0, solve.freedom.count)
        assertTrue(solve.geometry.radii.values.all { kotlin.math.abs(it - 3.0) < 1e-9 }, "${solve.geometry.radii}")
        val part = Part().adding("holes", SketchFeature(patterned)).first
        val written = DocumentFormat.encode(Document.of(part))
        assertEquals(part, DocumentFormat.decode(written).parts.single())
        assertTrue("\"linearPattern\"" in written && "\"version\": ${Document.VERSION}" in written, written.take(200))
    }

    @Test
    fun aPatternWhoseCopiesDoNotMatchWhatItCopiesIsRefusedAndSaysSo() {
        val (sketch, point, copies) = heldPoint("10 mm", "10 mm", 2)
        val broken = sketch.constrained(SketchConstraint.LinearPattern(listOf(point, SketchPointId.ORIGIN), copies.map(::listOf), "20 mm"))
        val failure = assertFailsWith<SketchSetupFailure> { solveSketch(broken, emptyMap()) }
        assertTrue("not every copy has as many" in failure.problem.message, failure.problem.message)
    }
}
