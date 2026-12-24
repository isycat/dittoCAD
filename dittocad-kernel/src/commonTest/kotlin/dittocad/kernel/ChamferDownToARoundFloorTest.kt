package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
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

    /** The same shaft as a file writes one that is no more than its points to it, a thread's root for one. */
    @Test
    fun itStopsAtAShaftWrittenAsABSpline() {
        val before = Body(keyed().faces.map(::splined))
        val edge = before.edges.single { it.midpoint.distanceTo(Vec3(top, KEY, LONG / 2)) < 1e-6 }
        val after = Blends.chamfer(before, listOf(edge), SIZE, "chamfer").orThrow()
        assertEquals(cutAway(), MassProperties.of(before).volume - MassProperties.of(after).volume, 1e-2)
        assertEquals(before.faces.size, after.faces.size, "the bevel in place of the key's side")
    }

    /** The same key on a flat plate that a file writes as a B-spline. */
    @Test
    fun itStopsAtAFlatFloorWrittenAsABSpline() {
        val plate = Solids.box(Vec3(SHAFT, 2 * SHAFT, LONG), "plate", Frame(Vec3(0.0, -SHAFT, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val key = Solids.box(Vec3(SHAFT + HIGH, 2 * KEY, LONG), "key", Frame(Vec3(0.0, -KEY, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val ends = listOf(0.0, 0.0, 1.0, 1.0)
        val net = listOf(-SHAFT, SHAFT).map { y -> listOf(0.0, LONG).map { z -> Vec3(SHAFT, y, z) } }
        val before = Body(
            Booleans.union(plate, key).orThrow().faces.map { face ->
                val floor = face.surface is Plane && face.edges.all { abs(it.midpoint.x - SHAFT) < 1e-9 }
                if (floor) Face(BSplineSurface(1, 1, ends, ends, net), true, face.loops, face.name) else face
            },
        )
        val edge = before.edges.single { it.midpoint.distanceTo(Vec3(SHAFT + HIGH, KEY, LONG / 2)) < 1e-6 }
        val after = Blends.chamfer(before, listOf(edge), SIZE, "chamfer").orThrow()
        val cut = LONG * (SIZE * SIZE - (SIZE - HIGH) * (SIZE - HIGH)) / 2
        assertEquals(cut, MassProperties.of(before).volume - MassProperties.of(after).volume, 1e-6)
        assertEquals(before.faces.size, after.faces.size, "the bevel in place of the key's side")
    }

    private fun splined(face: Face): Face {
        val shaft = face.surface as? Cylinder ?: return face
        val written = shaft.written(Vec3(-SHAFT, 0.0, 0.0), 0.0, LONG, outward = true)
        return Face(written, true, face.loops, face.name)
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
