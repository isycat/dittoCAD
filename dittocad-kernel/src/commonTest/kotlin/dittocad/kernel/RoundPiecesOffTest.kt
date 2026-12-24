package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.RoundPieces
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A block's corner with its three edges filleted at one radius has a ball where they meet. A fillet taken off alone
 * takes the ball with it and leaves the other two, which then meet each other where the first one's edge is sharp
 * again: the body is the block with only those two edges filleted. The corner the ball leaves has the three walls and
 * the two fillets that stay round it; it splits where one of its new corners is where the old one stood, whichever
 * of the three fillets came off.
 */
class RoundPiecesOffTest {
    private val block: Body = box(SIDE, SIDE, SIDE, Vec3(0.0, 0.0, 0.0), "b")

    private val corner: List<Edge> = block.edges.filter { edge ->
        listOf(edge.startVertex.position, edge.endVertex.position).any { (it - Vec3(SIDE, SIDE, SIDE)).length < NEAR }
    }

    private val rounded: Body = Blends.fillet(block, corner, RADIUS, "f").orThrow()

    private fun volumeWith(edges: List<Edge>): Double = checkedProperties(Blends.fillet(block, edges, RADIUS, "f").orThrow()).volume

    @Test
    fun eachFilletOfACornerComesOffAloneWithItsBall() {
        val fillets = rounded.faces.filter { it.name.value.startsWith("f") && it.surface is Cylinder }
        assertEquals(corner.size, fillets.size)
        val two = volumeWith(corner.take(2))
        fillets.forEach { fillet ->
            val left = RoundPieces.off(rounded, setOf(fillet.name)).orThrow()
            assertEquals(rounded.faces.size - 2, left.faces.size, fillet.name.value)
            assertEquals(two, checkedProperties(left).volume, EXACT, fillet.name.value)
        }
    }

    @Test
    fun twoFilletsOfACornerComeOffAndLeaveTheThird() {
        val fillets = rounded.faces.filter { it.name.value.startsWith("f") && it.surface is Cylinder }
        val left = RoundPieces.off(rounded, fillets.take(2).mapTo(LinkedHashSet()) { it.name }).orThrow()
        assertEquals(rounded.faces.size - 3, left.faces.size)
        assertEquals(volumeWith(corner.take(1)), checkedProperties(left).volume, EXACT)
    }

    /** A face delete takes a fillet with the whole chain it runs on into, or alone where that is asked. */
    @Test
    fun aDeleteTakesOneFilletAloneOnlyWhereAsked() {
        val fillet = rounded.faces.first { it.name.value.startsWith("f") && it.surface is Cylinder }
        val alone = Heals.deleteFaces(rounded, setOf(fillet.name), alone = setOf(fillet.name)).orThrow()
        assertEquals(volumeWith(corner.take(2)), checkedProperties(alone).volume, EXACT)
        val chain = Heals.deleteFaces(rounded, setOf(fillet.name)).orThrow()
        assertEquals(checkedProperties(block).volume, checkedProperties(chain).volume, EXACT)
    }

    private companion object {
        const val SIDE = 10.0
        const val RADIUS = 1.0
        const val NEAR = 1e-9
        const val EXACT = 1e-9
    }
}
