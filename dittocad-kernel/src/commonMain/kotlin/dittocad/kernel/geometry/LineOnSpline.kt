package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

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
    val found = mutableListOf<Double>()
    for (i in pieces.indices) {
        val (low, high) = pieces[i]
        if (!search.collectPiece(low, high, found)) return null
    }
    found.sort()
    val result = mutableListOf<Double>()
    for (i in found.indices) {
        val at = found[i]
        if (i == 0 || at - found[i - 1] > tolerance.linear) result.add(start + at / speed)
    }
    return result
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
    private val framed = DoubleArray(Framed.SIZE)

    private data class Ball(val surface: Any, val centre: Vec3, val reach: Double)

    private fun bend(centre: Vec3, reach: Double): Double {
        val bends = base.bends
        val ball = Ball(bends.identity, centre, reach)
        return knownBounds[ball] ?: bends.bound(centre, reach).also { knownBounds[ball] = it }
    }

    /** A patch of parameters from [low] to [high], with the base's points at its four corners. */
    private class Patch(val low: Vec2, val high: Vec2, val c00: Vec3, val c10: Vec3, val c01: Vec3, val c11: Vec3)

    /** Collects the crossings in the piece of parameters from [low] to [high] into [out]; false where they cannot be told. */
    fun collectPiece(low: Vec2, high: Vec2, out: MutableList<Double>): Boolean {
        stillWanted()
        val p = Patch(low, high, base.point(low), base.point(Vec2(high.x, low.y)), base.point(Vec2(low.x, high.y)), base.point(high))
        return collectPatch(p, null, out)
    }

    /** A curvature bound proven over a ball of [radius] around [centre] that child patches inside it can reuse. */
    private class InheritedBend(val centre: Vec3, val radius: Double, val bend: Double)

    private var lastWall = 0.0
    private var lastRadius = 0.0

    private fun collectPatch(patch: Patch, inherited: InheritedBend?, out: MutableList<Double>): Boolean {
        val midU = (patch.low.x + patch.high.x) * HALF
        val midV = (patch.low.y + patch.high.y) * HALF
        val middle = Vec2(midU, midV)
        val baseCentre = base.point(middle)
        val reach = maxOf(
            maxOf(patch.c00.distanceTo(baseCentre), patch.c10.distanceTo(baseCentre)),
            maxOf(patch.c01.distanceTo(baseCentre), patch.c11.distanceTo(baseCentre)),
        )
        val centre = if (apart == 0.0) baseCentre else baseCentre + base.normal(middle) * (surface as OffsetSurface).distance
        val clear = clearOfSegment(centre)
        val nextInherited = bounded(baseCentre, reach, clear, inherited)
        val bend = lastWall
        val radius = lastRadius
        asked += 1
        return when {
            clear > radius -> true
            bend * radius <= FLAT && abs(surface.normal(middle) dot along) > PI * bend * radius + ACROSS ->
                collectCrossing(middle, patch.low, patch.high, out)
            asked > MOST || reach <= least -> false
            else -> collectHalves(patch, midU, midV, nextInherited, out)
        }
    }

    private fun clearOfSegment(centre: Vec3): Double {
        val ox = centre.x - origin.x
        val oy = centre.y - origin.y
        val oz = centre.z - origin.z
        val proj = (ox * along.x + oy * along.y + oz * along.z).coerceIn(0.0, length)
        val dx = ox - along.x * proj
        val dy = oy - along.y * proj
        val dz = oz - along.z * proj
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /**
     * Computes [lastWall] and [lastRadius] for the patch about [baseCentre], returning the inherited ball bound for
     * child patches.
     */
    private fun bounded(baseCentre: Vec3, reach: Double, clear: Double, inherited: InheritedBend?): InheritedBend? {
        val farReach = reach * FAR + apart * 2
        if (clear > farReach) {
            lastWall = Double.POSITIVE_INFINITY
            lastRadius = farReach
            return inherited
        }
        val covering = inherited?.takeIf { baseCentre.distanceTo(it.centre) + reach <= it.radius }
        if (covering != null) {
            computeWallBounds(covering.bend, reach)
            if (clear > lastRadius || (lastWall.isFinite() && covering.bend * reach <= TRUSTED)) return covering
        }
        val measured = bend(baseCentre, reach)
        val baseBend = if (covering != null) minOf(covering.bend, measured) else measured
        val keep = if (baseBend.isFinite()) InheritedBend(baseCentre, reach, baseBend) else covering
        computeWallBounds(baseBend, reach)
        return keep
    }

    private fun computeWallBounds(baseBend: Double, reach: Double) {
        val baseRadius = if (baseBend * reach <= TRUSTED) reach * (1.0 + baseBend * reach) else reach * FAR
        if (apart == 0.0) {
            lastWall = baseBend
            lastRadius = baseRadius
        } else {
            val left = 1.0 - apart * baseBend
            lastWall = if (left > 0.0) baseBend / left else Double.POSITIVE_INFINITY
            lastRadius = baseRadius + apart * minOf(2.0, baseBend * baseRadius)
        }
    }

    private fun collectHalves(patch: Patch, midU: Double, midV: Double, inherited: InheritedBend?, out: MutableList<Double>): Boolean {
        val edgeWide = maxOf(patch.c00.distanceTo(patch.c10), patch.c01.distanceTo(patch.c11))
        var under: Vec3? = null
        var over: Vec3? = null
        val wide = if (edgeWide > least) {
            edgeWide
        } else {
            val u0 = base.point(Vec2(midU, patch.low.y)).also { under = it }
            val u1 = base.point(Vec2(midU, patch.high.y)).also { over = it }
            maxOf(patch.c00.distanceTo(u0), patch.c01.distanceTo(u1))
        }
        val edgeTall = maxOf(patch.c00.distanceTo(patch.c01), patch.c10.distanceTo(patch.c11))
        var before: Vec3? = null
        var after: Vec3? = null
        val tall = if (edgeTall > least) {
            edgeTall
        } else {
            val b0 = base.point(Vec2(patch.low.x, midV)).also { before = it }
            val b1 = base.point(Vec2(patch.high.x, midV)).also { after = it }
            maxOf(patch.c00.distanceTo(b0), patch.c10.distanceTo(b1))
        }
        return if (wide >= tall) {
            splitAlongU(patch, under, over, inherited, out)
        } else {
            splitAlongV(patch, before, after, inherited, out)
        }
    }

    private fun splitAlongU(patch: Patch, under: Vec3?, over: Vec3?, inherited: InheritedBend?, out: MutableList<Double>): Boolean {
        val midU = (patch.low.x + patch.high.x) / 2
        if (midU == patch.low.x || midU == patch.high.x) return false
        val u0 = under ?: base.point(Vec2(midU, patch.low.y))
        val u1 = over ?: base.point(Vec2(midU, patch.high.y))
        return collectPatch(Patch(patch.low, Vec2(midU, patch.high.y), patch.c00, u0, patch.c01, u1), inherited, out) &&
            collectPatch(Patch(Vec2(midU, patch.low.y), patch.high, u0, patch.c10, u1, patch.c11), inherited, out)
    }

    private fun splitAlongV(patch: Patch, before: Vec3?, after: Vec3?, inherited: InheritedBend?, out: MutableList<Double>): Boolean {
        val midV = (patch.low.y + patch.high.y) / 2
        if (midV == patch.low.y || midV == patch.high.y) return false
        val b0 = before ?: base.point(Vec2(patch.low.x, midV))
        val b1 = after ?: base.point(Vec2(patch.high.x, midV))
        return collectPatch(Patch(patch.low, Vec2(patch.high.x, midV), patch.c00, patch.c10, b0, b1), inherited, out) &&
            collectPatch(Patch(Vec2(patch.low.x, midV), patch.high, b0, b1, patch.c01, patch.c11), inherited, out)
    }

    private fun evalAt(u: Double, v: Double) {
        if (apart == 0.0) {
            base.framed(u, v, framed, keep = true)
            return
        }
        val uv = Vec2(u, v)
        val pt = surface.point(uv)
        val (du, dv) = surface.derivatives(uv)
        framed[Framed.POINT] = pt.x
        framed[Framed.POINT + 1] = pt.y
        framed[Framed.POINT + 2] = pt.z
        framed[Framed.ALONG_U] = du.x
        framed[Framed.ALONG_U + 1] = du.y
        framed[Framed.ALONG_U + 2] = du.z
        framed[Framed.ALONG_V] = dv.x
        framed[Framed.ALONG_V + 1] = dv.y
        framed[Framed.ALONG_V + 2] = dv.z
    }

    /**
     * The line's crossing of the patch from [low] to [high], stepped to from [from] by Newton's method over the
     * parameters: appends it to [out] when inside the patch, returns false where it does not settle.
     */
    private fun collectCrossing(from: Vec2, low: Vec2, high: Vec2, out: MutableList<Double>): Boolean {
        val slackX = (high.x - low.x) * EDGE
        val slackY = (high.y - low.y) * EDGE
        val minU = maxOf(low.x - slackX * WANDER, base.spanU.start)
        val maxU = minOf(high.x + slackX * WANDER, base.spanU.endInclusive)
        val minV = maxOf(low.y - slackY * WANDER, base.spanV.start)
        val maxV = minOf(high.y + slackY * WANDER, base.spanV.endInclusive)
        var u = from.x
        var v = from.y
        var settled = false
        var endPt = Vec3.ZERO
        var steps = 0
        while (!settled && steps++ < STEPS) {
            evalAt(u, v)
            val ox = framed[Framed.POINT] - origin.x
            val oy = framed[Framed.POINT + 1] - origin.y
            val oz = framed[Framed.POINT + 2] - origin.z
            val dux = framed[Framed.ALONG_U]
            val duy = framed[Framed.ALONG_U + 1]
            val duz = framed[Framed.ALONG_U + 2]
            val dvx = framed[Framed.ALONG_V]
            val dvy = framed[Framed.ALONG_V + 1]
            val dvz = framed[Framed.ALONG_V + 2]
            val a = across.x * dux + across.y * duy + across.z * duz
            val b = across.x * dvx + across.y * dvy + across.z * dvz
            val c = aside.x * dux + aside.y * duy + aside.z * duz
            val d = aside.x * dvx + aside.y * dvy + aside.z * dvz
            val f = across.x * ox + across.y * oy + across.z * oz
            val g = aside.x * ox + aside.y * oy + aside.z * oz
            val det = a * d - b * c
            val nextU = u - (d * f - b * g) / det
            val nextV = v - (a * g - c * f) / det
            if (!nextU.isFinite() || !nextV.isFinite()) return false
            val heldU = nextU.coerceIn(minU, maxU)
            val heldV = nextV.coerceIn(minV, maxV)
            val du = heldU - u
            val dv = heldV - v
            val mx = dux * du + dvx * dv
            val my = duy * du + dvy * dv
            val mz = duz * du + dvz * dv
            val moved = sqrt(mx * mx + my * my + mz * mz)
            u = heldU
            v = heldV
            endPt = surface.point(Vec2(u, v))
            if (moved <= SETTLED * (1.0 + endPt.largestComponent)) settled = true
        }
        if (!settled) return false
        val insideU = u >= low.x - slackX && u <= high.x + slackX
        val insideV = v >= low.y - slackY && v <= high.y + slackY
        val ox = endPt.x - origin.x
        val oy = endPt.y - origin.y
        val oz = endPt.z - origin.z
        val limit = least / FINE
        val onLine = abs(across.x * ox + across.y * oy + across.z * oz) <= limit &&
            abs(aside.x * ox + aside.y * oy + aside.z * oz) <= limit
        if (insideU && insideV && onLine) out.add(ox * along.x + oy * along.y + oz * along.z)
        return true
    }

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
