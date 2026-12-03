package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.transformed
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WIDTH = 4.0
private const val DEPTH = 3.0

/** As many cubic pieces along the top, each meeting the next in a knot written three times, as a file writes a thread's flank. */
private const val PIECES = 20
private const val PIECE = WIDTH / PIECES

/** How far the cutter is turned about z, so its sides cross the top's creases askew. */
private const val TURN = 0.35

/** The most the top is asked while one cutter is taken from the block and the block kept within it, a quarter above what it takes. */
private const val CUT_ASKS = 53_000L

/** Vertices' distances off faces worked out to tell where cuts stop, over the eight Booleans: 128 when each was asked anew for each pair of faces. */
private const val VERTEX_OFFS = 96L

private fun height(x: Double) = 2.0 + 0.3 * sin(1.7 * x)

private fun slope(x: Double) = 0.51 * cos(1.7 * x)

/** The control points of the top's profile along x at [y]: each piece a cubic through its ends with the wave's slope there. */
private fun profile(y: Double): List<Vec3> = (0 until PIECES).flatMap { piece ->
    val (from, to) = piece * PIECE to (piece + 1) * PIECE
    listOf(
        Vec3(from, y, height(from)),
        Vec3(from + PIECE / 3, y, height(from) + slope(from) * PIECE / 3),
        Vec3(to - PIECE / 3, y, height(to) - slope(to) * PIECE / 3),
    )
} + Vec3(WIDTH, y, height(WIDTH))

private val KNOTS = List(4) { 0.0 } + (1 until PIECES).flatMap { knot -> List(3) { knot.toDouble() } } + List(4) { PIECES.toDouble() }

private fun face(name: String, surface: Surface, vararg coedges: Coedge) =
    Face(surface, true, listOf(Loop(coedges.toList())), FaceName(name))

/** A block [WIDTH] by [DEPTH] under a wave along x, its top one B-spline face of [PIECES] pieces that only meet smoothly. */
private fun blockUnderWave(): Body {
    val (near, far) = profile(0.0) to profile(DEPTH)
    val low = listOf(Vec3.ZERO, Vec3(WIDTH, 0.0, 0.0), Vec3(WIDTH, DEPTH, 0.0), Vec3(0.0, DEPTH, 0.0)).map(::Vertex)
    val high = listOf(near.first(), near.last(), far.last(), far.first()).map(::Vertex)
    val line = { from: Vertex, to: Vertex ->
        (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }
    }
    val along = { points: List<Vec3>, from: Vertex, to: Vertex ->
        BSplineCurve(3, KNOTS, points).let { Edge(it, it.from, it.to, from, to) }
    }
    val (lowSouth, lowEast, lowNorth, lowWest) = listOf(
        line(low[0], low[1]),
        line(low[1], low[2]),
        line(low[3], low[2]),
        line(low[0], low[3]),
    )
    val posts = low.zip(high, line)
    val (south, north) = along(near, high[0], high[1]) to along(far, high[3], high[2])
    val (west, east) = line(high[0], high[3]) to line(high[1], high[2])
    val (on, back) = { edge: Edge -> Coedge(edge, true) } to { edge: Edge -> Coedge(edge, false) }
    val top = BSplineSurface(3, 1, KNOTS, listOf(0.0, 0.0, 1.0, 1.0), near.zip(far) { a, b -> listOf(a, b) })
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

/**
 * A B-spline face of many pieces that meet in creases too slight to see, as a file writes a thread's flank: a cut
 * across it crosses many creases, each piece's curve ending at its own, and a piece may reach only a corner of where
 * the two faces are sought together.
 */
class CreasedTopTest {
    private fun cutter(at: Vec3) = box(1.0, 0.7, 9.0, at).transformed(Transform.rotation(Vec3.Z, TURN, at))

    /** A corner of the cutter in the middle of a piece, twice where a piece is only clipped, beside a crease and on one. */
    @Test
    fun aTurnedHoleAcrossManyCreasesLeavesWhatItDoesNotHold() {
        val block = blockUnderWave()
        val whole = checkedProperties(block).volume
        val top = checkNotNull(block.faceNamed(FaceName("top"))).surface as BSplineSurface
        val measured = BooleanWork.vertexOffs
        listOf(1.13, 2.21, 1.205, 1.2).forEach { x ->
            val tool = cutter(Vec3(x, 1.0, -0.5))
            val before = top.evaluations
            val (rest, shared) = Booleans.subtract(block, tool).orThrow() to Booleans.intersect(block, tool).orThrow()
            val asked = top.evaluations - before
            assertNear(
                whole,
                checkedProperties(rest).volume + checkedProperties(shared).volume,
                1e-9,
                "the cutter at $x: what is left and what is taken",
            )
            assertTrue(checkedProperties(shared).volume > 1.0, "the cutter at $x takes ${checkedProperties(shared).volume}")
            assertTrue(asked <= CUT_ASKS, "the cutter at $x asks the top $asked times")
        }
        val offs = BooleanWork.vertexOffs - measured
        assertTrue(offs <= VERTEX_OFFS, "$offs distances of vertices off faces, where cuts stop")
    }
}
