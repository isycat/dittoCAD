package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Swallowed
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A top blended by more than the uprights under it are rounded by: no ball of the blend's size rolls round an upright,
 * and the blend swallows its rounding. Beside a hole cut half into a side it was refused as larger than the radius the
 * edge turns round; the upright is now taken off, the top blended on to the sharp edge, and the upright rounded again,
 * ending in a crease where the blends over it meet: what the straight blends of a box's top, run on until they meet,
 * make of the box's rounded corners, to rounding.
 */
class SwallowedRoundingTest {
    private fun level(body: Body, z: Double): List<Edge> =
        body.edges.filter { edge -> listOf(edge.midpoint, edge.startVertex.position).all { abs(it.z - z) < 1e-6 } }

    private fun uprights(body: Body): List<Edge> = body.edges.filter { abs(it.startVertex.position.z - it.endVertex.position.z) > 1e-6 }

    @Test
    fun aBoxsTopSwallowsItsCornersRoundingsAsTheCutThatRunsItsBlendsOnDoes() {
        val block = box(40.0, 30.0, 20.0)
        val rounded = Blends.fillet(block, uprights(block), UPRIGHT, "upright").orThrow()
        val top = level(rounded, 20.0)
        val tight = top.filter { (it.curve as? Circle)?.radius?.let { radius -> radius < TOP } == true }
        listOf<(Body, List<Edge>) -> Body>(
            { on, edges -> Blends.fillet(on, edges, TOP, "top").orThrow() },
            { on, edges -> Blends.chamfer(on, edges, TOP, "top").orThrow() },
        ).forEach { blend ->
            val swallowed = assertNotNull(Swallowed(rounded, top, tight, Tolerance.DEFAULT, blend).result())
            assertNear(checkedProperties(blend(rounded, top)).volume, checkedProperties(swallowed).volume, what = "the top's blend:")
        }
    }

    @Test
    fun aTopBesideAHalfHoleSwallowsTheRoundedUprightsEitherSideOfIt() {
        val bitten = Booleans.subtract(
            box(40.0, 30.0, 20.0),
            cylinder(5.0, 40.0, Frame.WORLD.copy(origin = Vec3(20.0, 0.0, -10.0))),
        ).orThrow()
        val lips = uprights(bitten).filter { it.curve is Line && abs(it.midpoint.y) < 1e-6 && it.midpoint.x in 10.0..30.0 }
        val rounded = Blends.fillet(bitten, lips, UPRIGHT, "upright").orThrow()
        val before = checkedProperties(rounded).volume
        listOf(Blends::fillet, Blends::chamfer).forEach { blend ->
            val volumes = listOf(1.5, 2.0, TOP).map { size ->
                checkedProperties(blend(rounded, level(rounded, 20.0), size, "top", Tolerance.DEFAULT, false).orThrow()).volume
            }
            assertTrue(
                volumes.zipWithNext().all { (smaller, larger) ->
                    larger < smaller
                } && volumes.first() < before,
                "$volumes from $before",
            )
        }
    }

    private companion object {
        const val UPRIGHT = 1.0
        const val TOP = 3.0
    }
}
