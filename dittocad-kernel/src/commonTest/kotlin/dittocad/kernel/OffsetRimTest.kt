package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.holds
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A face moved off a B-spline lies on its offset, and each of the hundreds of points of its rim was searched for over
 * the whole offset, the base's spread and dips each time: a face's move range on a file's solid made a rim anew for
 * every trial move, gigabytes for one pick (cut bench beer bottle "solid 15.face8", 3.9 GB, 1.3 GB once each point was
 * searched for from the one before it). Each point is now looked for beside the one before it along its edge.
 */
class OffsetRimTest {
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

    private val offset = OffsetSurface(hills, LIFT)

    /** The offset's points along the straight line in its parameters [from] one corner [to] another, as an edge drawn through them. */
    private fun side(from: Vec2, to: Vec2, start: Vertex, end: Vertex): Edge {
        val points = (0..POINTS).map { offset.point(from + (to - from) * (it.toDouble() / POINTS)) }
        val curveKnots = listOf(0.0) + (0..POINTS).map { it.toDouble() } + POINTS.toDouble()
        return BSplineCurve(1, curveKnots, points).let { Edge(it, it.from, it.to, start, end) }
    }

    @Test
    fun aFacesRimOnAnOffsetIsFoundWithoutSearchingTheWholeOffsetForEachPoint() {
        val corners = listOf(Vec2(LOW, LOW), Vec2(HIGH, LOW), Vec2(HIGH, HIGH), Vec2(LOW, HIGH))
        val vertices = corners.map { Vertex(offset.point(it)) }
        val edges = corners.indices.map { side(corners[it], corners[(it + 1) % 4], vertices[it], vertices[(it + 1) % 4]) }
        val face = Face(offset, true, listOf(Loop(edges.map { Coedge(it, true) })), FaceName("lifted"))
        val before = hills.searches
        face.rim
        val searched = hills.searches - before
        assertTrue(searched <= MOST_SEARCHES, "$searched searches of the whole base for a rim")
        // Each point of the rim lies where the edge does.
        edges.forEach { edge ->
            (0..POINTS).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / POINTS) }.forEach { p ->
                assertTrue(offset.point(offset.parameters(p)).distanceTo(p) <= 1e-6, "a point of the rim off the offset: $p")
            }
        }
        assertTrue(face.holds(offset.point(Vec2(0.5, 0.5)), Tolerance.DEFAULT), "the face's middle within its rim")
    }

    private companion object {
        const val DEGREE = 3
        const val PITCH = 2.0
        const val LIFT = 0.5
        const val LOW = 0.2
        const val HIGH = 0.8
        const val POINTS = 60

        /** The most whole searches the rim may ask of the base: 1 taken, for its first point; one for every point before. */
        const val MOST_SEARCHES = 4L
    }
}
