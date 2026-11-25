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
        val seed = seeds.minBy { it.second.distanceTo(p) }.first
        return listOf(seed, base.parameters(p)).map { refined(it, p) }.minBy { point(it).distanceTo(p) }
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

    /** Parameters spread through the pieces between [breaks], as many to each as its [degree] and one. */
    private fun spread(breaks: List<Double>, degree: Int): List<Double> = maxOf(SEEDS_PER_PIECE, degree + 1).let { each ->
        breaks.zipWithNext().flatMap { (from, to) -> (0 until each).map { from + (to - from) * it / each } } + breaks.last()
    }

    /** Points of the offset at a spread of its parameters. */
    private val seeds: List<Pair<Vec2, Vec3>> by lazy {
        spread(base.breaksU, base.degreeU).flatMap { u ->
            spread(base.breaksV, base.degreeV).map { v -> Vec2(u, v).let { it to point(it) } }
        }
    }

    /** How sharply the offset bends at each of a spread of its points, and near the points its base's net closes to ([SurfaceBends.read]). */
    internal val bends: SurfaceBends by lazy {
        SurfaceBends.read(spread(base.breaksU, base.degreeU), spread(base.breaksV, base.degreeV), ::bend)
    }

    /** The bound [bends] takes for the offset's bends within [reach] of [p], measured near a point its base closes to. */
    internal fun bendBound(p: Vec3, reach: Double): Double = bends.bound(p, reach) { bend(parameters(it)).bend }

    private val crossFloor: Double by lazy { base.crossFloor() }

    /**
     * The larger of the offset's two principal curvatures at [uv], whichever way each bends: each way its base bends
     * there, round a centre the distance nearer or farther, and without bound where the distance comes to that centre.
     */

    private fun bend(uv: Vec2): SurfaceBends.Bend {
        val at = base.curved(uv)
        val cross = at.du cross at.dv
        if (cross.length <= crossFloor) return SurfaceBends.Bend(point(uv), Double.NaN, true)
        val normal = cross.normalized()
        val metric = Square(at.du dot at.du, at.du dot at.dv, at.du dot at.dv, at.dv dot at.dv)
        val turn = metric.inverse() * Square(at.duu dot normal, at.duv dot normal, at.duv dot normal, at.dvv dot normal) * -1.0
        val mean = (turn.a + turn.d) / 2.0
        val apart = sqrt(maxOf(0.0, mean * mean - (turn.a * turn.d - turn.b * turn.c)))
        val sharper = listOf(mean + apart, mean - apart).maxOf { abs(it / (1.0 + it * distance)) }
        return SurfaceBends.Bend(at.point + normal * distance, sharper, false)
    }

    /** Gauss–Newton steps on the offset from [start] towards the foot of [p], held within the base's parameters. */
    private fun refined(start: Vec2, p: Vec3): Vec2 = (0 until NEAREST_STEPS).fold(start) { uv, _ ->
        val (du, dv) = derivatives(uv)
        val miss = p - point(uv)
        val (a, b, c) = Triple(du dot du, du dot dv, dv dot dv)
        val determinant = a * c - b * b
        if (determinant <= 0.0) return uv
        val (r, s) = (miss dot du) to (miss dot dv)
        val next = held(Vec2(uv.x + (c * r - b * s) / determinant, uv.y + (a * s - b * r) / determinant))
        if (next == uv) return uv
        next
    }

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
        const val SEEDS_PER_PIECE = 4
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
