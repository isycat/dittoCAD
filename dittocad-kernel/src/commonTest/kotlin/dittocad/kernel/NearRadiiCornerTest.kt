package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Two neighbouring edges filleted together at different radii meet where their surfaces touch, on the face they share,
 * in the branch of the two surfaces' meeting down from there: no plane mirrors one into the other, as one of a single
 * radius is mirrored, and a seam taken in such a plane missed the larger fillet by the radii's difference. Each
 * fillet's edges lie on its own curves however near the radii are, convex on a block and concave in a pocket.
 */
class NearRadiiCornerTest {
    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b))

    private fun assertBetween(body: Body, edges: List<Edge>, apart: Double) {
        val (first, second) = edges
        val both = Blends.filletEach(body, mapOf(first to RADIUS, second to RADIUS + apart), "rounds").orThrow()
        val volume = checkedProperties(both).volume
        val (one, other) = listOf(RADIUS, RADIUS + apart).map { radius ->
            checkedProperties(Blends.fillet(body, edges, radius, "rounds").orThrow()).volume
        }
        assertTrue(volume in minOf(one, other)..maxOf(one, other), "radii $apart apart: $volume lies between $one and $other")
    }

    @Test
    fun neighbouringEdgesOfABlockFilletedTogetherAtDifferentRadiiMakeASoundSolid() = APART.forEach { apart ->
        val block = box(40.0, 30.0, 10.0, name = "block")
        assertBetween(block, edge(block, "block.top", "block.side0") + edge(block, "block.top", "block.side1"), apart)
    }

    @Test
    fun neighbouringEdgesOfAPocketFilletedTogetherAtDifferentRadiiMakeASoundSolid() = APART.forEach { apart ->
        val pocket = box(20.0, 12.0, 12.0, Vec3(10.0, 9.0, 10.0), "pocket")
        val pocketed = Booleans.subtract(box(40.0, 30.0, 20.0, name = "box"), pocket).orThrow()
        assertBetween(pocketed, edge(pocketed, "pocket.bottom", "pocket.side0") + edge(pocketed, "pocket.bottom", "pocket.side1"), apart)
    }

    private companion object {
        const val RADIUS = 1.0

        // From radii far apart to a hair apart, the larger on either edge.
        val APART = listOf(0.5, 1e-2, 1e-3, 1e-5, 1e-7, -1e-5)
    }
}
