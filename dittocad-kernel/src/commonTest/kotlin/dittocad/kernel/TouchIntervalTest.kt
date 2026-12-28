package dittocad.kernel

import dittocad.kernel.construct.passedOn
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TouchIntervalTest {
    private val first = Cylinder(Frame(Vec3(4.0, 0.0, 0.0), Vec3.X, Vec3.Z), 2.0)
    private val second = Cylinder(Frame.WORLD, 6.0)
    private val fit = Tolerance.DEFAULT
    private val joint = Vec3(6.0, 0.0, 0.0)

    private fun loops(a: Cylinder, b: Cylinder) =
        assertIs<SurfaceIntersection.Curves>(intersect(a, b, fit)).curves.map { assertIs<TouchingBranch>(it) }

    private fun half(loop: TouchingBranch): Edge {
        val at = loop.span / 2
        return Edge(loop, at, loop.span, Vertex(loop.point(at)), Vertex(joint))
    }

    @Test
    fun aTrimEndingAtTheJoinKeepsItsDirectionInEitherSurfaceOrder() {
        for (pair in listOf(first to second, second to first)) {
            val curves = loops(pair.first, pair.second)
            assertEquals(2, curves.size)
            for (loop in curves) {
                val edge = half(loop)
                val p = loop.point(loop.span * 0.75)
                assertNear(joint, loop.point(loop.span))
                assertEquals(false, passedOn(edge, loop, true, p to joint, fit))
                assertEquals(false, passedOn(edge, loop, false, joint to p, fit))
                assertEquals(false, passedOn(edge, loop, true, joint to p, fit))
                assertEquals(false, passedOn(edge, loop, false, p to joint, fit))
            }
        }
    }

    @Test
    fun twoInteriorCornersStillCannotPassOneAnother() {
        val loop = loops(first, second).first()
        val edge = half(loop)
        val a = loop.point(loop.span * 0.625)
        val b = loop.point(loop.span * 0.875)
        assertEquals(true, passedOn(edge, loop, true, b to a, fit))
        assertEquals(true, passedOn(edge, loop, false, a to b, fit))
        assertEquals(true, passedOn(edge, loop, true, a to a, fit))
    }

    @Test
    fun onlyThePickedBranchIsProjectedOnto() {
        val loop = loops(first, second).first()
        val p = loop.point(loop.span * 0.75)
        fun checks(count: Int): Long {
            val target = half(loop.transformed(Transform.IDENTITY))
            val edges = List(count) { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2.0), "box$it").edges.first() } + target
            val picked = edges.last()
            val before = TraceWork.chordsRead
            assertEquals(false, passedOn(picked, picked.curve, true, p to picked.endVertex.position, fit))
            return TraceWork.chordsRead - before
        }
        val small = checks(10)
        assertTrue(small > 0)
        assertEquals(small, checks(1000))
    }
}
