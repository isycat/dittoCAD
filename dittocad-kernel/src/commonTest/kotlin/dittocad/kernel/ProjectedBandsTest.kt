package dittocad.kernel

import dittocad.kernel.construct.ProjectedBands
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ProjectedBandsTest {
    private val radius = 4.0
    private val tube = 1.0
    private val quarter = PI / 2
    private val picked = FaceName("turn0")

    private inner class Ring(z: Double, size: Double) {
        val frame = Frame.WORLD.copy(origin = Vec3.Z * z)
        private val circle = Circle(frame, size)
        val points = List(4) { Vertex(circle.point(angle(it))) }
        val arcs = points.indices.map { i ->
            Coedge(Edge(circle, angle(i), angle(i + 1), points[i], points[(i + 1) % points.size]), true)
        }

        private fun angle(i: Int) = quarter * (i + 0.5)
    }

    private fun join(a: Vertex, b: Vertex, surface: Surface): Coedge {
        val d = b.position - a.position
        if (surface !is Torus) return Coedge(Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b), true)
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val control = listOf(a.position, a.position + Vec3.Z * tube, b.position)
        val curve = BSplineCurve(2, knots, control, listOf(1.0, sqrt(0.5), 1.0))
        return Coedge(Edge(curve, 0.0, 1.0, a, b), true)
    }

    private fun strip(a: Ring, b: Ring, surface: Surface, forward: Boolean, label: String): List<Face> {
        val sides = a.points.zip(b.points) { p, q -> join(p, q, surface) }
        return sides.indices.map { i ->
            val j = (i + 1) % sides.size
            val rim = Loop(listOf(a.arcs[i], sides[j], b.arcs[i].reversed(), sides[i].reversed()))
            Face(surface, forward, listOf(rim), FaceName("$label$i"))
        }
    }

    private fun annulus(): Body {
        val base = Ring(-tube, radius + tube)
        val lower = Ring(0.0, radius + tube)
        val upper = Ring(tube, radius)
        val high = Ring(tube, radius - tube)
        val low = Ring(-tube, radius - tube)
        return Body(
            strip(base, lower, Cylinder(base.frame, radius + tube), true, "outside") +
                strip(lower, upper, Torus(lower.frame, radius, tube), true, "turn") +
                strip(upper, high, Plane(upper.frame), true, "top") +
                strip(high, low, Cylinder(high.frame, radius - tube), false, "inside") +
                strip(low, base, Plane(base.frame), false, "bottom"),
        )
    }

    @Test
    fun aTrimmedRoundExpandsToItsParallelAndReturnsWithItsOriginalEdges() {
        val body = annulus()
        val part = assertNotNull(body.faceCalled(picked))
        val before = checkedProperties(body).volume
        val d = tube / 2
        val shifted = Shells.moveFace(body, picked, d).orThrow()
        val area = quarter * d * (tube + d / 2)
        val moment = d * (tube * tube + d * tube + d * d / 3)
        val expected = quarter * (radius * area + moment)
        assertNear(expected, checkedProperties(shifted).volume - before)
        assertEquals(body.faces.size + part.edges.size, shifted.faces.size)
        val bare = Body(shifted.faces.map { Face(it.surface, it.forward, it.loops, it.name) })
        val back = Shells.moveFace(bare, picked, -d).orThrow()
        assertNear(before, checkedProperties(back).volume)
        assertEquals(body.faces.size, back.faces.size)
        assertTrue(assertNotNull(back.faceCalled(picked)).edges.all { it in part.edges })
        assertNull(ProjectedBands(body, part, Tolerance.DEFAULT).moved(-tube))
    }

    @Test
    fun theStepsTouchOnlyTheRing() {
        val ring = annulus()
        val part = assertNotNull(ring.faceCalled(picked))
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(ring.faces + far)
            var seen = 0
            val solver = ProjectedBands(model, part, Tolerance.DEFAULT) {
                seen++
                model.facesOn(it)
            }
            val moved = assertNotNull(solver.moved(tube / 2))
            assertSame(far.last(), moved.faceCalled(far.last().name))
            return seen
        }
        assertEquals(part.edges.size, visits(10))
        assertEquals(part.edges.size, visits(1000))
    }
}
