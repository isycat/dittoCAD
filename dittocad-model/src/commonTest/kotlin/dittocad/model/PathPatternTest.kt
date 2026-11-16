package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.copiesOf
import dittocad.model.evaluation.unlinkingCopy
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Copies spread along a sketch's curves joined end to end: where each lands, and turned with the path where asked. */
class PathPatternTest {
    /** A 4 mm cube with a corner at the origin, the volume repeated. */
    private val cube = ExtrudeFeature(ProfileDefinition.Rectangle("4 mm", "4 mm"), "4 mm")

    /** A sketch of a line from (0, 0) to (30, 0), then a quarter arc round (30, 10) to (40, 10); the ids of both. */
    private fun bend(): Pair<SketchDefinition, List<SketchCurveId>> {
        var sketch = SketchDefinition()
        fun point(x: Double, y: Double) = sketch.addingPoint(x, y).also { sketch = it.first }.second
        val (start, corner, centre, end) = listOf(0.0 to 0.0, 30.0 to 0.0, 30.0 to 10.0, 40.0 to 10.0).map { (x, y) -> point(x, y) }
        val line = sketch.addingCurve { SketchCurve.Line(it, start, corner) }.also { sketch = it.first }.second
        val arc = sketch.addingCurve { SketchCurve.Arc(it, centre, corner, end, 10.0) }.also { sketch = it.first }.second
        return sketch to listOf(line, arc)
    }

    private fun patterned(sketch: SketchDefinition, placement: (FeatureId) -> Placement, count: String = "3"): Pair<Part, FeatureId> {
        val (drawn, path) = Part().adding("cube", cube).first.adding("path", SketchFeature(sketch))
        return drawn.adding("pattern", PatternFeature(FeatureId("F1"), placement(path), count))
    }

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.bodies.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun copiesAreSpreadEvenlyAlongALineAndAnArcJoinedEndToEnd() {
        val (sketch, curves) = bend()
        val (part, pattern) = patterned(sketch, { Placement.Path(it, curves) }, count = "4")
        val evaluation = evaluate(part)
        val length = 30.0 + PI * 10.0 / 2
        val second = evaluation.bodies.getValue(BodyId("${pattern.value}/2")).bounds
        assertNear(length / 3, second.min.x, "the second a third of the way, on the line")
        assertNear(0.0, second.min.y, "the second a third of the way, on the line")
        // The third two thirds of the way: past the line's 30 mm, the rest round the arc.
        val turned = (2 * length / 3 - 30.0) / 10.0
        val third = evaluation.bodies.getValue(BodyId("${pattern.value}/3")).bounds
        assertNear(30.0 + 10.0 * sin(turned), third.min.x, "the third round the arc")
        assertNear(10.0 - 10.0 * cos(turned), third.min.y, "the third round the arc")
        val last = evaluation.bodies.getValue(BodyId("${pattern.value}/4")).bounds
        assertNear(40.0, last.min.x, "the last copy at the path's end")
        assertNear(10.0, last.min.y, "the last copy at the path's end")
        assertNear(64.0, MassProperties.of(evaluation.bodies.getValue(BodyId("${pattern.value}/4"))).volume, "each a cube")
    }

    @Test
    fun copiesTurnWithThePathWhereAskedAndRunTheOtherWayReversed() {
        val (sketch, curves) = bend()
        val following = evaluate(patterned(sketch, { Placement.Path(it, curves, follows = true) }).first)
        val last = following.bodies.getValue(BodyId("F3/3")).bounds
        // At the end the path runs along +Y, a quarter turn on from +X: the cube turns about Z through (40, 10).
        assertNear(36.0, last.min.x, "turned a quarter about the path's end")
        assertNear(10.0, last.min.y, "turned a quarter about the path's end")
        val back = evaluate(patterned(sketch, { Placement.Path(it, curves, reversed = true) }).first)
        // Reversed, the path starts at (40, 10): the last copy moves by (0, 0) - (40, 10).
        assertNear(-40.0, back.bodies.getValue(BodyId("F3/3")).bounds.min.x, "the last copy at the other end")
    }

    @Test
    fun overADistanceTheLastLandsThereAndRoundACircleTheCopiesShareIt() {
        val (sketch, curves) = bend()
        val short = evaluate(patterned(sketch, { Placement.Path(it, curves, distance = "20 mm") }).first)
        assertNear(20.0, short.bodies.getValue(BodyId("F3/3")).bounds.min.x, "the last 20 mm along")
        var round = SketchDefinition()
        val centre = round.addingPoint(0.0, 0.0).also { round = it.first }.second
        val circle = round.addingCurve { SketchCurve.Circle(it, centre, 20.0) }.also { round = it.first }.second
        val ring = evaluate(patterned(round, { Placement.Path(it, listOf(circle)) }, count = "4").first)
        // Round a closed path the four share it: a quarter each, from the circle's point on +X.
        assertNear(-40.0, ring.bodies.getValue(BodyId("F3/3")).bounds.min.x, "halfway round, moved from (20, 0) to (-20, 0)")
        assertNear(20.0, ring.bodies.getValue(BodyId("F3/2")).bounds.min.y, "a quarter round, moved to (0, 20)")
        assertEquals(4, ring.bodies.size, "the cube and three copies, none on another")
    }

    @Test
    fun curvesThatDoNotJoinAndADistanceBeyondThePathAreProblemsAndAPathPatternReadsBackAsWritten() {
        var apart = SketchDefinition()
        val (a, b, c, d) = listOf(0.0 to 0.0, 10.0 to 0.0, 20.0 to 0.0, 30.0 to 0.0).map { (x, y) ->
            apart.addingPoint(x, y).also { apart = it.first }.second
        }
        val first = apart.addingCurve { SketchCurve.Line(it, a, b) }.also { apart = it.first }.second
        val second = apart.addingCurve { SketchCurve.Line(it, c, d) }.also { apart = it.first }.second
        val (gap, pattern) = patterned(apart, { Placement.Path(it, listOf(first, second)) })
        val failed = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(gap).outcomes[pattern]).problem
        assertTrue("do not meet end to end" in failed.message, failed.message)
        val (sketch, curves) = bend()
        val (far, beyond) = patterned(sketch, { Placement.Path(it, curves, distance = "100 mm") })
        val tooFar = assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(far).outcomes[beyond]).problem
        assertTrue("longer than the path" in tooFar.message, tooFar.message)
        val placement = Placement.Path(FeatureId("F2"), curves, "20 mm", reversed = true, follows = true)
        val (cutting, _) = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("50 mm", "20 mm"), "4 mm")).first
            .adding("path", SketchFeature(sketch)).first
            .adding("pattern", PatternFeature(FeatureId("F1"), placement, "4", Operation.Cut()))
        assertEquals(cutting, DocumentFormat.decode(DocumentFormat.encode(Document.of(cutting))).parts.single())
    }

    /** owner, 2026-11-16: pattern on path. Each copy unlinked stands as it stood. */
    @Test
    fun everyCopyTurnedAlongThePathUnlinksWhereItStood() {
        val (sketch, curves) = bend()
        val (part, pattern) = patterned(sketch, { Placement.Path(it, curves, follows = true) }, count = "4")
        val before = evaluate(part)
        val places = part.copiesOf(pattern, before)
        assertEquals(listOf(2, 3, 4), places)
        places.forEach { place ->
            val (unlinked, copy) = assertNotNull(part.unlinkingCopy(pattern, place, before), "copy $place")
            val after = evaluate(unlinked)
            val (old, new) = before.bodies.getValue(BodyId("${pattern.value}/$place")) to after.bodies.getValue(BodyId.of(copy))
            assertTrue(
                old.bounds.min.distanceTo(new.bounds.min) <= 1e-6 && old.bounds.max.distanceTo(new.bounds.max) <= 1e-6,
                "copy $place",
            )
            val (oldMass, newMass) = MassProperties.of(old) to MassProperties.of(new)
            assertTrue(oldMass.centroid.distanceTo(newMass.centroid) <= 1e-6, "copy $place's centroid")
        }
    }
}
