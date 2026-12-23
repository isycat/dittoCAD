package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/** A Boolean that leaves its target as it was gives that very solid back, so whoever asks can tell nothing changed. */
class BooleanOfNoEffectTest {
    private val block = box(40.0, 30.0, 20.0)

    @Test
    fun aSolidAddedWhollyInsideAnotherChangesNothing() {
        val inside = box(5.0, 5.0, 5.0, Vec3(10.0, 10.0, 5.0), "small")
        val onTheFloor = box(5.0, 5.0, 5.0, Vec3(10.0, 10.0, 0.0), "small")
        val inTheCorner = box(5.0, 5.0, 5.0, Vec3.ZERO, "small")
        listOf(inside, onTheFloor, inTheCorner, block).forEachIndexed { at, small ->
            assertSame(block, Booleans.union(block, small).orThrow(), "$at")
        }
        assertNotSame(block, Booleans.union(block, box(5.0, 5.0, 25.0, Vec3(10.0, 10.0, 0.0), "tall")).orThrow())
    }

    @Test
    fun aCutBesideASolidAndTheShareOfOneAroundItChangeNothing() {
        assertSame(block, Booleans.subtract(block, box(5.0, 5.0, 5.0, Vec3(40.0, 10.0, 5.0), "beside")).orThrow())
        assertSame(block, Booleans.intersect(block, box(60.0, 60.0, 60.0, Vec3(-10.0, -10.0, -10.0), "around")).orThrow())
    }
}
