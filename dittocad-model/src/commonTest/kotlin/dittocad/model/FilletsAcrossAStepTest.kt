package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val STEP = 20.0

/**
 * Fillets on the two edges of a shaft's shoulder, larger together than the shoulder is wide, run into each other across
 * it whether one fillet holds both edges or each edge has a fillet of its own, in either order: the same solid.
 */
class FilletsAcrossAStepTest {
    private val thin = ExtrudeFeature(
        ProfileDefinition.Circle("3.55 mm"),
        "30 mm",
        origin = listOf("0 mm", "0 mm", "20 mm"),
        operation = Operation.Add(),
    )
    private val shaft = Part().adding("wide", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "20 mm")).first.adding("thin", thin).first

    private fun solid(part: Part): Body = Evaluator().evaluate(part).let { evaluation ->
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        evaluation.solids.values.single()
    }

    /** The shoulder's two circles, the wider first, each by the faces it lies between. */
    private val edges: List<EdgeReference> = solid(shaft).let { body ->
        body.edges.filter { it.isClosed && abs(it.midpoint.z - STEP) < 1e-9 }
            .sortedByDescending { edge -> edge.midpoint.let { hypot(it.x, it.y) } }
            .map { edge -> body.facesOn(edge).map { FaceReference(it.name.value) } }
            .map { (a, b) -> EdgeReference(a, b) }
    }

    @Test
    fun theShouldersTwoEdgesAreFound() = assertEquals(2, edges.size)

    @Test
    fun filletsOfTheirOwnOnEitherEdgeAreMadeAsOne() {
        listOf("1 mm" to "1 mm", "2 mm" to "2 mm", "3 mm" to "1 mm").forEach { (round, fill) ->
            val volumes = listOf(listOf(0, 1), listOf(1, 0)).map { order ->
                val radii = listOf(round, fill)
                val part = order.fold(shaft) { part, index ->
                    part.adding("fillet $index", BlendFeature(listOf(edges[index]), radii[index])).first
                }
                val body = solid(part)
                assertEquals(emptyList(), BodyCheck.findings(body), "$round $fill $order: a sound solid")
                assertEquals(6, body.faces.size, "$round $fill $order: two ends, two walls and two rounds")
                MassProperties.of(body).volume
            }
            assertEquals(volumes[0], volumes[1], 1e-9, "$round $fill: the same solid in either order")
            if (round == fill) {
                val one = solid(shaft.adding("fillet", BlendFeature(edges, round)).first)
                assertEquals(MassProperties.of(one).volume, volumes[0], 1e-9, "$round: as one fillet of both edges")
            }
        }
    }
}
