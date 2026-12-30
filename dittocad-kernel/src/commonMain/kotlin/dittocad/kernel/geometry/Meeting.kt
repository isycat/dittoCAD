package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.numbers.Message
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.ulp

/** How far, in radians, a branch's tangent may turn over one piece of its trace. */
internal const val PIECE_BEND = 0.1

/** An arc whose tangent turns by at most [PIECE_BEND] is at most this much longer than its chord. */
internal const val ARC_PER_CHORD = 1.05

/** The gradient of the surface's signed distance at [p]: the unit normal at the nearest point. */
internal fun Surface.gradient(p: Vec3): Vec3 {
    TracingWork.gradients++
    return if (this is BSplineSurface) distanceGradient(p) else normalNear(p) ?: normal(parameters(p))
}

/**
 * How the surface bends within [reach] of [p]: as [curvatureBound] says, but past a B-spline's side by more than
 * [reach], where none of its own points lies that near, as the surface carried straight on there does
 * ([BSplineSurface.carriedBound]). Telling which asks for the nearest point of [p], kept for the few points last met.
 */
internal inline fun Surface.bendAbout(p: Vec3, reach: Double, out: () -> Double = { beyond(p) }): Double =
    (this as? BSplineSurface)?.carriedBound(p, reach, out) ?: curvatureBound(p, reach)

internal val Surface.hasBorder: Boolean get() = this is Ruled || this is Pipe || splineBase != null

/**
 * How far [p] lies past the border of a surface that has one, a B-spline's or its offset's, or past the end of a pipe's
 * open spine, measured along the surface's slope there:
 * nothing where the nearest point to it lies inside the border. Out there its signed distance is from that slope carried on.
 * Its nearest point's parameters may be given, found already.
 */
internal fun Surface.beyond(p: Vec3, nearest: Vec2? = null): Double {
    if (this is Ruled) return beyondFace(p)
    if (this is Pipe) return pastSpine(p)
    val spline = splineBase ?: return 0.0
    // [nearest], where given, the parameters of p's nearest point found already.
    val uv = nearest ?: parameters(p)
    val insideU = periodU != null || (uv.x > spline.spanU.start && uv.x < spline.spanU.endInclusive)
    if (insideU && uv.y > spline.spanV.start && uv.y < spline.spanV.endInclusive) return 0.0
    val pt = point(uv)
    val n = normal(uv)
    val ox = p.x - pt.x
    val oy = p.y - pt.y
    val oz = p.z - pt.z
    val along = ox * n.x + oy * n.y + oz * n.z
    val tx = ox - n.x * along
    val ty = oy - n.y * along
    val tz = oz - n.z * along
    return sqrt(tx * tx + ty * ty + tz * tz)
}

/**
 * Whether [p] lies more than [within] past a border of a surface the curve is of, beside a point that surface closes
 * to, no further from it than twice as far as [p] lies out. Past a border the curve runs on along the surface's slope
 * carried on, and at such a point, where the surface's sides and creases all end, there is no slope to carry: no point
 * of the curve is settled on out there, and one there is not asked after along it.
 */
internal fun IntersectionCurve.runsOnPast(p: Vec3, within: Double): Boolean =
    first.beyond(p).let { it > within && first.closesWithin(p, it) } ||
        second.beyond(p).let { it > within && second.closesWithin(p, it) }

/**
 * Whether the nearest points to [p] and [q] lie on one part of a surface that has a border, with no gap of it between.
 * Their parameters are the surface's own: one set off from a B-spline knows those of a point it was just asked at, where
 * its base searched its whole spread for each anew.
 */
internal fun Surface.joined(p: Vec3, q: Vec3): Boolean = splineBase?.let { it.joined(parameters(p), parameters(q)) } ?: true

/**
 * The curve's point in the plane through [near] square to [direction], or null where Newton's method does not
 * settle. Both signed distances and the plane's are linear to first order, so it converges quadratically wherever
 * the surfaces cross. Its steps follow each spline's sheet from [beside] ([Sheet]), and a point they settle on is
 * taken where it lies on each surface as its nearest over the whole spread says: else, past a border where the
 * nearest jumps between a thread's turns, they are taken again over the whole spread. Each step searching each
 * spline's whole spread was a tenth of MiniSB's collision search.
 */
internal fun Meeting.projection(near: Vec3, direction: Vec3, beside: Vec3 = near, from: Vec2? = null): Vec3? {
    val drawnOn = drawn?.second
    return projectionOnSheets(
        near,
        direction,
        OnSheets(
            beside,
            from.takeIf {
                drawnOn === first
            },
            from.takeIf { drawnOn === second },
        ),
    )?.point
}

/** [Meeting.pieceCurvature] between [p] and [q], each surface's nearest point to each searched for over its whole spread. */
internal fun Meeting.pieceCurvature(p: Vec3, q: Vec3): Double? = pieceCurvature(OnSheets(p), OnSheets(q))

/** As [Surface.joined], the nearest points taken where the parameters each point is given with are known, on a spline. */
private fun Surface.joined(p: Vec3, atP: Vec2?, q: Vec3, atQ: Vec2?): Boolean =
    if (this is BSplineSurface && atP != null && atQ != null) joined(atP, atQ) else joined(p, q)

/** Whether neither surface's nearest point jumps a gap between [p] and [q]: past it the curve is another, on another slope. */
internal fun Meeting.joined(p: Vec3, q: Vec3): Boolean = first.joined(p, q) && second.joined(p, q)

/** [bounded] where the sine at the piece's end is the surfaces' own crossing there, asked only after the one at its start. */
private fun Meeting.bounded(bending: Double, chord: Double, atStart: Double, end: OnSheets): Double? =
    bounded(bending, chord, atStart, crossingSine(end))

/**
 * The curvature [bending] over the least sine of a crossing angle along a piece of [chord], whose ends' sines are
 * [atStart] and [atEnd]: the sine changes no faster than the normals turn. Null where that leaves no crossing or
 * the piece would turn by more than [PIECE_BEND].
 */
private fun bounded(bending: Double, chord: Double, atStart: Double, atEnd: Double): Double? {
    val crossing = minOf(atStart, atEnd) - bending * chord * ARC_PER_CHORD
    return (bending / crossing).takeIf { crossing > 0.0 && it * chord * ARC_PER_CHORD <= PIECE_BEND }
}

/** Whether the surface is searched over its spread for a point's nearest, a B-spline or its offset, so a walk follows its sheet. */
internal val Surface.followedOver: Boolean get() = this is BSplineSurface || this is OffsetSurface

/** Where two surfaces meet: what every branch of their curve asks of both at once. */
internal class Meeting(val first: Surface, val second: Surface) {
    /** How far [p] lies past the border of either surface, the further of the two. */
    fun beyond(p: Vec3): Double = maxOf(first.beyond(p), second.beyond(p))

    /** The sine of the angle at which the surfaces cross at [p]. */
    fun crossingSine(p: Vec3): Double = (first.gradient(p) cross second.gradient(p)).length

    /** The unit tangent of the curve at [p], in the sense of [along], where the surfaces' gradients there are [na] and [nb]. */
    fun tangentAt(p: Vec3, along: Vec3, na: Vec3 = first.gradient(p), nb: Vec3 = second.gradient(p)): Vec3 {
        val across = na cross nb
        if (across.length == 0.0) touchingTangent(p)
        return across.normalized().let { if ((it dot along) < 0.0) -it else it }
    }

    /** The unit tangents at [points], the first [upTo] of them, each in the sense the points run, judged by its neighbours. */
    fun tangents(points: List<Vec3>, closed: Boolean, upTo: Int = points.size): List<Vec3> =
        (0 until upTo).map { index -> tangentAt(points[index], direction(points, index, closed)) }

    private fun direction(points: List<Vec3>, index: Int, closed: Boolean): Vec3 {
        val before = points[if (index == 0) (if (closed) points.lastIndex else 0) else index - 1]
        val after = points[if (index == points.lastIndex) (if (closed) 0 else index) else index + 1]
        return after - before
    }

    /**
     * A proven bound on the curvature of the curve between its points [p] and [q], or null where the surfaces cannot
     * be shown to cross all along it, the piece may bend by more than [PIECE_BEND], or a surface's nearest point jumps
     * a gap between them, taken on the sheet each point's parameters on a spline say where they are known. The curvature vector lies across the curve, its share along each surface's normal that
     * surface's normal curvature, so it is at most the sum of the surfaces' curvatures over the sine of their crossing
     * angle; that sine changes no faster than the normals turn.
     */
    fun pieceCurvature(p: OnSheets, q: OnSheets): Double? = bendBetween(p, q)?.takeIf {
        first.joined(p.point, p.first, q.point, q.first) && second.joined(p.point, p.second, q.point, q.second)
    }

    private fun bendBetween(from: OnSheets, to: OnSheets): Double? {
        val p = from.point
        val q = to.point
        val chord = p.distanceTo(q)
        val middle = (p + q) * HALF
        // Where a B-spline meets a plane, a cylinder or a sphere, their implicit value along the spline bounds the
        // curve's own bend, however nearly flush they lie ([SplineQuadricBends]).
        val nearlyTouching = minOf(crossingSine(from), crossingSine(to)) < Marcher.NEARLY_TOUCHING
        val arc = chord * ARC_PER_CHORD
        if (nearlyTouching) {
            val proved = if (arc <= from.provenArc) {
                from.provenBend
            } else {
                val wanted = PIECE_BEND / arc
                splineQuadric?.bend(p, middle, chord, wanted)?.takeIf { it <= wanted }
                    ?: turnTogether(from, tangentAt(from, q - p), arc)?.div(arc)
            }
            if (proved != null || (sharpestCannot(from, chord, crossingSine(from)) && splineQuadric == null)) return proved
        }
        // Past a side the piece is asked about from its start, whose nearest points are known: what lies within a chord
        // of its middle lies within half as much again of its start.
        val about = chord * (1.0 + HALF)
        return sharpestOrAlong(from, to) {
            boundedFast(middle, chord, crossingSine(from), to)
        }
            ?: tubes?.let { pair ->
                // The curve is where either tube meets the level of their squared distances' difference ([TubePair]).
                pair.at(middle, chord)?.bendOfLevel?.let { level ->
                    listOf(first, second).mapNotNull { tube ->
                        bounded(level + tube.curvatureBound(middle, chord), chord, pair.crossingSine(tube, p), pair.crossingSine(tube, q))
                    }.minOrNull()
                }
            }
            ?: boundedAbout(p, about, chord, crossingSine(from), to)
    }

    private fun boundedFast(middle: Vec3, chord: Double, atStart: Double, end: OnSheets): Double? {
        val cachedA = first.coveringBend(middle, chord)
        val cachedB = second.coveringBend(middle, chord)
        val cheapA = if (cachedA.isFinite() || first.followedOver) Double.NaN else first.curvatureBound(middle, chord)
        val cheapB = if (cachedB.isFinite() || second.followedOver) Double.NaN else second.curvatureBound(middle, chord)
        val knownA = if (cachedA.isFinite()) cachedA else cheapA
        val knownB = if (cachedB.isFinite()) cachedB else cheapB
        val quick = tryKnown(knownA, knownB, chord, atStart, end)
        if (quick != null) return quick
        val floor = (if (cheapA.isFinite()) cheapA else 0.0) + (if (cheapB.isFinite()) cheapB else 0.0)
        if (floor > 0.0 && bounded(floor, chord, atStart, end) == null) return null
        val bendA = if (cheapA.isFinite()) cheapA else first.curvatureBound(middle, chord)
        val bendB = if (cheapB.isFinite()) cheapB else second.curvatureBound(middle, chord)
        return bounded(bendA + bendB, chord, atStart, end)
    }

    private fun boundedAbout(p: Vec3, about: Double, chord: Double, atStart: Double, end: OnSheets): Double? {
        val cachedA = first.coveringBendAbout(p, about)
        val cachedB = second.coveringBendAbout(p, about)
        val cheapA = if (cachedA.isFinite() || first.followedOver) Double.NaN else first.bendAbout(p, about)
        val cheapB = if (cachedB.isFinite() || second.followedOver) Double.NaN else second.bendAbout(p, about)
        val knownA = if (cachedA.isFinite()) cachedA else cheapA
        val knownB = if (cachedB.isFinite()) cachedB else cheapB
        val quick = tryKnown(knownA, knownB, chord, atStart, end)
        if (quick != null) return quick
        val floor = (if (cheapA.isFinite()) cheapA else 0.0) + (if (cheapB.isFinite()) cheapB else 0.0)
        if (floor > 0.0 && bounded(floor, chord, atStart, end) == null) return null
        val bendA = if (cheapA.isFinite()) cheapA else first.bendAbout(p, about)
        val bendB = if (cheapB.isFinite()) cheapB else second.bendAbout(p, about)
        return bounded(bendA + bendB, chord, atStart, end)
    }

    private fun tryKnown(a: Double, b: Double, chord: Double, atStart: Double, end: OnSheets): Double? =
        if (a.isFinite() && b.isFinite()) bounded(a + b, chord, atStart, end) else null

    private fun Surface.coveringBend(p: Vec3, reach: Double): Double =
        if (this is BSplineSurface) bends.coveringBound(p, reach) else Double.NaN

    private fun Surface.coveringBendAbout(p: Vec3, reach: Double): Double =
        if (this is BSplineSurface && beyond(p) <= 0.0) bends.coveringBound(p, reach) else Double.NaN

    /**
     * Whether one surface bends along a direction less than across it, as a cylinder along its lines or a B-spline along
     * a fold's axis, so that how each bends along the curve ([turnAlong]) may prove a step that their sharpest bends do not.
     */
    val bendsAlong: Boolean = listOf(first, second).any { it is Cylinder || it is Cone || it is Torus || it is BSplineSurface }

    /** Where both surfaces are tubes, the level of their squared distances' difference they meet on. */
    val tubes: TubePair? = TubePair.of(first, second)

    /**
     * Where one surface is a B-spline and the other a plane, a cylinder, a sphere, a cone or a torus, the proven bends of the
     * curve where they meet: found when first asked, so that a curve kept holds no pieces of the spline it was not walked by.
     */
    val splineQuadric: SplineQuadricBends? get() = splineQuadricHeld.value

    /** [splineQuadric], told apart from whether it was asked for. */
    val splineQuadricHeld = lazy(LazyThreadSafetyMode.PUBLICATION) { SplineQuadricBends.of(first, second) }

    /**
     * As [projection], from a point of the curve [beside] whose parameters on each spline are known, giving the point
     * with its own: steps from those follow the sheet the curve is on. A surface that lies on itself along a line, as a
     * coil whose turns touch, has two sheets there, and a point within the tolerance of both has its nearest on either.
     */
    fun projectionOnSheets(near: Vec3, direction: Vec3, beside: OnSheets): OnSheets? = drawn?.let { (formed, surface) ->
        overParameters(formed, surface, near, direction, beside)
    } ?: alongSheets(near, direction, beside) ?: settledInPlane(near, direction)?.let(::OnSheets)

    /** Whether either surface is a B-spline or its offset, whose nearest point is searched for over its spread. */
    private val splined = first.followedOver || second.followedOver

    /** The curve's point in the plane through [near] square to [direction] by steps along each spline's sheet from [beside], as [projection] takes it. */
    private fun alongSheets(near: Vec3, direction: Vec3, beside: OnSheets): OnSheets? = if (splined) {
        overBoth(near, direction, beside, NEWTON_STEPS, SETTLED) ?: alongEachSheet(near, direction, beside)
    } else {
        null
    }

    /** The curve's point in the plane through [near] square to [direction] by steps along each spline's sheet from [beside], each a search for its nearest. */
    private fun alongEachSheet(near: Vec3, direction: Vec3, beside: OnSheets): OnSheets? {
        val (onFirst, onSecond) = Sheet(first, beside.point, kept = false, beside.first) to
            Sheet(second, beside.point, kept = false, beside.second)
        // A point within a settled step of a point of each sheet, each sheet's nearest found from where the steps left
        // it, is no further from either, as its nearest over the whole spread would say: that spread is not searched.
        val onSheets = { p: Vec3 -> (SETTLED * (1.0 + p.largestComponent)).let { onFirst.holds(p, it) && onSecond.holds(p, it) } }
        return settled(near, inPlane(near, direction, onFirst, onSecond))?.let { p ->
            when {
                onSheets(p) -> {
                    onFirst.settle(p)
                    onSecond.settle(p)
                    OnSheets(p, onFirst.uv, onSecond.uv)
                }
                settledOnBoth(p) -> OnSheets(p)
                else -> null
            }
        }
    }

    /** Whether [p] lies on both surfaces, as each one's nearest over its whole spread says, as nearly as a settled step leaves it. */
    private fun settledOnBoth(p: Vec3): Boolean {
        val bound = SETTLED * (1.0 + p.largestComponent)
        return abs(first.signedDistance(p)) <= bound && abs(second.signedDistance(p)) <= bound
    }

    /**
     * Whether [p] lies on both surfaces as nearly as its coordinates are written, and they cross there: it is then the
     * curve's point in any plane through it, as nearly as the angle they cross at lets one be told. Surfaces that lie
     * along each other there, their normals one but for rounding, meet in no curve through it.
     */
    private fun onBoth(p: Vec3): Boolean {
        val bound = ROUNDED * (1.0 + p.largestComponent)
        return abs(first.signedDistance(p)) <= bound && abs(second.signedDistance(p)) <= bound &&
            (first.gradient(p).normalized() cross second.gradient(p).normalized()).length > ROUNDED
    }

    /**
     * Whether both surfaces are B-splines, neither answering by a formula: a walk along their curve keeps each knot's
     * parameters on both ([Trace.twin]), and each point of it is found over both ([overBoth]).
     */
    val twinned: Boolean get() = first is BSplineSurface && second is BSplineSurface

    /** The surface a trace's knots' parameters hold on ([Trace.drawn]): the one drawn over parameters, or the first of two B-splines. */
    val drawnOn: Surface? get() = if (twinned) first else drawn?.second

    /** The surface a trace's other knots' parameters hold on ([Trace.twin]): the second of two B-splines, else none. */
    val twinOn: Surface? get() = if (twinned) second else null

    /** A surface that answers by a formula and one drawn over a B-spline's parameters, where the two met are those. */
    val drawn: Pair<Surface, Surface>? = listOf(first to second, second to first).firstNotNullOfOrNull { (one, other) ->
        one.takeIf { !it.isSearched && other.splineBase != null }?.let { it to other }
    }

    /**
     * The curve's point in the plane through [near] square to [direction], where [formed] meets a [surface] drawn over
     * parameters: Newton's steps over those from the parameters of the point beside it, each an evaluation of the
     * surface where a step in space asks for its nearest point. Null where a step leaves the surface's own parameters
     * or none settles: past a border the surface is its slope carried on, which its parameters do not draw.
     */
    private fun overParameters(formed: Surface, surface: Surface, near: Vec3, direction: Vec3, beside: OnSheets): OnSheets? {
        val base = checkNotNull(surface.splineBase)
        val isFirst = surface === first
        val from = if (isFirst) beside.first else beside.second
        val start = from ?: surface.parameters(beside.point)
        var u = start.x
        var v = start.y
        val spline = surface as? BSplineSurface
        return withMeetingFramed { framed ->
            frameOn(surface, spline, u, v, framed)
            repeat(NEWTON_STEPS) {
                val at = framed.vectorAt(Framed.POINT)
                formed.gradientInto(at, framed, Framed.SIZE)
                val a = framed.along(Framed.ALONG_U, framed, Framed.SIZE)
                val b = framed.along(Framed.ALONG_V, framed, Framed.SIZE)
                val c = framed.along(Framed.ALONG_U, direction)
                val d = framed.along(Framed.ALONG_V, direction)
                val f = formed.signedDistance(at)
                val g = (at.x - near.x) * direction.x + (at.y - near.y) * direction.y + (at.z - near.z) * direction.z
                val determinant = a * d - b * c
                val stepU = (d * f - b * g) / determinant
                val stepV = (a * g - c * f) / determinant
                val nextU = base.periodU?.let { wrapped(u - stepU, base.spanU.start, it) } ?: (u - stepU)
                val nextV = base.periodV?.let { wrapped(v - stepV, base.spanV.start, it) } ?: (v - stepV)
                if (!inside(nextU, base.spanU, base.periodU) || !inside(nextV, base.spanV, base.periodV)) return@withMeetingFramed null
                val movedX = framed[Framed.ALONG_U] * stepU + framed[Framed.ALONG_V] * stepV
                val movedY = framed[Framed.ALONG_U + 1] * stepU + framed[Framed.ALONG_V + 1] * stepV
                val movedZ = framed[Framed.ALONG_U + 2] * stepU + framed[Framed.ALONG_V + 2] * stepV
                val moved = sqrt(movedX * movedX + movedY * movedY + movedZ * movedZ)
                // The stopping test and the next step use the same point and derivatives.
                frameOn(surface, spline, nextU, nextV, framed)
                val largest = maxOf(abs(framed[Framed.POINT]), maxOf(abs(framed[Framed.POINT + 1]), abs(framed[Framed.POINT + 2])))
                if (moved <= SETTLED * (1.0 + largest)) {
                    val next = Vec2(nextU, nextV)
                    val p = framed.vectorAt(Framed.POINT)
                    (surface as? OffsetSurface)?.known(p, next)
                    // The point's parameters are these: its normal, asked for next, is not searched for.
                    spline?.knownAt(p, next)
                    return@withMeetingFramed if (isFirst) OnSheets(p, next, null) else OnSheets(p, null, next)
                }
                u = nextU
                v = nextV
            }
            null
        }
    }

    private fun frameOn(surface: Surface, spline: BSplineSurface?, u: Double, v: Double, into: DoubleArray) {
        if (spline != null) spline.framed(u, v, into, keep = true) else surface.framed(u, v, into)
    }

    /** Direct scalar in-plane Newton settling without [Sheet] or closure allocations when neither surface is followed by sheet. */
    private fun settledInPlane(near: Vec3, direction: Vec3): Vec3? = withMeetingFramed { scratch ->
        var p = near
        val dx = direction.x
        val dy = direction.y
        val dz = direction.z
        var steps = 0
        while (steps++ < NEWTON_STEPS) {
            stillWanted()
            val fa = surfaceGradDist(first, p, scratch, 0)
            val fb = surfaceGradDist(second, p, scratch, AXES)
            val nax = scratch[0]
            val nay = scratch[1]
            val naz = scratch[2]
            val nbx = scratch[AXES]
            val nby = scratch[AXES + 1]
            val nbz = scratch[AXES + 2]
            val acrossX = nby * dz - nbz * dy
            val acrossY = nbz * dx - nbx * dz
            val acrossZ = nbx * dy - nby * dx
            val t = (p.x - near.x) * dx + (p.y - near.y) * dy + (p.z - near.z) * dz
            val under = nax * acrossX + nay * acrossY + naz * acrossZ
            val sx = (acrossX * fa + (dy * naz - dz * nay) * fb + (nay * nbz - naz * nby) * t) / under
            val sy = (acrossY * fa + (dz * nax - dx * naz) * fb + (naz * nbx - nax * nbz) * t) / under
            val sz = (acrossZ * fa + (dx * nay - dy * nax) * fb + (nax * nby - nay * nbx) * t) / under
            val length = sqrt(sx * sx + sy * sy + sz * sz)
            if (!length.isFinite()) break
            p = Vec3(p.x - sx, p.y - sy, p.z - sz)
            if (length <= SETTLED * (1.0 + p.largestComponent)) return@withMeetingFramed p
        }
        (sequenceOf(near) + stepping(near, inPlane(near, direction)).map { it.first }).firstOrNull(::onBoth)
    }

    private fun surfaceGradDist(surface: Surface, p: Vec3, out: DoubleArray, at: Int): Double {
        if (surface is Ruled) {
            TracingWork.gradients++
            return surface.gradientAndDistance(p, out, at)
        }
        val n = surface.gradient(p)
        out[at] = n.x
        out[at + 1] = n.y
        out[at + 2] = n.z
        return surface.signedDistance(p)
    }

    /** The vector [framed] holds from [from] on, dotted with [v] as [Vec3.dot] works it. */
    private fun DoubleArray.along(from: Int, v: Vec3): Double = this[from] * v.x + this[from + 1] * v.y + this[from + 2] * v.z

    /** The vector [framed] holds from [from] on, dotted with the one [other] holds from [at] on, as [Vec3.dot] works it. */
    private fun DoubleArray.along(from: Int, other: DoubleArray, at: Int): Double =
        other[at] * this[from] + other[at + 1] * this[from + 1] + other[at + 2] * this[from + 2]

    /** Whether [t] lies inside [span]: on a border is past it, unless the parameter closes round with [period]. */
    private fun inside(t: Double, span: ClosedFloatingPointRange<Double>, period: Double?): Boolean =
        if (period == null) t > span.start && t < span.endInclusive else t in span

    /**
     * Newton's step from a point towards the curve's point in the plane through [near] square to [direction], where
     * [onFirst] and [onSecond] give the gradient of each surface's signed distance at a point, and the distance.
     */
    private fun inPlane(near: Vec3, direction: Vec3, onFirst: Sheet = Sheet(first), onSecond: Sheet = Sheet(second)): (Vec3) -> Vec3 =
        { p ->
            onFirst.at(p)
            onSecond.at(p)
            val na = onFirst.gradient
            val fa = onFirst.distance
            val nb = onSecond.gradient
            val fb = onSecond.distance
            // The step (across·fa + (direction × na)·fb + (na × nb)·t) / (na · across), across = nb × direction and t
            // how far p lies along the direction from near, worked a coordinate at a time in the order the vectors'
            // products and sums take: the same step, with no vector but it made, where each step of every point a
            // trace found made ten (PERF-38).
            val dx = direction.x
            val dy = direction.y
            val dz = direction.z
            val acrossX = nb.y * dz - nb.z * dy
            val acrossY = nb.z * dx - nb.x * dz
            val acrossZ = nb.x * dy - nb.y * dx
            val t = (p.x - near.x) * dx + (p.y - near.y) * dy + (p.z - near.z) * dz
            val under = na.x * acrossX + na.y * acrossY + na.z * acrossZ
            Vec3(
                (acrossX * fa + (dy * na.z - dz * na.y) * fb + (na.y * nb.z - na.z * nb.y) * t) / under,
                (acrossY * fa + (dz * na.x - dx * na.z) * fb + (na.z * nb.x - na.x * nb.z) * t) / under,
                (acrossZ * fa + (dx * na.y - dy * na.x) * fb + (na.x * nb.y - na.y * nb.x) * t) / under,
            )
        }

    /**
     * The curve's point in the plane through [near] square to [direction]; a failure where it is not settled on, which
     * says how long the last steps taken still were: steps that shrink too slowly, that go back and forth, and that
     * wander are told apart by them. A point already on both as nearly as a settled step leaves one is the curve's
     * point, though no step settles from it: where the two all but touch, as at a corner two rounds both run out tangent
     * to one face at, their normals lie as one and each step divides by the angle between them.
     */
    fun projectOnto(near: Vec3, direction: Vec3, beside: Vec3 = near, from: Vec2? = null): Vec3 = projection(near, direction, beside, from)
        ?: near.takeIf(::settledOnBoth)
        ?: unsettled(near, stepping(near, inPlane(near, direction)).toList().takeLast(STEPS_SAID))

    /**
     * The point of the curve nearest [near] as [nearest] finds it, each surface's sheet followed from the parameters
     * given, [fromFirst] and [fromSecond], where known, none searched for over the whole surface: with the parameters
     * each sheet settled at, which a walk from the point goes on from.
     */
    fun nearestOnSheets(near: Vec3, fromFirst: Vec2?, fromSecond: Vec2?): OnSheets? {
        val (a, b) = Sheet(first, near, from = fromFirst) to Sheet(second, near, from = fromSecond)
        return settled(near) { p ->
            a.at(p)
            b.at(p)
            val na = a.gradient
            val fa = a.distance
            val nb = b.gradient
            val fb = b.distance
            val c = na dot nb
            // na·(fa − c·fb) + nb·(fb − c·fa), over 1 − c², a coordinate at a time as the vectors take it (PERF-38).
            val ta = fa - c * fb
            val tb = fb - c * fa
            val under = 1.0 - c * c
            Vec3((na.x * ta + nb.x * tb) / under, (na.y * ta + nb.y * tb) / under, (na.z * ta + nb.z * tb) / under)
        }?.also {
            a.settle(it)
            b.settle(it)
        }?.let { OnSheets(it, a.uv, b.uv) }
    }

    /**
     * One surface's sheet of the distance a Newton search follows from [start]: a spline's or its offset's nearest point
     * searched for from the last one's, the first from the whole spread; any other surface's in closed form.
     */
    private class Sheet(private val surface: Surface, private var on: Vec2?, private val kept: Boolean = true) {
        /** The sheet of a spline's distance followed from [start], whose parameters are [from] where known. */
        constructor(surface: Surface, start: Vec3, kept: Boolean = true, from: Vec2? = null) :
            this(surface, from ?: surface.takeIf { it.followedOver }?.parameters(start), kept)

        /** The surface's whole distance, each point's nearest searched for over its spread. */
        constructor(surface: Surface) : this(surface, null as Vec2?)

        /** The parameters of the last point asked about, on a spline followed along a sheet. */
        val uv: Vec2? get() = on

        /** The gradient of the distance at the last point asked about ([at]). */
        var gradient: Vec3 = Vec3.ZERO
            private set

        /** The distance at the last point asked about ([at]). */
        var distance: Double = 0.0
            private set

        /**
         * The gradient of the surface's signed distance at [p], and the distance, kept as [gradient] and [distance]: a
         * pair of them, the distance boxed, was made at every step of every point a trace found. Where [kept], the
         * parameters found are the point's own when next asked for ([BSplineSurface.parametersNear]); else the surface
         * is asked anew.
         */
        fun at(p: Vec3) {
            val spline = surface as? BSplineSurface
            val from = on
            if (surface is OffsetSurface && from != null) {
                val uv = surface.followed(p, from).also { on = it }
                val g = surface.normal(uv)
                val pt = surface.point(uv)
                gradient = g
                distance = (p.x - pt.x) * g.x + (p.y - pt.y) * g.y + (p.z - pt.z) * g.z
                return
            }
            if (spline == null || from == null) {
                gradient = surface.gradient(p)
                distance = surface.signedDistance(p)
                return
            }
            val uv = spline.parametersNear(p, from, Double.POSITIVE_INFINITY, kept).also { on = it }
            gradient = spline.distanceGradient(p, uv)
            val pt = spline.point(uv)
            val n = spline.normal(uv)
            distance = (p.x - pt.x) * n.x + (p.y - pt.y) * n.y + (p.z - pt.z) * n.z
        }

        /**
         * Keeps the parameters the sheet was last followed to as [p]'s own on an offset surface, where its point there
         * lies at [p]: a point on the surface is its own nearest, and its gradient is then not searched for again.
         */
        fun settle(p: Vec3) {
            val uv = on ?: return
            (surface as? OffsetSurface)?.settledAt(p, uv)
        }

        /**
         * Whether a point of the surface lies within [within] of [p]: on a spline followed along a sheet, its nearest to
         * [p] found from the last; on any other, its signed distance in closed form.
         */
        fun holds(p: Vec3, within: Double): Boolean {
            val spline = surface as? BSplineSurface
            val from = on
            if (surface is OffsetSurface &&
                from != null
            ) {
                return surface.point(surface.followed(p, from).also { on = it }).distanceTo(p) <= within
            }
            if (spline == null || from == null) return abs(surface.signedDistance(p)) <= within
            return spline.point(spline.parametersNear(p, from, Double.POSITIVE_INFINITY, kept)).distanceTo(p) <= within
        }
    }

    /**
     * The trace of a branch whose points [guide] gives near the curve, for parameters over [span] (a whole turn of a
     * [closed] branch): knots at evenly spread parameters, each moved onto both surfaces, and pieces halved until the
     * bend of each is proven within [PIECE_BEND].
     */
    fun trace(span: ClosedFloatingPointRange<Double>, closed: Boolean, guide: (Double) -> Vec3): Trace {
        val exact = { s: Double -> guide(s).let { OnSheets(nearest(it) ?: unsettled(it)) } }
        val width = span.endInclusive - span.start
        val starts = List(START_KNOTS + if (closed) 0 else 1) { span.start + width * it / START_KNOTS }.map { it to exact(it) }
        val ends = if (closed) starts.drop(1) + (span.endInclusive to starts.first().second) else starts.drop(1)
        val pieces = buildList<Piece> { ends.forEachIndexed { index, end -> halved(starts[index], end, exact, 0, this) } }
        val knots = buildList<OnSheets> {
            pieces.mapTo(this) { it.start }
            if (!closed) add(ends.last().second)
        }
        val points = knots.map { it.point }
        val directions = knots.mapIndexed { i, knot -> tangentAt(knot, direction(points, i, closed)) }
        return Trace(points, directions, closed, pieces.map { it.curvature })
    }

    fun transformed(transform: Transform) = Meeting(first.transformed(transform), second.transformed(transform))

    private class Piece(val start: OnSheets, val curvature: Double)

    private fun halved(
        start: Pair<Double, OnSheets>,
        end: Pair<Double, OnSheets>,
        exact: (Double) -> OnSheets,
        depth: Int,
        pieces: MutableList<Piece>,
    ) {
        stillWanted()
        val section = if (first is Plane && second is Torus) second.sectionBend(first, start.second.point, end.second.point) else null
        (section ?: pieceCurvature(start.second, end.second))?.let {
            pieces += Piece(start.second, it)
            return
        }
        if (depth >= MAX_HALVINGS) lost(start.second.point, Message.of("no piece of it there, however short, was proven to bend little"))
        val middle = (start.first + end.first) / 2
        val at = middle to exact(middle)
        halved(start, at, exact, depth + 1, pieces)
        halved(at, end, exact, depth + 1, pieces)
    }

    /**
     * Applies the Newton [step] from [near] until a step is negligible against the coordinates; where none is, the first
     * of [near] and the points stepped through that lies on both surfaces as nearly as rounding lets it ([onBoth]); or
     * gives up. Where the surfaces cross at a few thousandths of a degree, what rounding leaves of the distances, over
     * that sine, is a step longer than [SETTLED] at every step, and where they all but touch, as a round at a bore it is
     * tangent to at a corner, it may send the point millimetres off from where it already was.
     */
    private fun settled(near: Vec3, step: (Vec3) -> Vec3): Vec3? {
        // The steps a loop, as [stepping] takes them: a sequence of pairs, each length boxed, was made for every point a
        // trace stepped to.
        var p = near
        var steps = 0
        while (steps++ < NEWTON_STEPS) {
            stillWanted()
            val taken = step(p)
            val length = taken.length
            if (!length.isFinite()) break
            p -= taken
            if (length <= SETTLED * (1.0 + p.largestComponent)) return p
        }
        return (sequenceOf(near) + stepping(near, step).map { it.first }).firstOrNull(::onBoth)
    }

    /**
     * The points the Newton [step] leads through from [near], each with the length of the step that reached it. They
     * end where a step is no number, as where the surfaces' normals are parallel: there is no point to go on from.
     */
    private fun stepping(near: Vec3, step: (Vec3) -> Vec3): Sequence<Pair<Vec3, Double>> =
        generateSequence(near to Double.MAX_VALUE) { (p, _) ->
            stillWanted()
            step(p).takeIf { it.length.isFinite() }?.let { (p - it) to it.length }
        }.drop(1).take(NEWTON_STEPS)

    private companion object {
        const val HALF = 0.5
        const val START_KNOTS = 32
        const val MAX_HALVINGS = 40
        const val NEWTON_STEPS = 40

        /** The numbers a vector is written in. */
        const val AXES = 3
        const val STEPS_SAID = 3

        /** A Newton step this small against the coordinates leaves an error of its square: the step lands on the curve. */
        const val SETTLED = 1e-12

        /**
         * Distances this small against the coordinates are what rounding leaves of a point on a surface. A point only as
         * near as [SETTLED] lies that far over the sine the surfaces cross at off their curve: a fifth of a micron where
         * they cross at five thousandths of a degree.
         */
        const val ROUNDED = 1e-14
    }
}

/**
 * The failure where the curve cannot be followed at [near]. Where the surfaces touch there, that is what is not built;
 * where they cross, it says at what angle and [how] the curve was lost, which is a fault of the following and not of
 * the surfaces.
 */
internal fun Meeting.lost(near: Vec3, how: Message): Nothing {
    // Steps that ran off to a point that is no number leave no angle, distance or place to say.
    if (!(near.x.isFinite() && near.y.isFinite() && near.z.isFinite())) {
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "the curve where two surfaces cross was lost: the steps following it ran off to no number")
    }
    val sine = crossingSine(near)
    if (sine <= TOUCHING_SINE) touching(near)
    fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        Message.say("the curve where two surfaces cross at {} was lost: ", Message.Size.Angle(asin(minOf(sine, 1.0)))) + how,
        listOf(near),
    )
}

/**
 * The failure where Newton's method does not settle on the curve from [near], a point how far off the surfaces and how
 * far past the border of one, with its [last] points and the lengths of the steps to them where those are given.
 */
private fun Meeting.unsettled(near: Vec3, last: List<Pair<Vec3, Double>> = emptyList()): Nothing = lost(
    near,
    Message.say(
        "Newton's method did not settle on it from {} off the surfaces and {} past a border",
        Message.Size.Length(maxOf(abs(first.signedDistance(near)), abs(second.signedDistance(near)))),
        Message.Size.Length(beyond(near)),
    ) +
        last.fold(Message.of(if (last.isEmpty()) "" else ", its last steps")) { said, (_, step) ->
            said + Message.say(" {}", Message.Size.Length(step))
        } +
        (last.takeLast(2).map { it.first }.takeIf { it.size == 2 }?.let { (a, b) -> foundAt(a, b) } ?: Message.of("")),
)

/**
 * What each surface finds at the last two points [a] and [b] of a search that does not settle: how far it lies from
 * each, and how far apart its nearest points to them are. Nearest points far further apart than the two points are two
 * places of the surface taken in turn; near ones, with distances that do not follow the step, are a slope misread.
 */
private fun Meeting.foundAt(a: Vec3, b: Vec3): Message =
    listOf(first, second).fold(Message.say("; its last two points lie {} apart", Message.Size.Length(a.distanceTo(b)))) { said, surface ->
        said + Message.say(
            ", a surface {} and {} from them with its nearest points {} apart",
            Message.Size.Length(surface.signedDistance(a)),
            Message.Size.Length(surface.signedDistance(b)),
            Message.Size.Length(surface.point(surface.parameters(a)).distanceTo(surface.point(surface.parameters(b)))),
        )
    }

/** Surfaces whose normals lie this near each other touch, as nearly as normals a metre from the origin are known. */
internal const val TOUCHING_SINE = 1e-6

private class MeetingScratch {
    var inUse = false
    val framed = DoubleArray(Framed.SIZE + Framed.ALONG_U)
}

private val meetingScratch = perThread { MeetingScratch() }

private inline fun <T> withMeetingFramed(block: (DoubleArray) -> T): T {
    val cached = meetingScratch.get()
    if (cached.inUse) return block(DoubleArray(Framed.SIZE + Framed.ALONG_U))
    cached.inUse = true
    return try {
        block(cached.framed)
    } finally {
        cached.inUse = false
    }
}

/** The failure where a curve would pass through a point at which its two surfaces touch rather than cross. */
internal fun touching(near: Vec3): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "curves through points where two surfaces touch rather than cross are not built yet",
    listOf(near),
)
