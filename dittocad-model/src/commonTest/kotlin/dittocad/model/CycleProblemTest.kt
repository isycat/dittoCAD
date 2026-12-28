package dittocad.model

import dittocad.model.document.Anchor
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.FeatureOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A loop in the dependency graph is told as it is: each element in it names the way round, in order, and one that only
 * waits for the loop names what it waits for, not the whole loop; what stands apart from both is made as ever.
 */
class CycleProblemTest {
    private val block = FeatureId("F1")
    private val plane = FeatureId("F2")
    private val post = FeatureId("F3")
    private val chamfer = FeatureId("F4")

    /** A block that runs up to a plane lying on its own top face, a post apart from it, and the block's chamfer. */
    private val looped = Part()
        .adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "5 mm", extent = Extent.UpTo(plane))).first
        .adding("deck", ConstructionFeature(Datum.Plane())).first
        .adding("post", ExtrudeFeature(ProfileDefinition.Circle("3 mm"), "8 mm", origin = listOf("50 mm", "0 mm", "0 mm"))).first
        .adding("chamfer", BlendFeature(emptyList(), "1 mm", BlendShape.CHAMFER, bodies = listOf(BodyId(block.value)))).first

    private fun evaluate(part: Part) = Document.of(part).linkingSnap(
        SnapLink(
            SnappedHandle(part.id, HandleOwner.Feature(plane), HandleNames.LOCATION),
            Anchor.OnFace(part.id, FaceLink(BodyId(block.value), "${block.value}.top"), listOf(0.0, 0.0)),
        ),
    ).evaluated()

    private fun said(part: Part): Map<FeatureId, String> = evaluate(part).outcomes
        .mapNotNull { (id, outcome) -> (outcome as? FeatureOutcome.Failed)?.let { id to "${it.problem.said}" } }.toMap()

    @Test
    fun eachElementInALoopNamesTheWayRoundAndWhatWaitsForItNamesWhatItWaitsFor() {
        val said = said(looped)
        assertEquals("depends on itself: it runs up to \"deck\", which lies on a face of it", said[block])
        assertEquals("depends on itself: it lies on a face of \"block\", which runs up to it", said[plane])
        assertEquals("waits for \"block\", which depends on itself", said[chamfer])
        assertEquals(setOf(block, plane, chamfer), said.keys, "the post, apart from the loop, is made")
        val evaluation = evaluate(looped)
        assertIs<FeatureOutcome.Done>(evaluation.outcomes[post])
        assertTrue(BodyId(post.value) in evaluation.bodies)
    }

    @Test
    fun aLoopSaysWhatWouldBreakItAtEachOfItsLinks() {
        val fixes = evaluate(looped).outcomes.mapNotNull { (id, outcome) ->
            (outcome as? FeatureOutcome.Failed)?.let {
                id to
                    it.problem.remedy
            }
        }.toMap()
        assertEquals("run \"block\" a set distance, or place \"deck\" on another face or plane", fixes[block])
        assertEquals("place \"deck\" on another face or plane, or run \"block\" a set distance", fixes[plane])
        assertEquals("fix that one first", fixes[chamfer])
    }

    @Test
    fun theLoopBrokenEverythingIsMade() {
        val broken = looped.updating(block) { it.copy(definition = (it.definition as ExtrudeFeature).copy(extent = Extent.Distance)) }
        assertEquals(emptyMap(), said(broken))
    }
}
