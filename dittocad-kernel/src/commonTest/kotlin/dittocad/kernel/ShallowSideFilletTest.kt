package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet along the smooth edge a wide bore cuts across a disc's side and the round at its rim, where the edge crosses
 * from one to the other at a shallow angle: the ball leaves the round for the side many radii along from the edge's own
 * corner, and both pieces are followed that far to end on one arc.
 */
class ShallowSideFilletTest {
    private val disc: Body = Solids.cylinder(DISC, HIGH, "d", Frame(Vec3(0.0, 0.0, -HIGH), Vec3.X, Vec3.Y)).orThrow()

    private val rounded: Body = Blends.fillet(disc, disc.edges.filter { it.isClosed && abs(it.midpoint.z) < NEAR }, ROUND, "r").orThrow()

    private val cut: Body = Booleans.subtract(
        rounded,
        Solids.cylinder(WIDE, DISC, "w", Frame(Vec3(INNER, 0.0, -ROUND - WIDE * cos(SHALLOW)), Vec3.Y, Vec3.Z)).orThrow(),
    ).orThrow()

    private fun ends(edge: Edge): List<Vec3> = listOf(edge.startVertex.position, edge.endVertex.position)

    private val rim: List<Edge> = cut.edges.filter { edge ->
        cut.facesOn(edge).any { (it.surface as? Cylinder)?.radius == WIDE } && edge.midpoint.x > (INNER + DISC) / 2 &&
            abs(edge.midpoint.z + HIGH) > NEAR
    }

    @Test
    fun aFilletRunsOnAcrossASideItsEdgeCrossesAtAShallowAngle() {
        assertEquals(PIECES, rim.size)
        assertEquals(2, rim.flatMap(::ends).filter { abs(abs(it.y) - WIDE * sin(SHALLOW)) < NEAR }.map { it.y > 0.0 }.distinct().size)
        val filleted = Blends.fillet(cut, rim, RADIUS, "f").orThrow()
        assertEquals(cut.faces.size + PIECES, filleted.faces.size)
        val taken = checkedProperties(cut).volume - checkedProperties(filleted).volume
        val least = RADIUS * RADIUS * (1 - PI / 4) * rim.sumOf { edge -> ends(edge).let { (a, b) -> a.distanceTo(b) } }
        assertTrue(taken in least / 2..least * 2, "$taken taken, about $least")
    }

    private companion object {
        const val DISC = 25.0
        const val HIGH = 8.0
        const val ROUND = 4.0

        /** Where the bore ends inside the disc. */
        const val INNER = 10.0

        /** The bore's radius, and the angle its edge crosses the round's border at. */
        const val WIDE = 40.0
        const val SHALLOW = 0.2
        const val RADIUS = 0.5

        /** The edge's pieces: one on the round, and the side's either way from it. */
        const val PIECES = 3
        const val NEAR = 1e-6
    }
}
