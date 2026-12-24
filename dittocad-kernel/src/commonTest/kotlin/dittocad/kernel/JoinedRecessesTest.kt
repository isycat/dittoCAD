package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.area
import dittocad.kernel.construct.JoinedRecesses
import dittocad.kernel.construct.RecessCaps
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class JoinedRecessesTest {
    private val depth = 0.1
    private val thickness = 0.5
    private val fit = Tolerance.DEFAULT

    private fun plate(second: Double): Body {
        val stock = box(12.0, 7.0, 2.0, Vec3(-2.0, -2.0, -2.0))
        val first = box(2.0, 2.0, 1.0, Vec3(0.0, 0.0, -depth), "first")
        val next = box(2.0, 2.0, 1.0, Vec3(second, 1.0, -depth), "second")
        return Booleans.subtract(Booleans.subtract(stock, first).orThrow(), next).orThrow()
    }

    private fun source(body: Body) = body.transformed(Transform.translation(Vec3.Z * thickness))

    private fun cap(body: Body) = body.faces.single { it.loops.size == 3 }

    @Test
    fun twoOffsetSquaresShareOneFloorAndKeepTheirDepth() {
        val before = plate(2.5)
        val original = source(before)
        val caps = listOf(cap(original))
        val change = RecessCaps(original, thickness, fit)
        val made = change.trim(before, caps)
        assertSame(made, change.trim(made, caps))
        val floor = made.faces.single {
            abs(it.bounds.minZ + depth) <= fit.linear && abs(it.bounds.maxZ + depth) <= fit.linear
        }
        val union = 2 * 3.0 * 3.0 - 0.5 * 2.0
        assertNear(union, floor.area())
        assertNear(-(union - 8.0) * depth, checkedProperties(made).volume - before.properties.volume)
    }

    @Test
    fun separateOffsetsLeaveTheRecessesAlone() {
        val before = plate(5.0)
        assertNull(JoinedRecesses(source(before), thickness, fit).repair(before, cap(before)))
    }

    @Test
    fun onlyTheSameRingsAreReadWithMoreDistantSolids() {
        val plate = plate(2.5)
        val face = cap(plate)
        val reads = listOf(10, 1000).map { count ->
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2), "far$it").faces }
            val group = Body(plate.faces + far)
            var seen = 0
            val change = JoinedRecesses(source(plate), thickness, fit) { body, edge ->
                seen++
                body.facesOn(edge)
            }
            val result = assertNotNull(change.repair(group, face))
            assertSame(far.last(), result.faceCalled(far.last().name))
            seen
        }
        assertTrue(reads.first() > 0)
        assertEquals(reads.first(), reads.last())
    }
}
