package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.DraftFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.makerOf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The brief: fillets and chamfers survive edits to the faces beside them, where other systems lose them (the top
 * complaint of another app's users). Each case blends a native block, edits what the blend lies against, and recomputes:
 * the blend still stands, its faces its own, the volume sound and, where it can be worked out, the size it should be.
 */
class BlendEditsTest {
    private val made = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
    private val block = made.first
    private val body = BodyId.of(made.second)
    private val extrusion = made.second

    private fun edge(first: String, second: String) = EdgeReference(FaceReference("F1.$first"), FaceReference("F1.$second"))

    private val topFront = edge("side0", "top")

    // What a fillet of radius r takes from the edge it rounds, per millimetre along it.
    private fun filletArea(radius: Double) = radius * radius * (1 - PI / 4)

    private fun Part.blending(
        edges: List<EdgeReference>,
        size: String = "3 mm",
        shape: BlendShape = BlendShape.FILLET,
    ): Pair<Part, FeatureId> = adding("round", BlendFeature(edges, size, shape))

    private fun Part.editing(feature: FeatureId, edit: (FeatureDefinition) -> FeatureDefinition): Part =
        updating(feature) { it.copy(definition = edit(it.definition)) }

    private fun Part.taller(distance: String) = editing(extrusion) { (it as ExtrudeFeature).copy(distance = distance) }

    private fun Part.wider(width: String) =
        editing(extrusion) { (it as ExtrudeFeature).copy(profile = ProfileDefinition.Rectangle(width, "30 mm")) }

    /** [part] evaluated: nothing fails, the block is sound and [blend] still has faces of its own on it. */
    private fun holding(part: Part, blend: FeatureId, what: String): Evaluation = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems, what)
        val solid = evaluation.bodies.getValue(body)
        assertEquals(emptyList(), BodyCheck.findings(solid), what)
        assertTrue(solid.faces.any { makerOf(it.name) == blend }, "$what: the blend's faces are gone")
    }

    private fun assertVolume(expected: Double, evaluation: Evaluation, what: String) {
        val volume = MassProperties.of(evaluation.bodies.getValue(body)).volume
        assertTrue(abs(expected - volume) <= 1e-6 * expected, "$what: expected $expected mm³, got $volume")
    }

    @Test
    fun aFilletFollowsItsBlockMadeTallerOrWider() {
        val (filleted, fillet) = block.blending(listOf(topFront))
        assertVolume(40.0 * 30 * 35 - filletArea(3.0) * 40, holding(filleted.taller("35 mm"), fillet, "taller"), "taller")
        assertVolume(60.0 * 30 * 20 - filletArea(3.0) * 60, holding(filleted.wider("60 mm"), fillet, "wider"), "wider")
    }

    @Test
    fun aFilletFollowsAFaceBesideItMovedAfterIt() {
        val (filleted, fillet) = block.blending(listOf(topFront))
        val raised = filleted.adding("raise", FaceMoveFeature(FaceReference("F1.top"), "5 mm")).first
        assertVolume(40.0 * 30 * 25 - filletArea(3.0) * 40, holding(raised, fillet, "top raised"), "top raised")
        val pushed = filleted.adding("push", FaceMoveFeature(FaceReference("F1.side0"), "5 mm")).first
        assertVolume(40.0 * 35 * 20 - filletArea(3.0) * 40, holding(pushed, fillet, "front pushed out"), "front pushed out")
        val sunk = filleted.adding("sink", FaceMoveFeature(FaceReference("F1.top"), "-5 mm")).first
        assertVolume(40.0 * 30 * 15 - filletArea(3.0) * 40, holding(sunk, fillet, "top sunk"), "top sunk")
    }

    @Test
    fun aFilletFollowsAFaceBesideItMovedBeforeIt() {
        val raised = block.adding("raise", FaceMoveFeature(FaceReference("F1.top"), "5 mm")).first
        val (filleted, fillet) = raised.blending(listOf(topFront))
        val evaluation = holding(filleted, fillet, "top raised first")
        assertVolume(40.0 * 30 * 25 - filletArea(3.0) * 40, evaluation, "top raised first")
        val moved = filleted.editing(filleted.features[1].id) { (it as FaceMoveFeature).copy(distance = "-8 mm") }
        assertVolume(40.0 * 30 * 12 - filletArea(3.0) * 40, holding(moved, fillet, "then sunk"), "then sunk")
    }

    @Test
    fun aChamferAtACornerOfThreeEdgesFollowsItsBlockEdited() {
        val corner = listOf(topFront, edge("side1", "top"), edge("side0", "side1"))
        val (chamfered, chamfer) = block.blending(corner, "2 mm", BlendShape.CHAMFER)
        holding(chamfered, chamfer, "as made")
        holding(chamfered.taller("35 mm"), chamfer, "taller")
        holding(chamfered.wider("60 mm"), chamfer, "wider")
        holding(chamfered.adding("raise", FaceMoveFeature(FaceReference("F1.top"), "5 mm")).first, chamfer, "top raised")
    }

    @Test
    fun filletsAllRoundTheTopFollowTheBlockEdited() {
        val round = (0..3).map { edge("side$it", "top") }
        val (filleted, fillet) = block.blending(round, "2 mm")
        holding(filleted, fillet, "as made")
        holding(filleted.taller("35 mm"), fillet, "taller")
        holding(filleted.wider("60 mm"), fillet, "wider")
        holding(filleted.adding("sink", FaceMoveFeature(FaceReference("F1.top"), "-5 mm")).first, fillet, "top sunk")
    }

    @Test
    fun aFilletFollowsTheFaceAtItsEndDrafted() {
        val (filleted, fillet) = block.blending(listOf(topFront))
        holding(filleted.adding("draft", DraftFeature(listOf(FaceReference("F1.side1")), "5 deg")).first, fillet, "end drafted")
    }

    @Test
    fun aFilletWhereABossMeetsTheBlockFollowsTheBossEdited() {
        val (bossed, boss) = block.adding(
            "boss",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("10 mm", "10 mm"),
                "10 mm",
                origin = listOf("15 mm", "10 mm", "20 mm"),
                operation = Operation.Add(),
            ),
        )
        val foot = EdgeReference(FaceReference("${boss.value}.side0"), FaceReference("F1.top"))
        val (filleted, fillet) = bossed.blending(listOf(foot), "2 mm")
        val base = 40.0 * 30 * 20 + filletArea(2.0) * 10
        assertVolume(base + 10.0 * 10 * 10, holding(filleted, fillet, "as made"), "as made")
        val taller = filleted.editing(boss) { (it as ExtrudeFeature).copy(distance = "15 mm") }
        assertVolume(base + 10.0 * 10 * 15, holding(taller, fillet, "boss taller"), "boss taller")
        val moved = filleted.editing(boss) { (it as ExtrudeFeature).copy(origin = listOf("5 mm", "15 mm", "20 mm")) }
        assertVolume(base + 10.0 * 10 * 10, holding(moved, fillet, "boss moved"), "boss moved")
    }

    @Test
    fun aFilletFollowsASlotMovedAcrossItsEdge() {
        val (slotted, slot) = block.adding(
            "slot",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("10 mm", "10 mm"),
                "-30 mm",
                origin = listOf("15 mm", "10 mm", "25 mm"),
                operation = Operation.Cut(),
            ),
        )
        val (filleted, fillet) = slotted.blending(listOf(topFront))
        holding(filleted, fillet, "slot clear of the edge")
        val across = filleted.editing(slot) { (it as ExtrudeFeature).copy(origin = listOf("15 mm", "-5 mm", "25 mm")) }
        val evaluation = holding(across, fillet, "slot across the edge")
        assertVolume(40.0 * 30 * 20 - 10.0 * 5 * 20 - filletArea(3.0) * 30, evaluation, "slot across the edge")
    }

    @Test
    fun aChamferRoundAPocketsRimFollowsThePocketEdited() {
        val (pocketed, pocket) = block.adding(
            "pocket",
            ExtrudeFeature(
                ProfileDefinition.Rectangle("10 mm", "10 mm"),
                "-10 mm",
                origin = listOf("15 mm", "10 mm", "20 mm"),
                operation = Operation.Cut(),
            ),
        )
        val rim = EdgeReference(FaceReference("${pocket.value}.side0"), FaceReference("F1.top"))
        val (chamfered, chamfer) = pocketed.blending(listOf(rim), "2 mm", BlendShape.CHAMFER)
        val whole = 40.0 * 30 * 20
        assertVolume(whole - 10.0 * 10 * 10 - 2.0 * 10, holding(chamfered, chamfer, "as made"), "as made")
        val wider = chamfered.editing(pocket) { (it as ExtrudeFeature).copy(profile = ProfileDefinition.Rectangle("16 mm", "10 mm")) }
        assertVolume(whole - 16.0 * 10 * 10 - 2.0 * 16, holding(wider, chamfer, "pocket wider"), "pocket wider")
        val deeper = chamfered.editing(pocket) { (it as ExtrudeFeature).copy(distance = "-15 mm") }
        assertVolume(whole - 10.0 * 10 * 15 - 2.0 * 10, holding(deeper, chamfer, "pocket deeper"), "pocket deeper")
        val moved = chamfered.editing(pocket) { (it as ExtrudeFeature).copy(origin = listOf("5 mm", "5 mm", "20 mm")) }
        assertVolume(whole - 10.0 * 10 * 10 - 2.0 * 10, holding(moved, chamfer, "pocket moved"), "pocket moved")
    }
}
