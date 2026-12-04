package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A rib along a floor running into a wall, the wall rounded into a raised pad of the floor in front of it, as a plate's
 * ribs run into its boss past a groove round its foot. The rib's top edge is rounded with a fillet that reaches down its
 * side past the pad's top: along the pad the fillet keeps its surface and ends on the pad, and at the rib's end it runs
 * into the wall's round, which curves back over the rib past its axis, and ends on it. The round and the wall keep all
 * their material: the fillet takes only the rib's corner, as far as the round's surface.
 */
class FilletRunningIntoAWallsRoundTest {
    @Test
    fun theFilletEndsOnTheWallsRoundAndCutsNoNotchIntoIt() {
        val sharp = sharp()
        val made = Blends.fillet(sharp, listOf(ribEdge(sharp)), RADIUS, "f").orThrow()
        val expected = checkedProperties(sharp).volume - removed()
        assertEquals(expected, checkedProperties(made).volume, VOLUME * expected, "the rib's corner, held to the pad and the round")
    }

    /**
     * What the fillet takes off: its section whole where the rib stands on the low floor, above the pad's top along the
     * pad, and short of the round's surface past the round's axis, where each height of the section runs on as far as
     * the round lies from the axis there.
     */
    private fun removed(): Double {
        val centre = RIB - RADIUS
        val whole = RADIUS * RADIUS * (1 - PI / 4)
        // The section's width at height z: from the arc out to the rib's side, z = centre + r sin t.
        val abovePad = { t: Double -> RADIUS * (1 - cos(t)) * RADIUS * cos(t) }
        val reach = { t: Double -> (centre + RADIUS * sin(t)).let { z -> sqrt(ROUND * ROUND - (z - ROUND) * (z - ROUND)) } }
        val from = asin(-centre / RADIUS)
        val overPad = simpson(from, PI / 2, abovePad)
        val intoRound = simpson(from, PI / 2) { t -> abovePad(t) * reach(t) }
        return whole * (LENGTH - PAD) + overPad * (PAD - ROUND) + intoRound
    }

    private fun simpson(from: Double, to: Double, f: (Double) -> Double): Double {
        val h = (to - from) / STEPS
        val inner = (1 until STEPS).sumOf { k -> (if (k % 2 == 1) 4.0 else 2.0) * f(from + k * h) }
        return h / 3 * (f(from) + inner + f(to))
    }

    /**
     * The floor, low but for a pad in front of the wall at x = 0; the wall's foot rounded into the pad; the rib along x
     * from the part's end into the wall, standing [RIB] above the pad.
     */
    private fun sharp(): Body {
        val floor = box(LENGTH + WALL, 2 * DEPTH, BASE, Vec3(-LENGTH, -DEPTH, -DROP - BASE), "floor")
        val pad = box(PAD, 2 * DEPTH, DROP, Vec3(-PAD, -DEPTH, -DROP), "pad")
        val wall = box(WALL, 2 * DEPTH, HEIGHT, Vec3(0.0, -DEPTH, -DROP), "wall")
        val corner = box(ROUND, 2 * DEPTH, ROUND, Vec3(-ROUND, -DEPTH, 0.0), "corner")
        val hollow = cylinder(ROUND, 2 * DEPTH + 2, Frame.fromZ(Vec3(-ROUND, -DEPTH - 1, ROUND), Vec3(0.0, 1.0, 0.0)), "round")
        val round = Booleans.subtract(corner, hollow).orThrow()
        val rib = box(LENGTH, 2 * HALF_RIB, RIB + DROP, Vec3(-LENGTH, -HALF_RIB, -DROP), "rib")
        return listOf(pad, wall, round, rib).fold(floor) { body, part -> Booleans.union(body, part).orThrow() }
    }

    /** The rib's top edge along its +y side. */
    private fun ribEdge(body: Body): Edge = body.edges.single { edge ->
        edge.midpoint.let { abs(it.z - RIB) < 1e-9 && abs(it.y - HALF_RIB) < 1e-9 && it.x < 0.0 }
    }

    private fun abs(value: Double) = kotlin.math.abs(value)

    private companion object {
        const val LENGTH = 30.0
        const val DEPTH = 8.0
        const val BASE = 2.0
        const val DROP = 6.0
        const val PAD = 6.5
        const val WALL = 5.0
        const val HEIGHT = 12.0
        const val ROUND = 2.0
        const val HALF_RIB = 1.5
        const val RIB = 0.878
        const val RADIUS = 1.1
        const val STEPS = 2000
        const val VOLUME = 1e-7
    }
}
