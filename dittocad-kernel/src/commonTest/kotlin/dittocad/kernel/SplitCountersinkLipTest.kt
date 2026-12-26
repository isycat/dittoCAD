package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.DeMorganShell
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A square socket splits a countersink that opens onto a low level on one side and into a bore through a high one on the other. */
class SplitCountersinkLipTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5
    private val half = 9.0
    private val low = 1.0
    private val high = 5.0
    private val bottom = -4.0
    private val neck = 5.0
    private val lip = neck + low
    private val square = 4.5
    private val floor = -2.0

    private fun part(): Body {
        val block = box(2 * half, 2 * half, low - bottom, Vec3(-half, -half, bottom), "block")
        val step = box(half, 2 * half, high - low, Vec3(-half, -half, low), "step")
        val section = listOf(Vec2(0.0, 0.0), Vec2(neck, 0.0), Vec2(lip, low), Vec2(lip, high), Vec2(0.0, high))
        val side = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val sink = Solids.revolve(Profile.polygon(section), side, axis, TWO_PI, "sink").orThrow()
        val socket = box(2 * square, 2 * square, low - floor, Vec3(-square, -square, floor), "socket")
        val stepped = Booleans.union(block, step).orThrow()
        return Booleans.subtract(Booleans.subtract(stepped, sink).orThrow(), socket).orThrow()
    }

    /** Half the width the hollow loses at ([x], [z]) to the socket, the countersink and the bore, each moved out by the wall. */
    private fun lost(x: Double, z: Double): Double {
        val side = square + wall
        val round = if (z < -wall) 0.0 else minOf(neck + z + wall * sqrt(2.0), lip + wall)
        val inSocket = if (z > floor - wall && z < low + wall && abs(x) < side) side else 0.0
        return max(inSocket, sqrt(max(0.0, round * round - x * x)))
    }

    private fun hollow(x: ClosedFloatingPointRange<Double>, z: ClosedFloatingPointRange<Double>): Double {
        val steps = 1000
        val dx = (x.endInclusive - x.start) / steps
        val dz = (z.endInclusive - z.start) / steps
        return (0 until steps).sumOf { i ->
            (0 until steps).sumOf { k -> 2 * (half - wall - lost(x.start + (i + 0.5) * dx, z.start + (k + 0.5) * dz)) }
        } * dx * dz
    }

    @Test
    fun theWallBehindTheCountersinkEndsOnTheWallBehindTheBore() {
        val part = part()
        assertTrue(part.faces.count { it.surface is Cone } > 1)
        val made = assertNotNull(DeMorganShell.hollow(part, wall, emptySet(), "shell", fit))
        val edge = half - wall
        val inside = hollow(-edge..edge, bottom + wall..low - wall) + hollow(-edge..-wall, low - wall..high - wall)
        assertNear(inside, checkedProperties(part).volume - checkedProperties(made).volume, 1e-4)
    }
}
