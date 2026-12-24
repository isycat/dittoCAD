package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A chamfer along a key standing on a shaft, lower than the chamfer: it stops at the shaft and cuts no notch into it. */
class ChamferDownToARoundFloorTest {
    private val top = sqrt(SHAFT * SHAFT - KEY * KEY) + HIGH

    private fun keyed(): Body {
        val shaft = Solids.cylinder(SHAFT, LONG, "shaft", Frame.WORLD).orThrow()
        val key = Solids.box(Vec3(top, 2 * KEY, LONG), "key", Frame(Vec3(0.0, -KEY, 0.0), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.union(shaft, key).orThrow()
    }

    /** The chamfer's section outside the shaft, [LONG] long. */
    private fun cutAway(): Double {
        val step = SIZE / STEPS
        return LONG * step * step * (0 until STEPS).sumOf { i ->
            (0 until STEPS - i).sumOf { j ->
                val (x, y) = top - (i + 0.5) * step to KEY - (j + 0.5) * step
                if (x * x + y * y <= SHAFT * SHAFT) {
                    0.0
                } else if (i + j == STEPS - 1) {
                    0.5
                } else {
                    1.0
                }
            }
        }
    }

    @Test
    fun aChamferWiderThanAKeyIsHighStopsAtTheShaft() {
        val before = keyed()
        val edge = before.edges.single { it.midpoint.distanceTo(Vec3(top, KEY, LONG / 2)) < 1e-6 }
        val after = Blends.chamfer(before, listOf(edge), SIZE, "chamfer").orThrow()
        assertEquals(cutAway(), MassProperties.of(before).volume - MassProperties.of(after).volume, 1e-2)
        assertEquals(emptyList(), BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT))
        assertTrue(after.faces.filter { it.surface is Cylinder }.all { abs((it.surface as Cylinder).radius - SHAFT) < 1e-9 })
        assertEquals(before.faces.size, after.faces.size, "the bevel in place of the key's side")
    }

    private companion object {
        const val SHAFT = 10.0
        const val KEY = 2.0
        const val HIGH = 0.3
        const val LONG = 8.0
        const val SIZE = 0.5
        const val STEPS = 400
    }
}
