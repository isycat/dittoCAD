package dittocad.kernel

import dittocad.kernel.construct.MeridianSteps
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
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
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MeridianStepsTest {
    private val radius = 4.0
    private val height = 3.0
    private val run = 1.0
    private val portion = PI / 2
    private val picked = FaceName("outside0")

    private inner class Ring(val z: Double, val size: Double) {
        val frame = Frame.WORLD.copy(origin = Vec3.Z * z)
        private val circle = Circle(frame, size)
        val points = List(4) { Vertex(circle.point(it * portion)) }

        fun arc(i: Int) = Coedge(Edge(circle, i * portion, (i + 1) * portion, points[i], points[(i + 1) % points.size]), true)
    }

    private fun strip(a: Ring, b: Ring, surface: Surface, label: String): List<Face> {
        val lines = a.points.zip(b.points) { p, q ->
            val delta = q.position - p.position
            Coedge(Edge(Line(p.position, delta.normalized()), 0.0, delta.length, p, q), true)
        }
        return lines.indices.map { i ->
            val j = (i + 1) % lines.size
            val rim = Loop(listOf(arcs.getValue(a)[i], lines[j], arcs.getValue(b)[i].reversed(), lines[i].reversed()))
            Face(surface, a.z < b.z, listOf(rim), FaceName("$label$i"))
        }
    }

    private val lower = Ring(0.0, radius)
    private val upper = Ring(height, radius)
    private val high = Ring(height + run, radius - run)
    private val low = Ring(-run, radius - run)
    private val arcs = listOf(lower, upper, high, low).associateWith { ring -> ring.points.indices.map(ring::arc) }

    private fun annulus() = Body(
        strip(lower, upper, Cylinder(lower.frame, radius), "outside") +
            strip(upper, high, Cone(upper.frame, radius, -1.0), "top") +
            strip(high, low, Cylinder(high.frame, high.size), "inside") +
            strip(low, lower, Cone(low.frame, low.size, 1.0), "bottom"),
    )

    @Test
    fun bothConesContinueToMeetTheMovedQuarterAndItsReturn() {
        val original = annulus()
        val before = checkedProperties(original).volume
        val step = run / 2
        for (d in listOf(step, -step)) {
            val shifted = Shells.moveFace(original, picked, d).orThrow()
            // The axial length at radius r + x is h - 2x.
            val expected = portion * d * (radius * height + d * (height / 2 - radius - 2 * d / 3))
            assertNear(expected, checkedProperties(shifted).volume - before)
            assertEquals(original.faces.size + 2, shifted.faces.size)
            val bare = Body(shifted.faces.map { Face(it.surface, it.forward, it.loops, it.name) })
            val back = Shells.moveFace(bare, picked, -d).orThrow()
            assertNear(before, checkedProperties(back).volume)
            assertEquals(original.faces.size, back.faces.size)
            sameBoundaries(original, back)
        }
        val solver = MeridianSteps(original, Tolerance.DEFAULT)
        assertNull(solver.moved(picked, height / 2))
        assertNull(solver.moved(picked, -run))
    }

    private fun sameBoundaries(original: Body, back: Body) {
        original.faces.forEach { first ->
            val last = assertNotNull(back.faceCalled(first.name))
            assertEquals(first.surface, last.surface)
            assertEquals(first.edges.size, last.edges.size)
            val intact = first.edges.all { e -> last.edges.any { q -> e.midpoint.distanceTo(q.midpoint) <= Tolerance.DEFAULT.linear } }
            assertTrue(intact)
        }
    }

    @Test
    fun theStepsTouchOnlyTheRing() {
        val ring = annulus()
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(ring.faces + far)
            var seen = 0
            val solver = MeridianSteps(model, Tolerance.DEFAULT) {
                seen++
                model.facesOn(it)
            }
            val moved = assertNotNull(solver.moved(picked, -run / 2))
            assertSame(far.last(), moved.faceCalled(far.last().name))
            return seen
        }
        assertEquals(visits(10), visits(1000))
    }
}
