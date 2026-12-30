package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.CurvedOffsetSlab
import dittocad.kernel.construct.FaceRefit
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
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
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ConeBandRefitTest {
    private val radius = 3.0
    private val slope = 0.25
    private val rise = 0.5
    private val fit = Tolerance.DEFAULT
    private val cone = Cone(Frame.WORLD, radius, slope)
    private val quarter = PI / 2

    // The conic section at z = height + rise * x has its centre shifted along the sloping plane.
    private fun section(height: Double): Loop {
        val scale = 1.0 - slope * slope * rise * rise
        val across = Vec3.X + Vec3.Z * rise
        val size = radius + height * slope
        val centre = Vec3.Z * height + across * (size * slope * rise / scale)
        val frame = Frame(centre, across.normalized(), Vec3.Y)
        val ellipse = Ellipse(frame, size * across.length / scale, size / sqrt(scale))
        val corners = List(4) { Vertex(ellipse.point(quarter * it)) }
        val uses = corners.mapIndexed { i, v ->
            // A corner can lie within the fit of its curve while still needing the ruled patch clamped.
            val start = if (height == 0.0 && i == 0) fit.linear * 0.75 * sqrt(scale) / size else quarter * i
            val edge = Edge(ellipse, start, quarter * (i + 1), v, corners[(i + 1) % corners.size])
            Coedge(edge, true)
        }
        return Loop(uses)
    }

    private fun capped(sides: List<Face>, loops: List<Loop>): Body {
        val x = (Vec3.X + Vec3.Z * rise).normalized()
        val ends = loops.mapIndexed { i, loop ->
            val plane = Plane(Frame(Vec3.Z * (2.0 * i), x, Vec3.Y))
            Face(plane, i == 1, listOf(loop), FaceName("cap$i"))
        }
        return Body(sides + ends)
    }

    @Test
    fun theConeKeepsBothObliqueRimsOnTheirNormalPanels() {
        val pick = Face(cone, true, listOf(section(0.0), section(2.0).reversed()), FaceName("cone"))
        val seed = capped(listOf(pick), pick.loops.map(Loop::reversed))
        checkedProperties(seed)
        fun slab(distance: Double): Body {
            val tool = assertNotNull(CurvedOffsetSlab.slabBetween(seed, pick, 0.0, distance, fit))
            val bottom = assertNotNull(tool.faceCalled(FaceName("cone~base")))
            return capped(tool.faces - bottom, bottom.loops)
        }
        val first = slab(0.1)
        val next = slab(0.2)
        val expected = slab(0.3)
        assertTrue(first.faces.any { it.surface is Ruled })
        assertTrue(first.faces.any { it.surface is BSplineSurface })
        fun work() = listOf(MoveWork.surfacesRead, MoveWork.edgesRead, MoveWork.cornersRead, Booleans.runs, TracingWork.cells)
        fun counted(count: Int): List<Long> {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (radius * radius * it), "far$it").faces }
            fun withFar(part: Body) = Body(part.faces + far)
            val recipe = assertNotNull(FaceRefit.move(withFar(seed), withFar(first), pick.name, 0.1, fit))
            assertTrue(recipe.agrees(0.2, withFar(next)))
            assertFalse(recipe.agrees(0.2, withFar(expected)))
            assertNull(recipe.at(-0.2))
            val before = work()
            val preview = assertNotNull(recipe.at(0.3))
            val delta = work().zip(before, Long::minus)
            assertTrue(delta.first() > 0L)
            assertEquals(listOf(0L, 0L), delta.takeLast(2))
            assertSame(far.last(), preview.faceCalled(far.last().name))
            val local = Body(preview.faces - far.toSet())
            val rails = local.edges.filter { it.curve is Line }
            assertEquals(pick.edges.size, rails.size)
            assertTrue(rails.all { it.start < it.end && it.endGap <= fit.linear })
            assertEquals(expected.faces.map { it.name }, local.faces.map { it.name })
            assertEquals(expected.properties.volume, checkedProperties(local).volume, fit.linear)
            return delta
        }
        assertEquals(counted(10), counted(1_000))
    }
}
