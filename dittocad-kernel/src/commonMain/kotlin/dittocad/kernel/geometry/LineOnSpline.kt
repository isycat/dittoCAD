package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs

/**
 * Where [line] crosses a B-spline [surface] between [start] and [end], found over the surface's own parameters: of the
 * pieces the line comes near, a patch is halved until it is nearly flat and the line passes well across it, and the one
 * crossing it may hold is stepped to over its parameters, each step an evaluation of the surface. A ray cast through a
 * thread's flank asked its distance from the flank every eighth of a millimetre along, each a search for the nearest
 * point. Null where the line runs along a patch too nearly to tell a crossing from a touch, or a step does not settle:
 * there the distance along the line is searched as along any curve.
 */
internal fun lineSplineRoots(line: Line, start: Double, end: Double, surface: BSplineSurface, tolerance: Tolerance): List<Double>? =
    lineRoots(line, start, end, surface, tolerance)

/**
 * Where [line] crosses an [offset] wall between [start] and [end], found over its base's parameters as on a B-spline
 * ([lineSplineRoots]): each patch of the wall lies within its base patch's reach of the middle, and the base's normals'
 * turn over it times the wall's distance. A plane face's edges and the rays cast to tell inside from outside asked a
 * cup's walls their distance place after place along each line, each a search of the whole base for its nearest.
 */
internal fun lineOffsetRoots(line: Line, start: Double, end: Double, offset: OffsetSurface, tolerance: Tolerance): List<Double>? =
    lineRoots(line, start, end, offset, tolerance)

/** Where [line] crosses [surface], a B-spline or a wall set off from one, between [start] and [end], over the B-spline's parameters. */
private fun lineRoots(line: Line, start: Double, end: Double, surface: Surface, tolerance: Tolerance): List<Double>? {
    val base = (surface as? OffsetSurface)?.base ?: surface as BSplineSurface
    val speed = line.direction.length
    val search = LineOnSpline(line.point(start), line.direction / speed, (end - start) * speed, surface, base, tolerance.linear * FINE)
    val apartFromBase = (surface as? OffsetSurface)?.distance?.let(::abs) ?: 0.0
    val pieces = base.piecesMet(search.origin, search.along, search.length, tolerance.linear + apartFromBase)
    val found = pieces.flatMap { (low, high) -> search.piece(low, high) ?: return null }.sorted()
    val apart = found.filterIndexed { index, at -> index == 0 || at - found[index - 1] > tolerance.linear }
    return apart.map { start + it / speed }
}

/** The share of the tolerance a patch is halved down to: one still not flat there lies about a point the surface closes to. */
private const val FINE = 1e-3

/**
 * The search of one segment, from [origin] [along] a unit way for [length], against [surface], [base] or a wall set off
 * from it, in patches of the base's parameters no smaller than [least]: crossings are distances along it.
 */
private class LineOnSpline(
    val origin: Vec3,
    val along: Vec3,
    val length: Double,
    private val surface: Surface,
    private val base: BSplineSurface,
    private val least: Double,
) {
    /** How far the wall lies off its base: nothing for the base itself. */
    private val apart = (surface as? OffsetSurface)?.distance?.let(::abs) ?: 0.0

    private val across = along.anyPerpendicular().normalized()
    private val aside = along cross across
    private var asked = 0
    private val knownBounds = patchBounds.get()

    private data class Ball(val surface: Any, val centre: Vec3, val reach: Double)

    private fun bend(centre: Vec3, reach: Double): Double {
        val bends = base.bends
        val ball = Ball(bends.identity, centre, reach)
        return knownBounds[ball] ?: bends.bound(centre, reach).also { knownBounds[ball] = it }
    }

    /** A patch of parameters from [low] to [high], with the base's points at its corners: at both least, most u, most v, both most. */
    private class Patch(val low: Vec2, val high: Vec2, val corners: List<Vec3>)

    /** The crossings in the piece of parameters from [low] to [high]; null where they cannot be told. */
    fun piece(low: Vec2, high: Vec2): List<Double>? {
        stillWanted()
        return patch(Patch(low, high, listOf(low, Vec2(high.x, low.y), Vec2(low.x, high.y), high).map(base::point)))
    }

    /** A curvature bound proven over a ball of [radius] around [centre] that child patches inside it can reuse. */
    private class InheritedBend(val centre: Vec3, val radius: Double, val bend: Double)

    private fun patch(patch: Patch, inherited: InheritedBend? = null): List<Double>? {
        val middle = (patch.low + patch.high) * HALF
        val baseCentre = base.point(middle)
        val reach = patch.corners.maxOf { it.distanceTo(baseCentre) }
        val centre = if (apart == 0.0) baseCentre else baseCentre + base.normal(middle) * (surface as OffsetSurface).distance
        val clear = centre.distanceTo(origin + along * ((centre - origin) dot along).coerceIn(0.0, length))
        val (bend, radius, nextInherited) = bounded(baseCentre, reach, clear, inherited)
        asked += 1
        return when {
            clear > radius -> emptyList()
            bend * radius <= FLAT && abs(surface.normal(middle) dot along) > PI * bend * radius + ACROSS ->
                crossing(middle, patch.low, patch.high)
            asked > MOST || reach <= least -> null
            else -> halves(patch).takeIf { parted -> parted.none { it.low == patch.low && it.high == patch.high } }
                ?.flatMap { patch(it, nextInherited) ?: return null }
        }
    }

    /**
     * The bend of [surface] about the patch and how far from its middle the patch, whose base's corners lie [reach] from the
     * base's middle, [baseCentre], may reach: the base's reach carried out by its bend where that is small, else twice it; on a wall
     * set off from the base, more by the wall's distance times how far the base's normal may turn over that, and the
     * wall's bend the base's over one less the distance times it, nothing bounding it where that comes to nothing. Not
     * asked where the line passes [clear] of it further than that, or where an [inherited] ball bound already settles
     * or tightly bounds this child ball.
     */
    private fun bounded(baseCentre: Vec3, reach: Double, clear: Double, inherited: InheritedBend?): Triple<Double, Double, InheritedBend?> {
        if (clear > reach * FAR + apart * 2) return Triple(Double.POSITIVE_INFINITY, reach * FAR + apart * 2, inherited)
        val covering = inherited?.takeIf { baseCentre.distanceTo(it.centre) + reach <= it.radius }
        if (covering != null) {
            val (wall, radius) = wallBounds(covering.bend, reach)
            if (clear > radius || (wall.isFinite() && covering.bend * reach <= TRUSTED)) {
                return Triple(wall, radius, covering)
            }
        }
        val measured = bend(baseCentre, reach)
        val baseBend = if (covering != null) minOf(covering.bend, measured) else measured
        val keep = if (baseBend.isFinite()) InheritedBend(baseCentre, reach, baseBend) else covering
        val (wall, radius) = wallBounds(baseBend, reach)
        return Triple(wall, radius, keep)
    }

    private fun wallBounds(baseBend: Double, reach: Double): Pair<Double, Double> {
        val baseRadius = if (baseBend * reach <= TRUSTED) reach * (1.0 + baseBend * reach) else reach * FAR
        if (apart == 0.0) return baseBend to baseRadius
        val wall = (1.0 - apart * baseBend).let { if (it > 0.0) baseBend / it else Double.POSITIVE_INFINITY }
        return wall to baseRadius + apart * minOf(2.0, baseBend * baseRadius)
    }

    /**
     * The patch in two, across the way it is longer: itself where its parameters that way are too near to part. A patch
     * that runs once round a closed surface has its corners together that way, and is no shorter for it: there it is as
     * long as its sides' middles lie from their ends. It was parted the other way alone until its parameters gave out,
     * and every line near a turned surface a file wrote as one piece was searched by its distance instead (cut bench
     * key ring, 245 lines to a pocket cut).
     */
    private fun halves(patch: Patch): List<Patch> {
        val (low, high) = patch.low to patch.high
        val middle = (low + high) * HALF
        val (c00, c10, c01, c11) = patch.corners
        val round by lazy { base.point(Vec2(middle.x, low.y)) to base.point(Vec2(middle.x, high.y)) }
        val along by lazy { base.point(Vec2(low.x, middle.y)) to base.point(Vec2(high.x, middle.y)) }
        val wide = maxOf(c00.distanceTo(c10), c01.distanceTo(c11)).takeIf { it > least }
            ?: maxOf(c00.distanceTo(round.first), c01.distanceTo(round.second))
        val tall = maxOf(c00.distanceTo(c01), c10.distanceTo(c11)).takeIf { it > least }
            ?: maxOf(c00.distanceTo(along.first), c10.distanceTo(along.second))
        return if (wide >= tall) {
            val (under, over) = round
            listOf(
                Patch(low, Vec2(middle.x, high.y), listOf(c00, under, c01, over)),
                Patch(Vec2(middle.x, low.y), high, listOf(under, c10, over, c11)),
            )
        } else {
            val (before, after) = along
            listOf(
                Patch(low, Vec2(high.x, middle.y), listOf(c00, c10, before, after)),
                Patch(Vec2(low.x, middle.y), high, listOf(before, after, c01, c11)),
            )
        }
    }

    /**
     * The line's crossing of the patch from [low] to [high], stepped to from [from] by Newton's method over the
     * parameters: none where it settles outside the patch, a neighbour's to find; null where it does not settle.
     */
    private fun crossing(from: Vec2, low: Vec2, high: Vec2): List<Double>? {
        val slack = (high - low) * EDGE
        val steps = generateSequence(from to Double.MAX_VALUE) { (uv, _) ->
            val off = surface.point(uv) - origin
            val (du, dv) = surface.derivatives(uv)
            val (a, b) = (across dot du) to (across dot dv)
            val (c, d) = (aside dot du) to (aside dot dv)
            val (f, g) = (across dot off) to (aside dot off)
            val determinant = a * d - b * c
            val step = Vec2((d * f - b * g) / determinant, (a * g - c * f) / determinant)
            val next = (uv - step).takeIf { it.isFinite }?.let { held(it, low - slack * WANDER, high + slack * WANDER) }
            // How far the step moved the point, held at the surface's sides: a step held there moves it no further.
            next?.let { (it - uv).let { moved -> it to (du * moved.x + dv * moved.y).length } }
        }
        val settled = steps.drop(1).take(STEPS).firstOrNull { (uv, moved) -> moved <= SETTLED * (1.0 + surface.point(uv).largestComponent) }
        return settled?.let { (uv, _) ->
            val inside = uv.x >= low.x - slack.x && uv.x <= high.x + slack.x && uv.y >= low.y - slack.y && uv.y <= high.y + slack.y
            val off = surface.point(uv) - origin
            // Held at a side the line passes beyond, the steps settle off the line, further than the tolerance: no crossing there.
            val onLine = abs(across dot off) <= least / FINE && abs(aside dot off) <= least / FINE
            listOfNotNull((off dot along).takeIf { inside && onLine })
        }
    }

    /** [uv] kept within the surface's parameters and between [low] and [high]. */
    private fun held(uv: Vec2, low: Vec2, high: Vec2): Vec2 = Vec2(
        uv.x.coerceIn(maxOf(low.x, base.spanU.start), minOf(high.x, base.spanU.endInclusive)),
        uv.y.coerceIn(maxOf(low.y, base.spanV.start), minOf(high.y, base.spanV.endInclusive)),
    )

    private companion object {
        const val HALF = 0.5
        const val TRUSTED = 0.5
        const val FAR = 2.0
        const val FLAT = 0.05

        /** The least sine of the angle at which a line crosses a patch that its crossing is stepped to in. */
        const val ACROSS = 0.05

        /** The most patches one line is asked of before its distance is searched instead. */
        const val MOST = 4_000

        // Two generations of the widest line search, without holding a surface or a solid.
        val patchBounds = perThread { Recent<Ball, Double>(MOST) }

        /** The share of a patch's width past its border a crossing still counts as its own: two neighbours' are one. */
        const val EDGE = 1e-9

        /** How many times that share a step may wander past the border on its way. */
        const val WANDER = 1e9
        const val STEPS = 20
        const val SETTLED = 1e-12
    }
}
