package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/** The foot of a leg's rounded corner chamfered alone, the disc it stands on rounding off just there: the bevel runs down to that round. */
class ChamferOverAFallingRimTest {
    /** A disc, its flat top [FLAT] across, with a leg whose front lies against the rim's round. */
    private fun legged(): Body {
        val plain = Solids.cylinder(FLAT + RIM, FLAT, "disc", Frame(Vec3(0.0, 0.0, -FLAT), Vec3.X, Vec3.Y)).orThrow()
        val top = plain.edges.filter { it.isClosed && abs(it.midpoint.z) < 1e-9 }
        val disc = Blends.fillet(plain, top, RIM, "rim").orThrow()
        val block = Solids.box(Vec3(DEEP, 2 * HALF, FLAT), "leg", Frame(Vec3(FLAT - DEEP, -HALF, -RIM), Vec3.X, Vec3.Y)).orThrow()
        val corners = block.edges.filter { it.midpoint.distanceTo(Vec3(FLAT, HALF, FLAT / 2 - RIM)) < 1e-9 }
        return Booleans.union(disc, Blends.fillet(block, corners, ROUND, "corner").orThrow()).orThrow()
    }

    /** What lies under the bevel's cone and over the disc, outside the leg and behind its front. */
    private fun underBevel(): Double {
        val reach = ROUND + 2 * SIZE
        val step = reach / STEPS
        return (0 until STEPS).sumOf { i ->
            (0 until STEPS).sumOf { j ->
                val (x, y) = FLAT - (i + 0.5) * step * 2 to HALF - ROUND + (j + 0.5) * step
                val round = hypot(x - (FLAT - ROUND), y - (HALF - ROUND))
                val inLeg = if (x > FLAT - ROUND) round < ROUND else y < HALF
                val past = max(0.0, hypot(x, y) - FLAT)
                val floor = if (past < RIM) sqrt(RIM * RIM - past * past) - RIM else Double.POSITIVE_INFINITY
                if (inLeg) 0.0 else max(0.0, SIZE + ROUND - round - floor)
            }
        } * step * step * 2
    }

    @Test
    fun theBevelEndsFlushWithTheLegsFront() {
        val before = legged()
        val at = Vec3(FLAT - ROUND, HALF - ROUND, 0.0) + (Vec3.X + Vec3.Y) * (ROUND / sqrt(2.0))
        val foot = before.edges.filter { !it.isClosed && abs(it.midpoint.z) < 1e-9 }.minBy { it.midpoint.distanceTo(at) }
        val after = Blends.chamfer(before, listOf(foot), SIZE, "chamfer").orThrow()
        assertEquals(underBevel(), MassProperties.of(after).volume - MassProperties.of(before).volume, 1e-3)
        assertEquals(emptyList(), BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT))
        assertEquals(before.faces.size + 1, after.faces.size, "the bevel, and no other face")
    }

    private companion object {
        const val FLAT = 9.5
        const val RIM = 0.5
        const val DEEP = 6.0
        const val HALF = 2.0
        const val ROUND = 1.0
        const val SIZE = 0.5
        const val STEPS = 1000
    }
}
