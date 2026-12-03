package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.unlinkingMirror
import dittocad.model.evaluation.whyNotUnlinkableMirror
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A mirror is a linked instance, and unlinks as any instance does (owner, 2026-11-16). */
class MirrorUnlinkTest {
    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { assertEquals(emptyList(), it.problems) }

    private fun block(width: String) =
        ExtrudeFeature(ProfileDefinition.Rectangle(width, "10 mm"), "10 mm", origin = listOf("20 mm", "0 mm", "0 mm"))

    /** A block at x 20, its mirror in the YZ plane, and a fillet on an edge of the mirror's image. */
    private fun part(): Part {
        val (made, block) = Part().adding("block", block("10 mm"))
        val (mirrored, mirror) = made.adding("mirror", MirrorFeature(block, PlaneReference.Principal()))
        val edge = EdgeReference(FaceReference("${mirror.value}.${block.value}.top"), FaceReference("${mirror.value}.${block.value}.side0"))
        return mirrored.adding("round", BlendFeature(listOf(edge), "1 mm")).first
    }

    @Test
    fun anUnlinkedMirrorStandsAsItsImageStoodAndFollowsItsSourceNoMore() {
        val part = part()
        val mirror = part.features[1].id
        val before = evaluate(part)
        assertNull(part.whyNotUnlinkableMirror(mirror))
        val unlinked = assertNotNull(part.unlinkingMirror(mirror))
        assertTrue(unlinked.feature(mirror).definition is ExtrudeFeature, "a copy of what it reflected")
        val after = evaluate(unlinked)
        val (old, new) = before.solids.getValue(BodyId("F2")) to after.solids.getValue(BodyId("F2"))
        assertTrue(old.bounds.min.distanceTo(new.bounds.min) <= 1e-6 && old.bounds.max.distanceTo(new.bounds.max) <= 1e-6, "where it stood")
        assertTrue(abs(MassProperties.of(old).volume - MassProperties.of(new).volume) <= 1e-6, "rounded as it was")
        val wider = unlinked.updating(part.features[0].id) { it.copy(definition = block("20 mm")) }
        val volume = MassProperties.of(evaluate(wider).solids.getValue(BodyId("F2"))).volume
        assertTrue(abs(volume - MassProperties.of(new).volume) <= 1e-6, "the source's edit is its own now")
        val saved = Document.of(unlinked)
        assertEquals(saved, DocumentFormat.decode(DocumentFormat.encode(saved)), "the reflection is saved")
    }

    @Test
    fun aMirrorAddedIntoAVolumeSaysWhyItCannotBeUnlinked() {
        val (made, block) = Part().adding("block", block("10 mm"))
        val (mirrored, mirror) = made.adding("mirror", MirrorFeature(block, PlaneReference.Principal(), Operation.Add()))
        assertTrue("added into or cut" in assertNotNull(mirrored.whyNotUnlinkableMirror(mirror)))
    }
}
