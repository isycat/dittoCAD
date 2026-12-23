package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A corner of a block one of whose sides leans away from the square, its three edges rounded at one radius, a ball where
 * they meet. A smaller ball rolled along one edge reaches the round across one wall before the round across the other:
 * between the two places it rolls between the first round and the second wall, a small face of its own.
 */
class UnevenBallCornerTest {
    private val outline = listOf(Vec2(0.0, 0.0), Vec2(-SIDE, 0.0), Vec2(-SIDE, -SIDE), Vec2(SIDE, -SIDE))
    private val block = Solids.extrude(Profile.polygon(outline), Frame.WORLD, SIDE, "block").orThrow()
    private val tip = Vec3(0.0, 0.0, SIDE)

    /** The edges of [body] at the corner's end, by the way each runs. */
    private fun edges(body: Body): List<Edge> = body.edges.filter { it.startVertex.position == tip || it.endVertex.position == tip }

    /** The edge between the top and the side square to the block's far end. */
    private fun square(edge: Edge): Boolean = edge.midpoint.z == SIDE && edge.midpoint.y == 0.0

    private fun leaning(edge: Edge): Boolean = edge.midpoint.z == SIDE && edge.midpoint.y < 0.0

    @Test
    fun aSmallerRoundBetweenAnUprightAndALeaningOneRunsOnPastBoth() = runsOn(::square)

    @Test
    fun aSmallerRoundOnTheLeaningSideRunsOnPastBoth() = runsOn(::leaning)

    /** The round of the edge [picked] made smaller where it lies, against the block with the other two rounded first and it after. */
    private fun runsOn(picked: (Edge) -> Boolean) {
        val corner = Blends.fillet(block, edges(block), RADIUS, "corner").orThrow()
        val sides = block.facesOn(edges(block).single(picked)).mapTo(LinkedHashSet()) { it.name }
        val round = Rounds.withSwept(corner).single { (it.sides.first + it.sides.second).toSet() == sides }
        val inPlace = RoundWork.inPlace
        val made = Rounds.resize(corner, setOf(round.face), SMALLER, alone = true).orThrow()
        assertEquals(1L, RoundWork.inPlace - inPlace, "resized in place")
        val first = Blends.fillet(block, edges(block).filterNot(picked), RADIUS, "large").orThrow()
        val left = first.edges.single { edge -> first.facesOn(edge).mapTo(LinkedHashSet()) { it.name } == sides }
        val afresh = Blends.fillet(first, listOf(left), SMALLER, "small", chain = true).orThrow()
        assertNear(checkedProperties(afresh).volume, checkedProperties(made).volume)
    }

    private companion object {
        const val SIDE = 20.0
        const val RADIUS = 1.0
        const val SMALLER = 0.6
    }
}
