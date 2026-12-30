package dittocad.kernel.check

import dittocad.kernel.Alone
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import java.lang.management.ManagementFactory
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A face's volume, area and moments are summed over many points of its surface, each point's derivatives crossed and
 * weighed, and its edges' points are found on it and on their curves. Every point made a pair, the evaluation's three
 * vectors and five more for the products and the integrals that held them, and every step of a search boxed the ends
 * of its stretch: a collision search's volumes left a fifth of its garbage behind them.
 */
@Alone
class MeasureGarbageJvmTest {
    private fun height(x: Double) = 2.0 + 0.3 * sin(1.7 * x)

    private fun slope(x: Double) = 0.51 * cos(1.7 * x)

    private fun profile(y: Double): List<Vec3> = (0 until PIECES).flatMap { piece ->
        val (from, to) = piece * PIECE to (piece + 1) * PIECE
        listOf(
            Vec3(from, y, height(from)),
            Vec3(from + PIECE / 3, y, height(from) + slope(from) * PIECE / 3),
            Vec3(to - PIECE / 3, y, height(to) - slope(to) * PIECE / 3),
        )
    } + Vec3(WIDTH, y, height(WIDTH))

    private val knots = List(4) { 0.0 } + (1 until PIECES).flatMap { knot -> List(3) { knot.toDouble() } } + List(4) { PIECES.toDouble() }

    private fun face(name: String, surface: Surface, vararg coedges: Coedge) =
        Face(surface, true, listOf(Loop(coedges.toList())), FaceName(name))

    /**
     * A block under a wave along x, its top one B-spline face, with [weights] along the wave where it is rational, and
     * the edges along the wave fitted [loose] above it, as a file fits them.
     */
    private fun blockUnderWave(weights: List<Double>?, loose: Double = 0.0): Body {
        val (near, far) = profile(0.0) to profile(DEPTH)
        val low = listOf(Vec3.ZERO, Vec3(WIDTH, 0.0, 0.0), Vec3(WIDTH, DEPTH, 0.0), Vec3(0.0, DEPTH, 0.0)).map(::Vertex)
        val high = listOf(near.first(), near.last(), far.last(), far.first()).map(::Vertex)
        val line = { from: Vertex, to: Vertex ->
            (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }
        }
        val along = { points: List<Vec3>, from: Vertex, to: Vertex ->
            BSplineCurve(3, knots, points, weights).let { Edge(it, it.from, it.to, from, to) }
        }
        val (lowSouth, lowEast, lowNorth, lowWest) = listOf(
            line(low[0], low[1]),
            line(low[1], low[2]),
            line(low[3], low[2]),
            line(low[0], low[3]),
        )
        val posts = low.zip(high, line)
        val lifted = { points: List<Vec3> -> points.map { it + Vec3(0.0, 0.0, loose) } }
        val (south, north) = along(lifted(near), high[0], high[1]) to along(lifted(far), high[3], high[2])
        val (west, east) = line(high[0], high[3]) to line(high[1], high[2])
        val (on, back) = { edge: Edge -> Coedge(edge, true) } to { edge: Edge -> Coedge(edge, false) }
        val top = BSplineSurface(
            3,
            1,
            knots,
            listOf(0.0, 0.0, 1.0, 1.0),
            near.zip(far) { a, b -> listOf(a, b) },
            weights?.map { listOf(it, it) },
        )
        return Body(
            listOf(
                face("top", top, on(south), on(east), back(north), back(west)),
                face("bottom", Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.X)), on(lowWest), on(lowNorth), back(lowEast), back(lowSouth)),
                face("south", Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), on(lowSouth), on(posts[1]), back(south), back(posts[0])),
                face("east", Plane(Frame(low[1].position, Vec3.Y, Vec3.Z)), on(lowEast), on(posts[2]), back(east), back(posts[1])),
                face("north", Plane(Frame(low[3].position, Vec3.Z, Vec3.X)), back(lowNorth), on(posts[3]), on(north), back(posts[2])),
                face("west", Plane(Frame(Vec3.ZERO, Vec3.Z, Vec3.Y)), back(lowWest), on(posts[0]), on(west), back(posts[3])),
            ),
        )
    }

    /** The bytes measuring [face] leaves behind for each evaluation of its surface, once the machine has settled on its code. */
    private fun leftByEach(face: Face): Long {
        val surface = face.surface as BSplineSurface
        fun forgetSums() = face.edges.forEach { it.readsHeld?.forget() }
        repeat(ROUNDS) {
            forgetSums()
            measureOf(face)
            measureOf(face)
        }
        forgetSums()
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val thread = Thread.currentThread().threadId()
        val evaluations = surface.evaluations
        val bytes = bean.getThreadAllocatedBytes(thread)
        val measured = measureOf(face)
        val after = bean.getThreadAllocatedBytes(thread)
        val points = surface.evaluations - evaluations
        val cached = measureOf(face)
        val retained = bean.getThreadAllocatedBytes(thread) - after
        assertTrue(points > 0, "measuring without the edge sums must evaluate the surface")
        assertTrue(surface.evaluations - evaluations == points, "the second measurement must reuse all edge sums")
        // Reading the sums uses at most one point's allowance per span (4,696 bytes measured for twenty spans).
        assertTrue(retained <= BYTES_EACH * PIECES, "$retained bytes reading the saved edge sums")
        assertTrue(measured == cached)
        return (after - bytes) / points
    }

    @Test
    fun measuringAFaceLeavesLittleBehindEachPointOfIt() {
        val polynomial = blockUnderWave(null).faces.first()
        val rational = blockUnderWave(List(PIECES * 3 + 1) { 1.0 + 0.2 * sin(it * 0.4) }).faces.first()
        val each = listOf(polynomial, rational).map(::leftByEach)
        assertTrue(each.all { it <= BYTES_EACH }, "${each.joinToString(" and ")} bytes left by each evaluation, polynomial and rational")
    }

    @Test
    fun measuringAFaceWithLooseEdgesLeavesLittleBehindEachPointOfIt() {
        val each = leftByEach(blockUnderWave(null, LOOSE).faces.first())
        assertTrue(each <= BYTES_EACH_LOOSE, "$each bytes left by each evaluation, the edges loose")
    }

    private companion object {
        const val WIDTH = 4.0
        const val DEPTH = 3.0
        const val PIECES = 20
        const val PIECE = WIDTH / PIECES
        const val ROUNDS = 200

        /**
         * The most bytes measuring may leave behind for each evaluation: 160 measured each way alone, up to 210 among
         * the other tests, and 382 and 379 before.
         */
        const val BYTES_EACH = 280L

        /** How far above the face a file's edges are fitted. */
        const val LOOSE = 2e-5

        /**
         * The most bytes measuring a face whose edges lie off it may leave behind for each evaluation: 111 measured alone,
         * up to 145 among the other tests, and 162 alone while each piece across the patch at each point of an edge made
         * its list, sums and scratch anew.
         */
        const val BYTES_EACH_LOOSE = 160L
    }
}
