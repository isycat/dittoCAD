package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.CurvedOffsetSlab
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.ProjectedBands
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ObliqueRimTest {
    private val radius = 2.0
    private val height = 6.0
    private val slope = 0.5
    private val advance = 0.5
    private val fit = Tolerance.DEFAULT
    private val quarter = PI / 2

    private inner class Cap(z: Double, rise: Double, top: Boolean) {
        private val across = Vec3.X + Vec3.Z * rise
        private val frame = Frame(Vec3.Z * z, across.normalized(), Vec3.Y)
        private val curve = Ellipse(frame, radius * across.length, radius)
        val angles = List(4) { quarter * it }
        val points = angles.map { Vertex(curve.point(it)) }
        val rim = angles.mapIndexed { i, t ->
            Coedge(Edge(curve, t, t + quarter, points[i], points[(i + 1) % points.size]), true)
        }
        val loop = if (top) Loop(rim) else Loop(rim.asReversed().map { it.reversed() })
        val face = Face(Plane(frame), top, listOf(loop), FaceName("cap$z"))
    }

    private fun stock(): Body {
        val low = Cap(0.0, slope, false)
        val high = Cap(height, -slope, true)
        val posts = low.points.zip(high.points) { a, b ->
            Coedge(Edge(Line(a.position, Vec3.Z), 0.0, b.position.z - a.position.z, a, b), true)
        }
        val surface = Cylinder(Frame.WORLD, radius)
        val walls = posts.indices.map { i ->
            val j = (i + 1) % posts.size
            val rim = Loop(listOf(low.rim[i], posts[j], high.rim[i].reversed(), posts[i].reversed()))
            Face(surface, true, listOf(rim), FaceName("wall$i"))
        }
        return Body(walls + low.face + high.face)
    }

    @Test
    fun aTrimmedCylinderKeepsTheHeightOfEachGeneratorAndReturns() {
        val body = stock()
        val picked = assertNotNull(body.faceCalled(FaceName("wall0")))
        val raised = assertNotNull(ProjectedBands(body, picked, fit).moved(advance))
        val next = assertNotNull(raised.faceCalled(picked.name))
        val area = advance * (radius + advance / 2)
        val expected = area * (height * quarter - 2 * slope * radius)
        val initial = checkedProperties(body).volume
        assertNear(expected, checkedProperties(raised).volume - initial)
        val back = assertNotNull(ProjectedBands(raised, next, fit).moved(-advance))
        assertNear(initial, checkedProperties(back).volume)
        assertSame(picked.edges.first(), back.faceCalled(picked.name)?.edges?.first())
    }

    @Test
    fun aCylinderRefitsOnTheRadialPanelsOfItsSlab() {
        val body = stock()
        val picked = assertNotNull(body.faceCalled(FaceName("wall0")))
        fun slab(by: Double) = assertNotNull(CurvedOffsetSlab.slabBetween(body, picked, 0.0, advance + by, fit))
        val seed = slab(0.0)
        val first = slab(0.1)
        val next = slab(0.2)
        val expected = slab(0.3)
        assertTrue(first.faces.any { it.surface is Ruled })
        fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, MoveWork.cornersRead, Booleans.runs, TracingWork.cells)
        fun counted(count: Int): List<Long> {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (height * it), "far$it").faces }
            fun withFar(part: Body) = Body(part.faces + far)
            val recipe = assertNotNull(FaceRefit.move(withFar(seed), withFar(first), picked.name, 0.1, fit))
            assertTrue(recipe.agrees(0.2, withFar(next)))
            val before = work()
            val preview = assertNotNull(recipe.at(0.3))
            val delta = work().zip(before, Long::minus)
            assertTrue(delta.first() > 0L)
            assertEquals(listOf(0L, 0L), delta.takeLast(2))
            assertSame(far.last(), preview.faceCalled(far.last().name))
            val local = Body(preview.faces - far.toSet())
            assertEquals(expected.faces.map { it.name }, local.faces.map { it.name })
            assertEquals(expected.properties.volume, checkedProperties(local).volume, fit.linear)
            return delta
        }
        assertEquals(counted(10), counted(1_000))
    }

    @Test
    fun onlyThePickedRimIsRead() {
        val body = stock()
        val picked = assertNotNull(body.faceCalled(FaceName("wall0")))
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (height * it), "far$it").faces }
            val group = Body(body.faces + far)
            var seen = 0
            val tied = ProjectedBands(group, picked, fit) { group.facesOn(it).also { seen++ } }
            val moved = assertNotNull(tied.moved(advance))
            assertSame(far.last(), moved.faceCalled(far.last().name))
            return seen
        }
        assertEquals(picked.edges.size, visits(10))
        assertEquals(picked.edges.size, visits(1000))
    }
}
