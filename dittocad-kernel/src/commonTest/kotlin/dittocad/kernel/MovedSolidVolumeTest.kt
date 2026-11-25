package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WIDTH = 4.0
private const val DEPTH = 3.0
private val BEZIER = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

/** The top's height over x and over y: the top is their sum, a quadratic each way, so its patch carries on past its sides as it is. */
private fun alongX(x: Double) = 0.3 * x + 0.05 * x * x
private fun alongY(y: Double) = 2.0 + 0.2 * y + 0.04 * y * y

/** The exact volume under the top: [DEPTH] times the integral of [alongX] and [WIDTH] times that of [alongY]. */
private const val VOLUME = DEPTH * (0.15 * WIDTH * WIDTH + 0.05 * WIDTH * WIDTH * WIDTH / 3.0) +
    WIDTH * (2.0 * DEPTH + 0.1 * DEPTH * DEPTH + 0.04 * DEPTH * DEPTH * DEPTH / 3.0)

/** The three Bézier control values of the quadratic [f] from [from] to [to]. */
private fun quadratic(f: (Double) -> Double, from: Double, to: Double): List<Double> {
    val (a, b) = f(from) to f(to)
    return listOf(a, 2.0 * f((from + to) / 2.0) - (a + b) / 2.0, b)
}

private fun face(name: String, surface: Surface, vararg coedges: Coedge, sameSense: Boolean = true) =
    Face(surface, sameSense, listOf(Loop(coedges.toList())), FaceName(name))

/**
 * A block [WIDTH] by [DEPTH] on the xy plane under a curved B-spline top whose patch stops [short] of the block's sides
 * on every side, as a file's patch stops a micron or two short of the edges drawn on it: the edges run on where the
 * patch would carry on, past its sides, [lift] above it.
 */
private fun blockUnderAShortPatch(short: Double, lift: Double = 0.0): Body {
    val xs = listOf(short, WIDTH / 2.0, WIDTH - short)
    val ys = listOf(short, DEPTH / 2.0, DEPTH - short)
    val (heightsX, heightsY) = quadratic(::alongX, xs.first(), xs.last()) to quadratic(::alongY, ys.first(), ys.last())
    val top =
        BSplineSurface(2, 2, BEZIER, BEZIER, xs.indices.map { i -> ys.indices.map { j -> Vec3(xs[i], ys[j], heightsX[i] + heightsY[j]) } })
    val corner = { x: Double, y: Double -> Vertex(Vec3(x, y, alongX(x) + alongY(y) + lift)) }
    val low = listOf(Vec3.ZERO, Vec3(WIDTH, 0.0, 0.0), Vec3(WIDTH, DEPTH, 0.0), Vec3(0.0, DEPTH, 0.0)).map(::Vertex)
    val high = listOf(corner(0.0, 0.0), corner(WIDTH, 0.0), corner(WIDTH, DEPTH), corner(0.0, DEPTH))
    val line = { from: Vertex, to: Vertex ->
        (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }
    }
    // The top's edges: each a quadratic from corner to corner along the top as it carries on past the patch.
    val curve = { from: Vertex, to: Vertex, f: (Double) -> Double, a: Double, b: Double, at: (Double, Double) -> Vec3 ->
        val heights = quadratic(f, a, b)
        val points = listOf(a, (a + b) / 2.0, b).mapIndexed { k, w -> at(w, heights[k] + lift) }
        Edge(BSplineCurve(2, BEZIER, points), 0.0, 1.0, from, to)
    }
    val south = curve(high[0], high[1], { alongX(it) + alongY(0.0) }, 0.0, WIDTH) { x, z -> Vec3(x, 0.0, z) }
    val north = curve(high[3], high[2], { alongX(it) + alongY(DEPTH) }, 0.0, WIDTH) { x, z -> Vec3(x, DEPTH, z) }
    val west = curve(high[0], high[3], { alongX(0.0) + alongY(it) }, 0.0, DEPTH) { y, z -> Vec3(0.0, y, z) }
    val east = curve(high[1], high[2], { alongX(WIDTH) + alongY(it) }, 0.0, DEPTH) { y, z -> Vec3(WIDTH, y, z) }
    val (lowSouth, lowEast, lowNorth, lowWest) = listOf(
        line(low[0], low[1]),
        line(low[1], low[2]),
        line(low[3], low[2]),
        line(low[0], low[3]),
    )
    val posts = low.zip(high, line)
    val (on, back) = { edge: Edge -> Coedge(edge, true) } to { edge: Edge -> Coedge(edge, false) }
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
 * A closed solid's volume is the same wherever it stands. An overlap of a thread and a coupler read 59.55 mm³ in place
 * and 59.06 or 59.77 mm³ moved 30 to 50 mm: where an edge ran a micron or two past its B-spline patch's side, the sum
 * across the patch stopped at the side and left the sliver out to the edge out, a gap that moves the volume with the solid.
 */
class MovedSolidVolumeTest {
    @Test
    fun aSolidWhoseEdgesRunPastItsPatchHasTheSameVolumeMoved() {
        val body = blockUnderAShortPatch(SHORT)
        assertNear(VOLUME, MassProperties.of(body).volume, 1e-11, "in place")
        for (shift in SHIFTS) {
            assertNear(
                VOLUME,
                MassProperties.of(body.transformed(Transform.translation(shift))).volume,
                1e-11,
                "moved by $shift",
            )
        }
    }

    /** Edges a few micrometres off the surface as well, at its sides or past them, as a thread's are off its flank. */
    @Test
    fun aSolidWhoseEdgesLieOffItsPatchBesideItsSidesHasTheSameVolumeMoved() {
        for (short in listOf(0.0, SHORT, -SHORT)) {
            for (lift in listOf(LIFT, -LIFT)) {
                val body = blockUnderAShortPatch(short, lift)
                val here = MassProperties.of(body).volume
                for (shift in SHIFTS) {
                    assertNear(
                        here,
                        MassProperties.of(body.transformed(Transform.translation(shift))).volume,
                        1e-11,
                        "$short short, $lift up, moved by $shift",
                    )
                }
            }
        }
    }

    /**
     * The check of a solid an operation made measures it moved too, and finds one whose volume changes with it: here a
     * block without its west wall, whose faces leave that wall's square open, more than its edges stray from them.
     */
    @Test
    fun theCheckFindsASolidWhoseVolumeChangesWhenItIsMoved() {
        val whole = blockUnderAShortPatch(SHORT)
        assertEquals(emptyList(), BodyCheck.findingsSince(whole, emptyList(), Tolerance(linear = 1e-5)).filter { "moved" in it.message })
        val open = Body(whole.faces.filterNot { it.name == FaceName("west") })
        val found = BodyCheck.findingsSince(open, emptyList(), Tolerance(linear = 1e-5)).map { it.message }
        assertTrue(found.any { "the solid's volume changes by" in it && "when it is moved" in it }, "found: $found")
    }

    private companion object {
        /** How far short of the edges the patch stops: the thread's patch stopped 1.7 µm short. */
        const val SHORT = 2e-6
        const val LIFT = 5e-6
        val SHIFTS = listOf(Vec3(30.0, 0.0, 0.0), Vec3(0.0, 40.0, 0.0), Vec3(0.0, 0.0, 50.0), Vec3(-17.0, 23.0, -31.0))
    }
}
