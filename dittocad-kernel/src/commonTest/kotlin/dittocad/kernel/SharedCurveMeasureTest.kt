package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.BasisWork
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An edge on a B-spline curve is divided for the check of each face it bounds and again for its mesh, and each division
 * measured the curve anew at the same parameters: its point, its speed and its bend. Opening a file, the faces either
 * side of each such edge and its mesh measured each curve three times over (MiniSB). The curve is now measured once for
 * every division that runs over most of it, to the same bits. The work is counted, whatever else the machine does.
 */
class SharedCurveMeasureTest {
    private val knots = List(DEGREE + 1) { 0.0 } + listOf(0.25, 0.5, 0.75) + List(DEGREE + 1) { 1.0 }
    private val along = knots.size - DEGREE - 1

    /** A sheet of hills, cubic each way. */
    private val hills = BSplineSurface(
        DEGREE,
        DEGREE,
        knots,
        knots,
        List(along) { i -> List(along) { j -> Vec3(i * PITCH, j * PITCH, sin(i * 0.9) * cos(j * 0.7)) } },
    )

    /** The surface's points along the straight line in its parameters [from] one place [to] another, as a cubic through them. */
    private fun side(from: Vec2, to: Vec2, start: Vertex, end: Vertex): Edge {
        val points = (0 until POINTS).map { hills.point(from + (to - from) * (it.toDouble() / (POINTS - 1))) }
        val inner = (1 until POINTS - DEGREE).map { it.toDouble() / (POINTS - DEGREE) }
        val curve = BSplineCurve(DEGREE, List(DEGREE + 1) { 0.0 } + inner + List(DEGREE + 1) { 1.0 }, points)
        return Edge(curve, curve.from, curve.to, start, end)
    }

    @Test
    fun anEdgeBetweenTwoFacesIsMeasuredOnceForBothAndItsMesh() {
        val corners = listOf(Vec2(LOW, LOW), Vec2(MIDDLE, LOW), Vec2(HIGH, LOW), Vec2(HIGH, HIGH), Vec2(MIDDLE, HIGH), Vec2(LOW, HIGH))
        val vertices = corners.map { Vertex(hills.point(it)) }
        val edge = { a: Int, b: Int -> side(corners[a], corners[b], vertices[a], vertices[b]) }
        val shared = edge(1, 4)
        val west =
            Face(hills, true, listOf(Loop(listOf(edge(0, 1), shared, edge(4, 5), edge(5, 0)).map { Coedge(it, true) })), FaceName("west"))
        val eastEdges = listOf(edge(1, 2), edge(2, 3), edge(3, 4))
        val east = Face(
            hills,
            true,
            listOf(Loop(listOf(Coedge(eastEdges[0], true), Coedge(eastEdges[1], true), Coedge(eastEdges[2], true), Coedge(shared, false)))),
            FaceName("east"),
        )
        val curve = shared.curve as BSplineCurve
        // Measured once, as a division of it from one end to the other asks.
        val before = BasisWork.bent
        val count = curve.chords(curve.from, curve.to) { length, _ -> length }
        val once = BasisWork.bent - before
        assertTrue(once > 0L, "the curve was not measured")
        // Both faces' checks and the mesh ask after the very same parameters, both ways along it, and measure nothing more.
        val again = BasisWork.bent
        assertEquals(count, curve.chords(curve.to, curve.from) { length, _ -> length }, "the count the other way along")
        west.rim
        east.rim
        val rims = BasisWork.bent - again
        Tessellator(CHORD).mesh(Body(listOf(west, east))).orThrow()
        val all = BasisWork.bent - again
        // The other edges each run over all of their own curves: each is measured once, the shared one not again.
        val others = 6L * once
        assertTrue(rims <= others, "measured $rims times for the rims of two faces of 7 edges, ${once}x6 at most")
        assertTrue(all <= others + MESH_SPARE * once, "measured $all times for the rims and mesh, ${once}x6 at most and a little")
    }

    private companion object {
        const val DEGREE = 3
        const val PITCH = 2.0
        const val LOW = 0.2
        const val MIDDLE = 0.5
        const val HIGH = 0.8
        const val POINTS = 30
        const val CHORD = 0.01

        /** A mesh divides a stretch that asks for many chords more finely, at parameters measured once each. */
        const val MESH_SPARE = 4L
    }
}
