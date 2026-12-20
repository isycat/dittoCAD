package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.ConeMouth
import dittocad.kernel.construct.PortRoll
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConicBandTest {
    private val radius = 0.2
    private val thickness = 0.1
    private val base = 8.0
    private val distance = 1.0
    private val first = 10.3
    private val last = 10.7
    private val near = Vec3(distance, 10.5, 2.0)
    private val tolerance = Tolerance.DEFAULT
    private val block = Solids.box(Vec3(distance - radius, 12.0, 5.0), "side").orThrow()
    private val side = block.faces.single { it.normalAt(near).distanceTo(Vec3.X) < tolerance.angular }
    private val taper = run {
        val zero = Vec2(0.0, 0.0)
        val profile = Profile.polygon(listOf(zero, Vec2(base, 0.0), Vec2(base + 5.0, 5.0), Vec2(0.0, 5.0)))
        val axis = Axis2(zero, Vec2(0.0, 1.0))
        Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), axis, 2 * PI, "cone").orThrow().faces.single { it.surface is Cone }
    }
    private val roll = PortRoll(side, taper, radius, radius + thickness, near, listOf(first, last))

    @Test
    fun theRadialLineOnTheStripIsNormalToTheCone() {
        val chart = roll.band()
        val start = chart.surface.point(Vec2(0.5, 0.0))
        val stop = chart.surface.point(Vec2(0.5, 1.0))
        val mid = chart.surface.point(Vec2(0.5, 0.5))
        assertEquals(first, hypot(start.x, start.y), tolerance.linear)
        assertEquals(last, hypot(stop.x, stop.y), tolerance.linear)
        assertEquals(0.0, mid.distanceTo((start + stop) / 2.0), tolerance.linear)
        val normal = taper.normalAt(mid)
        assertEquals(0.0, ((stop - start).normalized() cross normal).length, tolerance.linear)
    }

    private fun contact(r: Double, offset: Double): Vec3 {
        val rho = r + (radius + offset) / sqrt(2.0)
        val x = distance * r / rho
        return Vec3(x, sqrt(r * r - x * x), r - base + offset * sqrt(2.0))
    }

    @Test
    fun theEndOfEachNormalStripFollowsTheBoreBetweenTheCones() {
        val chart = roll.band()
        listOf(first, last).forEachIndexed { index, r ->
            val start = Vertex(contact(r, 0.0))
            val stop = Vertex(contact(r, thickness))
            val rim = chart.link(start, stop, index)
            assertEquals(0.0, rim.endGap, tolerance.linear)
            assertEquals(r, hypot(rim.midpoint.x, rim.midpoint.y), tolerance.linear)
            val offset = (rim.midpoint.z - r + base) / sqrt(2.0)
            assertEquals(0.0, rim.midpoint.distanceTo(contact(r, offset)), tolerance.linear)
        }
    }

    @Test
    fun bothCutsStayOnTheOtherSideOfTheAxisWhenThePlaneFacesInward() {
        val x = -distance - radius
        val shifted = Frame.WORLD.copy(origin = Vec3(x - 1.0, 0.0, 0.0))
        val other = Solids.box(Vec3(1.0, 12.0, 5.0), "opposite", shifted).orThrow()
        val support = other.faces.single { it.normalAt(near).distanceTo(Vec3.X) < tolerance.angular }
        val opposite = PortRoll(support, taper, radius, radius + thickness, near, listOf(first, last)).band()
        listOf(first, last).forEachIndexed { i, r ->
            val p = contact(r, 0.0)
            val actual = opposite.contact(i)
            assertEquals(-p.x, actual.x, tolerance.linear)
            assertEquals(p.y, actual.y, tolerance.linear)
            assertEquals(p.z, actual.z, tolerance.linear)
        }
    }

    private fun visits(count: Int): Int {
        val zero = Vec2(0.0, 0.0)
        val profile = Profile.polygon(listOf(Vec2(10.0, 0.0), Vec2(11.0, 0.0), Vec2(11.0, 2.0), Vec2(10.0, 3.0)))
        val axis = Axis2(zero, Vec2(0.0, 1.0))
        val sector = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), axis, PI / 2, "sector").orThrow()
        val open = sector.faces.single { it.surface is Cone }
        assertTrue(open.forward)
        assertEquals(4, open.edges.size)
        val distant = List(count) { i ->
            val frame = Frame.WORLD.copy(origin = Vec3(20.0 + 2.0 * i, 0.0, 0.0))
            Solids.box(Vec3(1.0, 1.0, 1.0), "box$i", frame).orThrow()
        }
        val body = Body(sector.faces + distant.flatMap { it.faces })
        var reads = 0
        val opening = ConeMouth(body, thickness, tolerance) {
            reads++
            body.facesBeside(it)
        }
        assertNull(opening.opened(setOf(open.name), "unrounded"))
        assertEquals(1, reads)
        return reads
    }

    @Test
    fun aPlainSectorHasNoRollsToContinueRegardlessOfOtherParts() {
        assertEquals(visits(10), visits(1000))
    }
}
