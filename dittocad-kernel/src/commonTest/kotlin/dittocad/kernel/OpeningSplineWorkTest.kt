package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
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
 * Opening a large file reads and checks each solid, then meshes it. A face on a B-spline is charted from its boundary's
 * parameters, and each point of the boundary was searched for over the whole surface: a fifth of meshing MiniSB's
 * solids (2026-11-23); each point is now looked for beside the one before it along its loop. Reading a solid gauges how
 * far its edges stray from its faces before checking it at that fit, and gauged them face after face on one thread,
 * two-thirds of reading MiniSB; the faces are now handed out side by side for that and for their own checks at once.
 */
class OpeningSplineWorkTest {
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

    /** The surface's points along the straight line in its parameters [from] one corner [to] another, as an edge drawn through them. */
    private fun side(from: Vec2, to: Vec2, start: Vertex, end: Vertex): Edge {
        val points = (0..POINTS).map { hills.point(from + (to - from) * (it.toDouble() / POINTS)) }
        val curveKnots = listOf(0.0) + (0..POINTS).map { it.toDouble() } + POINTS.toDouble()
        return BSplineCurve(1, curveKnots, points).let { Edge(it, it.from, it.to, start, end) }
    }

    /** A face of the hills inside the square of parameters from [LOW] to [HIGH], its sides drawn through [POINTS] points each. */
    private fun square(): Face {
        val corners = listOf(Vec2(LOW, LOW), Vec2(HIGH, LOW), Vec2(HIGH, HIGH), Vec2(LOW, HIGH))
        val vertices = corners.map { Vertex(hills.point(it)) }
        val edges = corners.indices.map { side(corners[it], corners[(it + 1) % 4], vertices[it], vertices[(it + 1) % 4]) }
        return Face(hills, true, listOf(Loop(edges.map { Coedge(it, true) })), FaceName("hills"))
    }

    @Test
    fun aReadSolidsEdgesAreGaugedInTheWorkHandedOutFaceByFace() {
        val body = Body(listOf(square()))
        val start = hills.searches
        var beforeHanded: Long? = null
        val counting = object : Tasks {
            override fun <T> all(work: List<() -> T>): List<T> {
                if (beforeHanded == null) beforeHanded = hills.searches - start
                return work.map { it() }
            }
        }
        BodyCheck.findings(body, counting) { read -> Tolerance(linear = maxOf(Tolerance.DEFAULT.linear, read.fit)) }
        assertEquals(0L, beforeHanded, "searches of the surface made before any work was handed out")
        assertTrue(hills.searches > start, "the edges were not gauged")
    }

    @Test
    fun aSplineFacesChartFindsItsBoundaryWithoutSearchingTheWholeSurfaceForEachPoint() {
        val face = square()
        face.rim
        val before = hills.searches
        val mesh = Tessellator(CHORD).mesh(Body(listOf(face))).orThrow()
        val searched = hills.searches - before
        assertTrue(searched <= MOST_SEARCHES, "$searched searches of the whole surface to chart one loop")
        // Every point of the mesh lies on the surface, within the chord.
        mesh.faces.single().positions.forEach { p ->
            assertTrue(hills.point(hills.parameters(p)).distanceTo(p) <= CHORD, "a point of the mesh off the surface: $p")
        }
    }

    private companion object {
        const val DEGREE = 3
        const val PITCH = 2.0
        const val LOW = 0.2
        const val HIGH = 0.8
        const val POINTS = 60
        const val CHORD = 0.01

        /** The most whole searches charting the face may ask: one for its loop's first point, a few to spare. */
        const val MOST_SEARCHES = 4L
    }
}
