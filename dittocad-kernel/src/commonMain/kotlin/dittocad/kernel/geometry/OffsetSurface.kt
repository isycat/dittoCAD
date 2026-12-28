package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/**
 * The points [distance] along the natural normal of [base] from each of its points, on the base's own parameters: a
 * wall given a thickness. Where the distance passes a centre of the base's curvature, as a thick wall's inner side
 * round a tight fillet does, the offset runs on round the far side of that centre: its normal, its derivatives crossed,
 * then runs against the base's, and its points' nearest are not the base's nearest.
 */
data class OffsetSurface(val base: BSplineSurface, val distance: Double) : Surface {
    override val periodU: Double? get() = base.periodU

    override val periodV: Double? get() = base.periodV

    override fun point(uv: Vec2): Vec3 = evaluated?.takeIf { it.uv == uv }?.point
        ?: (base.point(uv) + base.normal(uv) * distance)

    /** The offset's point, derivatives, normal and base point at the parameters last evaluated ([evaluated]). */
    private var evaluated: Evaluated? = null

    /** The base's normal, turned where the offset has passed a centre of curvature one way and not the other. */
    override fun normal(uv: Vec2): Vec3 = evaluated(uv).normal

    /**
     * The nearest of the points a step search on the offset itself settles on from the nearest of a spread of its points
     * and from the base's nearest point. Every point where the offset's distance is least is one where its base's is
     * least, most or neither, the two running square to the same normal: past a centre of curvature it is not the least.
     */
    override fun parameters(p: Vec3): Vec2 {
        knownAt(p)?.let { return it }
        val key = OffsetQuery(this, p)
        offsetParameters.get()[key]?.let { uv ->
            keepRecent(p, uv)
            return uv
        }
        return searched(p).also { known(p, it) }
    }

    private fun searched(p: Vec3): Vec2 {
        val generator = generators?.nearest(this, p)
        if (generator != null && point(generator).distanceTo(p) <= Tolerance.DEFAULT.linear) return generator
        val seed = base.movedSpread.nearest(p, distance)
        // A point the steps from the spread's nearest settle on within the tolerance of [p] is its foot: the base is not
        // searched whole as well, two whole searches of each point asked of a cup's offset walls.
        // Where [p] lies on the base itself at that foot, searching the base again yields the same foot.
        val fromSeed = seed?.let { refined(it, p) }
        val atSeed = fromSeed?.let(::evaluated)
        val within = Tolerance.DEFAULT.linear
        if (atSeed != null && (atSeed.point.distanceTo(p) <= within || atSeed.basePoint.distanceTo(p) <= within)) {
            return fromSeed
        }
        val baseUv = if (fromSeed != null) base.parametersNear(p, fromSeed, within, hint = true) else base.parameters(p)
        val fromBase = refined(baseUv, p)
        val best = if (atSeed != null && atSeed.point.distanceTo(p) <= evaluated(fromBase).point.distanceTo(p)) fromSeed else fromBase
        return if (generator == null || evaluated(best).point.distanceTo(p) <= evaluated(generator).point.distanceTo(p)) best else generator
    }

    private val generators by lazy { ConeGenerators.of(base) }

    /**
     * The parameters of [p], searched for first from [near], as a point beside it along an edge has them: where steps from
     * there come to a point of the offset [within] of [p], that is taken and the offset is not searched whole. A rim of
     * a moved face asked a whole search, the base's spread and its dips, for each of its hundreds of points, each move of
     * a range anew: gigabytes for one pick. Else as [parameters] finds them.
     */
    internal fun parametersNear(p: Vec3, near: Vec2, within: Double): Vec2 {
        if (generators != null) return parameters(p)
        return knownAt(p)
            ?: offsetParameters.get()[OffsetQuery(this, p)]?.also { keepRecent(p, it) }
            ?: refined(near, p).takeIf { evaluated(it).point.distanceTo(p) <= within }?.also { known(p, it) }
            ?: parameters(p)
    }

    /**
     * The parameters steps on the offset settle on from [near] towards [p], with no search of the whole offset: the sheet
     * of its distance a Newton search follows ([Meeting]). Kept as [p]'s own only where they lie on the offset at [p]
     * as nearly as [parameters] takes a point stepped to.
     */
    internal fun followed(p: Vec3, near: Vec2): Vec2 = refined(near, p)

    /** [p]'s parameters [uv] kept as its own where the offset's point there lies within the tolerance of it, as [searched] takes them. */
    internal fun settledAt(p: Vec3, uv: Vec2) {
        if (point(uv).distanceTo(p) <= Tolerance.DEFAULT.linear) known(p, uv)
    }

    // The last [KNOWN] points whose parameters were found, kept in fixed slots to avoid allocating per lookup.
    private val knownPoints = arrayOfNulls<Vec3>(KNOWN)
    private val knownUvs = arrayOfNulls<Vec2>(KNOWN)
    private var knownNext = 0

    private fun knownAt(p: Vec3): Vec2? {
        for (i in 0 until KNOWN) if (knownPoints[i] == p) return knownUvs[i]
        return null
    }

    private fun keepRecent(p: Vec3, uv: Vec2) {
        knownPoints[knownNext] = p
        knownUvs[knownNext] = uv
        knownNext = (knownNext + 1) % KNOWN
    }

    /** [p] has the parameters [uv], found here or as the offset's point there: asked after next, they are not searched for. */
    internal fun known(p: Vec3, uv: Vec2) {
        val kept = offsetParameters.get()
        val key = OffsetQuery(this, p)
        val cached = kept[key]
        if (cached != null) {
            keepRecent(p, cached)
            return
        }
        keepRecent(p, uv)
        kept[key] = uv
    }

    override fun signedDistance(p: Vec3): Double = parameters(p).let { uv -> evaluated(uv).let { (p - it.point) dot it.normal } }

    /** The base's derivatives and its normal's: the normal of unit length turns square to itself. */
    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> = evaluated(uv).let { it.du to it.dv }

    override fun uRate(uv: Vec2, tangent: Vec3): Double {
        val at = evaluated(uv)
        val normal = at.du cross at.dv
        return ((tangent cross at.dv) dot normal) / (normal dot normal)
    }

    override fun scan(level: Double): Scan =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "a path across an offset surface is not built yet; it is located by its parameters")

    override fun scanLevel(uv: Vec2): Double = uv.x

    // The base keeps its normal on the side it was on under a reflection, so the offset keeps its distance.
    override fun transformed(transform: Transform): OffsetSurface = OffsetSurface(base.transformed(transform), distance)

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean = other == this

    /**
     * The second derivatives of the signed distance at [p]: those of the distance along the base's normal from the
     * point it stands on, which is the offset's distance and the offset's own, turned with its normal.
     */
    internal fun distanceHessian(p: Vec3): Matrix3 {
        val uv = parameters(p)
        val at = base.curved(uv)
        val cross = at.du cross at.dv
        if (cross.length == 0.0) return Matrix3.ZERO
        val normal = cross.normalized()
        val metric = Square(at.du dot at.du, at.du dot at.dv, at.du dot at.dv, at.dv dot at.dv)
        val turn = metric.inverse() * Square(at.duu dot normal, at.duv dot normal, at.duv dot normal, at.dvv dot normal) * -1.0
        val along = (p - at.point) dot normal
        val seen = turn * (Square(1.0, 0.0, 0.0, 1.0) + turn * along).inverse() * metric.inverse()
        val sides = listOf(at.du, at.dv)
        val turnSign = if ((evaluated(uv).normal dot normal) < 0.0) -1.0 else 1.0
        return listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1).fold(Matrix3.ZERO) { sum, (i, j) ->
            sum + Matrix3.outer(sides[i], sides[j]) * seen[i, j]
        } * turnSign
    }

    /** A box holding the whole surface: its base's, grown by the distance every way. */
    internal val box: Aabb by lazy { grown(base.box) }

    /** A box the whole surface lies in, from its base's control points. */
    internal val hull: Aabb by lazy { grown(base.hull) }

    /** The ends of v along which its base is one point: the offset is one point there too, along the normal there. */
    internal val pointSides: List<Closing> by lazy {
        base.pointSides.map { Closing(it.level, point(Vec2(base.spanU.start, it.level)), it.highest) }
    }

    /** The offsets of its base's smooth pieces, kept once built so each piece keeps its computed bends. */
    internal val smoothPieces: List<OffsetSurface> by lazy {
        val pieces = base.smoothPieces
        if (pieces.size <= 1) listOf(this) else pieces.map { OffsetSurface(it, distance) }
    }

    /** Whether the segment from [origin] along unit [direction] for [length] may come within [margin] of the surface. */
    internal fun mayMeet(origin: Vec3, direction: Vec3, length: Double, margin: Double): Boolean =
        base.piecesMet(origin, direction, length, margin + abs(distance)).isNotEmpty()

    private fun grown(box: Aabb): Aabb = abs(distance).let { Vec3(it, it, it) }.let { Aabb(box.min - it, box.max + it) }

    /** How sharply the offset bends, proven: its base's bends offset ([SurfaceBends.offset]). */
    internal val bends: SurfaceBends by lazy { base.bends.offset(distance) }

    /** The bound [bends] takes for the offset's bends within [reach] of [p]. */
    internal fun bendBound(p: Vec3, reach: Double): Double = bends.bound(p, reach)

    internal val crossFloor: Double by lazy { base.crossFloor() }

    /** How many steps towards a foot were taken ([refined]): the work a settled step spares. */
    internal val steps: Long get() = stepped.count

    private val stepped = WorkCounted()

    /** Computes point, derivatives, normal and base point at [uv] in one second-order evaluation of [base]. */
    private fun evaluated(uv: Vec2): Evaluated {
        evaluated?.takeIf { it.uv == uv }?.let { return it }
        val scratch = offsetCurvedScratch.get()
        base.framed(uv.x, uv.y, scratch, secondOrder = true)
        val basePoint = Vec3(scratch[CurvedAt.POINT], scratch[CurvedAt.POINT + 1], scratch[CurvedAt.POINT + 2])
        val bdu = Vec3(scratch[CurvedAt.ALONG_U], scratch[CurvedAt.ALONG_U + 1], scratch[CurvedAt.ALONG_U + 2])
        val bdv = Vec3(scratch[CurvedAt.ALONG_V], scratch[CurvedAt.ALONG_V + 1], scratch[CurvedAt.ALONG_V + 2])
        val cross = bdu cross bdv
        val length = cross.length
        val baseNormal = if (length > crossFloor) cross / length else base.normal(uv)
        val point = basePoint + baseNormal * distance
        val du: Vec3
        val dv: Vec3
        if (length == 0.0) {
            du = bdu
            dv = bdv
        } else {
            val bduu = Vec3(scratch[CurvedAt.UU], scratch[CurvedAt.UU + 1], scratch[CurvedAt.UU + 2])
            val bduv = Vec3(scratch[CurvedAt.UV], scratch[CurvedAt.UV + 1], scratch[CurvedAt.UV + 2])
            val bdvv = Vec3(scratch[CurvedAt.VV], scratch[CurvedAt.VV + 1], scratch[CurvedAt.VV + 2])
            val unit = cross / length
            val cu = (bduu cross bdv) + (bdu cross bduv)
            val cv = (bduv cross bdv) + (bdu cross bdvv)
            val turnU = (cu - unit * (cu dot unit)) / length
            val turnV = (cv - unit * (cv dot unit)) / length
            du = bdu + turnU * distance
            dv = bdv + turnV * distance
        }
        val normal = if (((du cross dv) dot baseNormal) < 0.0) -baseNormal else baseNormal
        return Evaluated(uv, basePoint, point, du, dv, normal).also { evaluated = it }
    }

    /**
     * Gauss–Newton steps on the offset from [start] towards the foot of [p], held within the base's parameters, until a
     * step moves the point less than the linear tolerance and brings it no nearer square to the offset than the one
     * before: steps carried on from there only turned its last digits over, all the steps allowed for most points asked,
     * and the nearer of the two is kept. A step that moves it further may only be passing a turn, so stepping goes on.
     * Past a side, the foot is that of the offset carried on straight across the side, as [signedDistance] measures it,
     * and stepping settles it as nearly there: the distance moves with it at first order past a side, and a foot left
     * off by the linear tolerance kept a walk's Newton steps from settling there.
     *
     * Where the base bends more sharply than the offset is far, the offset folds back on itself, and whole steps may
     * bounce between the same places for ever: the last of them was then said to be the foot, as much as a third of a
     * millimetre from it, at no distance. There the steps go down the distance instead ([descended]).
     */
    private fun refined(start: Vec2, p: Vec3): Vec2 = settled(start, p) { last ->
        val lower = descended(last, p)
        settled(lower, p) { lower }
    }

    /** Where steps down the distance to [p] lead from [start], until none leads lower ([lowered]). */
    private fun descended(start: Vec2, p: Vec3): Vec2 = generateSequence(start) { lowered(it, p) }.last()

    /**
     * The Gauss–Newton step from [uv] towards the foot of [p], halved until it brings the offset's point nearer to [p]:
     * null where none that moves it by more than the linear tolerance does, or the step is held at a side.
     */
    private fun lowered(uv: Vec2, p: Vec3): Vec2? {
        stepped.add()
        val frame = evaluated(uv)
        val toFoot = p - frame.point
        val a = frame.du dot frame.du
        val b = frame.du dot frame.dv
        val c = frame.dv dot frame.dv
        val determinant = a * c - b * b
        val r = toFoot dot frame.du
        val s = toFoot dot frame.dv
        val whole = Vec2(uv.x + (c * r - b * s) / determinant, uv.y + (a * s - b * r) / determinant)
        if (determinant <= 0.0 || heldAt(uv, whole.x, whole.y) != Held.NONE) return null
        return generateSequence(whole) { Vec2((uv.x + it.x) / 2, (uv.y + it.y) / 2) }
            .map { heldUv(it.x, it.y) }
            .takeWhile { evaluated(it).point.distanceTo(frame.point) > Tolerance.DEFAULT.linear }
            .firstOrNull { evaluated(it).point.distanceTo(p) < toFoot.length }
    }

    /** The parameters whole steps from [start] settle on ([refined]), or what [unsettled] makes of the last where they do not. */
    private inline fun settled(start: Vec2, p: Vec3, unsettled: (Vec2) -> Vec2): Vec2 {
        var uv = start
        var kept = start
        var before = Double.POSITIVE_INFINITY
        var was: Vec3? = null
        var pinsBefore = Held.NONE
        var lastCorrection = 0.0
        repeat(NEAREST_STEPS) {
            stepped.add()
            val frame = evaluated(uv)
            val du = frame.du
            val dv = frame.dv
            val at = frame.point
            val mx = p.x - at.x
            val my = p.y - at.y
            val mz = p.z - at.z
            val a = du.x * du.x + du.y * du.y + du.z * du.z
            val b = du.x * dv.x + du.y * dv.y + du.z * dv.z
            val c = dv.x * dv.x + dv.y * dv.y + dv.z * dv.z
            val determinant = a * c - b * b
            val r = mx * du.x + my * du.y + mz * du.z
            val s = mx * dv.x + my * dv.y + mz * dv.z
            val wholeU = uv.x + (c * r - b * s) / determinant
            val wholeV = uv.y + (a * s - b * r) / determinant
            val pins = heldAt(uv, wholeU, wholeV)
            val toU = if (pins == Held.U || pins == Held.BOTH) uv.x else wholeU
            val toV = if (pins == Held.V || pins == Held.BOTH) uv.y else wholeV
            val stepU = toU - uv.x
            val stepV = toV - uv.y
            val off = if (pins == Held.NONE) r * r / a + s * s / c else stepU * stepU * a + 2 * stepU * stepV * b + stepV * stepV * c
            val sameSide = pins == pinsBefore
            if (!sameSide) before = Double.POSITIVE_INFINITY
            val stop = when {
                determinant <= 0.0 || pins == Held.BOTH -> uv
                off >= before && (was?.distanceTo(at) ?: before) < Tolerance.DEFAULT.linear -> kept
                else -> null
            }
            if (stop != null) return stop
            val next = if (sameSide) pins.alongSide(kept, uv, toU, toV, lastCorrection) else heldUv(toU, toV)
            lastCorrection = stepU + stepV
            pinsBefore = pins
            before = off
            kept = uv
            was = at
            if (next == uv) return uv
            uv = next
        }
        return unsettled(uv)
    }

    private fun Held.alongSide(kept: Vec2, uv: Vec2, toU: Double, toV: Double, last: Double): Vec2 = when {
        this == Held.U && kept.x == uv.x && periodV == null ->
            Vec2(uv.x, borderStep(kept.y, uv.y, last, toV - uv.y, base.spanV) ?: toV.coerceIn(base.spanV))
        this == Held.V && kept.y == uv.y && periodU == null ->
            Vec2(borderStep(kept.x, uv.x, last, toU - uv.x, base.spanU) ?: toU.coerceIn(base.spanU), uv.y)
        else -> heldUv(toU, toV)
    }

    // With one parameter pinned, the free correction vanishes at the foot on the extended slope.
    private fun borderStep(
        previous: Double,
        at: Double,
        last: Double,
        correction: Double,
        span: ClosedFloatingPointRange<Double>,
    ): Double? {
        if (abs(correction) >= abs(last)) return null
        val advance = correction * (at - previous) / (last - correction)
        return (at + advance).takeIf { advance * correction > 0.0 && it in span && it != at }
    }

    private fun heldAt(uv: Vec2, wholeU: Double, wholeV: Double): Held {
        val pinU = pinned(uv.x, wholeU, base.spanU, periodU)
        val pinV = pinned(uv.y, wholeV, base.spanV, periodV)
        return when {
            pinU && pinV -> Held.BOTH
            pinU -> Held.U
            pinV -> Held.V
            else -> Held.NONE
        }
    }

    private fun heldUv(toU: Double, toV: Double): Vec2 {
        val u = periodU?.let { wrapped(toU, base.spanU.start, it) } ?: toU.coerceIn(base.spanU)
        val v = periodV?.let { wrapped(toV, base.spanV.start, it) } ?: toV.coerceIn(base.spanV)
        return Vec2(u, v)
    }

    /** The parameters a step is held in at a side: [u], [v], both or neither. */
    private enum class Held { NONE, U, V, BOTH }

    /** Whether a step from [at] to [to] heads out past an end of [span] that [at] already stands on, where it does not wrap. */
    private fun pinned(at: Double, to: Double, span: ClosedFloatingPointRange<Double>, period: Double?): Boolean =
        period == null && ((at <= span.start && to < span.start) || (at >= span.endInclusive && to > span.endInclusive))

    private class Evaluated(val uv: Vec2, val basePoint: Vec3, val point: Vec3, val du: Vec3, val dv: Vec3, val normal: Vec3)

    /** A 2 × 2 matrix by its rows, `a b` over `c d`, in parts of the base's two derivatives. */
    private class Square(val a: Double, val b: Double, val c: Double, val d: Double) {
        operator fun times(other: Square) =
            Square(a * other.a + b * other.c, a * other.b + b * other.d, c * other.a + d * other.c, c * other.b + d * other.d)

        operator fun times(scale: Double) = Square(a * scale, b * scale, c * scale, d * scale)

        operator fun plus(other: Square) = Square(a + other.a, b + other.b, c + other.c, d + other.d)

        operator fun get(row: Int, column: Int): Double = if (row == 0) (if (column == 0) a else b) else (if (column == 0) c else d)

        fun inverse(): Square = (a * d - b * c).let { Square(d / it, -b / it, -c / it, a / it) }
    }

    private companion object {
        const val NEAREST_STEPS = 24
        const val KNOWN = 2
    }
}

private data class OffsetQuery(val surface: OffsetSurface, val point: Vec3)

/** Recently searched offset-surface parameter feet on each thread, bounded by [MEETINGS_KEPT] and cleared on [forgetLately]. */
private val offsetParameters = perThread { Recent<OffsetQuery, Vec2>(MEETINGS_KEPT) }

private val offsetCurvedScratch = perThread { DoubleArray(CurvedAt.SIZE) }

/**
 * The B-spline surface whose parameters this one is drawn over, with no path across it but by them: itself, or an
 * offset's base. Null for every other surface.
 */
internal val Surface.splineBase: BSplineSurface?
    get() = when (this) {
        is BSplineSurface -> this
        is OffsetSurface -> base
        else -> null
    }
