package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.outlineOf
import dittocad.model.evaluation.unlinking
import dittocad.model.evaluation.using
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Report 352: the outline of the face a sketch lies on used in the sketch, its curves held on the face's edges, bounding
 * regions that extrude, following the face as the model changes until unlinked.
 */
class UsedEdgesTest {
    private val plate = FeatureId("F1")
    private val top = FaceLink(BodyId(plate.value), "${plate.value}.top")

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { assertEquals(emptyList(), it.problems) }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    /** A plate made by [profile] [height] high, a sketch on its top using the top's whole outline, and an extrusion of it 5 up. */
    private fun outlined(profile: ProfileDefinition, height: String = "10 mm"): Triple<Part, FeatureId, FeatureId> {
        val (plated, _) = Part().adding("plate", ExtrudeFeature(profile, height))
        val (sketched, sketch) = plated.adding("sketch", SketchFeature(SketchDefinition(faceLink = top)))
        val evaluation = evaluate(sketched)
        val frame = assertNotNull(evaluation.sketches[sketch]).frame
        val drawn = sketchOf(sketched, sketch)
        val using = drawn.using(outlineOf(top, evaluation.solids), frame)
        assertEquals(0, using.unusable, "every edge of the top is straight or round")
        val used = sketched.updating(sketch) { it.copy(definition = SketchFeature(using.sketch)) }
        val (extruded, raised) = used.adding("raised", ExtrudeFeature(ProfileDefinition.Sketched(sketch), "5 mm"))
        return Triple(extruded, sketch, raised)
    }

    private fun sketchOf(part: Part, sketch: FeatureId): SketchDefinition = (part.feature(sketch).definition as SketchFeature).sketch

    private fun Part.reshaped(profile: ProfileDefinition): Part = updating(plate) { feature: Feature ->
        feature.copy(definition = (feature.definition as ExtrudeFeature).copy(profile = profile))
    }

    private fun volumeOf(evaluation: Evaluation, feature: FeatureId) =
        MassProperties.of(evaluation.solids.getValue(BodyId(feature.value))).volume

    @Test
    fun aRectangularFacesOutlineIsFourLinesSharingCornersThatExtrudeAndFollowTheFace() {
        val (part, sketch, raised) = outlined(ProfileDefinition.Rectangle("40 mm", "30 mm"))
        val drawn = sketchOf(part, sketch)
        assertEquals(4, drawn.curves.count { it is SketchCurve.Line && !it.construction }, "one line on each edge")
        assertEquals(4, drawn.points.size, "the lines share the corners")
        val before = evaluate(part)
        val solved = assertNotNull(before.sketches[sketch])
        assertEquals(emptySet(), solved.redundant, "a corner two edges share is held once")
        assertEquals(0, solved.freedom.count, "the outline is fully held by the face")
        assertNear(40.0 * 30.0 * 5.0, volumeOf(before, raised), "the outline extrudes")
        // The plate wider: the sketch's outline follows it, and so does what it extrudes.
        val wider = evaluate(part.reshaped(ProfileDefinition.Rectangle("50 mm", "30 mm")))
        assertNear(50.0 * 30.0 * 5.0, volumeOf(wider, raised), "the extrusion followed the face")
    }

    @Test
    fun aRoundFacesOutlineIsACircleThatFollowsItsRadius() {
        val (part, sketch, raised) = outlined(ProfileDefinition.Circle("10 mm"))
        assertEquals(1, sketchOf(part, sketch).curves.count { it is SketchCurve.Circle })
        assertNear(PI * 100.0 * 5.0, volumeOf(evaluate(part), raised), "the circle extrudes")
        val larger = evaluate(part.reshaped(ProfileDefinition.Circle("12 mm")))
        assertNear(PI * 144.0 * 5.0, volumeOf(larger, raised), "the circle followed the face's radius")
    }

    @Test
    fun usingTheOutlineAgainAddsNothingTwice() {
        val (part, sketch, _) = outlined(ProfileDefinition.Rectangle("40 mm", "30 mm"))
        val evaluation = evaluate(part)
        val again = sketchOf(part, sketch).using(outlineOf(top, evaluation.solids), assertNotNull(evaluation.sketches[sketch]).frame)
        assertEquals(sketchOf(part, sketch), again.sketch)
    }

    @Test
    fun anUnlinkedCurveStaysWhereTheFaceLeftItAndNoLongerFollows() {
        val (part, sketch, raised) = outlined(ProfileDefinition.Rectangle("40 mm", "30 mm"))
        // Wider first, so what unlinking keeps is where the face is now, not where the curves were first drawn.
        val wider = part.reshaped(ProfileDefinition.Rectangle("50 mm", "30 mm"))
        val solved = assertNotNull(evaluate(wider).sketches[sketch])
        val drawn = sketchOf(wider, sketch)
        val unlinked = drawn.unlinking(drawn.curves.map { it.id }.toSet(), solved.geometry)
        assertTrue(unlinked.constraints.none { it is SketchConstraint.UsesEdge }, "no curve holds to the face any more")
        val freed = wider.updating(sketch) { it.copy(definition = SketchFeature(unlinked)) }
            .reshaped(ProfileDefinition.Rectangle("60 mm", "30 mm"))
        assertNear(50.0 * 30.0 * 5.0, volumeOf(evaluate(freed), raised), "the sketch stayed where the face left it")
    }

    @Test
    fun aCurveWhoseEdgeIsGoneSaysSoAndKeepsItsPlace() {
        val (part, sketch, _) = outlined(ProfileDefinition.Rectangle("40 mm", "30 mm"))
        val drawn = sketchOf(part, sketch)
        val first = drawn.constraints.filterIsInstance<SketchConstraint.UsesEdge>().first()
        val gone = first.copy(edge = first.edge.copy(piece = 7))
        val broken = part.updating(sketch) {
            it.copy(
                definition = SketchFeature(
                    drawn.copy(
                        constraints = drawn.constraints.map { c ->
                            if (c ==
                                first
                            ) {
                                gone
                            } else {
                                c
                            }
                        },
                    ),
                ),
            )
        }
        val evaluation = Evaluator().evaluate(broken)
        val failed = assertIs<FeatureOutcome.Failed>(evaluation.outcomes[sketch])
        assertTrue("is no longer in the model" in failed.problem.message, failed.problem.message)
    }

    @Test
    fun aSketchUsingEdgesSavesAndReadsBack() {
        val (part, _, _) = outlined(ProfileDefinition.Rectangle("40 mm", "30 mm"))
        val written = DocumentFormat.encode(Document.of(part))
        assertTrue("uses-edge" in written)
        assertEquals(Document.of(part).parts, DocumentFormat.decode(written).parts)
    }
}
