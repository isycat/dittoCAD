package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.RibCorner
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.facesMeeting
import kotlin.math.asin
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RibCornerTest {
    private val width = 0.2
    private val height = 0.1
    private val radius = 0.5
    private val tolerance = Tolerance.DEFAULT

    private fun raised(length: Double): Body = Booleans.union(
        box(4.0, 4.0, 1.0, Vec3(-2.0, -2.0, -1.0), "base"),
        box(width, length, height, name = "rib"),
    ).orThrow()

    private fun corner(body: Body): Edge = body.edges.single { it.midpoint.distanceTo(Vec3.Z * (height / 2.0)) < tolerance.linear }

    private fun round(length: Double, reach: Double): Body {
        val rib = raised(length)
        val before = checkedProperties(rib).volume
        val made = Blends.fillet(rib, listOf(corner(rib)), radius, "round").orThrow()
        val after = checkedProperties(made).volume
        val angle = 2 * asin(hypot(width, reach) / (2 * radius))
        val segment = radius * radius * (angle - sin(angle)) / 2.0
        assertNear(height * (width * reach / 2.0 - segment), before - after)
        val patch = made.faces.single { it.surface is Cylinder }
        assertNear(radius, (patch.surface as Cylinder).radius)
        return made
    }

    @Test
    fun theSecondWallStillHasATangentContact() {
        // The distances to the two legs of the right triangle are 0.3 and 0.4 for a radius of 0.5.
        val made = round(0.45, 0.4)
        val at = Vec3(0.0, 0.4, height / 2.0)
        val rail = made.edges.single { it.midpoint.distanceTo(at) < tolerance.linear }
        val (wall, cylinder) = made.facesOn(rail)
        assertNear(1.0, wall.normalAt(at) dot cylinder.normalAt(at))
    }

    @Test
    fun theCircleThroughBothFarEdgesKeepsTheRadius() {
        val made = round(0.21, 0.21)
        assertEquals(10, made.faces.size)
    }

    @Test
    fun aFreeBlockDoesNotHaveARibToRound() {
        val block = box(width, width, height)
        assertNull(RibCorner(block, corner(block), radius, tolerance).made("round"))
    }

    @Test
    fun unrelatedVolumesAddNoChecks() {
        val rib = raised(0.21)
        val edge = corner(rib)
        fun checks(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val model = Body(rib.faces + others)
            var seen = 0
            val change = RibCorner(model, edge, radius, tolerance) { box, margin ->
                model.facesMeeting(box, margin).also { seen += it.size }
            }
            val made = assertNotNull(change.made("round"))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        val small = checks(10)
        assertTrue(small > 0)
        assertEquals(small, checks(1000))
    }
}
