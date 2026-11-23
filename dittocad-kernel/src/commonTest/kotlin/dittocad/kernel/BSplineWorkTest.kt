package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.boundedArea
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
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
import kotlin.math.PI
import kotlin.math.abs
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

    /**
     * An edge's box is asked along three axes, and every scan across a flat face along one more. A piece whose control
     * points only rise along an axis, or only fall, turns nowhere along it and is not evaluated, so a long edge that
     * runs on along x costs its box nothing there; and what was found along an axis is kept for the next that asks.
     */
    @Test
    fun aLongCurveIsSearchedForItsTurnsOnlyInThePiecesThatMayTurn() {
        listOf(SHORT, LONG).forEach { pieces ->
            val curve = longCurve(pieces)
            val running = evaluations(curve) {
                assertEquals(emptyList(), curve.extremes(Vec3.X), "it runs on along x")
                assertEquals(emptyList(), curve.extremes(Vec3.Z), "it is level along z")
            }
            assertEquals(0L, running, "evaluations of $pieces pieces that only run on, or are level")
            lateinit var turns: List<Double>
            val swaying = evaluations(curve) { turns = curve.extremes(Vec3.Y) }
            assertTrue(swaying <= TURNED * pieces, "the turns of $pieces pieces took $swaying evaluations")
            val rises = (0..pieces * FINE).map { curve.derivative(it / FINE.toDouble()).y }
            assertEquals(rises.zipWithNext().count { (a, b) -> (a < 0.0) != (b < 0.0) }, turns.size, "the turns of $pieces pieces")
            turns.forEach { assertTrue(abs(curve.derivative(it).y) <= 1e-9, "the curve still rises ${curve.derivative(it).y} at $it") }
            assertEquals(0L, evaluations(curve) { assertEquals(turns, curve.extremes(Vec3.Y)) }, "evaluations to find them again")
        }
    }

    /** Where a piece that only rises ends at a knot written three times and the next only falls, the curve turns at the knot. */
    @Test
    fun aCurveThatTurnsAtACornerTurnsAtItsKnot() {
        val heights = listOf(0.0, 1.0, 2.0, 3.0, 2.0, 1.0, 0.0)
        val corner =
            BSplineCurve(
                3,
                listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 2.0, 2.0, 2.0, 2.0),
                heights.mapIndexed { i, y ->
                    Vec3(i.toDouble(), y, 0.0)
                },
            )
        val asked = evaluations(corner) {
            assertEquals(listOf(1.0), corner.extremes(Vec3.Y), "where it turns along y")
            assertEquals(emptyList(), corner.extremes(Vec3.X), "where it turns along x")
        }
        assertEquals(0L, asked, "evaluations of two pieces that only rise or fall")
    }

    /**
     * The first search of a long wall starts from the spread of points of the few pieces near the point asked for,
     * however many pieces the wall has: a file's solid asks a few points of each of its walls, and each wall spread
     * all its thousands of points to answer.
     */
    @Test
    fun aPointOfALongWallIsFoundFromThePiecesNearIt() {
        listOf(SHORT, LONG).forEach { pieces ->
            val (low, high) = longCurve(pieces) to longCurve(pieces, HEIGHT)
            val wall = BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), low.knots, listOf(low.points, high.points))
            val uv = Vec2(0.5, pieces / 2 + 0.3)
            val p = wall.point(uv)
            val before = wall.evaluations
            val found = wall.parameters(p)
            val asked = wall.evaluations - before
            assertNear(p, wall.point(found), 1e-9, "the point found")
            assertTrue(asked <= NEAR_PIECES, "the first search of a wall of $pieces pieces took $asked evaluations")
        }
    }

    /**
     * A point off a surface of high degree, written in one piece as a file writes a ring's wall, is found by one search
     * where it comes to rest square off a surface that bends less than the ball about it: no hill beside can hide a
     * nearer point, and none is sought from the piece's other low points and the points round its start, a dozen
     * searches more for each of the hundreds of thousands of cells two such walls are sought to cross in (the cut
     * bench's key ring cut by itself moved a millimetre: 264 s, 116 s without them). A point here took 68 evaluations.
     */
    @Test
    fun aPointOffAGentleSurfaceOfHighDegreeIsFoundByOneSearch() {
        val along = 0..HIGH
        val ends = List(HIGH + 1) { 0.0 } + List(HIGH + 1) { 1.0 }
        val net = along.map { i -> along.map { j -> Vec3(i * 2.0, j * 2.0, -((i - 3) * (i - 3) + (j - 3) * (j - 3)) / 8.0) } }
        val bowl = BSplineSurface(HIGH, HIGH, ends, ends, net)
        val across = (1 until SEARCHES_ACROSS).map { it.toDouble() / SEARCHES_ACROSS }
        val feet = across.flatMap { u -> across.map { v -> Vec2(u, v) } }
        feet.forEach { bowl.parameters(bowl.point(it) + bowl.normal(it) * OFF) }
        val most = feet.maxOf { uv ->
            val foot = bowl.point(uv)
            val before = bowl.evaluations
            val found = bowl.parameters(foot + bowl.normal(uv) * (OFF / 2))
            (bowl.evaluations - before).also { assertNear(foot, bowl.point(found), 1e-9, "the foot of a point off the bowl at $uv") }
        }
        assertTrue(most <= HIGH_SEARCH, "a point off the bowl of degree $HIGH took $most evaluations")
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
        listOf(0.0, OFF, -OFF).forEach { off ->
            // The first search near each piece spreads that piece's points to start from, once.
            feet.forEach { dome.parameters(dome.point(it) + dome.normal(it) * off) }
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
     * A ray is asked where it crosses a B-spline surface over the surface's parameters, in the pieces it comes near: each
     * is asked its middle and corners, fifty of them by a ray that passes the dome, and a crossing is stepped to. Asked
     * how far it lies from the surface at each of the six hundred knots of its eighty millimetres, the ray through the
     * dome took 15,595 evaluations; asked only where it nears the surface, 640.
     */
    @Test
    fun aRayIsAskedItsDistanceFromASurfaceOnlyWhereItNearsIt() {
        val dome = dome()
        val through = Line(Vec3(-1.7, 1.1, RAY / 2), Vec3(0.2, 0.1, -1.0).normalized())
        val beside = Line(Vec3(-1.7, 1.1, RAY / 2), Vec3(1.0, 0.1, -1.0).normalized())
        // The first search near each piece spreads that piece's points to start from, once.
        listOf(through, beside).forEach { curveSurfaceContact(it, 0.0, RAY, dome, Tolerance.DEFAULT) }
        val before = dome.evaluations
        val met = curveSurfaceContact(through, 0.0, RAY, dome, Tolerance.DEFAULT).parameters
        val asked = dome.evaluations - before
        assertEquals(1, met.size, "the ray meets the dome once: $met")
        assertTrue(abs(dome.signedDistance(through.point(met.single()))) <= 1e-9, "where it meets it, it lies on it")
        assertTrue(asked <= RAY_THROUGH, "a ray through the dome took $asked evaluations")
        assertEquals(emptyList(), curveSurfaceContact(beside, 0.0, RAY, dome, Tolerance.DEFAULT).parameters, "a ray past the dome's border")
        val passing = dome.evaluations - before - asked
        assertTrue(passing <= RAY_PAST, "a ray past the dome took $passing evaluations")
    }

    /**
     * Dividing an edge for its mesh asks after the curve at each of its spread of parameters and halfway between them,
     * once, to count its chords. Placing them asks again only where a gap of that spread holds more than one chord, at
     * its finer cuts and halfway between those: an edge of fewer chords than gaps is placed from what counted them.
     */
    @Test
    fun aLongEdgeIsDividedInOneEvaluationToEachCutAndMiddle() {
        // More chords where a piece is longer or bends more: a few to each gap of this curve, then fewer than one.
        val (many, few) = { chord: Double, bend: Double -> sqrt(chord * bend * 40.0) } to
            { chord: Double, bend: Double -> sqrt(chord * bend * 4.0) }
        listOf(SHORT, LONG).forEach { pieces ->
            val curve = longCurve(pieces)
            listOf(many to PLACED, few to 0L).forEach { (chords, placing) ->
                val before = curve.evaluations
                val measured = curve.Chords(curve.from, curve.to, chords)
                val counted = curve.evaluations - before
                assertTrue(measured.count > pieces, "chords counted")
                assertTrue(counted <= COUNTED * pieces + 1, "counting the chords of $pieces pieces took $counted evaluations")
                val placed = evaluations(curve) { assertEquals(measured.count.toInt() + 1, measured.division().size, "chords made") }
                assertTrue(placed <= placing * pieces, "placing the chords of $pieces pieces took $placed evaluations")
            }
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
            val floor = checkNotNull(body.faceNamed(FaceName("floor")))
            assertNear(areaUnder(longCurve(pieces), pieces), floor.boundedArea(), 1e-12, "the floor's area alone, by its own rule")
            assertTrue(curves <= MEASURED_ALONG * pieces, "the edges of $pieces pieces took $curves evaluations")
            assertTrue(surfaces <= MEASURED_ACROSS * pieces, "the wall of $pieces pieces took $surfaces evaluations")
            curves + surfaces
        }
        assertTrue(asked[1] <= asked[0] * (LONG / SHORT + 1), "four times the pieces took ${asked[1]} evaluations after ${asked[0]}")
    }

    /**
     * Measuring the same solid finds the wall's parameters at each point of a rule along its edges from those of the
     * nearest point found before it, not over the wall's whole spread: a rule asks its points in pairs either side of
     * its middle, and the last point lay half a piece away. The whole spread was searched 18,657 times; 5 now.
     */
    @Test
    fun aSolidWithALongWallIsMeasuredSearchingTheWallWholeAFewTimes() {
        val body = longWallPrism(LONG)
        val wall = body.faces.map { it.surface }.filterIsInstance<BSplineSurface>().single()
        val before = wall.searches
        assertNear(areaUnder(longCurve(LONG), LONG) * HEIGHT, body.properties.volume, 1e-12, "the volume")
        val searched = wall.searches - before
        assertTrue(searched <= MEASURE_SEARCHES, "the wall was searched whole $searched times")
    }

    /**
     * Measuring the same solid sums the wall across u at each point of a rule along its edges, sixteen points at one
     * level of v: the net's rows are summed along v at that level twice, not at each of the sixteen. Every evaluation
     * summed them, as the searches and the slopes asked at each point of the edges still do: 161,558 then, 89,966 now.
     */
    @Test
    fun aSolidWithALongWallSumsTheWallsRowsOnceToALevel() {
        val body = longWallPrism(LONG)
        val wall = body.faces.map { it.surface }.filterIsInstance<BSplineSurface>().single()
        val (evaluated, summed) = wall.evaluations to wall.rowsSummed
        assertNear(areaUnder(longCurve(LONG), LONG) * HEIGHT, body.properties.volume, 1e-12, "the volume")
        val (evaluations, rows) = wall.evaluations - evaluated to wall.rowsSummed - summed
        assertTrue(rows <= evaluations * ROWS_SHARE, "the wall's rows were summed $rows times in $evaluations evaluations")
    }

    /** Checking the same solid, as reading it from a file does, costs each piece a few evaluations too. */
    @Test
    fun aSolidWithALongWallIsCheckedInAFewEvaluationsToEachPiece() {
        listOf(SHORT, LONG).forEach { pieces ->
            val body = longWallPrism(pieces)
            val (curves, surfaces) = evaluations(body) { assertEquals(emptyList(), BodyCheck.findings(body)) }
            assertTrue(curves <= CHECKED_ALONG * pieces, "the edges of $pieces pieces took $curves evaluations")
            assertTrue(surfaces <= CHECKED_ACROSS * pieces + SOUGHT_ACROSS, "the wall of $pieces pieces took $surfaces evaluations")
        }
    }

    /**
     * Meshing the same solid costs each piece a few evaluations as well: its edges are measured once for the count of
     * their chords and for their places, and its wall, straight up the prism, at the two ends of each of its lines.
     */
    @Test
    fun aSolidWithALongWallIsMeshedInAFewEvaluationsToEachPiece() {
        listOf(SHORT, LONG).forEach { pieces ->
            val body = longWallPrism(pieces)
            val (curves, surfaces) = evaluations(body) { Tessellator(MESH_CHORD).mesh(body).orThrow() }
            assertTrue(curves <= MESHED_ALONG * pieces, "the edges of $pieces pieces took $curves evaluations")
            assertTrue(surfaces <= MESHED_ACROSS * pieces, "the wall of $pieces pieces took $surfaces evaluations")
        }
    }

    /**
     * A quarter of the wall of [surface], a cylinder or a cone about the z axis, from its circle of [RADIUS] on the xy
     * plane up to a cut [CUT] above it that rises by [slant] along x, where the wall is [top] from the axis: the cut's
     * edge is one rational cubic, as a file writes an arc.
     */
    private fun cutWall(surface: Surface, slant: Double, top: Double): Pair<Face, BSplineCurve> {
        val weight = sqrt(0.5)
        val lifted = { x: Double, y: Double -> Vec3(x, y, CUT + slant * x) }
        val (start, corner, end) = Triple(lifted(top, 0.0), lifted(top, top), lifted(0.0, top))
        val inner = listOf(start + corner * (2 * weight), corner * (2 * weight) + end).map { it / (1 + 2 * weight) }
        val shared = (1 + 2 * weight) / 3
        val cut = BSplineCurve(3, cubicKnots(1), listOf(start, inner[0], inner[1], end), listOf(1.0, shared, shared, 1.0))
        val (high, low) = listOf(start, end).map(::Vertex) to listOf(Vec3(RADIUS, 0.0, 0.0), Vec3(0.0, RADIUS, 0.0)).map(::Vertex)
        val foot = Edge(Circle(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), RADIUS), 0.0, PI / 2, low[0], low[1])
        val posts = low.zip(high) { from, to ->
            (to.position - from.position).let { Edge(Line(from.position, it.normalized()), 0.0, it.length, from, to) }
        }
        val top = Edge(cut, cut.from, cut.to, high[0], high[1])
        return face("wall", surface, Coedge(foot, true), Coedge(posts[1], true), Coedge(top, false), Coedge(posts[0], false)) to cut
    }

    /** The evaluations the area of a cut wall asks of its cut's edge, the area being [area]. */
    private fun measured(wall: Pair<Face, BSplineCurve>, area: Double, what: String): Long {
        wall.first.bounds
        return evaluations(wall.second) { assertNear(area, wall.first.boundedArea(), 1e-9, what) }
    }

    /**
     * A file frames a cylinder wherever the program that wrote it did, half a kilometre down its axis from the face on
     * it in the wabeco file. Measured from a level of its own, a face costs the same wherever its surface is framed:
     * its cut's one piece the two rules, and the two again over each half of so long an arc.
     */
    @Test
    fun aFaceOfACylinderFramedFarOffIsMeasuredAsOneFramedAtItsFoot() {
        listOf(0.0, FAR).forEach { far ->
            val cylinder = Cylinder(Frame(Vec3(0.0, 0.0, -far), Vec3.X, Vec3.Y), RADIUS)
            val asked = measured(cutWall(cylinder, SLANT, RADIUS), RADIUS * (SLANT * RADIUS + CUT * PI / 2), "the wall framed $far off")
            assertTrue(asked <= HALVED_ONCE, "the cut of a wall framed $far off took $asked evaluations")
        }
    }

    /**
     * A cone is measured from its apex, which a face on a cone that barely narrows is far from: what is integrated
     * along its edges is then far larger than the face, and rounded no nearer than its own size. Two rules that agree
     * to that have converged, where the edge was halved to the last, each half for both rules.
     */
    @Test
    fun aFaceFarFromItsConesApexIsMeasuredUntilItsRulesAgreeToTheirRounding() {
        val wide = RADIUS + TAPER * CUT
        val area = PI / 4 * (RADIUS + wide) * CUT * sqrt(1 + TAPER * TAPER)
        val asked = measured(cutWall(Cone(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), RADIUS, TAPER), 0.0, wide), area, "the tapered wall")
        assertTrue(asked <= HALVED_TWICE, "the cut of a tapered wall took $asked evaluations")
    }

    private companion object {
        const val MEASURE_SEARCHES = 8L
        const val ROWS_SHARE = 0.6
        const val SHORT = 97
        const val LONG = 388
        const val SEARCHES = 200

        /** As many evaluations as a search takes at most: its steps from the nearest of the spread to the point, and one to weigh what it found. */
        const val SEARCH = 6L

        /** Evaluations of a wall's first search at most: the spread of twenty points of each of four pieces near, and the search. */
        const val NEAR_PIECES = 90L

        const val DOME = 4

        /** How long a ray is asked where it meets the dome, and the evaluations that takes at most, through it and past it. */
        const val RAY = 80.0
        const val RAY_THROUGH = 170L
        const val RAY_PAST = 330L
        const val SEARCHES_ACROSS = 20

        /** How far off the dome a point is searched from, on either side: three eighths of the way to where its normals meet. */
        const val OFF = 3.0

        /**
         * As many evaluations as a search of a surface takes at most: three steps that take it as flat from the nearest
         * of the spread, three that count its bend, and one that moves nothing.
         */
        const val SURFACE_SEARCH = 7L
        const val HIGH = 6
        const val HIGH_SEARCH = 7L

        /** Evaluations to each piece when its chords are counted: at its four cuts and halfway between them. */
        const val COUNTED = 8L

        /** The tolerance a solid is meshed to. */
        const val MESH_CHORD = 0.02

        /** Evaluations of its two long edges to each piece of a wall when it is meshed: those that count their chords, and their ends. */
        const val MESHED_ALONG = 18L

        /** Evaluations of a wall to each of its pieces when it is meshed. */
        const val MESHED_ACROSS = 24L

        /** Evaluations more to each piece when its chords are placed: at the finer cuts within its four and halfway between them. */
        const val PLACED = 24L

        /**
         * Evaluations of the curves to each piece when measuring, at most: one for the point and tangent at each point of
         * the floor's and the roof's 6-point rule and of the wall's 8-point and 16-point, 60 in all, a few more for the
         * pieces where the sway turns and the wall's two rules only agree on each half, and the points the wall's
         * boundary is drawn through, which checking the solid finds first where it is checked.
         */
        const val MEASURED_ALONG = 82L

        /** Evaluations of the wall to each piece when measuring, at most: at each point of its edges' rules a search and a rule across. */
        const val MEASURED_ACROSS = 540L

        /**
         * Evaluations of the curves to each piece when checking, at most: the floor's and the roof's area by the 4-point
         * rule that is exact for it, and the wall's boundary drawn point by point. Which way the solid faces is asked of
         * a face with straight edges alone.
         */
        const val CHECKED_ALONG = 30L

        /** Evaluations to each piece of a long curve when its turns along its sway are found, at most: few of its pieces turn. */
        const val TURNED = 2L

        /** As many points to a piece as a curve's turns are counted between, to check them. */
        const val FINE = 16

        /** Evaluations of the wall to each piece when checking, at most: a search at each point its boundary is drawn through. */
        const val CHECKED_ACROSS = 15L

        /**
         * Evaluations of the wall where each of its four edges is sought on between the points it is gauged at, for
         * where it strays furthest from it ([dittocad.kernel.topology.furthestOff]), at most: the same few each, 117 in
         * all, however many pieces it has.
         */
        const val SOUGHT_ACROSS = 160L

        const val RADIUS = 2.0

        /** How high a cut wall stands, and how much higher with each unit along x where its cut slants. */
        const val CUT = 3.0
        const val SLANT = 0.25

        /** How far down its axis a cylinder is framed. */
        const val FAR = 500000.0

        /** How much wider a cone grows with each unit along its axis: its apex is half a million units off. */
        const val TAPER = 1.0 / (1 shl 18)

        /**
         * Evaluations of a piece at most where its two rules, of 8 points and of 16, agree on each of its halves, its two
         * ends, and its curve's two ends looked at once against its vertices, for any gap between them to be summed.
         */
        const val HALVED_ONCE = 76L

        /** Evaluations of a piece at most where its two rules agree on each of its quarters, its two ends, and a search for the apex along it. */
        const val HALVED_TWICE = 176L
    }
}
