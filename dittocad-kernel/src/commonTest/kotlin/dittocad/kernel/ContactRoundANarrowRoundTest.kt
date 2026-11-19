package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.test.Test

/**
 * A ledge built on against a taller block whose upright corner is rounded, the ledge's top edge rounded much more
 * tightly than the fillet then rolled into the crease where the two meet, as the magnet door stop's r1 rail under its
 * r4 fillet. The ball's centre runs round a closed path where the tight round's and the block round's offsets meet,
 * and its contact on the tight round swings round that round. Its contacts are taken along the stretch of the path
 * beside the ball's centre at the crease's middle; in the door stop the other way round the path passed nearer the
 * crease's own middle, and the fillet came out with its contact on the rail the long way round. This block does not
 * draw the path so; it holds the fillet over a tight round to the solid it makes.
 */
class ContactRoundANarrowRoundTest {
    @Test
    fun aFilletOverATightRoundTakesItsContactTheShortWayRound() {
        val body = ledgeAgainstBlock()
        val creases = creases(body)
        listOf(FILLET, FILLET * SMALLER).forEach { radius ->
            checkedProperties(Blends.fillet(body, creases, radius, "f").orThrow())
        }
    }

    /** The block, its corner at x = [SIDE], y = [CORNER] rounded upright, and the ledge in front of it, short of that side, its top's edge there rounded. */
    private fun ledgeAgainstBlock(): Body {
        val block = box(SIDE - BACK, DEPTH, HEIGHT, Vec3(BACK, CORNER, 0.0), "block")
        val upright = block.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { it.position.x == SIDE && it.position.y == CORNER }
        }
        val rounded = Blends.fillet(block, listOf(upright), BLOCK_ROUND, "r").orThrow()
        val ledge = box(LEDGE - BACK, LENGTH, TOP, Vec3(BACK, CORNER - LENGTH + INTO, 0.0), "ledge")
        val top = ledge.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { it.position.x == LEDGE && it.position.z == TOP }
        }
        return Booleans.union(rounded, Blends.fillet(ledge, listOf(top), LEDGE_ROUND, "t").orThrow()).orThrow()
    }

    /** The edges where the ledge, above the floor, meets the block. */
    private fun creases(body: Body): List<Edge> {
        val block = body.faces.filter { it.bounds.max.z >= HEIGHT - NEAR && it.bounds.min.y >= CORNER - NEAR }
        val ledge = body.faces.filter { it.bounds.max.z <= TOP + NEAR && it.bounds.max.z >= NEAR }
        return body.edges.filter { edge ->
            body.faces.count { edge in it.edges && it in ledge } == 1 && body.faces.count { edge in it.edges && it in block } == 1
        }
    }

    private companion object {
        const val BACK = 30.0
        const val SIDE = 45.0
        const val LEDGE = 44.0
        const val CORNER = 0.0
        const val DEPTH = 10.0
        const val HEIGHT = 30.0
        const val LENGTH = 22.0
        const val INTO = 6.0
        const val TOP = 15.0
        const val LEDGE_ROUND = 1.0
        const val BLOCK_ROUND = 4.0
        const val FILLET = 3.0
        const val SMALLER = 0.8
        const val NEAR = 1e-7
    }
}
