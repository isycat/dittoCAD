package dittocad.model

import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.OrderStep
import dittocad.model.evaluation.orderOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An edit of a volume's own faces, a chamfer or a shell, waits for what could change that volume and for nothing else:
 * the chamfer of one block does not build on the chamfer of another. So what orders a part of many volumes grows with
 * the part, not with its square, counted in what each step waits for, never timed.
 */
class OrderScaleTest {
    /** [count] blocks apart from each other, each chamfered whole and then shelled: block k is feature k + 1. */
    private fun blocks(count: Int): Part {
        val made = (0 until count).fold(Part()) { part, k ->
            val at = listOf("${k * 20} mm", "0 mm", "0 mm")
            val block = ExtrudeFeature(ProfileDefinition.Rectangle("8 mm", "8 mm"), "8 mm", origin = at)
            part.adding("block ${k + 1}", block).first
        }
        val chamfered = (1..count).fold(made) { part, k ->
            part.adding("chamfer $k", BlendFeature(emptyList(), "1 mm", BlendShape.CHAMFER, bodies = listOf(BodyId("F$k")))).first
        }
        return (1..count).fold(chamfered) { part, k ->
            part.adding("shell $k", ShellFeature("1 mm", bodies = listOf(BodyId("F$k")))).first
        }
    }

    private fun waits(part: Part): Map<OrderStep, Set<OrderStep>> = part.orderOf(null, Evaluator().evaluate(Part())).needs

    private fun step(id: Int) = OrderStep.Apply(FeatureId("F$id"))

    @Test
    fun anEditOfAVolumeWaitsOnlyForWhatCouldChangeThatVolume() {
        val waits = waits(blocks(3))
        assertEquals(setOf(step(1)), waits[step(4)], "block 1's chamfer waits for block 1 alone")
        assertEquals(setOf(step(2)), waits[step(5)], "block 2's chamfer does not build on block 1's")
        assertEquals(setOf(step(2), step(5)), waits[step(8)], "block 2's shell waits for its block and that block's chamfer")
    }

    @Test
    fun whatOrdersAPartGrowsWithThePartNotItsSquare() {
        val counted = listOf(50, 100, 200).map { count -> waits(blocks(count)).values.sumOf { it.size } }
        assertEquals(listOf(150, 300, 600), counted, "three waits a block: its chamfer for it, its shell for it and the chamfer")
    }

    /** [blocks] with a hole through each, made before its chamfer, and a boss that joins whatever it meets: cuts and an add whose volumes are known only once made. */
    private fun holed(count: Int): Part {
        val holes = (0 until count).fold(blocks(count)) { part, k ->
            val through = listOf("${k * 20 + 4} mm", "4 mm", "-10 mm")
            part.adding(
                "hole ${k + 1}",
                ExtrudeFeature(ProfileDefinition.Circle("2 mm"), "30 mm", origin = through, operation = Operation.Cut()),
            ).first
        }
        val boss =
            ExtrudeFeature(ProfileDefinition.Circle("2 mm"), "4 mm", origin = listOf("4 mm", "4 mm", "8 mm"), operation = Operation.Add())
        return (1..count).fold(holes.adding("boss", boss).first) { part, k ->
            part.adding("late $k", BlendFeature(emptyList(), "0.5 mm", BlendShape.CHAMFER, bodies = listOf(BodyId("F$k")))).first
        }
    }

    @Test
    fun whatIsKeptToOrderAPartOfCutsGrowsWithThePartThoughEveryEditWaitsForEveryCutBeforeIt() {
        val orders = listOf(25, 50, 100).map { count -> holed(count).orderOf(null, Evaluator().evaluate(Part())) }
        val waits = orders.map { order -> order.needs.values.sumOf { it.size } }
        assertTrue(waits[2] > 3 * waits[1] && waits[1] > 3 * waits[0], "every late edit waits for every cut and edit before it: $waits")
        val kept = orders.map { it.waitsKept }
        assertTrue(kept[2] <= 2 * kept[1] + 2 && kept[1] <= 2 * kept[0] + 2, "what is kept to order them grows with the part: $kept")
    }

    @Test
    fun aCutThatMayMeetAnyVolumeIsStillWaitedForByEveryLaterEdit() {
        val through = listOf("4 mm", "4 mm", "-10 mm")
        val hole = ExtrudeFeature(ProfileDefinition.Circle("2 mm"), "30 mm", origin = through, operation = Operation.Cut())
        val part = blocks(2).adding("hole", hole).first
            .adding("late", BlendFeature(emptyList(), "1 mm", BlendShape.CHAMFER, bodies = listOf(BodyId("F2")))).first
        val hole7 = step(7)
        assertEquals(setOf(step(2), step(4), step(6), hole7), waits(part)[step(8)], "the late chamfer of block 2 follows the hole too")
    }

    /** One block with [count] chamfers of it, each made after the one before. */
    private fun chamferedOver(count: Int): Part {
        val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("8 mm", "8 mm"), "8 mm")).first
        return (1..count).fold(block) { part, k ->
            part.adding("chamfer $k", BlendFeature(emptyList(), "0.1 mm", BlendShape.CHAMFER, bodies = listOf(BodyId("F1")))).first
        }
    }

    @Test
    fun whatIsKeptToOrderTheEditsOfOneVolumeGrowsWithThemThoughEachWaitsForEveryOneBeforeIt() {
        val orders = listOf(25, 50, 100).map { count -> chamferedOver(count).orderOf(null, Evaluator().evaluate(Part())) }
        assertEquals(listOf(325, 1275, 5050), orders.map { order -> order.needs.values.sumOf { it.size } }, "each waits for all before it")
        assertEquals(listOf(25, 50, 100), orders.map { it.waitsKept }, "each keeps the block it is of alone")
        val last = orders.first().steps
        assertEquals((1..26).map(::step), last, "they go in the order they were made")
    }
}
