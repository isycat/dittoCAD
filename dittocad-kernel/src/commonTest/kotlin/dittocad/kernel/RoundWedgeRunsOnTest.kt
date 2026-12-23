package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Round
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Wedges
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A block with a square notch whose upright inside corner is rounded has a rim round the notch: two straight edges and
 * the arc between them. Filleted, the rim is two straight fillets and a piece of a torus that carries each on round the
 * corner. One straight fillet taken off alone by filling its wedge leaves the torus and the other: its wall and the
 * top meet sharp again, and their corner runs on past the fillet's end under the torus, cutting off it what stood over
 * the edge, until it comes out of the torus on the top. The body is the one with the rim filleted and the block's own
 * corner put back along that wall, from the wall's far end to inside the solid past the notch's corner. A wedge that
 * stopped at the fillet's end would leave its flat end standing in the open under the torus.
 */
class RoundWedgeRunsOnTest {
    private val block: Body = box(SIDE, SIDE, HEIGHT, Vec3(0.0, 0.0, 0.0), "b")

    private val notched: Body = Booleans.subtract(block, box(NOTCH, NOTCH, HEIGHT, Vec3(NOTCH, NOTCH, 0.0), "n")).orThrow()

    private val upright: List<Edge> = notched.edges.filter { edge ->
        listOf(edge.startVertex.position, edge.endVertex.position).all { abs(it.x - NOTCH) < NEAR && abs(it.y - NOTCH) < NEAR }
    }

    private val walled: Body = Blends.fillet(notched, upright, WALL, "w").orThrow()

    /** Whether [point] lies on the top along one of the notch's two walls. */
    private fun onRim(point: Vec3): Boolean {
        val alongOne = abs(point.x - NOTCH) < NEAR && point.y > NOTCH
        val alongOther = abs(point.y - NOTCH) < NEAR && point.x > NOTCH
        return abs(point.z - HEIGHT) < NEAR && (alongOne || alongOther)
    }

    private val rim: List<Edge> = walled.edges.filter { onRim(it.startVertex.position) && onRim(it.endVertex.position) }

    private val rounded: Body = Blends.fillet(walled, rim, RADIUS, "f").orThrow()

    @Test
    fun theWedgeOfAStraightFilletRunsOnUnderTheTorusThatCarriesItOn() {
        assertEquals(3, rim.size)
        val straight = rounded.faces.filter { it.name.value.startsWith("f") && it.surface is Cylinder }
        assertEquals(2, straight.size)
        straight.forEach { fillet ->
            val read = Rounds.roundOf(rounded, fillet.name) ?: error("${fillet.name.value} is read as no fillet")
            val alone = Round(read.face, read.sides, read.arc, read.rails, setOf(read.face))
            val made = Wedges.removed(rounded, listOf(alone), Tolerance.DEFAULT)
            // Along x where the fillet's axis runs along y, and the other way about.
            val axis = (fillet.surface as Cylinder).frame.z
            val alongY = abs(axis.y) > abs(axis.x)
            val corner = if (alongY) {
                box(RADIUS, SIDE - INSIDE, RADIUS, Vec3(NOTCH - RADIUS, INSIDE, HEIGHT - RADIUS), "c")
            } else {
                box(SIDE - INSIDE, RADIUS, RADIUS, Vec3(INSIDE, NOTCH - RADIUS, HEIGHT - RADIUS), "c")
            }
            val wanted = Booleans.union(rounded, corner).orThrow()
            assertEquals(checkedProperties(wanted).volume, checkedProperties(made).volume, 1e-9)
            assertEquals(rounded.faces.size - 1, made.faces.size)
            assertEquals(1, made.faces.count { it.surface is Torus })
        }
    }

    private companion object {
        const val SIDE = 20.0
        const val HEIGHT = 5.0
        const val NOTCH = 10.0
        const val WALL = 2.0
        const val RADIUS = 1.0

        /** Inside the solid past the notch's corner along either wall: further than the torus reaches. */
        const val INSIDE = 5.0
        const val NEAR = 1e-9
    }
}
