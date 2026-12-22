package dittocad.model

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.SetbackPatch
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Fillet rows of one volume whose edges meet at a corner are made together, whatever order they were made in or stand
 * in: three of different radii at a box's corner meet in one set-back patch, three of one radius in a ball, and each
 * row's faces keep its own name.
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

    @Test
    fun filletsOfDifferentRadiiMeetingAtACornerMeetInOneSetBackPatchInAnyOrder() {
        val radii = listOf("2 mm", "3 mm", "4 mm")
        val volumes = permutations(listOf(0, 1, 2)).flatMap { order ->
            listOf(listOf(0, 0, 0), listOf(2, 1, 0), listOf(0, 1, 2)).map { priorities ->
                val part = filleted(radii, order, priorities)
                val evaluation = Evaluator().evaluate(part)
                assertTrue(evaluation.problems.isEmpty(), "$order $priorities: ${evaluation.problems}")
                val body = evaluation.solids.values.single()
                assertEquals(1, body.faces.count { it.surface is SetbackPatch }, "$order $priorities: one set-back corner")
                // Each row's fillet face is named after that row.
                order.forEachIndexed { rank, index ->
                    val row = part.features[rank + 1].id.value
                    val (a, b) = listOf(edges[index].first.value, edges[index].second.value).sorted()
                    assertTrue(body.faces.any { it.name == FaceName("$row[$a|$b]") }, "$order: $row's fillet keeps its name")
                }
                MassProperties.of(body).volume
            }
        }
        val box = Evaluator().evaluate(Part().adding("block", block).first).solids.values.single()
        val radiiOf = edges.zip(listOf(2.0, 3.0, 4.0)).associate { (edge, radius) ->
            Blends.edgesBetween(box, FaceName(edge.first.value), FaceName(edge.second.value)).single() to radius
        }
        val together = MassProperties.of(Blends.filletEach(box, radiiOf, "x").orThrow()).volume
        assertTrue(volumes.all { abs(it - volumes.first()) < 1e-9 }, "the same solid in every order: $volumes")
        assertTrue(abs(volumes.first() - together) < 1e-9, "the fillets made together: ${volumes.first()} against $together")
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
