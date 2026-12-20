package dittocad.model

import dittocad.kernel.geometry.Plane
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.linkReads
import dittocad.model.evaluation.linkWouldCycle
import dittocad.model.evaluation.reads
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Regression case 315: a link made by snapping is a dependency like any other. What its place reads applies before what
 * it holds, and a link that would read what reads it is a cycle, found as any other.
 */
class LinkOrderTest {
    private val post = FeatureId("F1")
    private val plate = FeatureId("F2")

    /** A post, made first, and a plate beside it, made after. */
    private fun part(plateExtent: Extent = Extent.Distance): Part = Part()
        .adding(
            "post",
            ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("-30 mm", "0 mm", "0 mm")),
        ).first
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "20 mm", extent = plateExtent)).first

    /** The place on the top of [maker]'s volume, among [evaluation]'s bodies, at its middle. */
    private fun topOf(part: Part, evaluation: Evaluation, maker: FeatureId): Anchor.OnFace {
        val body = BodyId(maker.value)
        val solid = evaluation.solids.getValue(body)
        val top = solid.faces.first { it.surface is Plane && it.normalAt(it.edges.first().startVertex.position).z > 0.99 }
        val middle = (solid.bounds.min + solid.bounds.max) * 0.5
        return assertIs(facePointAt(part.id, body, top, middle.copy(z = solid.bounds.maxZ), evaluation.solids))
    }

    /** [part]'s document with the post's height linked to the plate's top. */
    private fun linked(part: Part): Document {
        val anchor = topOf(part, Evaluator().evaluate(part), plate)
        return Document.of(part).linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(post), listOf("Distance")), anchor))
    }

    @Test
    fun whatALinkReachesAppliesFirst() {
        val part = part()
        assertEquals(listOf(post, plate), Evaluator().evaluate(part).order, "unlinked, as made")
        val document = linked(part)
        assertEquals(mapOf(post to setOf(plate)), document.linkReads(part.id))
        assertEquals(listOf(plate, post), Evaluator().evaluate(document, part.id).order, "the plate, whose top the post reaches, first")
    }

    @Test
    fun aLinkReadingWhatReadsItIsACycle() {
        val free = part()
        val postTop = topOf(free, Evaluator().evaluate(free), post)
        // The plate runs up to the post's top: it reads the post.
        val part = part(Extent.UpToFace(FaceLink(BodyId(post.value), postTop.face.made)))
        val plateTop = topOf(part, Evaluator().evaluate(part), plate)
        assertTrue(part.linkWouldCycle(post, plateTop.reads()), "the post held to what reads it")
        assertFalse(part.linkWouldCycle(plate, postTop.reads()), "the plate held to what it reads already")
        val document = Document.of(part)
            .linkingSnap(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(post), listOf("Distance")), plateTop))
        val outcomes = Evaluator().evaluate(document, part.id).outcomes
        assertNotNull(outcomes[post] as? FeatureOutcome.Failed, "the cycle is found as any other")
    }
}
