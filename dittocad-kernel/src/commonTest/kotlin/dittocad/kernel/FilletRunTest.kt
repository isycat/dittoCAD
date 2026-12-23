package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.BetweenBalls
import dittocad.kernel.construct.FilletRun
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FilletRunTest {
    private val width = 40.0
    private val depth = 30.0
    private val height = 20.0
    private val radius = 2.0
    private val tolerance = Tolerance.DEFAULT
    private val block = box(width, depth, height)
    private val upright = block.edges.single { it.midpoint.distanceTo(Vec3.Z * (height / 2)) <= tolerance.linear }
    private val base = Blends.fillet(block, listOf(upright), 5.0, "upright").orThrow()
    private val rim = checkNotNull(base.faceNamed(FaceName("box.top"))).edges.filter {
        it.midpoint.x < width - tolerance.linear && it.midpoint.y < depth - tolerance.linear
    }
    private val rounded = Blends.fillet(base, rim, radius, "rim").orThrow()
    private val run = Rounds.withSwept(rounded).filter { abs(it.radius - radius) < tolerance.linear }

    private fun filed(source: Body = rounded): Body {
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val rows = listOf(-depth, depth).map { y -> listOf(0.0, height * 2).map { z -> Vec3(width, y, z) } }
        val cap = BSplineSurface(1, 1, knots, knots, rows)
        val side = source.faces.single { it.bounds.minX > width - tolerance.linear }
        val spline = Face(cap, true, side.loops, side.name, side.origins)
        return Body(source.faces.map { if (it === side) spline else it })
    }

    @Test
    fun theCrestOfARoundEndsOnTheCylinderBeforeItsSidePlane() {
        val frame = Frame.fromZ(Vec3.X * width, Vec3.Z)
        val top = Vertex(frame.origin + Vec3.Z * radius)
        val tip = Vertex(frame.origin + Vec3.X * radius)
        val torus = Torus(Frame.WORLD, width, radius)
        val cylinder = Cylinder(frame, radius)
        val contact = FilletRun.RimContact(torus, cylinder, Sphere(frame, radius), tolerance)
        for (side in listOf(Vec3.Y, -Vec3.Y)) {
            val at = Vertex(top.position + (side - Vec3.X).normalized() * radius)
            val arc = assertNotNull(contact.circle(top, at, tip))
            val meet = if (arc.startVertex === at) arc.endVertex else arc.startVertex
            assertNear(0.0, torus.signedDistance(meet.position))
            assertNear(0.0, cylinder.signedDistance(arc.midpoint))
            assertNear(radius, meet.position.z)
            assertTrue((meet.position dot side) > 0.0)
            assertNull(contact.circle(top, Vertex(top.position + side * radius), tip))
        }
    }

    @Test
    fun twoRollsAtTheBallMeetInAnEllipseWhileTheSplineIsTrimmed() {
        val corner = Vec3(0.0, depth, height)
        val keep = base.edges.filter {
            it !in rim && (it.startVertex.position == corner || it.endVertex.position == corner)
        }
        assertEquals(2, keep.size)
        val expected = Blends.fillet(base, keep, radius, "keep").orThrow()
        val stock = filed(Blends.fillet(base, rim + keep, radius, "rim").orThrow())
        val roll = stock.faces.single { it.surface is Torus }
        val result = assertNotNull(BetweenBalls(stock, tolerance).remove(roll.name))
        assertEquals(stock.faces.size - 4, result.faces.size)
        assertTrue(result.edges.any { it.curve is Ellipse })
        assertNear(checkedProperties(expected).volume, checkedProperties(result).volume)
    }

    @Test
    fun aTrimmedSplineEndMeetsTheTwoWallsOfTheRemovedRun() {
        assertEquals(3, run.size)
        val filed = filed()
        val healed = assertNotNull(FilletRun(filed, tolerance).removed(run))
        val end = healed.faces.single { it.surface is BSplineSurface }
        val corner = Vec3(width, 0.0, height)
        val vertices = end.edges.flatMap { listOf(it.startVertex, it.endVertex) }
        assertTrue(vertices.any { it.position.distanceTo(corner) <= tolerance.linear })
        assertEquals(base.faces.size, healed.faces.size)
        assertNear(checkedProperties(base).volume, checkedProperties(healed).volume)
    }

    @Test
    fun theSameRunUsesTheSameNeighboursAmongOtherSolids() {
        fun reads(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3(width + it * 2, 0.0, 0.0), "other$it").faces }
            val group = Body(rounded.faces + others)
            var seen = 0
            val joined = FilletRun(group, tolerance) { edge -> group.facesOn(edge).also { seen++ } }
            val result = assertNotNull(joined.removed(run))
            assertEquals(others.size + base.faces.size, result.faces.size)
            assertTrue(seen > 0)
            return seen
        }
        assertEquals(reads(10), reads(1000))
    }
}
