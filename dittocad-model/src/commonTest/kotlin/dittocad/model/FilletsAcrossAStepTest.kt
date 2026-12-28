package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Torus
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
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val STEP = 20.0
private const val BOSS = 10.0

/**
 * The second fillet touches the first where they meet across the shoulder. Picking both edges together
 * holds the inside one in place.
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

    /** The two circles of [part]'s shoulder, the wider first, each by the faces it lies between. */
    private fun shoulder(part: Part): List<EdgeReference> = solid(part).let { body ->
        body.edges.filter { it.isClosed && abs(it.midpoint.z - STEP) < 1e-9 }
            .sortedByDescending { edge -> edge.bounds.maxX - edge.bounds.minX }
            .map { edge -> body.facesOn(edge).map { FaceReference(it.name.value) } }
            .map { (a, b) -> EdgeReference(a, b) }
    }

    private val edges: List<EdgeReference> = shoulder(shaft)

    // The thin shaft stands half a millimetre off the wide one's middle: the shoulder is 0.95 to 1.95 wide.
    private val aside = Part().adding("wide", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "20 mm")).first
        .adding("thin", thin.copy(origin = listOf("0.5 mm", "0 mm", "20 mm"))).first

    @Test
    fun theSecondRoundTouchesTheFirstOnAnOffCentreShoulder() {
        val circles = shoulder(aside)
        // Of 0.6 the rounds run together where the shoulder is narrow only, and what is left of it lies between them.
        listOf("1 mm" to "1 mm", "4 mm" to "4 mm", "2 mm" to "1 mm", "0.6 mm" to "0.6 mm").forEach { (round, fill) ->
            val radii = listOf(round, fill)
            val faces = if (round == "0.6 mm") 8 else 7
            val volumes = listOf(listOf(0, 1), listOf(1, 0)).map { order ->
                val part = order.fold(aside) { part, index ->
                    part.adding("fillet $index", BlendFeature(listOf(circles[index]), radii[index])).first
                }
                val body = solid(part)
                assertEquals(emptyList(), BodyCheck.findings(body), "$round $fill $order: a sound solid")
                assertEquals(
                    faces,
                    body.faces.size,
                    "$round $fill $order: two ends, two walls, three faces of the two rounds, and any shoulder left",
                )
                MassProperties.of(body).volume
            }
            assertTrue(volumes[0] < volumes[1], "$round $fill with the outside edge first cuts further down the base")
            if (round == fill) {
                val one = solid(aside.adding("fillet", BlendFeature(circles, round)).first)
                assertEquals(MassProperties.of(one).volume, volumes[1], 1e-9, "$round with the inside edge first")
            }
        }
    }

    @Test
    fun theShouldersTwoEdgesAreFound() = assertEquals(2, edges.size)

    @Test
    fun theEarlierOutsideRoundKeepsItsCentreOnTheShaft() {
        listOf("1 mm" to "1 mm", "2 mm" to "2 mm", "3 mm" to "1 mm").forEach { (round, fill) ->
            val volumes = listOf(listOf(0, 1), listOf(1, 0)).map { order ->
                val radii = listOf(round, fill)
                val part = order.fold(shaft) { part, index ->
                    part.adding("fillet $index", BlendFeature(listOf(edges[index]), radii[index])).first
                }
                val body = solid(part)
                assertEquals(emptyList(), BodyCheck.findings(body), "$round $fill $order: a sound solid")
                assertEquals(6, body.faces.size, "$round $fill $order: two ends, two walls and two rounds")
                if (order.first() == 0) {
                    val outer = body.faces.mapNotNull { it.surface as? Torus }.minBy { it.major }
                    val radius = round.substringBefore(' ').toDouble()
                    val width = 5.0 - 3.55
                    val reach = if (radius <= width) radius else sqrt(width * (2 * radius - width))
                    assertEquals(5.0 - radius, outer.major, 1e-9)
                    assertEquals(STEP - reach, outer.frame.origin.z, 1e-9)
                }
                MassProperties.of(body).volume
            }
            assertTrue(volumes[0] < volumes[1])
            if (round == fill) {
                val one = solid(shaft.adding("fillet", BlendFeature(edges, round)).first)
                assertEquals(MassProperties.of(one).volume, volumes[1], 1e-9, "$round with the inside edge first")
            }
        }
    }

    private val boss = ExtrudeFeature(
        ProfileDefinition.Rectangle("27.1 mm", "17.1 mm"),
        "10 mm",
        origin = listOf("1.45 mm", "1.45 mm", "10 mm"),
        operation = Operation.Add(),
    )
    private val block = Part().adding("base", ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "20 mm"), "10 mm")).first
        .adding("boss", boss).first

    /** The edges round a boss's shoulder: the base's four, then the boss's four. */
    private val round: List<List<EdgeReference>> = solid(block).let { body ->
        body.edges.filter { edge -> listOf(edge.startVertex.position, edge.endVertex.position).all { abs(it.z - BOSS) < 1e-9 } }
            .partition { edge -> body.facesOn(edge).any { it.bounds.minZ < BOSS / 2 } }.toList()
            .map { chain ->
                chain.map { edge -> body.facesOn(edge).map { FaceReference(it.name.value) }.let { (a, b) -> EdgeReference(a, b) } }
            }
    }

    @Test
    fun theEarlierOutsideRoundsKeepTheirCentresAroundABoss() {
        assertEquals(listOf(4, 4), round.map { it.size }, "the shoulder's two chains")
        val volumes = listOf(listOf(0, 1), listOf(1, 0)).map { order ->
            val part = order.fold(block) { part, index -> part.adding("fillet $index", BlendFeature(round[index], "2 mm")).first }
            val body = solid(part)
            assertEquals(emptyList(), BodyCheck.findings(body), "$order: a sound solid")
            assertEquals(18, body.faces.size, "$order: eight walls, two ends and eight rounds")
            if (order.first() == 0) {
                val held = body.faces.mapNotNull { it.surface as? Cylinder }.filter { it.frame.origin.z < BOSS }
                assertEquals(4, held.size)
                held.forEach { assertEquals(BOSS - sqrt(1.45 * (4.0 - 1.45)), it.frame.origin.z, 1e-9) }
            }
            MassProperties.of(body).volume
        }
        assertTrue(volumes[0] < volumes[1])
        val one = solid(block.adding("fillet", BlendFeature(round.flatten(), "2 mm")).first)
        assertEquals(MassProperties.of(one).volume, volumes[1], 1e-9, "as one fillet of all eight edges")
    }
}
