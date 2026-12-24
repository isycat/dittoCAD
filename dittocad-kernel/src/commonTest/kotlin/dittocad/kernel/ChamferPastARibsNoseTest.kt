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
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/** The foot of a rib's side across a shaft chamfered alone, the rib's corners rounded: the bevel runs on under the rounds to the rib's flat ends. */
class ChamferPastARibsNoseTest {
    /** A shaft along x with a rib round its top, from y = -[HALF] to [HALF]. */
    private fun ribbed(): Body {
        val block = Solids.box(Vec3(WIDE, 2 * HALF, SHAFT + HIGH), "rib", Frame(Vec3(-WIDE, -HALF, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val uprights = block.edges.filter { abs(it.midpoint.z - (SHAFT + HIGH) / 2) < 1e-9 }
        val rib = Blends.fillet(block, uprights, ROUND, "corner").orThrow()
        val shaft = Solids.cylinder(SHAFT, LONG, "shaft", Frame.fromZ(Vec3(-LONG / 2, 0.0, 0.0), Vec3.X)).orThrow()
        return Booleans.union(shaft, rib).orThrow()
    }

    /** What lies under the bevel's cone outside the rib and between its ends, over each depth in under its side and each radius. */
    private fun underBevel(): Double {
        val step = 1.0 / STEPS
        val across = (0 until STEPS).map { (it + 0.5) * step }
        val inside = { depth: Double, from: (Double) -> Double, wide: Double ->
            across.sumOf { share ->
                val r = SHAFT + share * (SIZE + depth)
                2 * r * (asin(HALF / r) - from(r)) * (SIZE + depth) * step
            } * wide * step
        }
        return across.sumOf { inside((it - 1.0) * SIZE, { 0.0 }, SIZE) } + across.sumOf {
            val depth = it * ROUND
            val round = HALF - ROUND + sqrt(ROUND * ROUND - (ROUND - depth) * (ROUND - depth))
            inside(depth, { r -> asin(round / r) }, ROUND)
        }
    }

    @Test
    fun theBevelEndsFlushWithTheRibsEnds() {
        val before = ribbed()
        val foot = before.edges.single { it.midpoint.distanceTo(Vec3(0.0, 0.0, SHAFT)) < 1e-6 }
        val after = Blends.chamfer(before, listOf(foot), SIZE, "chamfer").orThrow()
        assertEquals(underBevel(), MassProperties.of(after).volume - MassProperties.of(before).volume, 1e-3)
        assertEquals(emptyList(), BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT))
        assertEquals(before.faces.size + 1, after.faces.size, "the bevel, and no other face")
    }

    private companion object {
        const val SHAFT = 16.0
        const val LONG = 12.0
        const val WIDE = 2.0
        const val HALF = 6.0
        const val HIGH = 4.0
        const val ROUND = 0.9
        const val SIZE = 0.5
        const val STEPS = 400
    }
}
