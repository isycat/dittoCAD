package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.RibRim
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.facesMeeting
import kotlin.math.asin
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RibRimTest {
    private val width = 0.8
    private val length = 0.2
    private val height = 0.1
    private val radius = 0.5
    private val depth = 0.3
    private val tolerance = Tolerance.DEFAULT

    private fun raised(offset: Double, widening: Double = 0.0): Body {
        val points = listOf(Vec2(0.0, 0.0), Vec2(width, offset), Vec2(width, length + offset + widening), Vec2(0.0, length))
        val rib = Solids.extrude(Profile.polygon(points), Frame.WORLD, height, "rib").orThrow()
        return Booleans.union(box(4.0, 4.0, 1.0, Vec3(-2.0, -2.0, -1.0), "base"), rib).orThrow()
    }

    private fun rim(body: Body): Edge = body.edges.single { it.midpoint.distanceTo(Vec3(0.0, length / 2.0, height)) < tolerance.linear }

    private fun round(offset: Double, widening: Double = 0.0): Body {
        val body = raised(offset, widening)
        val before = checkedProperties(body).volume
        val made = assertNotNull(RibRim(body, rim(body), radius, tolerance).made("round"))
        val after = checkedProperties(made).volume
        val angle = asin(depth / radius)
        val segment = radius * radius * (angle - sin(angle)) / 2.0
        val area = height * depth / 2.0 - segment
        val moment = height * (depth * depth + radius * height) / 6.0 - depth * segment
        assertNear(length * area + widening * moment / width, before - after)
        val patch = made.faces.single { it.surface is Cylinder }
        assertNear(radius, (patch.surface as Cylinder).radius)
        val contact = Vec3(depth, length / 2.0 + (offset + widening / 2.0) * depth / width, height)
        val rail = made.edges.single { it.midpoint.distanceTo(contact) < tolerance.linear }
        val (wall, cylinder) = made.facesOn(rail)
        assertNear(1.0, wall.normalAt(contact) dot cylinder.normalAt(contact))
        return made
    }

    @Test
    fun aStepAlreadyCutToTheTreadKeepsItsOriginalSetback() {
        val body = raised(0.0)
        val before = checkedProperties(body).volume
        val made = Blends.fillet(body, listOf(rim(body)), radius, "round").orThrow()
        val angle = asin(depth / radius)
        val segment = radius * radius * (angle - sin(angle)) / 2.0
        val strip = height * (radius - depth)
        assertNear(length * (strip + height * depth / 2.0 - segment), before - checkedProperties(made).volume)
    }

    @Test
    fun aLowWallEndsAtItsFoot() {
        round(0.0)
    }

    @Test
    fun shearingTheEndsLeavesTheSameWidthAtEveryDepth() {
        val made = round(width / 2.0)
        assertEquals(2, made.edges.count { it.curve is Ellipse })
    }

    @Test
    fun aFlaredRibAddsTheFirstMomentOfTheCut() {
        round(0.0, width / 4.0)
    }

    @Test
    fun theFreeSideOfABlockIsNotARaisedWall() {
        val narrow = box(width, length, height)
        assertNull(RibRim(narrow, rim(narrow), radius, tolerance).made("round"))
    }

    @Test
    fun unrelatedVolumesAddNoChecks() {
        val rib = raised(0.0)
        val edge = rim(rib)
        fun checks(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val model = Body(rib.faces + others)
            var seen = 0
            val change = RibRim(model, edge, radius, tolerance) { box, margin ->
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
