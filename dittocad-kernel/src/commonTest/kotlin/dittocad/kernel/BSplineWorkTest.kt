package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A cubic's knots over [pieces] pieces of one parameter each, clamped at both ends. */
internal fun cubicKnots(pieces: Int): List<Double> = List(4) { 0.0 } + (1 until pieces).map(Int::toDouble) + List(4) { pieces.toDouble() }

/**
 * A cubic of [pieces] pieces running along x at [z], swaying in y by sums and products of whole numbers alone, so it is
 * the same curve, bit for bit, wherever it is built: a file's long fitted edge.
 */
internal fun longCurve(pieces: Int, z: Double = 0.0): BSplineCurve =
    BSplineCurve(3, cubicKnots(pieces), (0 until pieces + 3).map { i -> Vec3(i * 0.5, 20.0 + (i % 16) * (16 - i % 16) / 64.0, z) })

private const val HEIGHT = 10.0

private fun face(name: String, surface: Surface, vararg coedges: Coedge) =
    Face(surface, true, listOf(Loop(coedges.toList())), FaceName(name))

/**
 * A prism [HEIGHT] tall on the xy plane, between the x axis and [longCurve]: its wall one face on a B-spline surface of
 * one piece up the prism and [pieces] along it, its floor and roof flat faces with the curve for an edge. A file's
 * extruded profile is such a solid.
 */
internal fun longWallPrism(pieces: Int): Body {
    val (low, high) = longCurve(pieces) to longCurve(pieces, HEIGHT)
    val wall = BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), low.knots, listOf(low.points, high.points))
    val corners = listOf(Vec3.ZERO, Vec3(low.points.last().x, 0.0, 0.0), low.points.last(), low.points.first())
    val (lows, highs) = corners.map(::Vertex) to corners.map { Vertex(it + Vec3.Z * HEIGHT) }
    val line = { from: Vertex, to: Vertex ->
        (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }
    }
    val (lowCurve, highCurve) = Edge(low, low.from, low.to, lows[3], lows[2]) to Edge(high, high.from, high.to, highs[3], highs[2])
    val lowLines = listOf(line(lows[0], lows[1]), line(lows[1], lows[2]), line(lows[3], lows[0]))
    val highLines = listOf(line(highs[0], highs[1]), line(highs[1], highs[2]), line(highs[3], highs[0]))
    val posts = lows.zip(highs, line)
    val (on, back) = { edge: Edge -> Coedge(edge, true) } to { edge: Edge -> Coedge(edge, false) }
    return Body(
        listOf(
            face("wall", wall, back(lowCurve), on(posts[3]), on(highCurve), back(posts[2])),
            face("floor", Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.X)), on(lowCurve), back(lowLines[1]), back(lowLines[0]), back(lowLines[2])),
            face(
                "roof",
                Plane(Frame(highs[0].position, Vec3.X, Vec3.Y)),
                on(highLines[0]),
                on(highLines[1]),
                back(highCurve),
                on(highLines[2]),
            ),
            face("south", Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), on(lowLines[0]), on(posts[1]), back(highLines[0]), back(posts[0])),
            face("east", Plane(Frame(corners[1], Vec3.Y, Vec3.Z)), on(lowLines[1]), on(posts[2]), back(highLines[1]), back(posts[1])),
            face("west", Plane(Frame(Vec3.ZERO, Vec3.Z, Vec3.Y)), on(lowLines[2]), on(posts[0]), back(highLines[2]), back(posts[3])),
        ),
    )
}

/**
 * The work asked of a B-spline, counted in evaluations of it: the same number on every machine and every run, where
 * seconds are not. A file's edges and faces run to hundreds of pieces (the wabeco file's, report 335), and what is
 * asked of one must cost a few evaluations however many pieces it has.
 */
class BSplineWorkTest {
    /** The evaluations [work] asks of [curve]. */
    private fun evaluations(curve: BSplineCurve, work: () -> Unit): Long = curve.evaluations.let { before ->
        work()
        curve.evaluations - before
    }

    @Test
    fun aPointOfALongCurveIsFoundInAFewEvaluations() {
        listOf(SHORT, LONG).forEach { pieces ->
            val curve = longCurve(pieces)
            val points = (1 until SEARCHES).map { curve.point(pieces * it / SEARCHES.toDouble()) }
            // The first search spreads the curve's points to start from, four to a piece, once.
            val first = evaluations(curve) { curve.parameter(points.first()) }
            assertTrue(first <= 4L * pieces + 1 + SEARCH, "the first search of $pieces pieces took $first evaluations")
            val most = points.maxOf { p ->
                val found = curve.point(curve.parameter(p))
                assertNear(p, found, 1e-9, "the point found")
                evaluations(curve) { curve.parameter(p) }
            }
            assertTrue(most <= SEARCH, "a point of $pieces pieces took $most evaluations")
        }
    }

    /** A dome of whole numbers, [DOME] pieces each way, that bends about once in eight of its lengths. */
    private fun dome(): BSplineSurface = (0 until DOME + 3).let { along ->
        val net = along.map { i -> along.map { j -> Vec3(i * 2.0, j * 2.0, -((i - 3) * (i - 3) + (j - 3) * (j - 3)) / 4.0) } }
        BSplineSurface(3, 3, cubicKnots(DOME), cubicKnots(DOME), net)
    }

    /**
     * A point off a surface that bends is found in nearly as few evaluations as one on it. Steps that take the surface
     * as flat close on a point off it by the same share each time, the bend times the distance: dozens of evaluations.
     */
    @Test
    fun aPointOffABendingSurfaceIsFoundInAFewEvaluations() {
        val dome = dome()
        val feet = (1 until SEARCHES_ACROSS).flatMap { i ->
            (1 until SEARCHES_ACROSS).map { j ->
                Vec2(i.toDouble(), j.toDouble()) *
                    (DOME.toDouble() / SEARCHES_ACROSS)
            }
        }
        // The first search spreads the surface's points to start from, once.
        dome.parameters(Vec3.ZERO)
        listOf(0.0, OFF, -OFF).forEach { off ->
            val most = feet.maxOf { uv ->
                val foot = dome.point(uv)
                val p = foot + dome.normal(uv) * off
                val before = dome.evaluations
                val found = dome.parameters(p)
                (dome.evaluations - before).also {
                    assertNear(foot, dome.point(found), 1e-9, "the foot of a point $off off the dome at $uv")
                }
            }
            assertTrue(most <= SURFACE_SEARCH, "a point $off off the dome took $most evaluations")
        }
    }

    /**
     * Dividing an edge for its mesh asks after the curve at each of its finer cuts and halfway between them, once: a cut
     * ends one piece and starts the next, and the wider cuts the chords are counted over are among the finer ones.
     */
    @Test
    fun aLongEdgeIsDividedInOneEvaluationToEachCutAndMiddle() {
        // More chords where a piece is longer or bends more, a few to each piece of this curve.
        val chords = { chord: Double, bend: Double -> sqrt(chord * bend * 40.0) }
        listOf(SHORT, LONG).forEach { pieces ->
            val curve = longCurve(pieces)
            val counted = evaluations(curve) { assertTrue(curve.divisions(curve.from, curve.to, chords) > pieces, "chords counted") }
            assertTrue(counted <= COUNTED * pieces + 1, "counting the chords of $pieces pieces took $counted evaluations")
            val divided = evaluations(curve) { assertTrue(curve.division(curve.from, curve.to, chords).size > pieces, "chords made") }
            assertTrue(divided <= DIVIDED * pieces + 1, "dividing $pieces pieces took $divided evaluations")
        }
    }

    /** The evaluations [work] asks of the B-spline curves and of the B-spline surfaces of [body]. */
    private fun evaluations(body: Body, work: () -> Unit): Pair<Long, Long> {
        val curves = body.edges.map { it.curve }.filterIsInstance<BSplineCurve>().distinct()
        val surfaces = body.faces.map { it.surface }.filterIsInstance<BSplineSurface>().distinct()
        val before = curves.sumOf { it.evaluations } to surfaces.sumOf { it.evaluations }
        work()
        return curves.sumOf { it.evaluations } - before.first to surfaces.sumOf { it.evaluations } - before.second
    }

    /** The area between the x axis and [curve], `∫ y dx`: over each piece a polynomial of degree five, which three points integrate exactly. */
    private fun areaUnder(curve: BSplineCurve, pieces: Int): Double = (0 until pieces).sumOf { piece ->
        val middle = piece + 0.5
        listOf(-sqrt(0.6) to 5.0 / 18.0, 0.0 to 8.0 / 18.0, sqrt(0.6) to 5.0 / 18.0).sumOf { (x, w) ->
            (middle + x / 2).let { t -> curve.point(t).y * curve.derivative(t).x * w }
        }
    }

    /**
     * Measuring a solid integrates along each piece of its B-spline edges: with the rule exact for a flat face's
     * polynomial, and on the wall with two rules that agree. Each piece of an edge costs the same few evaluations
     * however many pieces there are, where each was cut in four and every quarter given sixteen points.
     */
    @Test
    fun aSolidWithALongWallIsMeasuredInAFewEvaluationsToEachPiece() {
        val asked = listOf(SHORT, LONG).map { pieces ->
            val body = longWallPrism(pieces)
            val (curves, surfaces) = evaluations(body) {
                val properties = body.properties
                assertNear(areaUnder(longCurve(pieces), pieces) * HEIGHT, properties.volume, 1e-12, "the volume of $pieces pieces")
            }
            assertTrue(curves <= MEASURED_ALONG * pieces, "the edges of $pieces pieces took $curves evaluations")
            assertTrue(surfaces <= MEASURED_ACROSS * pieces, "the wall of $pieces pieces took $surfaces evaluations")
            curves + surfaces
        }
        assertTrue(asked[1] <= asked[0] * (LONG / SHORT + 1), "four times the pieces took ${asked[1]} evaluations after ${asked[0]}")
    }

    /** Checking the same solid, as reading it from a file does, costs each piece a few evaluations too. */
    @Test
    fun aSolidWithALongWallIsCheckedInAFewEvaluationsToEachPiece() {
        listOf(SHORT, LONG).forEach { pieces ->
            val body = longWallPrism(pieces)
            val (curves, surfaces) = evaluations(body) { assertEquals(emptyList(), BodyCheck.findings(body)) }
            assertTrue(curves <= CHECKED_ALONG * pieces, "the edges of $pieces pieces took $curves evaluations")
            assertTrue(surfaces <= CHECKED_ACROSS * pieces, "the wall of $pieces pieces took $surfaces evaluations")
        }
    }

    private companion object {
        const val SHORT = 97
        const val LONG = 388
        const val SEARCHES = 200

        /** As many evaluations as a search takes at most: its steps from the nearest of the spread to the point, and one to weigh what it found. */
        const val SEARCH = 6L

        const val DOME = 4
        const val SEARCHES_ACROSS = 20

        /** How far off the dome a point is searched from, on either side: three eighths of the way to where its normals meet. */
        const val OFF = 3.0

        /**
         * As many evaluations as a search of a surface takes at most: three steps that take it as flat from the nearest
         * of the spread, three that count its bend, and one that moves nothing.
         */
        const val SURFACE_SEARCH = 7L

        /** Evaluations to each piece when its chords are counted: at its four cuts and halfway between them. */
        const val COUNTED = 8L

        /** Evaluations to each piece when it is divided: at its sixteen finer cuts and halfway between them. */
        const val DIVIDED = 32L

        /**
         * Evaluations of the curves to each piece when measuring, at most: one for the point and tangent at each point of
         * the floor's and the roof's 8-point rule and of the wall's 8-point and 16-point, 64 in all, and as much again by
         * half for the pieces where the sway turns and the wall's two rules only agree on each half.
         */
        const val MEASURED_ALONG = 100L

        /** Evaluations of the wall to each piece when measuring, at most: at each point of its edges' rules a search and a rule across. */
        const val MEASURED_ACROSS = 540L

        /** Evaluations of the curves to each piece when checking, at most: a flat face's area by its rule, and the wall's boundary drawn point by point. */
        const val CHECKED_ALONG = 125L

        /** Evaluations of the wall to each piece when checking, at most: a search at each point its boundary is drawn through. */
        const val CHECKED_ACROSS = 28L
    }
}
