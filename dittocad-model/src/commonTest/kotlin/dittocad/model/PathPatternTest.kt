package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Circle
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PathReference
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
import dittocad.model.evaluation.LaidOut
import dittocad.model.evaluation.buildsOn
import dittocad.model.evaluation.copiesOf
import dittocad.model.evaluation.edgeReferenceOn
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
        evaluation.solids.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun pickedSidesIgnoreOtherCurvesAndClosingThePathSharesTheLastSide() {
        var sketch = SketchDefinition()
        val corners = listOf(0.0 to 0.0, 20.0 to 0.0, 20.0 to 20.0, 0.0 to 20.0).map { (x, y) ->
            sketch.addingPoint(x, y).also { sketch = it.first }.second
        }
        val sides = corners.mapIndexed { index, point ->
            sketch.addingCurve { SketchCurve.Line(it, point, corners[(index + 1) % corners.size]) }.also { sketch = it.first }.second
        }
        sketch = sketch.addingCurve { SketchCurve.Line(it, corners.first(), corners[2]) }.first
        fun last(picks: List<SketchCurveId>) = evaluate(
            patterned(sketch, { Placement.Path(PathReference.Curves(it, picks)) }, "4").first,
        ).bodies.getValue(BodyId("F3/4")).bounds
        val open = last(sides.take(2))
        assertNear(20.0, open.minX, "open end x")
        assertNear(20.0, open.minY, "open end y")
        val closed = last(sides)
        assertNear(0.0, closed.minX, "last corner x")
        assertNear(20.0, closed.minY, "last corner y")
    }

    private val upright = EdgeReference(FaceReference("F2.side0"), FaceReference("F2.side1"))

    @Test
    fun aPickedLineLeavingTheSketchPlaneKeepsItsHeight() {
        val (first, start) = SketchDefinition().addingPoint(0.0, 0.0)
        val (second, end) = first.addingPoint(12.0, 0.0, 16.0)
        val (sketch, line) = second.addingCurve { SketchCurve.Line(it, start, end) }
        val result = evaluate(patterned(sketch, { Placement.Path(it, listOf(line)) }).first)
        val middle = result.bodies.getValue(BodyId("F3/2")).bounds
        assertNear(6.0, middle.minX, "halfway across")
        assertNear(8.0, middle.minZ, "halfway up")
    }

    private fun onEdges(guide: ExtrudeFeature, edges: List<EdgeReference>, reversed: Boolean = false): Part {
        val placement = Placement.Path(PathReference.Edges(edges), reversed = reversed)
        return Part().adding("cube", cube).first.adding("guide", guide).first
            .adding("pattern", PatternFeature(FeatureId("F1"), placement, "4")).first
    }

    @Test
    fun anUprightEdgeRunsEitherWayAndFollowsTheHeightOfItsBody() {
        val guide = cube.copy(distance = "30 mm")
        val part = onEdges(guide, listOf(upright))
        val evaluator = Evaluator()
        assertTrue(part.buildsOn(FeatureId("F3"), FeatureId("F2"), evaluator.evaluate(part)))
        fun rise(input: Part) = evaluator.evaluate(input).bodies.getValue(BodyId("F3/4")).bounds.minZ
        val height = rise(part)
        assertNear(30.0, abs(height), "whole edge")
        assertNear(-height, rise(onEdges(guide, listOf(upright), reversed = true)), "other direction")
        val taller = part.updating(FeatureId("F2")) { it.copy(definition = guide.copy(distance = "60 mm")) }
        assertNear(2 * height, rise(taller), "changed edge")
        assertEquals(part, DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single())
    }

    @Test
    fun disconnectedEdgesDoNotMakeAPartialPattern() {
        val opposite = EdgeReference(FaceReference("F2.side2"), FaceReference("F2.side3"))
        val result = Evaluator().evaluate(onEdges(cube, listOf(upright, opposite)))
        val problem = assertIs<FeatureOutcome.Failed>(result.outcomes[FeatureId("F3")]).problem
        assertTrue("do not meet end to end" in problem.message, problem.message)
        assertEquals(2, result.bodies.size)
    }

    @Test
    fun aRoundEdgeSharesItsCircumferenceWithoutRepeatingTheStart() {
        val guide = ExtrudeFeature(ProfileDefinition.Circle("20 mm"), "10 mm")
        val body = evaluate(Part().adding("cube", cube).first.adding("guide", guide).first).solids.getValue(BodyId("F2"))
        val rim = body.edges.first { it.curve is Circle && it.startVertex.position.z > 0.0 }
        val result = evaluate(onEdges(guide, listOf(assertNotNull(edgeReferenceOn(body, rim)))))
        val opposite = result.bodies.getValue(BodyId("F3/3")).bounds
        assertNear(-2 * rim.startVertex.position.x, opposite.minX, "diameter")
        val second = result.bodies.getValue(BodyId("F3/2")).bounds
        val last = result.bodies.getValue(BodyId("F3/4")).bounds
        assertNear(20.0, abs(second.minY), "quarter")
        assertNear(-second.minY, last.minY, "three quarters")
    }

    @Test
    fun changingTheCountOnlyPlacesTheSourceEvenAmongUnrelatedVolumes() {
        fun work(size: Int): Int {
            val base = onEdges(cube, listOf(upright))
            val part = base.adding("other volumes", PatternFeature(FeatureId("F1"), Placement.Along(), size.toString())).first
            val evaluator = Evaluator()
            val pattern = FeatureId("F3")
            val before = evaluator.evaluate(part)
            assertEquals(emptyList(), before.problems)
            val calls = LaidOut.count
            val computed = evaluator.computations
            val changed = part.updating(pattern) { it.copy(definition = (it.definition as PatternFeature).copy(count = "6")) }
            val result = evaluator.evaluate(changed)
            assertEquals(emptyList(), result.problems)
            val source = result.bodies.getValue(BodyId("F1")).solid
            val copies = (2..6).map { result.bodies.getValue(BodyId.of(pattern, it.toString())).solid }
            assertEquals(0, copies.count { it.motion?.source !== (source.motion?.source ?: source) })
            assertEquals(0L, LaidOut.count - calls)
            return evaluator.computations - computed
        }
        assertEquals(1, work(10))
        assertEquals(1, work(1000))
    }

    @Test
    fun copiesAreSpreadEvenlyAlongALineAndAnArcJoinedEndToEnd() {
        val (sketch, curves) = bend()
        val (part, pattern) = patterned(sketch, { Placement.Path(it, curves) }, count = "4")
        val evaluation = evaluate(part)
        val length = 30.0 + PI * 10.0 / 2
        val second = evaluation.bodies.getValue(BodyId("${pattern.value}/2")).bounds
        assertNear(length / 3, second.minX, "the second a third of the way, on the line")
        assertNear(0.0, second.minY, "the second a third of the way, on the line")
        // The third two thirds of the way: past the line's 30 mm, the rest round the arc.
        val turned = (2 * length / 3 - 30.0) / 10.0
        val third = evaluation.bodies.getValue(BodyId("${pattern.value}/3")).bounds
        assertNear(30.0 + 10.0 * sin(turned), third.minX, "the third round the arc")
        assertNear(10.0 - 10.0 * cos(turned), third.minY, "the third round the arc")
        val last = evaluation.bodies.getValue(BodyId("${pattern.value}/4")).bounds
        assertNear(40.0, last.minX, "the last copy at the path's end")
        assertNear(10.0, last.minY, "the last copy at the path's end")
        assertNear(64.0, MassProperties.of(evaluation.solids.getValue(BodyId("${pattern.value}/4"))).volume, "each a cube")
    }

    @Test
    fun copiesTurnWithThePathWhereAskedAndRunTheOtherWayReversed() {
        val (sketch, curves) = bend()
        val following = evaluate(patterned(sketch, { Placement.Path(it, curves, follows = true) }).first)
        val last = following.bodies.getValue(BodyId("F3/3")).bounds
        // At the end the path runs along +Y, a quarter turn on from +X: the cube turns about Z through (40, 10).
        assertNear(36.0, last.minX, "turned a quarter about the path's end")
        assertNear(10.0, last.minY, "turned a quarter about the path's end")
        val back = evaluate(patterned(sketch, { Placement.Path(it, curves, reversed = true) }).first)
        // Reversed, the path starts at (40, 10): the last copy moves by (0, 0) - (40, 10).
        assertNear(-40.0, back.bodies.getValue(BodyId("F3/3")).bounds.minX, "the last copy at the other end")
    }

    @Test
    fun overADistanceTheLastLandsThereAndRoundACircleTheCopiesShareIt() {
        val (sketch, curves) = bend()
        val short = evaluate(patterned(sketch, { Placement.Path(it, curves, distance = "20 mm") }).first)
        assertNear(20.0, short.bodies.getValue(BodyId("F3/3")).bounds.minX, "the last 20 mm along")
        var round = SketchDefinition()
        val centre = round.addingPoint(0.0, 0.0).also { round = it.first }.second
        val circle = round.addingCurve { SketchCurve.Circle(it, centre, 20.0) }.also { round = it.first }.second
        val ring = evaluate(patterned(round, { Placement.Path(it, listOf(circle)) }, count = "4").first)
        // Round a closed path the four share it: a quarter each, from the circle's point on +X.
        assertNear(-40.0, ring.bodies.getValue(BodyId("F3/3")).bounds.minX, "halfway round, moved from (20, 0) to (-20, 0)")
        assertNear(20.0, ring.bodies.getValue(BodyId("F3/2")).bounds.minY, "a quarter round, moved to (0, 20)")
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

    /** A pattern on a path unlinks as any instance does. Each copy unlinked stands as it stood. */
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
            val (old, new) = before.solids.getValue(BodyId("${pattern.value}/$place")) to after.solids.getValue(BodyId.of(copy))
            assertTrue(
                old.bounds.min.distanceTo(new.bounds.min) <= 1e-6 && old.bounds.max.distanceTo(new.bounds.max) <= 1e-6,
                "copy $place",
            )
            val (oldMass, newMass) = MassProperties.of(old) to MassProperties.of(new)
            assertTrue(oldMass.centroid.distanceTo(newMass.centroid) <= 1e-6, "copy $place's centroid")
        }
    }
}
