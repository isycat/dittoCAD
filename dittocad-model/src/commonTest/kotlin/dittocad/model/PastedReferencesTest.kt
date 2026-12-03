package dittocad.model

import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.document.adding
import dittocad.model.document.renumbered
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pieces pasted into another part name each other's copies wherever a name holds an id (report 651): a
 * face a fillet made, named for the faces it lies between, as `F2[F1.side0|F1.side1]`, names the copies of both, so
 * the copy builds as the original does.
 */
class PastedReferencesTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val top = FaceReference("F1.top")
    private val upright = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.side1"))
    private val round = FaceReference("F2[F1.side0|F1.side1]")

    private fun tray(): Part = Part().adding("block", block).first
        .adding("corner", BlendFeature(listOf(upright), "6 mm")).first
        .adding("shell", ShellFeature("2 mm", open = listOf(top))).first
        .adding("rim", BlendFeature(listOf(EdgeReference(top, round)), "0.5 mm")).first

    @Test
    fun piecesPastedIntoAPartWithFeaturesOfItsOwnBuildAsTheOriginal() {
        val original = tray()
        // A part with three features of its own, so the copies' ids are not the originals'.
        val other = Part().adding("a", block).first.adding("b", block).first.adding("c", block).first
        val (pasted, ids) = other.renumbered(original)
        assertEquals("F4", ids["F1"])
        val names = pasted.features.flatMap { it.definition.facesRead }.map { it.value }
        assertTrue(names.none { name -> Regex("""(^|[\[|,~#.])F[1-3](?=[.\[|\]/,~#]|$)""").containsMatchIn(name) }, "$names")
        val alone = Part().adding(pasted)
        val built = Evaluator().evaluate(original)
        val again = Evaluator().evaluate(alone)
        assertTrue(built.problems.isEmpty(), "${built.problems}")
        assertTrue(again.problems.isEmpty(), "${again.problems}")
        val volume = built.solids.values.single().properties.volume
        assertTrue(abs(volume - again.solids.values.single().properties.volume) <= 1e-9 * volume)
        assertEquals(built.solids.values.single().faces.size, again.solids.values.single().faces.size)
    }
}
