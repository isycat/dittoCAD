package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A bar of a rectangle twisted a quarter turn along each of two bands, as a file writes a motor's twisted shaft: each
 * side of each band a ruled B-spline between two helices, straight across, the two bands of a side meeting smoothly
 * and the sides of a band meeting at sharp, slanted edges. Where the bands meet, four faces meet at each corner: two
 * bands of a wide side and two of a narrow one. A wide side's band moved bends the band below it at their seam, and
 * each such corner splits in two: the moved band's slanted edge slides along the narrow side, past where its bands
 * meet, and the seam between the wide side's bands, carried, ends on the narrow side's other band (cut bench motor
 * "solid 10709.face30", refused at those corners).
 */
class TwistedBarBandMoveTest {
    @Test
    fun aWideBandMovedOutBendsTheBandBelowAndSplitsTheCornersBetween() = assertMoves(BY)

    @Test
    fun aWideBandMovedInBendsTheBandBelowAndSplitsTheCornersBetween() = assertMoves(-BY)

    /**
     * A move asks for the helix between the moved band and the band it bends at each corner it places at either end and
     * for the edge itself, each try of the move again: each is carried along the band once for each distance tried, a
     * nearest point found on the band at hundreds of points along it (a Voron toolhead's face: most of a refused move).
     */
    @Test
    fun aBandMovedCarriesEachHelixBesideItOnceForEachDistanceTried() {
        val body = bar(TURN)
        val band = body.faces.single { it.name.value == "wide 0 band 0" }
        val (asked, carried) = MoveWork.edgesAsked to MoveWork.edgesCarried
        Shells.moveFace(body, band.name, BY).orThrow()
        val (askedNow, carriedNow) = MoveWork.edgesAsked - asked to MoveWork.edgesCarried - carried
        assertTrue(carriedNow > 0, "the helices carried")
        assertTrue(askedNow >= 2 * carriedNow, "asked $askedNow times, carried $carriedNow")
    }

    @Test
    fun aNarrowBandOfABarTwistedAWholeTurnABandMovedOutBendsTheBandAbove() {
        val body = bar(WHOLE, BANDS + 1)
        val band = body.faces.single { it.name.value == "narrow 0 band 1" }
        val moved = Shells.moveFace(body, band.name, BY).orThrow()
        val findings = BodyCheck.findings(moved)
        assertTrue(findings.isEmpty(), "the bar is sound: $findings")
        // Its offset band, a whole turn of a helicoid, integrates to about 2e-7 of the volume, short of the reflection check.
        val grown = MassProperties.of(moved).volume - checkedProperties(body).volume
        val share = band.area() * BY
        assertTrue(grown >= share * SHARE && grown <= share * MOST, "grew $grown of $share")
    }

    /**
     * A wide band between two others of a bar twisted a whole turn a band, moved in: the bands either side, which meet
     * it smoothly, go with it, and each corner where they meet the narrow side splits. Where the moved bands' seam meets
     * the narrow side's, the four lie within the tolerance of each other a long way off the seam they touch along, and
     * no point there off it is their corner (cut bench motor "solid 10709.face5" moved in).
     */
    @Test
    fun aWideBandBetweenTwoOfABarTwistedAWholeTurnMovedIn() = assertSound(WHOLE, BANDS + 1, "wide 0 band 1", -BY)

    /** The same band moved out. */
    @Test
    fun aWideBandBetweenTwoOfABarTwistedAWholeTurnMovedOut() = assertSound(WHOLE, BANDS + 1, "wide 0 band 1", BY)

    /**
     * The narrow side's top band of a bar twisted a whole turn a band, moved out: its corners on the top slide out along
     * the top's edges with the wide sides, past their ends, where the moved band, curling, also crosses the edges further
     * in; the nearer crossing is the corner (cut bench motor "solid 10709.face29" moved out).
     */
    @Test
    fun theTopNarrowBandOfABarTwistedAWholeTurnMovedOut() = assertSound(-WHOLE, BANDS + 1, "narrow 0 band $BANDS", BY)

    /**
     * The narrow side's bottom band of a bar twisted most of a whole turn a band, in three bands, moved out. A band
     * beside it, carried on past its top, runs on there far slower than below: a point of the curve where it meets a
     * wide side, just under that top, is found on the band under it and not where its carried part begins, so the moved
     * bar's volume is measured.
     */
    @Test
    fun theBottomNarrowBandOfABarTwistedMostOfAWholeTurnMovedOut() = assertSound(TURN_MOST, BANDS + 1, "narrow 0 band 0", BY)

    /** The other narrow side's bottom band of a bar in two bands twisted the other way, moved in. */
    @Test
    fun theBottomNarrowBandOfABarTwistedMostOfAWholeTurnTheOtherWayMovedIn() = assertSound(-TURN_MOST, BANDS, "narrow 1 band 0", -BY)

    /** [band] of the bar twisted [turn] a band, in [bands] bands, moved [by]: the bar is sound and grows by about the band's share. */
    private fun assertSound(turn: Double, bands: Int, band: String, by: Double, looseness: Double = LOOSE) {
        val body = bar(turn, bands)
        val face = body.faces.single { it.name.value == band }
        // Worked on as loosely as a file's solid whose edges lie off its faces is, as the motor's are.
        val loose = Tolerance(looseness)
        val moved = Shells.moveFace(body, face.name, by, loose).orThrow()
        val findings = BodyCheck.findings(moved, loose)
        assertTrue(findings.isEmpty(), "the bar is sound: $findings")
        val grown = MassProperties.of(moved).volume - checkedProperties(body).volume
        val share = face.area() * by
        assertTrue(grown * by > 0.0 && abs(grown) >= abs(share) * SHARE && abs(grown) <= abs(share) * MOST, "grew $grown of $share")
    }

    private fun assertMoves(by: Double) {
        val body = bar(TURN)
        val before = BodyCheck.findings(body)
        assertTrue(before.isEmpty(), "the bar is sound: $before")
        val band = body.faces.single { it.name.value == "wide 0 band 1" }
        val moved = Shells.moveFace(body, band.name, by).orThrow()
        val findings = BodyCheck.findings(moved)
        assertTrue(findings.isEmpty(), "moved $by, the bar is sound: $findings")
        // The band goes all the way and the band below it part of the way: the volume grows by about the band's share.
        val grown = checkedProperties(moved).volume - checkedProperties(body).volume
        val share = band.area() * by
        assertTrue(
            grown * by > 0.0 && abs(grown) >= abs(share) * SHARE && abs(grown) <= abs(share) * MOST,
            "moved $by, grew $grown of $share",
        )
        // Each corner where the bands met has split in two: the moved band now meets the narrow side's lower band.
        val named = moved.faces.associateBy { it.name.value }
        val movedBand = named.getValue("wide 0 band 1")
        listOf(0, 1).forEach { narrow ->
            val lower = named.getValue("narrow $narrow band 0")
            val upper = named.getValue("narrow $narrow band 1")
            val below = named.getValue("wide 0 band 0")
            val split = movedBand.edges.any { it in lower.edges } || below.edges.any { it in upper.edges }
            assertTrue(split, "moved $by, the corner on narrow side $narrow has split")
        }
    }

    /** [this] face's area, summed over a grid of its surface's parameters within its rulings and helices. */
    private fun Face.area(): Double {
        val surface = surface as BSplineSurface
        val (u, v) = surface.spanU to surface.spanV
        val steps = AREA_STEPS
        return (0 until steps).sumOf { i ->
            (0 until steps).sumOf { j ->
                val a = surface.point(dittocad.kernel.math.Vec2(u.at(i, steps), v.at(j, steps)))
                val b = surface.point(dittocad.kernel.math.Vec2(u.at(i + 1, steps), v.at(j, steps)))
                val c = surface.point(dittocad.kernel.math.Vec2(u.at(i, steps), v.at(j + 1, steps)))
                val d = surface.point(dittocad.kernel.math.Vec2(u.at(i + 1, steps), v.at(j + 1, steps)))
                (((b - a) cross (c - a)).length + ((b - d) cross (c - d)).length) / 2
            }
        }
    }

    private fun ClosedFloatingPointRange<Double>.at(i: Int, of: Int): Double = start + (endInclusive - start) * i / of

    /**
     * The bar: a rectangle [WIDE] by [NARROW] about the z axis, turned [turn] for each [BAND] up, in two bands, its
     * floor at z 0 and its top at two bands up. Its corners go round the axis on helices.
     */
    private fun bar(turn: Double, bands: Int = BANDS): Body {
        val corners =
            listOf(
                Vec3(WIDE / 2, NARROW / 2, 0.0),
                Vec3(-WIDE / 2, NARROW / 2, 0.0),
                Vec3(-WIDE / 2, -NARROW / 2, 0.0),
                Vec3(WIDE / 2, -NARROW / 2, 0.0),
            )
        val levels = (0..bands).map { level -> corners.map { Vertex(turned(it, level * BAND, turn)) } }
        // Each corner's helix up each band.
        val rails = (0 until bands).map { band -> corners.map { helix(it, band * BAND, turn) } }
        val railEdges = (0 until bands).map { band ->
            corners.indices.map { k ->
                rails[band][k].let { Edge(it, it.knots.first(), it.knots.last(), levels[band][k], levels[band + 1][k]) }
            }
        }
        // The straight rungs between corners at each level, along the rectangle's sides.
        val rungs = (0..bands).map { level ->
            corners.indices.map { k ->
                val (from, to) = levels[level][k] to levels[level][(k + 1) % corners.size]
                Edge(BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(from.position, to.position)), 0.0, 1.0, from, to)
            }
        }
        val sides = (0 until bands).flatMap { band ->
            corners.indices.map { k ->
                val next = (k + 1) % corners.size
                val (one, other) = rails[band][k] to rails[band][next]
                val surface = BSplineSurface(1, 3, listOf(0.0, 0.0, 1.0, 1.0), one.knots, listOf(one.points, other.points))
                val name = if (k % 2 == 0) "wide ${k / 2} band $band" else "narrow ${k / 2} band $band"
                faceOf(name, surface, listOf(rungs[band][k], railEdges[band][next], rungs[band + 1][k], railEdges[band][k]))
            }
        }
        val floor = faceOf("floor", Plane(Frame.WORLD), rungs.first())
        val top = faceOf("top", Plane(Frame(Vec3(0.0, 0.0, bands * BAND), Vec3.X, Vec3.Y)), rungs.last())
        return Body(sides + floor + top)
    }

    /** [corner], at z 0, turned and raised as the bar is at height [z]. */
    private fun turned(corner: Vec3, z: Double, turn: Double): Vec3 {
        val angle = turn * z / BAND
        return Vec3(corner.x * cos(angle) - corner.y * sin(angle), corner.x * sin(angle) + corner.y * cos(angle), z)
    }

    /** The helix [corner] goes up from [from] to a band higher, as cubic pieces through its points with its slope there, over its height. */
    private fun helix(corner: Vec3, from: Double, turn: Double): BSplineCurve {
        val radius = sqrt(corner.x * corner.x + corner.y * corner.y)
        val phase = atan2(corner.y, corner.x)
        val point = { z: Double -> (phase + turn * z / BAND).let { a -> Vec3(radius * cos(a), radius * sin(a), z) } }
        val slope = { z: Double ->
            (phase + turn * z / BAND).let { a -> Vec3(-radius * sin(a) * turn / BAND, radius * cos(a) * turn / BAND, 1.0) }
        }
        val cuts = (0..PIECES).map { from + BAND * it / PIECES }
        val points = listOf(point(cuts.first())) + cuts.zipWithNext().flatMap { (a, b) ->
            val third = (b - a) / 3
            listOf(point(a) + slope(a) * third, point(b) - slope(b) * third, point(b))
        }
        val inner = cuts.drop(1).dropLast(1).flatMap { listOf(it, it, it) }
        return BSplineCurve(3, List(4) { cuts.first() } + inner + List(4) { cuts.last() }, points)
    }

    /** A face of the bar, outward from its axis, its loop round [edges] in turn, run the way round its outward normal. */
    private fun faceOf(name: String, surface: Surface, edges: List<Edge>): Face {
        val chained = generateSequence(Coedge(edges.first(), true) to edges.drop(1)) { (last, left) ->
            left.firstOrNull { it.startVertex === last.endVertex || it.endVertex === last.endVertex }
                ?.let { next -> Coedge(next, next.startVertex === last.endVertex) to left.filter { it !== next } }
        }.map { it.first }.toList()
        assertTrue(chained.size == edges.size && chained.last().endVertex === chained.first().startVertex, "face $name's loop closes")
        val on = edges.first().curve.point((edges.first().start + edges.first().end) / 2)
        val natural = surface.normal(surface.parameters(on))
        val outward = when (name) {
            "floor" -> Vec3(0.0, 0.0, -1.0)
            "top" -> Vec3.Z
            else -> Vec3(on.x, on.y, 0.0)
        }
        val forward = (natural dot outward) > 0.0
        val out = if (forward) natural else natural * -1.0
        // The loop runs round the outward normal: at a corner, the way in and the way out turn about it.
        val (first, second) = chained[0] to chained[1]
        val incoming = first.edge.curve.derivative(first.endParameter) * (if (first.forward) 1.0 else -1.0)
        val outgoing = second.edge.curve.derivative(second.startParameter) * (if (second.forward) 1.0 else -1.0)
        val loop = Loop(chained).let { if (((incoming cross outgoing) dot out) > 0.0) it else it.reversed() }
        return Face(surface, forward, listOf(loop), FaceName(name))
    }

    private companion object {
        const val WIDE = 6.5
        const val NARROW = 3.0
        const val BAND = 4.0
        const val BANDS = 2
        const val TURN = PI / 2

        /** A whole turn a band, as the motor's shaft is twisted: its sides' normals lean far over at its edges. */
        const val WHOLE = 2 * PI

        /** Most of a whole turn a band. */
        const val TURN_MOST = 0.9 * WHOLE
        const val PIECES = 16
        const val BY = 0.05

        /** A resolution as coarse as a file's solid is worked on at: the motor's is 1.2e-4. */
        const val LOOSE = 2.5e-4
        const val AREA_STEPS = 40

        /** The least share of the band's own area times the move the volume grows by. */
        const val SHARE = 0.9

        /** The most, the band below bent with it as well. */
        const val MOST = 2.0
    }
}
