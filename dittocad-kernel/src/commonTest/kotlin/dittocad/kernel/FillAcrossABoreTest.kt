package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A step's inside edge in a round part, parted by a bore down through the wall, is two edges in line. A blend of one
 * fills its own corner, from the round outside up to the bore, and leaves the other as it was: a cylinder head's pocket
 * was filled along both.
 */
class FillAcrossABoreTest {
    /** A round part about z, stepped along the line x = [WALL], the wall on the low side of it, with a bore beside that line. */
    private fun head(): Body {
        val round = Solids.cylinder(ROUND, 2 * HIGH, "round", Frame(Vec3(0.0, 0.0, -HIGH), Vec3.X, Vec3.Y)).orThrow()
        val pocket = Solids.box(
            Vec3(3 * ROUND, 4 * ROUND, 2 * HIGH),
            "pocket",
            Frame(Vec3(WALL, -2 * ROUND, 0.0), Vec3.X, Vec3.Y),
        ).orThrow()
        val bore = Solids.cylinder(BORE, 2 * HIGH, "bore", Frame(Vec3(WALL - ASIDE, AT, 0.0), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.subtract(Booleans.subtract(round, pocket).orThrow(), bore).orThrow()
    }

    private fun inner(body: Body): List<Edge> = body.edges
        .filter { it.curve is Line && abs(it.midpoint.x - WALL) < 1e-9 && abs(it.midpoint.z) < 1e-9 }.sortedBy { it.midpoint.y }

    /** What the chamfer's corner holds between the round outside on [side] of the bore and the bore. */
    private fun corner(side: Int): Double = (0 until STEPS).sumOf { k ->
        val x = SIZE * (k + 0.5) / STEPS
        val outside = sqrt(ROUND * ROUND - (WALL + x) * (WALL + x))
        val within = side * AT + sqrt(BORE * BORE - (ASIDE + x) * (ASIDE + x))
        (SIZE - x) * (outside - within) * SIZE / STEPS
    }

    @Test
    fun aChamferFillsItsOwnEdgeAndNotTheOneAcrossTheBore() {
        val body = head()
        val edges = inner(body)
        assertEquals(2, edges.size, "the bore parts the edge in two")
        listOf(-1, 1).zip(edges).forEach { (side, edge) ->
            val made = Blends.chamfer(body, listOf(edge), SIZE, "chamfer").orThrow()
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).map { it.message })
            assertEquals(corner(side), MassProperties.of(made).volume - MassProperties.of(body).volume, 1e-5)
        }
    }

    private companion object {
        const val ROUND = 22.0
        const val HIGH = 10.0
        const val WALL = -11.5
        const val BORE = 3.0
        const val ASIDE = 1.1
        const val AT = -4.0
        const val SIZE = 0.5
        const val STEPS = 2000
    }
}
