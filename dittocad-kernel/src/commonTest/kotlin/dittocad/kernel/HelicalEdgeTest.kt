package dittocad.kernel

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val TURNS = 20
private const val PIECES_A_TURN = 8
private const val PIECES = TURNS * PIECES_A_TURN
private const val RADIUS = 5.0
private const val PITCH = 1.5

/** How far about the axis the plane through it is turned, so no knot of the edge lies on it. */
private const val TURNED = 0.3

/** The most the edge is asked for where it crosses the plane, a quarter above what it takes. */
private const val CROSSING_ASKS = 8_000L

/** The most the wall is asked by an edge that runs clear of it, a quarter above what it takes. */
private const val CLEAR_ASKS = 1_020L

/** Where an edge across the flank starts and ends, as shares of [RADIUS] from the axis. */
private const val INNER_END = 0.5
private const val OUTER_END = 0.85

/** The most the flank is asked to box the edges along those curves, a quarter above what it takes. */
private const val BOX_ASKS = 9_800L

/** The most the flank is asked for the curves a plane through the axis cuts it in, a quarter above what it takes. */
private const val FLANK_ASKS = 16_700L

/**
 * A cubic that winds [TURNS] times about the z axis at [radius], its parameter from nothing to one over its whole
 * length as a file writes a thread's edge: its points lie about the axis an eighth of a turn apart, rising with [PITCH].
 */
private fun helicalEdge(radius: Double = RADIUS): BSplineCurve = BSplineCurve(
    3,
    List(4) { 0.0 } + (1 until PIECES).map { it.toDouble() / PIECES } + List(4) { 1.0 },
    (0 until PIECES + 3).map { i ->
        (2 * PI * i / PIECES_A_TURN).let { angle -> Vec3(radius * cos(angle), radius * sin(angle), PITCH * i / PIECES_A_TURN) }
    },
)

/**
 * A file's edge along a thread is one B-spline of hundreds of pieces whose parameter runs from nothing to one, however
 * many times it winds. A plane through the thread's axis crosses it twice a turn, and a cut is closed only when every
 * crossing is found: looked at as often as an arc of that span of parameter, it showed a handful of them.
 */
class HelicalEdgeTest {
    private val out = Vec3(cos(TURNED), sin(TURNED), 0.0)

    /** The plane through the axis, turned [TURNED] about it. */
    private fun cuttingPlane() = Plane(Frame(Vec3.ZERO, Vec3.Z, out))

    /** The narrow box about that plane a cut looks in for the curves across the flank on one side of the axis. */
    private fun besideTheAxis(): Aabb = Vec3(-sin(TURNED), cos(TURNED), 0.0).let { across ->
        Aabb.of(
            listOf(RADIUS / 2 - 0.1, RADIUS + 0.1).flatMap { along ->
                listOf(-0.05, 0.05).flatMap { off -> listOf(-1.0, PITCH * TURNS + 1.5).map { out * along + across * off + Vec3.Z * it } }
            },
        )
    }

    @Test
    fun aPlaneThroughTheAxisCrossesAWindingEdgeTwiceATurn() {
        val edge = helicalEdge()
        val plane = cuttingPlane()
        val before = edge.evaluations
        val met = curveSurfaceContact(edge, edge.from, edge.to, plane, Tolerance.DEFAULT).parameters
        val asked = edge.evaluations - before
        // The edge ends a quarter of a turn past its last whole one, past the plane once more.
        assertEquals(2 * TURNS + 1, met.size, "crossings of $TURNS turns: $met")
        assertEquals(met.sorted(), met, "the crossings in the order the edge runs")
        met.forEach { assertTrue(abs(plane.signedDistance(edge.point(it))) <= 1e-9, "the edge at $it lies on the plane") }
        assertTrue(asked <= CROSSING_ASKS, "the crossings took $asked evaluations of the edge")
    }

    /**
     * The plane cuts a thread's flank once a turn on each side of the axis, and the curves on one side are sought in the
     * narrow box a cut looks for them in. Each is followed when it is first found: every cell it crosses would find it again.
     */
    @Test
    fun aPlaneThroughTheAxisCutsAFlankOnceATurnEachFoundOnce() {
        val (inner, outer) = helicalEdge(RADIUS / 2) to helicalEdge()
        val flank = BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), outer.knots, listOf(inner.points, outer.points))
        val (plane, region) = cuttingPlane() to besideTheAxis()
        // The first search spreads the flank's points to start from and measures how it bends, once.
        intersect(plane, flank, Tolerance.DEFAULT, region)
        val before = flank.evaluations
        val found = assertIs<SurfaceIntersection.Curves>(intersect(plane, flank, Tolerance.DEFAULT, region))
        val asked = flank.evaluations - before
        assertEquals(TURNS + 1, found.curves.size, "curves across the flank on one side of the axis")
        found.curves.forEach { curve ->
            val middle = curve.point((assertIs<IntersectionCurve>(curve).knots.last()) / 2)
            assertTrue(
                abs(plane.signedDistance(middle)) <= 1e-9 && abs(flank.signedDistance(middle)) <= 1e-9,
                "a curve's middle at $middle",
            )
        }
        assertTrue(asked <= FLANK_ASKS, "the curves took $asked evaluations of the flank")
    }

    /**
     * Each curve the plane cuts the flank in runs on a little past the flank's border at both ends, as far as it is
     * followed there, and an edge lies on the stretch between. Out there the curve is no ruling of the flank, and its
     * tangent's share along the axis is next to nothing without being nothing: boxing an edge asks its own stretch only.
     */
    @Test
    fun anEdgeAlongACutOfTheFlankIsBoxedFromItsOwnStretch() {
        val (inner, outer) = helicalEdge(RADIUS / 2) to helicalEdge()
        val flank = BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), outer.knots, listOf(inner.points, outer.points))
        val found = assertIs<SurfaceIntersection.Curves>(intersect(cuttingPlane(), flank, Tolerance.DEFAULT, besideTheAxis()))
        val before = flank.evaluations
        val edges = found.curves.map { curve ->
            val length = assertIs<IntersectionCurve>(curve).knots.last()
            // The flank's rims lie a tenth inside their points' circles, and the curve runs on past both.
            val level = Vec3.Z * curve.point(length / 2).z
            val (from, to) = listOf(INNER_END, OUTER_END).map { curve.parameter(out * (RADIUS * it) + level) }
            Edge(curve, from, to, Vertex(curve.point(from)), Vertex(curve.point(to)))
        }
        edges.map { it.bounds }.forEach { box ->
            // A plane through the axis cuts the flank along one of its straight rulings, which lies level.
            assertTrue(box.size.z <= 1e-12, "the edge's box is ${box.size.z} mm high")
            assertNear((OUTER_END - INNER_END) * RADIUS, box.size.length, 1e-9, "the edge's length, the box's diagonal")
        }
        val asked = flank.evaluations - before
        assertTrue(asked <= BOX_ASKS, "the boxes of ${edges.size} edges took $asked evaluations of the flank")
        // A face is scanned along one direction many times over: an edge asked again where it turns back has the answer.
        edges.forEach { edge -> listOf(Vec3.X, Vec3.Y, Vec3.Z).forEach(edge::extremes) }
        assertEquals(asked, flank.evaluations - before, "evaluations of the flank once the edges are asked again")
    }

    /** An edge is asked how far it lies from a B-spline surface only where it may reach it, as a ray is. */
    @Test
    fun aWindingEdgeClearOfAWallAsksItLittle() {
        val edge = helicalEdge()
        val (low, high) = longCurve(PIECES) to longCurve(PIECES, PITCH * TURNS)
        val wall = BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), low.knots, listOf(low.points, high.points))
        // The first search near each piece spreads that piece's points to start from, once.
        curveSurfaceContact(edge, edge.from, edge.to, wall, Tolerance.DEFAULT)
        val before = wall.evaluations
        val met = curveSurfaceContact(edge, edge.from, edge.to, wall, Tolerance.DEFAULT).parameters
        val asked = wall.evaluations - before
        assertEquals(emptyList(), met, "the edge stays ${20.0 - RADIUS} mm and more from the wall")
        assertTrue(asked <= CLEAR_ASKS, "the edge clear of the wall took $asked evaluations of the wall")
    }
}
