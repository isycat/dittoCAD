package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Solids as a file brings its turned and swept faces: one rational B-spline face round, closed in u, its seam an edge
 * used both ways, between two flat ends. Cut in two by a box, both parts are sound solids that hold what the whole did.
 */
class TubeBooleanTest {
    /** A circle of [radius] about [centre] in the plane of [out] and [up]: one section of a tube. */
    private class Section(val centre: Vec3, val out: Vec3, val up: Vec3, val radius: Double)

    /** Once round a circle of radius one as a rational B-spline: its [points] in the circle's plane, each with its weight. */
    private class Round(val degree: Int, val knots: List<Double>, val points: List<Pair<Double, Double>>, val weights: List<Double>)

    /** The side of a tube through [sections]: once [round] each, a quadratic in four pieces unless said, a cubic from each to the next. */
    private fun sideOf(sections: List<Section>, round: Round = QUARTERS): BSplineSurface {
        val net = round.points.map { (y, z) -> sections.map { it.centre + (it.out * y + it.up * z) * it.radius } }
        return BSplineSurface(
            round.degree,
            3,
            round.knots,
            cubicKnots(sections.size - 3),
            net,
            round.weights.map { w ->
                sections.map { w }
            },
        )
    }

    /** A tube through [sections], its side one face [round] with its seam an edge. */
    private fun tube(sections: List<Section>, round: Round = QUARTERS): Body {
        val side = sideOf(sections, round)
        val (first, last) = sections.first() to sections.last()
        val (foot, head) = Vertex(side.net.first().first()) to Vertex(side.net.first().last())
        val circle = { at: Section, on: Vertex -> Edge(Circle(Frame(at.centre, at.out, at.up), at.radius), 0.0, TWO_PI, on, on) }
        val seam = BSplineCurve(3, side.knotsV, side.net.first()).let { Edge(it, it.from, it.to, foot, head) }
        val (low, high) = circle(first, foot) to circle(last, head)
        val round = listOf(Coedge(low, true), Coedge(seam, true), Coedge(high, false), Coedge(seam, false))
        return Body(
            listOf(
                Face(side, true, listOf(Loop(round)), FaceName("side")),
                Face(Plane(Frame(first.centre, first.up, first.out)), true, listOf(Loop(listOf(Coedge(low, false)))), FaceName("foot")),
                Face(Plane(Frame(last.centre, last.out, last.up)), true, listOf(Loop(listOf(Coedge(high, true)))), FaceName("head")),
            ),
        )
    }

    /** A tube through [sections], its side one face between its two end circles with no edge along it: a band right round its surface. */
    private fun tubeBand(sections: List<Section>): Body {
        val side = sideOf(sections)
        val (first, last) = sections.first() to sections.last()
        val circle = { at: Section, row: Int ->
            Vertex(side.net.first()[row]).let { Edge(Circle(Frame(at.centre, at.out, at.up), at.radius), 0.0, TWO_PI, it, it) }
        }
        val (low, high) = circle(first, 0) to circle(last, sections.lastIndex)
        return Body(
            listOf(
                Face(side, true, listOf(Loop(listOf(Coedge(low, true))), Loop(listOf(Coedge(high, false)))), FaceName("side")),
                Face(Plane(Frame(first.centre, first.up, first.out)), true, listOf(Loop(listOf(Coedge(low, false)))), FaceName("foot")),
                Face(Plane(Frame(last.centre, last.out, last.up)), true, listOf(Loop(listOf(Coedge(high, true)))), FaceName("head")),
            ),
        )
    }

    /**
     * A tube through [sections], its side two faces that meet along the lines a quarter and three quarters of the way
     * round: one lies across the seam of their surface, where its parameters start again, with no edge there.
     */
    private fun tubeInTwo(sections: List<Section>): Body {
        val side = sideOf(sections)
        val (first, last) = sections.first() to sections.last()
        val along = listOf(QUARTER_ROW, 3 * QUARTER_ROW).map { row ->
            BSplineCurve(3, side.knotsV, side.net[row]).let { Edge(it, it.from, it.to, Vertex(it.point(it.from)), Vertex(it.point(it.to))) }
        }
        val half = { at: Section, from: Edge, to: Edge, end: (Edge) -> Vertex ->
            val turned = if (from === along.first()) PI / 2 else 3 * PI / 2
            Edge(Circle(Frame(at.centre, at.out, at.up), at.radius), turned, turned + PI, end(from), end(to))
        }
        val low = listOf(half(first, along[0], along[1], Edge::startVertex), half(first, along[1], along[0], Edge::startVertex))
        val high = listOf(half(last, along[0], along[1], Edge::endVertex), half(last, along[1], along[0], Edge::endVertex))
        val patch = { at: Int ->
            listOf(Coedge(low[at], true), Coedge(along[1 - at], true), Coedge(high[at], false), Coedge(along[at], false))
        }
        return Body(
            listOf(
                Face(side, true, listOf(Loop(patch(0))), FaceName("side away from the seam")),
                Face(side, true, listOf(Loop(patch(1))), FaceName("side across the seam")),
                Face(
                    Plane(Frame(first.centre, first.up, first.out)),
                    true,
                    listOf(
                        Loop(
                            low.reversed().map {
                                Coedge(it, false)
                            },
                        ),
                    ),
                    FaceName("foot"),
                ),
                Face(Plane(Frame(last.centre, last.out, last.up)), true, listOf(Loop(high.map { Coedge(it, true) })), FaceName("head")),
            ),
        )
    }

    /**
     * A tube through [sections] round in two half circles, its side two faces that meet along the surface's seam and
     * along the line half way round: each face is half a turn, with one edge on the seam its surface closes at.
     */
    private fun tubeInHalves(sections: List<Section>, gap: Double = 0.0, apart: Boolean = false): Body {
        val side = sideOf(sections.map { Section(it.centre, it.out, it.up, it.radius + gap) }, HALVES)
        val drawn = sideOf(sections, HALVES)
        val (first, last) = sections.first() to sections.last()
        val along = listOf(0, HALF_ROW).map { row ->
            BSplineCurve(3, drawn.knotsV, drawn.net[row]).let {
                Edge(it, it.from, it.to, Vertex(it.point(it.from)), Vertex(it.point(it.to)))
            }
        }
        val half = { column: Int, at: Int, end: (Edge) -> Vertex ->
            val rows = if (at == 0) 0..HALF_ROW else HALF_ROW..2 * HALF_ROW
            val knots = List(4) { at * 0.5 } + List(4) { (at + 1) * 0.5 }
            val curve = BSplineCurve(3, knots, rows.map { drawn.net[it][column] }, rows.map { HALVES.weights[it] })
            Edge(curve, curve.from, curve.to, end(along[at]), end(along[1 - at]))
        }
        val low = listOf(half(0, 0, Edge::startVertex), half(0, 1, Edge::startVertex))
        val high = (sections.size - 1).let { listOf(half(it, 0, Edge::endVertex), half(it, 1, Edge::endVertex)) }
        val patch = { at: Int ->
            listOf(Coedge(low[at], true), Coedge(along[1 - at], true), Coedge(high[at], false), Coedge(along[at], false))
        }
        // Each half on a surface of its own where they lie [apart]: one cubic across, as the side is in each half.
        val surface = { at: Int ->
            val rows = if (at == 0) 0..HALF_ROW else HALF_ROW..2 * HALF_ROW
            val across = List(4) { 0.0 } + List(4) { 1.0 }
            if (apart) BSplineSurface(3, 3, across, side.knotsV, rows.map { side.net[it] }, rows.map { side.weights!![it] }) else side
        }
        return Body(
            listOf(
                Face(surface(0), true, listOf(Loop(patch(0))), FaceName("first half")),
                Face(surface(1), true, listOf(Loop(patch(1))), FaceName("second half")),
                Face(
                    Plane(Frame(first.centre, first.up, first.out)),
                    true,
                    listOf(
                        Loop(
                            low.reversed().map {
                                Coedge(it, false)
                            },
                        ),
                    ),
                    FaceName("foot"),
                ),
                Face(Plane(Frame(last.centre, last.out, last.up)), true, listOf(Loop(high.map { Coedge(it, true) })), FaceName("head")),
            ),
        )
    }

    @Test
    fun aBarrelInTwoHalvesThatMeetAlongItsSeamIsCutAcross() = tubeInHalves(barrelSections()).let {
        assertCutInTwo(it, halfOver(it, Vec3.X), 3, 3, "a barrel in two halves cut across")
    }

    @Test
    fun aBarrelInTwoHalvesThatMeetAlongItsSeamIsCutAlong() = tubeInHalves(barrelSections()).let {
        assertCutInTwo(it, halfOver(it, Vec3.Y), 4, 4, "a barrel in two halves cut along")
    }

    /**
     * A solid Booleaned with itself is itself, or nothing, met with no surface traced: each pair of its faces is a pair
     * of one solid's own faces, which meet only along their edges. Two halves of a file's side, tangent along their seams,
     * were traced against each other's copies for minutes and then refused (a key ring's two halves, 86 s).
     */
    @Test
    fun aBarrelInTwoHalvesBooleanedWithItselfIsItselfWithNoSurfaceTraced() {
        val barrel = tubeInHalves(barrelSections())
        val whole = sound(barrel, "the barrel")
        val cells = TracingWork.cells
        val (cut, shared, joined) = Triple(
            Booleans.subtract(barrel, barrel),
            Booleans.intersect(barrel, barrel),
            Booleans.union(barrel, barrel),
        )
        assertEquals(0L, TracingWork.cells - cells, "cells traced")
        assertTrue(cut.orThrow().isEmpty, "the barrel less itself is nothing")
        assertNear(whole, sound(shared.orThrow(), "the barrel with itself"), 1e-9, "the barrel with itself")
        assertNear(whole, sound(joined.orThrow(), "the barrel and itself"), 1e-9, "the barrel and itself")
        assertEquals(barrel.faces.size, joined.orThrow().faces.size, "the faces of the barrel and itself")
    }

    /**
     * The barrel with its halves on surfaces of their own, [WRONG_GAP] outside their edges, further than a file may
     * stray ([LOOSEST_FIT]), with itself:
     * no face is the barrel's own by its edges lying on the other's surface, yet each is by its surface and its corners
     * (a file's door stop and cup with themselves were refused, two halves met as surfaces meeting in too intricate a curve).
     */
    @Test
    fun aBarrelWhoseSideLiesOffItsEdgesBooleanedWithItselfIsItself() {
        val barrel = tubeInHalves(barrelSections(), WRONG_GAP, apart = true)
        val whole = MassProperties.of(barrel).volume
        val cells = TracingWork.cells
        val (cut, shared, joined) = Triple(
            Booleans.subtract(barrel, barrel),
            Booleans.intersect(barrel, barrel),
            Booleans.union(barrel, barrel),
        )
        assertEquals(0L, TracingWork.cells - cells, "cells traced")
        assertTrue(cut.orThrow().isEmpty, "the barrel less itself is nothing")
        assertNear(whole, MassProperties.of(shared.orThrow()).volume, 1e-9, "the barrel with itself")
        assertNear(whole, MassProperties.of(joined.orThrow()).volume, 1e-9, "the barrel and itself")
    }

    private fun barrelSections(): List<Section> = (0 until BARREL_SECTIONS).map { j ->
        val t = 2.0 * j / (BARREL_SECTIONS - 1) - 1
        Section(Vec3(BARREL_LENGTH * (t + 1) / 2, 0.0, 0.0), Vec3.Y, Vec3.Z, BARREL_RADIUS - BARREL_WAIST * t * t)
    }

    /** A barrel along x, wider at its middle than at its ends. */
    private fun barrel(): Body = tube(barrelSections())

    /** A spring of two coils about z: its coils pass within a wire's width of each other, as no barrel's sides do. */
    private fun spring(): Body = tube(
        (0..COILS * SECTIONS_A_COIL).map { j ->
            val angle = TWO_PI * j / SECTIONS_A_COIL
            val out = Vec3(cos(angle), sin(angle), 0.0)
            val along = Vec3(-COIL_RADIUS * sin(angle), COIL_RADIUS * cos(angle), PITCH / TWO_PI).normalized()
            Section(out * COIL_RADIUS + Vec3.Z * (PITCH * angle / TWO_PI), out, along cross out, WIRE_RADIUS)
        },
    )

    /** A tube along x through [count] sections whose radii lie on a straight line: a cone's frustum, however many pieces it has along. */
    private fun taper(count: Int): List<Section> = (0 until count).map { j ->
        (j.toDouble() / (count - 1)).let {
            Section(
                Vec3(TAPER_LENGTH * it, 0.0, 0.0),
                Vec3.Y,
                Vec3.Z,
                TAPER_FOOT + (TAPER_HEAD - TAPER_FOOT) * it,
            )
        }
    }

    /**
     * A turned face has a few pieces round and as many along as its profile was fitted with. Its volume is summed along
     * its edges, at each point across the pieces from the face's low side to there: across those round, a few at each
     * point, where across those along each point of the seam took as many as the tube has, and a tube four times as
     * long took sixteen times the work. So for a face that lies across the seam with no edge there too, and for a band
     * right round the tube between two rings, where a turn of the tube is summed once over each piece between them.
     */
    @Test
    fun aLongTubeIsMeasuredAcrossTheFewPiecesRoundIt() {
        val volume = PI * TAPER_LENGTH * (TAPER_FOOT * TAPER_FOOT + TAPER_FOOT * TAPER_HEAD + TAPER_HEAD * TAPER_HEAD) / 3
        listOf<(List<Section>) -> Body>({ tube(it) }, ::tubeInTwo, ::tubeBand).forEach { made ->
            listOf(SHORT_TAPER, LONG_TAPER).forEach { count ->
                val body = made(taper(count))
                val side = body.faces.first().surface as BSplineSurface
                val before = side.evaluations
                assertNear(
                    volume,
                    MassProperties.of(body).volume,
                    1e-9,
                    "the volume of a tube of $count sections in ${body.faces.size} faces",
                )
                val asked = side.evaluations - before
                assertTrue(asked <= MEASURED * count, "a tube of $count sections in ${body.faces.size} faces took $asked evaluations")
            }
        }
    }

    /**
     * A file writes a circle in two pieces too, each half of it a cubic with weights: a quotient of polynomials that
     * the rule exact for a polynomial piece sums a millionth out across. The tube's volume read 26106.609 for 26106.635.
     */
    @Test
    fun aTubeRoundInTwoHalfCirclesIsMeasuredToItsRounding() {
        val volume = PI * TAPER_LENGTH * (TAPER_FOOT * TAPER_FOOT + TAPER_FOOT * TAPER_HEAD + TAPER_HEAD * TAPER_HEAD) / 3
        val slant = sqrt(TAPER_LENGTH * TAPER_LENGTH + (TAPER_FOOT - TAPER_HEAD) * (TAPER_FOOT - TAPER_HEAD))
        val area = PI * ((TAPER_FOOT + TAPER_HEAD) * slant + TAPER_FOOT * TAPER_FOOT + TAPER_HEAD * TAPER_HEAD)
        listOf(SHORT_TAPER, LONG_TAPER).forEach { count ->
            val measured = MassProperties.of(tube(taper(count), HALVES))
            assertNear(volume, measured.volume, 1e-8, "the volume of a tube of $count sections round in two halves")
            assertNear(area, measured.area, 1e-8, "its area")
        }
    }

    /**
     * A tube cut in two is bounded by curves where the cut crosses its side, each traced in hundreds of short pieces,
     * and its volume is summed along them: in a few long stretches, each cut where the curve passes from one piece of
     * the side to the next, and across the side by the rule that is exact where the side is a polynomial that way. A
     * rule at each short piece, and two rules across every piece of a side with weights, were ten times the work.
     */
    @Test
    fun aTubeCutInTwoIsMeasuredInAFewPointsToEachPieceOfItsSideTheCutCrosses() {
        listOf(SHORT_TAPER to CUT_MEASURED, LONG_TAPER to LONG_CUT_MEASURED).forEach { (count, most) ->
            listOf(Vec3.X, Vec3.Y).forEach { axis ->
                val body = tube(taper(count), HALVES)
                val tool = halfOver(body, axis)
                val parts = listOf(Booleans.intersect(body, tool).orThrow(), Booleans.subtract(body, tool).orThrow())
                val side = body.faces.first().surface as BSplineSurface
                val before = side.evaluations
                assertNear(MassProperties.of(body).volume, parts.sumOf { MassProperties.of(it).volume }, 1e-10, "the two parts of the tube")
                val asked = side.evaluations - before
                assertTrue(asked <= most, "measuring a tube of $count sections and its two parts cut along $axis took $asked evaluations")
            }
        }
    }

    /** A box over all of [body] up to [SHARE] of its way along [axis], a millimetre clear of it elsewhere. */
    private fun halfOver(body: Body, axis: Vec3): Body {
        val size = body.bounds.max - body.bounds.min
        val kept = (size dot axis) * SHARE + CLEAR
        val reach = size + Vec3(CLEAR, CLEAR, CLEAR) * 2.0 - axis * ((size dot axis) + 2 * CLEAR - kept)
        return box(reach.x, reach.y, reach.z, body.bounds.min - Vec3(CLEAR, CLEAR, CLEAR), "half")
    }

    /** The volume of [body], a sound solid that meshes. */
    private fun sound(body: Body, what: String): Double {
        assertEquals(emptyList(), BodyCheck.findings(body), "the check of $what")
        Tessellator(CHORD).mesh(body).orThrow()
        return MassProperties.of(body).volume
    }

    /** [body] cut in two by [tool]: the part inside it in [inside] faces, the part outside in [outside], the two holding what it did. */
    private fun assertCutInTwo(body: Body, tool: Body, inside: Int, outside: Int, what: String) {
        val (shared, rest) = Booleans.intersect(body, tool).orThrow() to Booleans.subtract(body, tool).orThrow()
        assertEquals(inside to outside, shared.faces.size to rest.faces.size, "the faces of $what, inside and outside")
        assertNear(sound(body, what), sound(shared, "$what inside") + sound(rest, "$what outside"), 1e-7, "the two parts of $what")
    }

    @Test
    fun aBarrelCutAcrossIsTwoBarrels() = barrel().let { assertCutInTwo(it, halfOver(it, Vec3.X), 3, 3, "a barrel cut across") }

    @Test
    fun aBarrelCutAlongItsLengthIsTwoSoundHalves() = barrel().let { assertCutInTwo(it, halfOver(it, Vec3.Y), 4, 4, "a barrel cut along") }

    /**
     * A file's face on a closed surface need not have an edge along the surface's seam. The curve where a plane meets
     * the surface is found in its pieces round, and the two either side of the seam were parted at no point there:
     * neither had two stops, the face across the seam was not cut, and the barrel came back whole or not at all.
     */
    @Test
    fun aBarrelWithNoEdgeOnItsSeamIsCutAcross() = tubeInTwo(barrelSections()).let {
        assertCutInTwo(it, halfOver(it, Vec3.X), 3, 3, "a barrel in two patches cut across")
    }

    @Test
    fun aBarrelWithNoEdgeOnItsSeamIsCutAlong() = tubeInTwo(barrelSections()).let {
        assertCutInTwo(it, halfOver(it, Vec3.Y), 4, 4, "a barrel in two patches cut along")
    }

    /**
     * A plane across a spring's coils cuts its wire four times. Each curve was followed on past the border of the piece of
     * the face it lay on, where the nearest of the surface jumps from one coil to the next and the curve ends in mid air.
     * And a cut that starts on the seam is a ring round the wire that the line of the seam crosses once.
     */
    @Test
    fun aSpringCutAcrossItsCoilsIsItsLengthsOfWire() = spring().let {
        assertCutInTwo(it, halfOver(it, Vec3.X), 6, 9, "a spring cut across")
    }

    private companion object {
        val QUARTERS = Round(
            2,
            listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0),
            listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0),
            List(9) { if (it % 2 == 0) 1.0 else sqrt(0.5) },
        )
        val HALVES = Round(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 0.5, 0.5, 0.5, 1.0, 1.0, 1.0, 1.0),
            listOf(1.0 to 0.0, 1.0 to 2.0, -1.0 to 2.0, -1.0 to 0.0, -1.0 to -2.0, 1.0 to -2.0, 1.0 to 0.0),
            List(7) { if (it % 3 == 0) 1.0 else 1.0 / 3 },
        )

        /** The row of the side's control points a quarter of the way round, which the side passes through. */
        const val QUARTER_ROW = 2

        /** The row of a side round in two half circles that lies half way round. */
        const val HALF_ROW = 3
        const val BARREL_SECTIONS = 15
        const val BARREL_LENGTH = 55.0
        const val BARREL_RADIUS = 24.6
        const val BARREL_WAIST = 6.0

        /** Twice as far as a file's edges may lie off their faces. */
        const val WRONG_GAP = 2 * LOOSEST_FIT
        const val COILS = 2
        const val SECTIONS_A_COIL = 8
        const val COIL_RADIUS = 10.0
        const val WIRE_RADIUS = 2.0
        const val PITCH = 6.0
        const val TAPER_LENGTH = 90.0
        const val TAPER_FOOT = 12.0
        const val TAPER_HEAD = 7.0
        const val SHORT_TAPER = 20
        const val LONG_TAPER = 80

        /**
         * Evaluations of a tube's side to each of its sections when measuring, at most: at each point of the rules along
         * its seam and its lines a search and two rules across each piece round, and the points its boundary is drawn through.
         */
        const val MEASURED = 3600L

        /** Evaluations of a tube's side when measuring it and the two parts of it cut in two, at most: of 20 sections and of 80. */
        const val CUT_MEASURED = 240_000L
        const val LONG_CUT_MEASURED = 860_000L
        const val SHARE = 0.637
        const val CLEAR = 1.0
        const val CHORD = 0.05
    }
}
