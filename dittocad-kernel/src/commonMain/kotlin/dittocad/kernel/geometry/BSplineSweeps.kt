package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Whether the surface is ruled: a straight line between its two rows one way, of one span and degree one. A line of it
 * through any point of a face leaves the face at its boundary both ways, so the face lies within its edges' box.
 */
internal val BSplineSurface.ruled: Boolean
    get() = (degreeV == 1 && net.first().size == 2) || (degreeU == 1 && net.size == 2)

/**
 * Whether [a] and [b] are one surface swept straight: each a profile along u carried straight along v, the same
 * profile however each is parameterised or where its rows start, carried the same way. Where both reach they are one
 * surface, however far each is carried: two shims stacked one on another, each its own height of one wall a file writes
 * as a B-spline, met along their walls and no curve was found where they cross, since they do not (RC buggy, 2026-11-18).
 */
internal fun sameSweep(given: BSplineSurface, otherGiven: BSplineSurface, tolerance: Tolerance): Boolean {
    val a = given.asSwept(tolerance) ?: return false
    val b = otherGiven.asSwept(tolerance) ?: return false
    val along = a.sweptAlong(tolerance) ?: return false
    val otherAlong = b.sweptAlong(tolerance) ?: return false
    if ((along cross otherAlong).length > SAME_WAY) return false
    val (profile, otherProfile) = a.profile(along) to b.profile(along)
    return profile.liesOn(otherProfile, tolerance) && otherProfile.liesOn(profile, tolerance)
}

/**
 * Where [a] and [b], each a profile swept straight, both the same way, meet: along lines that way through each point
 * their profiles meet at, as two walls a file writes as B-splines standing on one floor do. Where the profiles cross
 * the walls cross along the line; where they touch, as a wall's piece made anew running back onto the wall it left,
 * the walls touch along it. Found on the profiles, as exact as their points; tracing the walls along a line they touch
 * on finds no way to go and is refused. Null where either is not so swept, or they are swept different ways, or they
 * are one sweep.
 */
internal fun sweepsMeeting(a: Surface, b: Surface, tolerance: Tolerance): SurfaceIntersection? {
    val sweptA = (a as? BSplineSurface)?.openSwept(tolerance) ?: return null
    val sweptB = (b as? BSplineSurface)?.openSwept(tolerance) ?: return null
    val along = sweptA.sweptAlong(tolerance) ?: return null
    val otherAlong = sweptB.sweptAlong(tolerance) ?: return null
    if ((along cross otherAlong).length > SAME_WAY || sameSweep(sweptA, sweptB, tolerance)) return null
    val (one, other) = sweptA.profile(along) to sweptB.profile(along)
    val lines = ProfileMeetings(one, other, along, tolerance).found()?.map { (at, touching) -> Line(at, along) to touching } ?: return null
    return SurfaceIntersection.Curves(lines.map { it.first }, touching = lines.filter { it.second }.map { it.first })
}

/**
 * Where [plane], square to the way [surface] is swept, crosses it: along the surface's profile at the plane's height,
 * exactly, as a floor meets a wall a file writes as a B-spline standing on it, where tracing finds a curve only so near
 * and the floor's edges and the wall's crossings with other walls part from it. Null where the surface is not so swept
 * or the plane is not square to it.
 */
internal fun sweepAcross(plane: Plane, surface: Surface, tolerance: Tolerance): SurfaceIntersection? {
    val swept = (surface as? BSplineSurface)?.openSwept(tolerance) ?: return null
    val along = swept.sweptAlong(tolerance) ?: return null
    if ((plane.frame.z cross along).length > SAME_WAY) return null
    val height = plane.frame.origin dot along
    val heights = swept.net.flatten().map { it dot along }
    if (height < heights.min() - tolerance.linear ||
        height > heights.max() + tolerance.linear
    ) {
        return SurfaceIntersection.Curves(emptyList())
    }
    val profile = swept.profile(along)
    return SurfaceIntersection.Curves(listOf(profile.copy(points = profile.points.map { it + along * height })))
}

/**
 * Where [curve] between [start] and [end], a spline lying flat square to the way [surface] is swept, meets it: as the
 * curve's parameters there, found on the surface's profile as [sweepsMeeting] finds walls meeting, exact where a search
 * along the curve for the surface finds a crossing at a slant only so near. A floor's edge crosses a wall standing on
 * the floor so. Null where the curve or the surface is not so, or the curve runs along the wall a stretch.
 */
internal fun sweptContact(curve: Curve, start: Double, end: Double, surface: Surface, tolerance: Tolerance): List<Double>? {
    val spline = curve as? BSplineCurve
    val surf = surface as? BSplineSurface
    if (spline == null || surf == null) return null
    val span = minOf(start, end)..maxOf(start, end)
    val box = spline.boxOver(span)
    val hullClear = box != null && surf.weights?.all { row -> row.all { it > 0.0 } } != false && !box.overlaps(surf.hull, tolerance.linear)
    if (hullClear) return emptyList()
    val swept = surf.openSwept(tolerance)
    val along = swept?.sweptAlong(tolerance)
    return if (swept == null || along == null) null else sweptContactOn(spline, span, swept, along, tolerance)
}

private fun sweptContactOn(
    spline: BSplineCurve,
    span: ClosedFloatingPointRange<Double>,
    swept: BSplineSurface,
    along: Vec3,
    tolerance: Tolerance,
): List<Double>? {
    val height = spline.points.first() dot along
    if (spline.points.any { abs((it dot along) - height) > tolerance.linear }) return null
    var minH = Double.POSITIVE_INFINITY
    var maxH = Double.NEGATIVE_INFINITY
    for (row in swept.net) {
        for (p in row) {
            val h = p dot along
            if (h < minH) minH = h
            if (h > maxH) maxH = h
        }
    }
    return if (height < minH - tolerance.linear || height > maxH + tolerance.linear) {
        emptyList()
    } else {
        ProfileMeetings(spline.copy(points = spline.points.map { flat(it, along) }), swept.profile(along), along, tolerance)
            .meetings()?.map { it.first }?.filter { it in span }?.sorted()
    }
}

/**
 * Where [one] and [other], two splines lying flat square to unit [along], cross: each as [one]'s parameter there and
 * the point; touches left out. Empty where they run along each other a stretch, which is no crossing.
 */
internal fun flatCrossings(one: BSplineCurve, other: BSplineCurve, along: Vec3, tolerance: Tolerance): List<Pair<Double, Vec3>> =
    ProfileMeetings(one, other, along, tolerance).meetings().orEmpty().filter { !it.third }.map { it.first to it.second }

/** Where [one] and [other], two curves in the plane square to unit [along], meet, each point with whether they touch there. */
private class ProfileMeetings(
    private val one: BSplineCurve,
    private val other: BSplineCurve,
    private val along: Vec3,
    private val tolerance: Tolerance,
) {
    private fun nearest(t: Double): Pair<Vec3, Double> = one.point(t).let { p -> p to other.parameter(p) }

    /** How far [one]'s point at [t] lies from [other]. */
    private fun gap(t: Double): Double = nearest(t).let { (p, s) -> p.distanceTo(other.point(s)) }

    /** Which side of [other] [one]'s point at [t] lies, and how far. */
    private fun side(t: Double): Double = nearest(t).let { (p, s) -> (p - other.point(s)) dot (along cross other.derivative(s)) }

    /** Each point the profiles meet at, with whether they touch there; null where they run along each other a stretch. */
    fun found(): List<Pair<Vec3, Boolean>>? = meetings()?.map { (_, p, touching) -> p to touching }

    /** Each place the profiles meet: [one]'s parameter there, the point, and whether they touch; null where they run along each other a stretch. */
    fun meetings(): List<Triple<Double, Vec3, Boolean>>? {
        val positive = one.weights?.all { it > 0.0 } != false && other.weights?.all { it > 0.0 } != false
        val otherHull = if (positive) Aabb.of(other.points) else null
        if (otherHull != null && !Aabb.of(one.points).overlaps(otherHull, tolerance.linear)) return emptyList()
        val ts = SplineCrossings.samples(one)
        val feet = ts.map(::nearest)
        val sides = feet.map { (p, s) -> (p - other.point(s)) dot (along cross other.derivative(s)) }
        val gaps = feet.map { (p, s) -> p.distanceTo(other.point(s)) }
        val crossed = ts.indices.toList().dropLast(1).filter { sides[it] * sides[it + 1] < 0.0 }
            .map { i -> settled(SplineCrossings.halved(ts[i], ts[i + 1], sides[i] < 0.0, ::side)) }
        val least = ts.indices.filter { i ->
            (i == 0 || gaps[i] <= gaps[i - 1]) && (i == ts.lastIndex || gaps[i] <= gaps[i + 1])
        }.mapNotNull { i ->
            val from = ts[maxOf(i - 1, 0)]
            val to = ts[minOf(i + 1, ts.lastIndex)]
            val clear = otherHull != null && one.boxOver(from..to)?.let { !it.overlaps(otherHull, tolerance.linear) } == true
            if (clear) null else least(from, to)
        }
        // Profiles that run along each other a stretch are one surface there, a coincidence and no meeting along lines.
        if (gaps.zipWithNext().any { (a, b) -> a <= tolerance.linear && b <= tolerance.linear }) return null
        // A crossing settled exactly comes before the least gap found near it, which golden steps find only so near; a
        // least gap with no crossing near, inside both profiles, is where they touch, keeping to one side. Where either
        // profile ends there, it is no touch: the wall ends on the other.
        val met = crossed.sorted().map { it to false } + least.sorted().map { it to !atAnEnd(it) }
        return met.filter { gap(it.first) <= tolerance.linear }.fold(emptyList<Triple<Double, Vec3, Boolean>>()) { kept, (t, touching) ->
            val p = one.point(t)
            if (kept.any { it.second.distanceTo(p) <= tolerance.linear }) kept else kept + Triple(t, p, touching)
        }
    }

    /**
     * The crossing near [t] settled by Newton's method on where the two profiles' points are one, to the last bits a
     * double holds: steps taken while each is smaller than the last, as they are until doubles hold no nearer point.
     * The side of a point is told by the nearest point of the other, found only so near.
     */
    private fun settled(t: Double): Double {
        var (u, v) = t to other.parameter(one.point(t))
        var last = Double.POSITIVE_INFINITY
        while (true) {
            val r = one.point(u) - other.point(v)
            val (du, dv) = one.derivative(u) to other.derivative(v) * -1.0
            val (a, b, c) = Triple(du dot du, du dot dv, dv dot dv)
            val det = a * c - b * b
            val (gu, gv) = (du dot r) to (dv dot r)
            val (stepU, stepV) = ((c * gu - b * gv) / det) to ((a * gv - b * gu) / det)
            val size = abs(stepU) + abs(stepV)
            if (det == 0.0 || !(size < last)) break
            u -= stepU
            v -= stepV
            last = size
        }
        return u.takeIf { it in one.from..one.to && v in other.from..other.to } ?: t
    }

    /** Whether [one]'s point at [t] is at an end of either profile. */
    private fun atAnEnd(t: Double): Boolean = one.point(t).let { p ->
        listOf(one.from, one.to).any { one.point(it).distanceTo(p) <= tolerance.linear } ||
            listOf(other.from, other.to).any { other.point(it).distanceTo(p) <= tolerance.linear }
    }

    /** Where [gap] is least between [from] and [to], by golden section. */
    private fun least(from: Double, to: Double): Double {
        var (a, b) = from to to
        // Narrowed until its ends lie within the resolution of each other, or doubles hold no point between.
        while (one.point(a).distanceTo(one.point(b)) > tolerance.linear && a < (a + b) / 2 && (a + b) / 2 < b) {
            val left = b - (b - a) * GOLDEN
            val right = a + (b - a) * GOLDEN
            if (gap(left) < gap(right)) b = right else a = left
        }
        return listOf(from, (a + b) / 2, to).minBy(::gap)
    }
}

/** Whether a B-spline surface is swept straight along v, along u, or neither. */
internal enum class SweepKind { NONE, ALONG_V, ALONG_U }

/** This surface with its profile along u, carried straight along v: as it is, or its two ways swapped; null where it is neither. */
private fun BSplineSurface.asSwept(tolerance: Tolerance): BSplineSurface? {
    val kind = shapeRead.swept?.takeIf { it.first == tolerance.linear }?.second ?: when {
        sweptAlong(tolerance) != null -> SweepKind.ALONG_V
        degreeU == 1 && sweptAlongU(tolerance) != null -> SweepKind.ALONG_U
        else -> SweepKind.NONE
    }.also { shapeRead.swept = tolerance.linear to it }
    return when (kind) {
        SweepKind.NONE -> null
        SweepKind.ALONG_V -> this
        SweepKind.ALONG_U -> BSplineSurface(
            degreeV,
            degreeU,
            knotsV,
            knotsU,
            net.first().indices.map { j -> net.map { it[j] } },
            weights?.let { w -> w.first().indices.map { j -> w.map { it[j] } } },
        )
    }
}

private fun BSplineSurface.sweptAlongU(tolerance: Tolerance): Vec3? {
    val cols = net.first().indices
    val along = cols.map { j -> net.last()[j] - net.first()[j] }.maxBy { it.length }
        .takeIf { it.length > tolerance.linear }?.normalized() ?: return null
    val straight = cols.all { j -> net.all { row -> flat(row[j] - net.first()[j], along).length <= tolerance.linear } }
    val alike = weights?.let { w -> cols.all { j -> w.all { row -> abs(row[j] - w.first()[j]) <= WEIGHT_ALIKE * w.first()[j] } } } ?: true
    return along.takeIf { straight && alike }
}

/**
 * This surface as [asSwept] has it, where its profile is open: a profile closed on itself meets a cut at its seam,
 * where the surface's parameters are two, and is met by tracing, which keeps them.
 */
private fun BSplineSurface.openSwept(tolerance: Tolerance): BSplineSurface? =
    asSwept(tolerance)?.takeIf { it.net.first().first().distanceTo(it.net.last().first()) > tolerance.linear }

/** The way the surface is swept straight, either way of its parameters; null where it is not so swept. */
internal fun BSplineSurface.sweepWay(tolerance: Tolerance): Vec3? = asSwept(tolerance)?.sweptAlong(tolerance)

/** The way the surface's profile along u is carried, straight and alike all along it; null where it is not so swept. */
private fun BSplineSurface.sweptAlong(tolerance: Tolerance): Vec3? {
    // Of degree one along v, each row of its net on one line the same way: however many pieces it is in along v, a
    // row's points all lie over its first, square to that way, and so does every point of the surface over its profile.
    if (degreeV != 1) return null
    val along = net.map { it.last() - it.first() }.maxBy { it.length }.takeIf { it.length > tolerance.linear }?.normalized() ?: return null
    val straight = net.all { row -> row.all { flat(it - row.first(), along).length <= tolerance.linear } }
    val alike = weights?.all { row -> row.all { abs(it - row.first()) <= WEIGHT_ALIKE * row.first() } } ?: true
    return along.takeIf { straight && alike }
}

/** The surface's first row, the profile it carries, flattened square to [along]: the curve every line of it crosses. */
private fun BSplineSurface.profile(along: Vec3): BSplineCurve =
    BSplineCurve(degreeU, knotsU, net.map { flat(it[0], along) }, weights?.map { it[0] })

/** Whether points spread along each piece of this curve all lie on [other]. */
private fun BSplineCurve.liesOn(other: BSplineCurve, tolerance: Tolerance): Boolean = knots.distinct().zipWithNext().all { (from, to) ->
    (0 until SAMPLES_PER_PIECE).all { i ->
        val p = point(from + (to - from) * (i + HALF) / SAMPLES_PER_PIECE)
        other.point(other.parameter(p)).distanceTo(p) <= tolerance.linear
    }
}

/** [step] with its part along unit [along] taken out. */
private fun flat(step: Vec3, along: Vec3): Vec3 = step - along * (step dot along)

/** The most the sine between two sweeps' ways may be for them to be one way. */
private const val SAME_WAY = 1e-9

/** The share two weights may differ by and be one. */
private const val WEIGHT_ALIKE = 1e-9

/** How many points of each piece of a profile are looked for on the other. */
private const val SAMPLES_PER_PIECE = 4

private const val HALF = 0.5

/** The golden ratio's share, by which a golden-section search narrows its span each step. */
private val GOLDEN = (sqrt(5.0) - 1.0) / 2.0
