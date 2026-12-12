package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The points [distance] along the natural normal of [base] from each of its points, on the base's own parameters: a
 * wall given a thickness. Where the distance passes a centre of the base's curvature, as a thick wall's inner side
 * round a tight fillet does, the offset runs on round the far side of that centre: its normal, its derivatives crossed,
 * then runs against the base's, and its points' nearest are not the base's nearest.
 */
data class OffsetSurface(val base: BSplineSurface, val distance: Double) : Surface {
    override val periodU: Double? get() = base.periodU

    override val periodV: Double? get() = base.periodV

    override fun point(uv: Vec2): Vec3 = jet?.takeIf { it.first == uv }?.second
        ?.let { at -> (at.du cross at.dv).takeIf { it.length > crossFloor }?.let { at.point + it.normalized() * distance } }
        ?: (base.point(uv) + base.normal(uv) * distance)

    /** The base at the parameters the offset's derivatives were last asked at: its point there is most often asked for next. */
    private var jet: Pair<Vec2, BSplineSurface.Curved>? = null

    /** The base's normal, turned where the offset has passed a centre of curvature one way and not the other. */
    override fun normal(uv: Vec2): Vec3 = base.normal(uv) * side(uv)

    /**
     * The nearest of the points a step search on the offset itself settles on from the nearest of a spread of its points
     * and from the base's nearest point. Every point where the offset's distance is least is one where its base's is
     * least, most or neither, the two running square to the same normal: past a centre of curvature it is not the least.
     */
    override fun parameters(p: Vec3): Vec2 = known.firstOrNull { it.first == p }?.second ?: searched(p).also { known(p, it) }

    private fun searched(p: Vec3): Vec2 {
        val seed = base.movedSpread.nearest(p, distance)
        // A point the steps from the spread's nearest settle on within the tolerance of [p] is its foot: the base is not
        // searched whole as well, two whole searches of each point asked of a cup's offset walls.
        // Off the offset, the steps from the seed are kept, not taken again beside those from the base's nearest.
        val fromSeed = seed?.let { refined(it, p) }
        if (fromSeed != null && point(fromSeed).distanceTo(p) <= Tolerance.DEFAULT.linear) return fromSeed
        return listOfNotNull(fromSeed, refined(base.parameters(p), p)).minBy { point(it).distanceTo(p) }
    }

    /**
     * The parameters of [p], searched for first from [near], as a point beside it along an edge has them: where steps from
     * there come to a point of the offset [within] of [p], that is taken and the offset is not searched whole. A rim of
     * a moved face asked a whole search, the base's spread and its dips, for each of its hundreds of points, each move of
     * a range anew: gigabytes for one pick. Else as [parameters] finds them.
     */
    internal fun parametersNear(p: Vec3, near: Vec2, within: Double): Vec2 = known.firstOrNull { it.first == p }?.second
        ?: refined(near, p).takeIf { point(it).distanceTo(p) <= within }?.also { known(p, it) }
        ?: parameters(p)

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

    /** The last [KNOWN] points whose parameters were found, with them: a step along a curve asks after its two ends in turn. */
    private var known: List<Pair<Vec3, Vec2>> = emptyList()

    /** [p] has the parameters [uv], found here or as the offset's point there: asked after next, they are not searched for. */
    internal fun known(p: Vec3, uv: Vec2) {
        known = (listOf(p to uv) + known).take(KNOWN)
    }

    override fun signedDistance(p: Vec3): Double = parameters(p).let { (p - point(it)) dot normal(it) }

    /** The base's derivatives and its normal's: the normal of unit length turns square to itself. */
    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> {
        val at = jet?.takeIf { it.first == uv }?.second ?: base.curved(uv).also { jet = uv to it }
        val cross = at.du cross at.dv
        val length = cross.length
        if (length == 0.0) return at.du to at.dv
        val normal = cross / length
        val turning = { change: Vec3 -> (change - normal * (change dot normal)) / length }
        val turnU = turning((at.duu cross at.dv) + (at.du cross at.duv))
        val turnV = turning((at.duv cross at.dv) + (at.du cross at.dvv))
        return at.du + turnU * distance to at.dv + turnV * distance
    }

    override fun uRate(uv: Vec2, tangent: Vec3): Double {
        val (du, dv) = derivatives(uv)
        val normal = du cross dv
        return ((tangent cross dv) dot normal) / (normal dot normal)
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
        return listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1).fold(Matrix3.ZERO) { sum, (i, j) ->
            sum + Matrix3.outer(sides[i], sides[j]) * seen[i, j]
        } * side(uv)
    }

    /** A box holding the whole surface: its base's, grown by the distance every way. */
    internal val box: Aabb by lazy { grown(base.box) }

    /** A box the whole surface lies in, from its base's control points. */
    internal val hull: Aabb by lazy { grown(base.hull) }

    /** The ends of v along which its base is one point: the offset is one point there too, along the normal there. */
    internal val pointSides: List<Closing> by lazy {
        base.pointSides.map { Closing(it.level, point(Vec2(base.spanU.start, it.level)), it.highest) }
    }

    /** The offsets of its base's smooth pieces. */
    internal val smoothPieces: List<OffsetSurface> get() = base.smoothPieces.map { OffsetSurface(it, distance) }

    /** Whether the segment from [origin] along unit [direction] for [length] may come within [margin] of the surface. */
    internal fun mayMeet(origin: Vec3, direction: Vec3, length: Double, margin: Double): Boolean =
        base.piecesMet(origin, direction, length, margin + abs(distance)).isNotEmpty()

    private fun grown(box: Aabb): Aabb = abs(distance).let { Vec3(it, it, it) }.let { Aabb(box.min - it, box.max + it) }

    /** -1 where the offset's derivatives cross against the base's normal, past a centre of curvature one way, else 1. */
    private fun side(uv: Vec2): Double = derivatives(uv).let { (du, dv) -> if (((du cross dv) dot base.normal(uv)) < 0.0) -1.0 else 1.0 }

    /** How sharply the offset bends, proven: its base's bends offset ([SurfaceBends.offset]). */
    internal val bends: SurfaceBends by lazy { base.bends.offset(distance) }

    /** The bound [bends] takes for the offset's bends within [reach] of [p]. */
    internal fun bendBound(p: Vec3, reach: Double): Double = bends.bound(p, reach)

    internal val crossFloor: Double by lazy { base.crossFloor() }

    /** How many steps towards a foot were taken ([refined]): the work a settled step spares. */
    internal val steps: Long get() = stepped.count

    private val stepped = WorkCounted()

    /**
     * Gauss–Newton steps on the offset from [start] towards the foot of [p], held within the base's parameters, until a
     * step moves the point less than the linear tolerance and brings it no nearer square to the offset than the one
     * before: steps carried on from there only turned its last digits over, all the steps allowed for most points asked,
     * and the nearer of the two is kept. A step that moves it further may only be passing a turn, so stepping goes on.
     * Past a side, the foot is that of the offset carried on straight across the side, as [signedDistance] measures it,
     * and stepping settles it as nearly there: the distance moves with it at first order past a side, and a foot left
     * off by the linear tolerance kept a walk's Newton steps from settling there.
     */
    private fun refined(start: Vec2, p: Vec3): Vec2 {
        var uv = start
        var kept = start
        var before = Double.POSITIVE_INFINITY
        var was: Vec3? = null
        var pinsBefore = Held.NONE
        repeat(NEAREST_STEPS) {
            stepped.add()
            val (du, dv) = derivatives(uv)
            val at = point(uv)
            val miss = p - at
            val (a, b, c) = Triple(du dot du, du dot dv, dv dot dv)
            val determinant = a * c - b * b
            val (r, s) = (miss dot du) to (miss dot dv)
            val whole = Vec2(uv.x + (c * r - b * s) / determinant, uv.y + (a * s - b * r) / determinant)
            // A step out past a side the point already stands on is held there: the whole step, cut back to the side, leaves
            // the other parameter where the step across set it.
            val pins = pinned(uv, whole)
            val to = Vec2(if (pins.u) uv.x else whole.x, if (pins.v) uv.y else whole.y)
            val step = to - uv
            // How far the miss lies off square to the offset, in parts of the derivatives' lengths; held at a side, how far the
            // step along it still goes: the foot on the offset carried on straight past that side.
            val off = if (pins == Held.NONE) r * r / a + s * s / c else step.x * step.x * a + 2 * step.x * step.y * b + step.y * step.y * c
            // Measured along other parameters than the step before's, the miss is not compared with that step's.
            if (pins != pinsBefore) before = Double.POSITIVE_INFINITY
            pinsBefore = pins
            val stop = when {
                determinant <= 0.0 || pins == Held.BOTH -> uv
                off >= before && (was?.distanceTo(at) ?: before) < Tolerance.DEFAULT.linear -> kept
                else -> null
            }
            if (stop != null) return stop
            before = off
            kept = uv
            was = at
            val next = held(to)
            if (next == uv) return uv
            uv = next
        }
        return uv
    }

    /** Which parameters a step from [at] to [to] carries out past a side [at] already stands on, to be held there. */
    private fun pinned(at: Vec2, to: Vec2): Held {
        val (u, v) = pinned(at.x, to.x, base.spanU, periodU) to pinned(at.y, to.y, base.spanV, periodV)
        return when {
            u && v -> Held.BOTH
            u -> Held.U
            v -> Held.V
            else -> Held.NONE
        }
    }

    /** The parameters a step is held in at a side: [u], [v], both or neither. */
    private enum class Held(val u: Boolean, val v: Boolean) { NONE(false, false), U(true, false), V(false, true), BOTH(true, true) }

    /** Whether a step from [at] to [to] heads out past an end of [span] that [at] already stands on, where it does not wrap. */
    private fun pinned(at: Double, to: Double, span: ClosedFloatingPointRange<Double>, period: Double?): Boolean =
        period == null && ((at <= span.start && to < span.start) || (at >= span.endInclusive && to > span.endInclusive))

    private fun held(uv: Vec2): Vec2 {
        val (spanU, spanV) = base.spanU to base.spanV
        val u = periodU?.let { wrapped(uv.x, spanU.start, it) } ?: uv.x.coerceIn(spanU)
        val v = periodV?.let { wrapped(uv.y, spanV.start, it) } ?: uv.y.coerceIn(spanV)
        return Vec2(u, v)
    }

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
