package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.SetbackPatch
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.mesh.Tessellator
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Fillet rows of one volume whose edges meet at a corner: three of one radius are made together and meet in a ball,
 * whatever order they stand in, three of different radii are made in turn, and each row's faces keep its own name.
 */
class ConnectedFilletsTest {
    private val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val edges = listOf("F1.top" to "F1.side0", "F1.top" to "F1.side1", "F1.side0" to "F1.side1")
        .map { (a, b) -> EdgeReference(FaceReference(a), FaceReference(b)) }

    private fun permutations(of: List<Int>): List<List<Int>> =
        if (of.size <= 1) listOf(of) else of.flatMap { first -> permutations(of - first).map { listOf(first) + it } }

    /** The block with the three corner edges filleted by rows added in [order], edge i of radius [radii] i. */
    private fun filleted(radii: List<String>, order: List<Int>, priorities: List<Int> = listOf(0, 0, 0)): Part =
        order.withIndex().fold(Part().adding("block", block).first) { part, (rank, index) ->
            val (added, id) = part.adding("fillet $index", BlendFeature(listOf(edges[index]), radii[index]))
            added.updating(id) { it.copy(priority = priorities[rank]) }
        }

    /** The rows stand in every order and every priority: no solid rises out of the block, and each row's fillet is there. */
    @Test
    fun filletsOfDifferentRadiiMeetingAtACornerAreMadeInTurnInsideTheBlock() {
        val radii = listOf("2 mm", "3 mm", "4 mm")
        permutations(listOf(0, 1, 2)).forEach { order ->
            listOf(listOf(0, 0, 0), listOf(2, 1, 0), listOf(0, 1, 2)).forEach { priorities ->
                val part = filleted(radii, order, priorities)
                val evaluation = Evaluator().evaluate(part)
                assertTrue(evaluation.problems.isEmpty(), "$order $priorities: ${evaluation.problems}")
                val body = evaluation.solids.values.single()
                assertEquals(0, body.faces.count { it.surface is SetbackPatch }, "$order $priorities: no patch")
                order.indices.forEach { rank ->
                    val row = part.features[rank + 1].id.value
                    assertTrue(body.faces.any { it.name.value.startsWith("$row[") }, "$order $priorities: $row's fillet keeps its name")
                }
                val past = Tessellator().mesh(body).orThrow().faces.flatMap { it.positions }
                    .maxOf { maxOf(maxOf(-it.x, it.x - 40.0), maxOf(-it.y, it.y - 30.0), maxOf(-it.z, it.z - 20.0)) }
                assertTrue(past < 1e-9, "$order $priorities: the solid stands $past out of the block")
            }
        }
    }

    @Test
    fun aFilletOfRadius0AtTheCornerLeavesTheOthersMadeTogether() {
        val expected = MassProperties.of(Evaluator().evaluate(filleted(listOf("2 mm", "3 mm"), listOf(0, 1))).solids.values.single()).volume
        permutations(listOf(0, 1, 2)).forEach { order ->
            val evaluation = Evaluator().evaluate(filleted(listOf("2 mm", "3 mm", "0 mm"), order))
            assertTrue(evaluation.problems.isEmpty(), "$order: ${evaluation.problems}")
            assertEquals(expected, MassProperties.of(evaluation.solids.values.single()).volume, 1e-9, "$order")
        }
    }

    @Test
    fun filletsOfOneRadiusMeetingAtACornerMeetInABall() {
        val evaluation = Evaluator().evaluate(filleted(listOf("3 mm", "3 mm", "3 mm"), listOf(2, 0, 1)))
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertEquals(1, evaluation.solids.values.single().faces.count { it.surface is Sphere }, "one ball at the corner")
    }
}
