package dittocad.kernel.math

import dittocad.kernel.geometry.retainedBytes
import dittocad.kernel.geometry.retainedOf
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A box keeps its corners as its own six numbers, no point made to hold them: the RC buggy kept 270 000 boxes at rest,
 * each with two corner points besides (2026-12-03). Read back, its corners are the ones it was given.
 */
class AabbHeldJvmTest {
    private val low = Vec3(-1.0, 2.0, -3.0)
    private val high = Vec3(4.0, 5.0, 6.0)
    private val box = Aabb(low, high)

    @Test
    fun aBoxKeepsNoPoint() {
        assertEquals(0, retainedOf(box, "Vec3"), "points kept")
        assertEquals(
            retainedBytes(
                box.run {
                    doubleArrayOf(minX, minY, minZ, maxX, maxY, maxZ)
                },
            ),
            retainedBytes(box),
            "bytes kept, as six numbers",
        )
    }

    @Test
    fun aBoxReadsBackItsCorners() {
        val (min, max) = box
        assertEquals(low to high, min to max)
        assertEquals(Aabb(low, high), box)
        assertEquals(Aabb(low, high).hashCode(), box.hashCode())
    }
}
