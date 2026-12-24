package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An upright pin standing in a wall whose side it touches, the wall's top edge on that side rounded: the pin's foot runs
 * down the round on both its sides to the one point where the pin, the round and the wall's side all touch. Filleted,
 * the foot's two pieces each narrow to nothing there.
 */
class FilletsClosingUpTogetherTest {
    private val point = Vec3(SIDE, 0.0, WALL - ROUND)

    private val body: Body = run {
        val wall = box(SIDE - BACK, 2 * HALF, WALL, Vec3(BACK, -HALF, 0.0), "wall")
        val top = wall.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { it.position.x == SIDE && it.position.z == WALL }
        }
        val pin = Solids.cylinder(PIN, HIGH, "pin", Frame(Vec3(SIDE - PIN, 0.0, WALL / 2), Vec3.X, Vec3.Y)).orThrow()
        Booleans.union(Blends.fillet(wall, listOf(top), ROUND, "t").orThrow(), pin).orThrow()
    }

    private fun Edge.comesTo(at: Vec3) = listOf(startVertex, endVertex).any { it.position.distanceTo(at) <= NEAR }

    private val foot: List<Edge> = body.edges.filter { edge ->
        body.facesOn(edge).let { faces -> faces.size == 2 && faces.count { (it.surface as? Cylinder)?.radius == PIN } == 1 } &&
            abs(edge.midpoint.z - HIGH - WALL / 2) > NEAR
    }

    @Test
    fun twoFilletsNarrowToNothingInOnePoint() {
        assertEquals(2, foot.count { it.comesTo(point) }, "the foot comes to the point on both sides")
        val filleted = Blends.fillet(body, foot, RADIUS, "f").orThrow()
        val added = checkedProperties(filleted).volume - checkedProperties(body).volume
        assertTrue(added > 0.0, "$added added")
        assertEquals(2, filleted.faces.count { face -> face.name.value.startsWith("f[") && face.edges.any { it.comesTo(point) } })
    }

    private companion object {
        const val SIDE = 10.0
        const val BACK = 0.0
        const val HALF = 15.0
        const val WALL = 6.0
        const val ROUND = 2.0
        const val PIN = 3.0
        const val HIGH = 10.0
        const val RADIUS = 0.5
        const val NEAR = 1e-6
    }
}
