package dittocad.model

import dittocad.exchange.step.Colour
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Material
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A sketch's regions carried along a path of another sketch's curves: volumes as Pappus's theorem gives them. */
class SweepTest {
    /** A sketch on the XY plane of one circle of [radius] round ([x], [y]). */
    private fun disc(radius: Double, x: Double = 0.0, y: Double = 0.0): SketchDefinition {
        val (sketch, centre) = SketchDefinition().addingPoint(x, y)
        return sketch.addingCurve { SketchCurve.Circle(it, centre, radius) }.first
    }

    /**
     * A sketch on the XZ plane, its x the model's and its y the model's z: up 30 from ([x], 0), a quarter bend of radius
     * 20 towards +x, then on along x to [end]. The ids of its line, arc and line, in that order.
     */
    private fun elbow(x: Double = 0.0, end: Double = 50.0): Pair<SketchDefinition, List<SketchCurveId>> {
        var sketch = SketchDefinition(plane = SketchPlane.XZ)
        fun point(px: Double, py: Double) = sketch.addingPoint(px, py).also { sketch = it.first }.second
        val (foot, low, centre, high) = listOf(x to 0.0, x to 30.0, x + 20.0 to 30.0, x + 20.0 to 50.0).map { (px, py) -> point(px, py) }
        val far = point(end, 50.0)
        val up = sketch.addingCurve { SketchCurve.Line(it, foot, low) }.also { sketch = it.first }.second
        // An arc runs counterclockwise from its start: from the bend's top round to where the first line ends.
        val bend = sketch.addingCurve { SketchCurve.Arc(it, centre, high, low, 20.0) }.also { sketch = it.first }.second
        val along = sketch.addingCurve { SketchCurve.Line(it, high, far) }.also { sketch = it.first }.second
        return sketch to listOf(up, bend, along)
    }

    /** [profile] and [path] drawn, and [profile]'s regions carried along [curves] of [path], after [before]. */
    private fun swept(
        profile: SketchDefinition,
        path: SketchDefinition,
        curves: List<SketchCurveId>,
        operation: Operation = Operation.NewBody,
        before: Part = Part(),
    ): Pair<Part, FeatureId> {
        val (first, drawn) = before.adding("profile", SketchFeature(profile))
        val (second, along) = first.adding("path", SketchFeature(path))
        return second.adding("swept", SweepFeature(ProfileDefinition.Sketched(drawn), PathReference.Curves(along, curves), operation))
    }

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
        evaluation.solids.values.forEach { assertEquals(emptyList(), BodyCheck.findings(it)) }
    }

    private fun volumeOf(evaluation: Evaluation, id: FeatureId) = MassProperties.of(evaluation.solids.getValue(BodyId(id.value))).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aCircleCarriedAlongALineABendAndALineIsAPipeWhicheverWayItsPathIsListed() {
        val (path, curves) = elbow()
        // Pappus: the disc's area times the path's length, its centroid on the path.
        val pipe = PI * 9.0 * (30.0 + 20.0 * PI / 2 + 30.0)
        val (part, sweep) = swept(disc(3.0), path, curves)
        val evaluation = evaluate(part)
        assertNear(pipe, volumeOf(evaluation, sweep), "the pipe")
        assertNear(2584.7244290365306, volumeOf(evaluation, sweep), "the oracle's volume")
        val faces = evaluation.solids.getValue(BodyId(sweep.value)).faces.map { it.name.value }
        assertTrue("${sweep.value}.start" in faces && "${sweep.value}.end" in faces, "an open path ends in the profile: $faces")
        // Listed from its far end, the path is still run from the end on the profile's plane.
        val (backwards, again) = swept(disc(3.0), path, curves.reversed())
        assertNear(pipe, volumeOf(evaluate(backwards), again), "listed backwards")
        assertEquals(part, DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single(), "reads back as written")
    }

    @Test
    fun aCircleSweptIsOneFaceAlongEachLegThatAnswersToTheNameOfEitherHalf() {
        val (path, curves) = elbow()
        val (part, sweep) = swept(disc(3.0), path, curves)
        val body = evaluate(part).solids.getValue(BodyId(sweep.value))
        assertEquals(5, body.faces.size, "a face round each leg and the two ends: ${body.faces.map { it.name }}")
        // A file saved when the circle was two halves names the second half: its colour goes on the bend's one face.
        val red = Material(Colour(200, 30, 40))
        val painted = part.updating(sweep) { it.copy(faceMaterials = mapOf("${sweep.value}.side1.leg1" to red)) }
        val faces = Evaluator().evaluate(painted).materials.getValue(BodyId(sweep.value)).faces
        assertEquals(mapOf(FaceName("${sweep.value}.side0.leg1") to red), faces)
    }

    /**
     * Report 275: a sweep carried along a portion of its path. Half the elbow's length ends halfway round its bend, and
     * the pipe is half the whole one; a file saved before sweeps had a portion says nothing of it and is the whole path.
     */
    @Test
    fun aSweepCarriedAlongAPortionOfItsPathStopsThatFarAlongIt() {
        val (path, curves) = elbow()
        val pipe = PI * 9.0 * (30.0 + 20.0 * PI / 2 + 30.0)
        val (whole, sweep) = swept(disc(3.0), path, curves)
        val portioned = { portion: String ->
            whole.updating(sweep) { it.copy(definition = (it.definition as SweepFeature).copy(portion = portion)) }
        }
        listOf("0.5" to 0.5, "0.25" to 0.25, "9 / 10" to 0.9, "1" to 1.0).forEach { (typed, portion) ->
            assertNear(pipe * portion, volumeOf(evaluate(portioned(typed)), sweep), "the pipe along $typed of its path")
        }
        val half = portioned("0.5")
        assertEquals(half, DocumentFormat.decode(DocumentFormat.encode(Document.of(half))).parts.single(), "reads back as written")
        val saved = DocumentFormat.encode(Document.of(whole))
        assertTrue("portion" !in saved, "the whole path is not written, as files saved before sweeps had a portion")
        assertEquals(whole, DocumentFormat.decode(saved).parts.single(), "a file with no portion is the whole path")
        listOf("0", "1.5").forEach { typed ->
            val outcome = Evaluator().evaluate(portioned(typed)).outcomes.getValue(sweep)
            assertIs<FeatureOutcome.Failed>(outcome, "a portion of $typed carries the profile nowhere it can go")
        }
    }

    @Test
    fun aProfileBesideItsPathIsCarriedByItsOwnCentroidRoundTheBend() {
        // The disc 4 nearer the bend's axis than the path: it turns at 16 where the path turns at 20.
        val (path, curves) = elbow()
        val (part, sweep) = swept(disc(3.0, x = 4.0, y = 7.0), path, curves)
        assertNear(PI * 9.0 * (30.0 + 16.0 * PI / 2 + 30.0), volumeOf(evaluate(part), sweep), "the pipe, off its path")
    }

    @Test
    fun aClosedPathIsRunFromWhereItCrossesTheProfilesPlaneAndHasNoEnds() {
        // A track on the XZ plane: up x = 0 from z = -10 to 10, half a turn of radius 5, down x = 10, half a turn back.
        var sketch = SketchDefinition(plane = SketchPlane.XZ)
        fun point(x: Double, y: Double) = sketch.addingPoint(x, y).also { sketch = it.first }.second
        val corners = listOf(0.0 to -10.0, 0.0 to 10.0, 10.0 to 10.0, 10.0 to -10.0).map { (x, y) -> point(x, y) }
        val (over, under) = listOf(point(5.0, 10.0), point(5.0, -10.0))
        val curves = listOf<(SketchCurveId) -> SketchCurve>(
            { SketchCurve.Line(it, corners[0], corners[1]) },
            { SketchCurve.Arc(it, over, corners[2], corners[1], 5.0) },
            { SketchCurve.Line(it, corners[2], corners[3]) },
            { SketchCurve.Arc(it, under, corners[0], corners[3], 5.0) },
        ).map { curve -> sketch.addingCurve(curve).also { sketch = it.first }.second }
        // The disc lies on the XY plane, which the track's first line crosses half way up, at the origin.
        val (part, sweep) = swept(disc(1.0), sketch, curves)
        val evaluation = evaluate(part)
        assertNear(PI * (40.0 + 2 * PI * 5.0), volumeOf(evaluation, sweep), "the ring")
        val faces = evaluation.solids.getValue(BodyId(sweep.value)).faces.map { it.name.value }
        assertTrue(faces.none { it.endsWith(".start") || it.endsWith(".end") }, "a closed path has no ends: $faces")
    }

    @Test
    fun aPathOfLinesIsMitredAtItsCorners() {
        // A 20 × 20 frame on the XZ plane, and a 2 × 3 bar from (1, -1) to (3, 2) on the XY plane, which the frame's first
        // side crosses half way up. The bar's centroid lies 2 inside the path, and each corner takes twice that off its run.
        var path = SketchDefinition(plane = SketchPlane.XZ)
        val corners = listOf(0.0 to -10.0, 0.0 to 10.0, 20.0 to 10.0, 20.0 to -10.0).map { (x, y) ->
            path.addingPoint(x, y).also { path = it.first }.second
        }
        val sides = corners.indices.map { i ->
            path.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % 4]) }.also { path = it.first }.second
        }
        var bar = SketchDefinition()
        val drawn = listOf(1.0 to -1.0, 3.0 to -1.0, 3.0 to 2.0, 1.0 to 2.0).map { (x, y) ->
            bar.addingPoint(x, y).also { bar = it.first }.second
        }
        drawn.indices.forEach { i -> bar = bar.addingCurve { SketchCurve.Line(it, drawn[i], drawn[(i + 1) % 4]) }.first }
        val (part, sweep) = swept(bar, path, sides)
        assertNear(6.0 * (80.0 - 16.0), volumeOf(evaluate(part), sweep), "the frame")
    }

    @Test
    fun aSweepCutsItsVolumeFromWhatItCrosses() {
        // A 40 × 20 × 60 block, and a pipe of radius 3 up through it from (10, 10), round the bend and out of its side at x = 40.
        val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "60 mm")).first
        val (path, curves) = elbow(x = 10.0, end = 60.0)
        val (part, _) = swept(disc(3.0, x = 10.0, y = 10.0), path, curves, Operation.Cut(), block)
        val evaluation = evaluate(part)
        val bore = PI * 9.0 * (30.0 + 20.0 * PI / 2 + 10.0)
        assertNear(40.0 * 20.0 * 60.0 - bore, MassProperties.of(evaluation.solids.getValue(BodyId("F1"))).volume, "the block less its bore")
    }

    @Test
    fun aPathThatDoesNotMeetItsProfilesPlaneIsAProblem() {
        val (path, curves) = elbow()
        val lifted = path.copy(origin = listOf("0 mm", "0 mm", "5 mm"))
        val (part, sweep) = swept(disc(3.0), lifted, curves)
        val evaluation = Evaluator().evaluate(part)
        val failed = assertIs<FeatureOutcome.Failed>(evaluation.outcomes[sweep])
        assertTrue("does not meet the plane" in failed.problem.message, failed.problem.message)
    }
}
