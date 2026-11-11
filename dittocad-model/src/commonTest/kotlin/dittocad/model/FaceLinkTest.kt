package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.extrudingFace
import dittocad.model.evaluation.isLinked
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.unlinked
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The owner's report 134: a volume extruded from a picked face stays linked to that face by how it was made. */
class FaceLinkTest {
    private val plate = BodyId("F1")
    private val pocket = FeatureId("F2")
    private val raised = FeatureId("F3")

    /**
     * A 40 × 30 × 10 plate, a 10 mm square pocket cut 5 mm into it at [x], and a block extruded 3 mm up from the pocket's
     * floor, which is the cutter's bottom face, linked to it as face F2.bottom of the plate.
     */
    private fun part(x: String = "10 mm"): Part = Part()
        .adding("plate", FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm")).first
        .adding(
            "pocket",
            FeatureDefinition.Extrude(
                ProfileDefinition.Rectangle("10 mm", "10 mm"),
                "10 mm",
                origin = listOf(x, "10 mm", "5 mm"),
                operation = Operation.Cut(),
            ),
        ).first
        .extrudingFace(FaceLink(plate, "F2.bottom"), "3 mm").first

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part)

    private fun volumeOf(evaluation: Evaluation, feature: FeatureId): Double =
        MassProperties.of(evaluation.bodies.getValue(BodyId(feature.value))).volume

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-9 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    @Test
    fun aVolumeExtrudedFromACutsFaceSitsOnIt() {
        val evaluation = evaluate(part())
        assertEquals(emptyList(), evaluation.problems)
        assertNear(10.0 * 10.0 * 3.0, volumeOf(evaluation, raised), "the block on the pocket's floor")
        assertNear(5.0, evaluation.bodies.getValue(BodyId("F3")).bounds.min.z, "it stands on the floor")
        assertTrue(part().isLinked(raised))
    }

    @Test
    fun theLinkWaitsWhileItsFaceIsGoneAndHoldsAgainWhenItComesBack() {
        val away = part("100 mm")
        val gone = evaluate(away)
        val problem = assertIs<FeatureOutcome.Failed>(gone.outcomes[raised]).problem
        assertTrue("not there now" in problem.message, problem.message)
        assertEquals(part().feature(raised), away.feature(raised), "an evaluation never rewrites the link")
        val back = evaluate(away.updating(pocket) { part().feature(pocket) })
        assertEquals(emptyList(), back.problems)
        assertNear(10.0 * 10.0 * 3.0, volumeOf(back, raised), "back on the floor")
    }

    @Test
    fun theLinkFollowsTheFaceWhereAnEditMovesIt() {
        val moved = evaluate(part("20 mm"))
        val box = moved.bodies.getValue(BodyId("F3")).bounds
        assertNear(20.0, box.min.x, "the block moved with the pocket")
        assertNear(10.0 * 10.0 * 3.0, volumeOf(moved, raised), "the block")
    }

    @Test
    fun unlinkingKeepsTheOutlineWhereItWasAndNoLongerFollowsTheFace() {
        val linked = part()
        val evaluation = evaluate(linked)
        val unlinked = assertNotNull(linked.unlinked(raised, evaluation))
        val frozen = assertIs<ProfileDefinition.Frozen>((unlinked.feature(raised).definition as FeatureDefinition.Extrude).profile)
        assertEquals(1, frozen.regions.size)
        val stays = evaluate(unlinked.updating(pocket) { part("100 mm").feature(pocket) })
        assertIs<FeatureOutcome.Done>(stays.outcomes[raised])
        assertNear(10.0 * 10.0 * 3.0, volumeOf(stays, raised), "the unlinked block keeps its place")
        assertNear(10.0, stays.bodies.getValue(BodyId("F3")).bounds.min.x, "where the floor was")
        assertNull(unlinked.unlinked(raised, evaluation), "an unlinked extrusion has nothing to unlink")
        assertNull(part("100 mm").unlinked(raised, evaluate(part("100 mm"))), "nor one whose face is not there")
    }

    @Test
    fun aLinkNamesTheFaceByHowItWasMadeWhateverSplitItSince() {
        assertEquals(FaceLink(plate, "F2.bottom"), linkTo(plate, FaceName("F2.bottom")))
        val split = linkTo(plate, FaceName("F1.top~2"))
        assertEquals("F1.top", split.made)
        // One piece of a face a cut split in several is linked as itself (report 313).
        assertEquals("F1.side1~[F3.side0]#0", linkTo(plate, FaceName("F1.side1~[F3.side0]#0")).made)
    }

    @Test
    fun linkedAndUnlinkedExtrusionsAreSavedAsWritten() {
        val linked = part()
        val unlinked = checkNotNull(linked.unlinked(raised, evaluate(linked)))
        for (written in listOf(linked, unlinked)) {
            val document = Document.of(written)
            assertEquals(document, DocumentFormat.decode(DocumentFormat.encode(document)))
        }
        assertTrue("\"kind\": \"face\"" in DocumentFormat.encode(Document.of(linked)))
    }

    /**
     * A 40 × 30 × 10 plate with a 10 mm square notch cut 5 mm into the top at its corner, its cutter ending at the top,
     * made before anything is linked to it.
     */
    private fun notched(): Part = Part()
        .adding("plate", FeatureDefinition.Extrude(ProfileDefinition.Rectangle("40 mm", "30 mm"), "10 mm")).first
        .adding(
            "notch",
            FeatureDefinition.Extrude(
                ProfileDefinition.Rectangle("10 mm", "10 mm"),
                "5 mm",
                origin = listOf("0 mm", "0 mm", "5 mm"),
                operation = Operation.Cut(),
            ),
        ).first

    @Test
    fun aLinkedExtrusionSweepsItsFaceAsTheFeaturesMadeBeforeItLeaveItAndLaterCutsStillCutIt() {
        val (linked, raised) = notched().extrudingFace(FaceLink(plate, "F1.top"), "3 mm")
        val evaluation = evaluate(linked)
        assertEquals(emptyList(), evaluation.problems)
        assertNear((40.0 * 30.0 - 10.0 * 10.0) * 3.0, volumeOf(evaluation, raised), "the notched top, swept")
        // A hole cut after the link goes through the plate and the block on it alike.
        val (holed, _) = linked.adding(
            "hole",
            FeatureDefinition.Extrude(
                ProfileDefinition.Circle("4 mm"),
                "13 mm",
                origin = listOf("30 mm", "15 mm", "0 mm"),
                operation = Operation.Cut(),
            ),
        )
        val drilled = evaluate(holed)
        assertEquals(emptyList(), drilled.problems)
        assertNear((40.0 * 30.0 - 10.0 * 10.0 - kotlin.math.PI * 16.0) * 3.0, volumeOf(drilled, raised), "the block, drilled")
    }

    @Test
    fun aLinkedExtrusionInAnElementFindsItsFaceOnABodyOutsideItAndFollowsIt() {
        val (withElement, element) = notched().addingElement("boss")
        val (linked, raised) = withElement.extrudingFace(FaceLink(plate, "F1.top"), "3 mm", element = element)
        val evaluator = Evaluator()
        val evaluation = evaluator.evaluate(linked)
        assertEquals(emptyList(), evaluation.problems)
        assertNear((40.0 * 30.0 - 10.0 * 10.0) * 3.0, volumeOf(evaluation, raised), "the plate's notched top, from within the element")
        val wider = linked.updating(FeatureId("F1")) { feature ->
            feature.copy(
                definition = (feature.definition as FeatureDefinition.Extrude).copy(
                    profile = ProfileDefinition.Rectangle("50 mm", "30 mm"),
                ),
            )
        }
        assertNear((50.0 * 30.0 - 10.0 * 10.0) * 3.0, volumeOf(evaluator.evaluate(wider), raised), "the plate widened, the element follows")
    }
}
