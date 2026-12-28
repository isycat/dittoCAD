package dittocad.model

import dittocad.kernel.geometry.Cylinder
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendFork
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.blendHalves
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A cut that divides a filleted volume forks the fillet (owner, 2026-11-19): one half on each side of the cut, linked
 * to the fillet's radius, each unlinkable to a radius of its own; the fillet itself never split nor rewritten.
 */
class BlendForkTest {
    private val fillet = FeatureId("F2")

    /** A block filleted along one top edge, then a slot cut right through it, across the fillet. */
    private fun part(round: Boolean = false, beforeCut: (Part) -> Part = { it }, blend: (BlendFeature) -> BlendFeature = { it }): Part {
        val (block, b) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        val edge = EdgeReference(FaceReference("$b.side0"), FaceReference("$b.top"))
        val slot = ExtrudeFeature(
            ProfileDefinition.Rectangle("4 mm", "40 mm"),
            "-30 mm",
            origin = listOf("18 mm", "-5 mm", "25 mm"),
            operation = Operation.Cut(),
        )
        // A round cutter wider than the block: its one wall bounds both halves.
        val hole =
            ExtrudeFeature(
                ProfileDefinition.Circle("17 mm"),
                "-30 mm",
                origin = listOf("20 mm", "15 mm", "25 mm"),
                operation = Operation.Cut(),
            )
        val rounded = block.adding("Fillet", blend(BlendFeature(listOf(edge), "4 mm"))).first
        return beforeCut(rounded).adding("slot", if (round) hole else slot).first
    }

    private fun Evaluation.halves(part: Part) = blendHalves(fillet, part.feature(fillet).definition as BlendFeature)

    private fun Evaluation.radii(part: Part) = halves(part).associate { half ->
        half.at.value to half.faces.map { (it.surface as Cylinder).radius }.distinct().single()
    }

    private fun near(expected: Double, actual: Double?) = actual != null && abs(expected - actual) < 1e-6

    @Test
    fun aSuppressedFaceFilletDoesNotStopAnEdgeFilletFromForking() {
        val cut = part(beforeCut = { rounded ->
            val rim = BlendFeature(emptyList(), "2 mm", faces = listOf(FaceReference("F1.top")))
            val (both, id) = rounded.adding("rim", rim)
            both.updating(id) { it.copy(suppressed = true) }
        })
        val result = Evaluator().evaluate(cut)
        assertEquals(emptyList(), result.problems)
        assertEquals(listOf("F1", "F4", "F2"), result.order.map { it.value })
        assertEquals(listOf("F4.side1", "F4.side3"), result.halves(cut).map { it.at.value }.sorted())
    }

    @Test
    fun aCutThroughAFilletsVolumeForksItIntoTwoLinkedHalves() {
        val part = part()
        val evaluation = Evaluator().evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        val halves = evaluation.halves(part)
        assertEquals(listOf("F3.side1", "F3.side3"), halves.map { it.at.value }.sorted(), "one half each side of the slot")
        assertTrue(halves.all { it.linked }, "linked until unlinked")
        assertTrue(evaluation.radii(part).values.all { near(4.0, it) }, "${evaluation.radii(part)}")
    }

    @Test
    fun anUnlinkedHalfTakesItsOwnRadiusAndTheFilletStaysAsItWas() {
        val at = FaceReference("F3.side1")
        val part = part { it.unlinking(at, "6 mm") }
        val evaluation = Evaluator().evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        val radii = evaluation.radii(part)
        assertTrue(near(6.0, radii["F3.side1"]) && near(4.0, radii["F3.side3"]), "$radii")
        assertEquals("4 mm", (part.feature(fillet).definition as BlendFeature).size, "the fillet's own radius")
    }

    @Test
    fun aHalfLinkedAgainFollowsTheFilletAndKeepsItsOwnRadiusStored() {
        val at = FaceReference("F3.side1")
        val part = part { it.unlinking(at, "6 mm").relinking(at) }
        val evaluation = Evaluator().evaluate(part)
        assertTrue(evaluation.radii(part).values.all { near(4.0, it) }, "${evaluation.radii(part)}")
        assertEquals(listOf(BlendFork(at, "6 mm", linked = true)), (part.feature(fillet).definition as BlendFeature).forks)
    }

    @Test
    fun withTheCutGoneTheFilletIsWholeAndTheHalfStaysStored() {
        val at = FaceReference("F3.side1")
        val forked = part { it.unlinking(at, "6 mm") }
        val part = forked.updating(FeatureId("F3")) { it.copy(suppressed = true) }
        val evaluation = Evaluator().evaluate(part)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertTrue(evaluation.halves(part).isEmpty(), "no halves without the cut")
        assertEquals(1, (part.feature(fillet).definition as BlendFeature).forks.size, "its own radius kept")
    }

    @Test
    fun aCutterWhoseOneWallBoundsBothHalvesStillForksTheFilletInTwo() {
        val halves = Evaluator().evaluate(part(round = true)).halves(part(round = true))
        assertEquals(2, halves.size, "one half each side of the round cut")
        assertEquals(2, halves.map { it.at }.toSet().size, "each half known apart: ${halves.map { it.at }}")
        val at = halves.first().at
        val forked = part(round = true) { it.unlinking(at, "6 mm") }
        val evaluation = Evaluator().evaluate(forked)
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        val radii = evaluation.radii(forked)
        assertTrue(near(6.0, radii[at.value]) && radii.filterKeys { it != at.value }.values.all { near(4.0, it) }, "$radii")
    }
}
