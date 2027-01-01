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
    // Translating the whole profile preserves its normals, so its offset has the same straight rulings.
    internal val extruded by lazy {
        base.degreeV == 1 && base.net.first().size == 2 && base.weights == null && base.net.run {
            val step = first().last() - first().first()
            step.length > 0.0 && all { it.last() - it.first() == step }
        }
    }

    override val periodU: Double? get() = base.periodU

    override val periodV: Double? get() = base.periodV

    override fun point(uv: Vec2): Vec3 = point(uv.x, uv.y)

    /** As [point], taking the parameters as numbers so hot loops make no [Vec2]. */
    internal fun point(u: Double, v: Double): Vec3 =
        evaluated?.takeIf { it.uv.x == u && it.uv.y == v }?.point ?: base.offsetPointAt(u, v, distance)

    /** The offset's point, derivatives, normal and base point at the parameters last evaluated ([evaluated]). */
    private var evaluated: Evaluated? = null

    /** The base's normal, turned where the offset has passed a centre of curvature one way and not the other. */
    override fun normal(uv: Vec2): Vec3 = evaluated(uv).normal

    /** As [normal], taking the parameters as numbers so hot loops make no [Vec2]. */
    internal fun normal(u: Double, v: Double): Vec3 =
        evaluated?.takeIf { it.uv.x == u && it.uv.y == v }?.normal ?: evaluated(Vec2(u, v)).normal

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
    internal fun followed(p: Vec3, near: Vec2): Vec2 {
        if (evaluated?.uv != near) {
            val held = followedFrom
            if (held?.uv == near) evaluated = held else followedFrom = evaluated(near)
        }
        return refined(near, p)
    }

    // Each projection on a trace piece starts at the same knot, then follows the last step's foot.
    private var followedFrom: Evaluated? = null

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
    internal val bends: SurfaceBends by lazy { base.bends.offset(distance, trimmed) }

    /** Set before [bends] is read where the offset is made to trim a face's rim: its folds then count only near the part traced. */
    internal var trimmed: Boolean = false

    /** The bound [bends] takes for the offset's bends within [reach] of [p]. */
    internal fun bendBound(p: Vec3, reach: Double): Double = bends.bound(p, reach)

    internal val crossFloor: Double by lazy { base.crossFloor() }

    /** How many steps towards a foot were taken ([refined]): the work a settled step spares. */
    internal val steps: Long get() = stepped.count

    private val stepped = WorkCounted()

    /** Writes the offset's point and derivatives at ([u], [v]) into [into] ([Framed]) without allocating vectors. */
    internal fun framedInto(u: Double, v: Double, into: DoubleArray) {
        evaluated?.takeIf { it.uv.x == u && it.uv.y == v }?.let { cached ->
            into.put(Framed.POINT, cached.point).put(Framed.ALONG_U, cached.du).put(Framed.ALONG_V, cached.dv)
            return
        }
        val frame = offsetFrameCurrent.get()
        fillFrame(u, v, frame)
        frame.writeFramed(into)
    }

    /** Computes point, derivatives, normal and base point at [uv] in one second-order evaluation of [base]. */
    private fun evaluated(uv: Vec2): Evaluated {
        evaluated?.takeIf { it.uv == uv }?.let { return it }
        val frame = offsetFrameCurrent.get()
        fillFrame(uv.x, uv.y, frame)
        return evaluatedFrom(uv, frame).also { evaluated = it }
    }

    private fun fillFrameOrCached(u: Double, v: Double, into: OffsetFrame) {
        val cached = evaluated
        if (cached != null && cached.uv.x == u && cached.uv.y == v) {
            into.copyFrom(cached.basePoint, cached.point, cached.du, cached.dv, cached.normal)
        } else {
            fillFrame(u, v, into)
        }
    }

    private fun fillFrame(u: Double, v: Double, into: OffsetFrame) {
        val scratch = offsetCurvedScratch.get()
        base.framed(u, v, scratch, secondOrder = true)
        val bpx = scratch[CurvedAt.POINT]
        val bpy = scratch[CurvedAt.POINT + 1]
        val bpz = scratch[CurvedAt.POINT + 2]
        val ux = scratch[CurvedAt.ALONG_U]
        val uy = scratch[CurvedAt.ALONG_U + 1]
        val uz = scratch[CurvedAt.ALONG_U + 2]
        val vx = scratch[CurvedAt.ALONG_V]
        val vy = scratch[CurvedAt.ALONG_V + 1]
        val vz = scratch[CurvedAt.ALONG_V + 2]
        val cx = uy * vz - uz * vy
        val cy = uz * vx - ux * vz
        val cz = ux * vy - uy * vx
        val length = sqrt(cx * cx + cy * cy + cz * cz)
        val bnx: Double
        val bny: Double
        val bnz: Double
        if (length > crossFloor) {
            bnx = cx / length
            bny = cy / length
            bnz = cz / length
        } else {
            val normal = base.normal(Vec2(u, v))
            bnx = normal.x
            bny = normal.y
            bnz = normal.z
        }
        into.bpx = bpx
        into.bpy = bpy
        into.bpz = bpz
        into.px = bpx + bnx * distance
        into.py = bpy + bny * distance
        into.pz = bpz + bnz * distance
        if (length == 0.0) {
            into.dux = ux
            into.duy = uy
            into.duz = uz
            into.dvx = vx
            into.dvy = vy
            into.dvz = vz
        } else {
            fillOffsetDerivatives(scratch, length, into)
        }
        val odx = into.duy * into.dvz - into.duz * into.dvy
        val ody = into.duz * into.dvx - into.dux * into.dvz
        val odz = into.dux * into.dvy - into.duy * into.dvx
        val flipped = odx * bnx + ody * bny + odz * bnz < 0.0
        into.nx = if (flipped) -bnx else bnx
        into.ny = if (flipped) -bny else bny
        into.nz = if (flipped) -bnz else bnz
    }

    private fun fillOffsetDerivatives(scratch: DoubleArray, length: Double, into: OffsetFrame) {
        val ux = scratch[CurvedAt.ALONG_U]
        val uy = scratch[CurvedAt.ALONG_U + 1]
        val uz = scratch[CurvedAt.ALONG_U + 2]
        val vx = scratch[CurvedAt.ALONG_V]
        val vy = scratch[CurvedAt.ALONG_V + 1]
        val vz = scratch[CurvedAt.ALONG_V + 2]
        val unx = (uy * vz - uz * vy) / length
        val uny = (uz * vx - ux * vz) / length
        val unz = (ux * vy - uy * vx) / length
        val uux = scratch[CurvedAt.UU]
        val uuy = scratch[CurvedAt.UU + 1]
        val uuz = scratch[CurvedAt.UU + 2]
        val uvx = scratch[CurvedAt.UV]
        val uvy = scratch[CurvedAt.UV + 1]
        val uvz = scratch[CurvedAt.UV + 2]
        val vvx = scratch[CurvedAt.VV]
        val vvy = scratch[CurvedAt.VV + 1]
        val vvz = scratch[CurvedAt.VV + 2]
        val cux = (uuy * vz - uuz * vy) + (uy * uvz - uz * uvy)
        val cuy = (uuz * vx - uux * vz) + (uz * uvx - ux * uvz)
        val cuz = (uux * vy - uuy * vx) + (ux * uvy - uy * uvx)
        val cvx = (uvy * vz - uvz * vy) + (uy * vvz - uz * vvy)
        val cvy = (uvz * vx - uvx * vz) + (uz * vvx - ux * vvz)
        val cvz = (uvx * vy - uvy * vx) + (ux * vvy - uy * vvx)
        val cuDot = cux * unx + cuy * uny + cuz * unz
        val cvDot = cvx * unx + cvy * uny + cvz * unz
        into.dux = ux + ((cux - unx * cuDot) / length) * distance
        into.duy = uy + ((cuy - uny * cuDot) / length) * distance
        into.duz = uz + ((cuz - unz * cuDot) / length) * distance
        into.dvx = vx + ((cvx - unx * cvDot) / length) * distance
        into.dvy = vy + ((cvy - uny * cvDot) / length) * distance
        into.dvz = vz + ((cvz - unz * cvDot) / length) * distance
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
        if (determinant <= 0.0 || heldAt(uv.x, uv.y, whole.x, whole.y) != Held.NONE) return null
        return offsetTrials(uv, whole)
            .map { heldUv(it.x, it.y) }
            .takeWhile { evaluated(it).point.distanceTo(frame.point) > Tolerance.DEFAULT.linear }
            .firstOrNull { evaluated(it).point.distanceTo(p) < toFoot.length }
    }

    /** The parameters whole steps from [start] settle on ([refined]), or what [unsettled] makes of the last where they do not. */
    private inline fun settled(start: Vec2, p: Vec3, unsettled: (Vec2) -> Vec2): Vec2 {
        var u = start.x
        var v = start.y
        var keptU = u
        var keptV = v
        var before = Double.POSITIVE_INFINITY
        var hasWas = false
        var pinsBefore = Held.NONE
        var lastCorrection = 0.0
        var curr = offsetFrameCurrent.get()
        var prev = offsetFramePrevious.get()
        repeat(NEAREST_STEPS) {
            stepped.add()
            fillFrameOrCached(u, v, curr)
            val mx = p.x - curr.px
            val my = p.y - curr.py
            val mz = p.z - curr.pz
            val a = curr.dux * curr.dux + curr.duy * curr.duy + curr.duz * curr.duz
            val b = curr.dux * curr.dvx + curr.duy * curr.dvy + curr.duz * curr.dvz
            val c = curr.dvx * curr.dvx + curr.dvy * curr.dvy + curr.dvz * curr.dvz
            val determinant = a * c - b * b
            val r = mx * curr.dux + my * curr.duy + mz * curr.duz
            val s = mx * curr.dvx + my * curr.dvy + mz * curr.dvz
            val wholeU = u + (c * r - b * s) / determinant
            val wholeV = v + (a * s - b * r) / determinant
            val pins = heldAt(u, v, wholeU, wholeV)
            val toU = pinnedAxis(pins, Held.U, u, wholeU)
            val toV = pinnedAxis(pins, Held.V, v, wholeV)
            val stepU = toU - u
            val stepV = toV - v
            val off = if (pins == Held.NONE) r * r / a + s * s / c else stepU * stepU * a + 2 * stepU * stepV * b + stepV * stepV * c
            val sameSide = pins == pinsBefore
            if (!sameSide) before = Double.POSITIVE_INFINITY
            val stop = when {
                determinant <= 0.0 || pins == Held.BOTH -> remember(u, v, curr)
                off >= before && settledOnPrevious(hasWas, prev, curr) -> remember(keptU, keptV, prev)
                else -> null
            }
            if (stop != null) return stop
            val nextU = nextU(alongBorder(sameSide, pins, Held.V, keptV == v), keptU, u, toU, lastCorrection)
            val nextV = nextV(alongBorder(sameSide, pins, Held.U, keptU == u), keptV, v, toV, lastCorrection)
            lastCorrection = stepU + stepV
            pinsBefore = pins
            before = off
            keptU = u
            keptV = v
            hasWas = true
            if (nextU == u && nextV == v) return remember(u, v, curr)
            u = nextU
            v = nextV
            val swap = prev
            prev = curr
            curr = swap
        }
        return unsettled(Vec2(u, v))
    }

    private fun pinnedAxis(pins: Held, axis: Held, at: Double, whole: Double): Double = if (pins == axis || pins == Held.BOTH) at else whole

    private fun alongBorder(sameSide: Boolean, pins: Held, pinned: Held, stayed: Boolean): Boolean = sameSide && pins == pinned && stayed

    private fun settledOnPrevious(hasWas: Boolean, prev: OffsetFrame, curr: OffsetFrame): Boolean =
        hasWas && prev.distanceTo(curr) < Tolerance.DEFAULT.linear

    private fun remember(u: Double, v: Double, frame: OffsetFrame): Vec2 {
        val cached = evaluated
        if (cached != null && cached.uv.x == u && cached.uv.y == v) return cached.uv
        val uv = Vec2(u, v)
        evaluated = evaluatedFrom(uv, frame)
        return uv
    }

    private fun evaluatedFrom(uv: Vec2, frame: OffsetFrame): Evaluated = Evaluated(
        uv,
        Vec3(frame.bpx, frame.bpy, frame.bpz),
        Vec3(frame.px, frame.py, frame.pz),
        Vec3(frame.dux, frame.duy, frame.duz),
        Vec3(frame.dvx, frame.dvy, frame.dvz),
        Vec3(frame.nx, frame.ny, frame.nz),
    )

    private fun nextU(alongBorder: Boolean, kept: Double, at: Double, to: Double, last: Double): Double =
        if (alongBorder && periodU == null) {
            borderStep(kept, at, last, to - at, base.spanU) ?: to.coerceIn(base.spanU)
        } else {
            periodU?.let { wrapped(to, base.spanU.start, it) } ?: to.coerceIn(base.spanU)
        }

    private fun nextV(alongBorder: Boolean, kept: Double, at: Double, to: Double, last: Double): Double =
        if (alongBorder && periodV == null) {
            borderStep(kept, at, last, to - at, base.spanV) ?: to.coerceIn(base.spanV)
        } else {
            periodV?.let { wrapped(to, base.spanV.start, it) } ?: to.coerceIn(base.spanV)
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

    private fun heldAt(u: Double, v: Double, wholeU: Double, wholeV: Double): Held {
        val pinU = pinned(u, wholeU, base.spanU, periodU)
        val pinV = pinned(v, wholeV, base.spanV, periodV)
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

// Halve the unwrapped step while either parameter moves and the result is still a step.
internal fun offsetTrials(from: Vec2, whole: Vec2): Sequence<Vec2> = generateSequence(whole.takeUnless { it == from }) { previous ->
    val next = Vec2(halfway(from.x, previous.x), halfway(from.y, previous.y))
    next.takeUnless { it == from || it == previous }
}

private fun halfway(a: Double, b: Double): Double {
    val sum = a + b
    return if (sum.isFinite()) sum / 2 else a / 2 + b / 2
}

private data class OffsetQuery(val surface: OffsetSurface, val point: Vec3)

/** Recently searched offset-surface parameter feet on each thread, bounded by [MEETINGS_KEPT] and cleared on [forgetLately]. */
private val offsetParameters = perThread { Recent<OffsetQuery, Vec2>(MEETINGS_KEPT) }

private val offsetCurvedScratch = perThread { DoubleArray(CurvedAt.SIZE) }

private class OffsetFrame {
    var bpx = 0.0
    var bpy = 0.0
    var bpz = 0.0
    var px = 0.0
    var py = 0.0
    var pz = 0.0
    var dux = 0.0
    var duy = 0.0
    var duz = 0.0
    var dvx = 0.0
    var dvy = 0.0
    var dvz = 0.0
    var nx = 0.0
    var ny = 0.0
    var nz = 0.0

    fun writeFramed(into: DoubleArray) {
        into[Framed.POINT] = px
        into[Framed.POINT + 1] = py
        into[Framed.POINT + 2] = pz
        into[Framed.ALONG_U] = dux
        into[Framed.ALONG_U + 1] = duy
        into[Framed.ALONG_U + 2] = duz
        into[Framed.ALONG_V] = dvx
        into[Framed.ALONG_V + 1] = dvy
        into[Framed.ALONG_V + 2] = dvz
    }

    fun distanceTo(other: OffsetFrame): Double {
        val dx = px - other.px
        val dy = py - other.py
        val dz = pz - other.pz
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    fun copyFrom(basePoint: Vec3, point: Vec3, du: Vec3, dv: Vec3, normal: Vec3) {
        bpx = basePoint.x
        bpy = basePoint.y
        bpz = basePoint.z
        px = point.x
        py = point.y
        pz = point.z
        dux = du.x
        duy = du.y
        duz = du.z
        dvx = dv.x
        dvy = dv.y
        dvz = dv.z
        nx = normal.x
        ny = normal.y
        nz = normal.z
    }
}

private val offsetFrameCurrent = perThread { OffsetFrame() }

private val offsetFramePrevious = perThread { OffsetFrame() }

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
