package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Where a chamfer of [distance] cuts [surface] beside the curve [edge]: in the edge's normal plane at each parameter,
 * the point of the surface at that distance from the edge, on the surface's side of it: along the surface's normal
 * crossed with the edge's direction, times [side]. The parameter is the edge's, so two such curves pair point for point
 * across a chamfer. Beside an edge that neither closes nor ends, as a line, or beside part of one that closes, it
 * runs [within] a stretch of the edge's parameter.
 */
class NormalFoot internal constructor(
    val edge: Curve,
    val surface: Surface,
    val distance: Double,
    internal val side: Double,
    private val within: ClosedFloatingPointRange<Double>? = null,
) : Curve {
    override val period: Double? get() = edge.period?.takeUnless { within != null && within.endInclusive - within.start < it }

    override fun point(t: Double): Vec3 = foot(t)

    // The last foot found, at its parameter: a point and its tangent are asked at one parameter in turn, and each solves for it.
    private var lastFoot: Pair<Double, Vec3>? = null

    private fun foot(t: Double): Vec3 = lastFoot?.takeIf { it.first == t }?.second ?: solvedFoot(t).also { lastFoot = t to it }

    /** Newton's method on the surface, the normal plane and the sphere of the distance about the edge's point. */
    private fun solvedFoot(t: Double): Vec3 {
        RuledWork.feet += 1
        val along = edgeAt(t)
        val centre = along.point
        val tangent = along.velocity.takeIf { it.length > 0.0 }?.normalized()
            ?: fail(FailureKind.INVALID_INPUT, "a chamfer's edge has no direction at a point", listOf(centre))
        var p = centre + across(along) * distance
        val distSq = distance * distance
        repeat(STEPS) {
            val ox = p.x - centre.x
            val oy = p.y - centre.y
            val oz = p.z - centre.z
            val step = solve(
                surface.gradient(p),
                tangent,
                Vec3(ox * 2.0, oy * 2.0, oz * 2.0),
                Vec3(
                    surface.signedDistance(p),
                    ox * tangent.x + oy * tangent.y + oz * tangent.z,
                    ox * ox + oy * oy + oz * oz - distSq,
                ),
            )
            val next = Vec3(p.x - step.x, p.y - step.y, p.z - step.z)
            if (next.isFinite && step.length <= SETTLED * (1.0 + next.largestComponent)) return next
            p = next
        }
        fail(
            FailureKind.INVALID_INPUT,
            "a chamfer's distance does not fit on a face beside its edge",
            listOf(centre),
            remedy = "use a smaller distance",
        )
    }

    /** The direction from the edge's point [along] into the surface, square to the edge: the side the foot lies on. */
    private fun across(along: EdgeAt): Vec3 {
        val square = surface.gradient(along.point) cross along.velocity
        if (!(square.length > 0.0)) {
            fail(FailureKind.INVALID_INPUT, "a chamfer's edge runs along the normal of a face beside it", listOf(along.point))
        }
        return square.normalized() * side
    }

    /** The edge's point and velocity at one parameter. */
    private class EdgeAt(val t: Double, val point: Vec3, val velocity: Vec3)

    // The edge at the last parameter asked: a foot and its tangent each need it, and a traced edge finds both by projection.
    private var lastEdge: EdgeAt? = null

    private fun edgeAt(t: Double): EdgeAt =
        lastEdge?.takeIf { it.t == t } ?: EdgeAt(t, edge.point(t), edge.derivative(t)).also { lastEdge = it }

    // The last tangent found, at its parameter: a ruled face between two cuts asks each for it, and a cutter's side
    // standing on one asks it again.
    private var lastRate: Pair<Double, Vec3>? = null

    /** Differentiating the three conditions: the foot stays on the surface, in the turning normal plane, at the distance. */
    override fun derivative(t: Double): Vec3 = lastRate?.takeIf { it.first == t }?.second ?: solvedRate(t).also { lastRate = t to it }

    private fun solvedRate(t: Double): Vec3 {
        RuledWork.rates += 1
        val p = foot(t)
        val along = edgeAt(t)
        val centre = along.point
        val velocity = along.velocity
        val speed = velocity.length
        val tangent = velocity / speed
        val turn = edge.curvature(t) * speed
        val rates = Vec3(0.0, -(velocity dot tangent) + ((p - centre) dot turn), -2.0 * ((p - centre) dot velocity))
        return -solve(surface.gradient(p), tangent, (p - centre) * 2.0, rates)
    }

    /**
     * The parameter of the edge's point in whose normal plane [p] lies. A B-spline edge's own nearest point stops at its
     * ends, where a cut running on past them does not: there the normal plane is found by Newton's method from it.
     */
    override fun parameter(p: Vec3): Double {
        val start = edge.parameter(p).let { if (period == null) nearStretch(it) else it }
        val spline = edge as? BSplineCurve ?: return start
        var t = start
        var steps = 0
        while (steps++ < STEPS) {
            val pt = spline.point(t)
            val ox = p.x - pt.x
            val oy = p.y - pt.y
            val oz = p.z - pt.z
            val tangent = spline.derivative(t)
            val second = spline.secondDerivative(t)
            val rate = (ox * second.x + oy * second.y + oz * second.z) - (tangent dot tangent)
            if (rate == 0.0) break
            val delta = (ox * tangent.x + oy * tangent.y + oz * tangent.z) / rate
            t -= delta
            if (delta == 0.0) break
        }
        return t
    }

    /** Grown by [by], running by its edge's parameter as that grows, the stretch it was given with it. */
    internal fun grown(by: Similarity): GrownCurve? {
        val grownEdge = by.curve(edge) ?: return null
        val grownSurface = by.surface(surface) ?: return null
        val stretch = within?.let { it.start * grownEdge.rate..it.endInclusive * grownEdge.rate }
        return GrownCurve(NormalFoot(grownEdge.curve, grownSurface, by.length(distance), side, stretch), grownEdge.rate)
    }

    // A reflection turns the cross product round; the surface's normal it is taken with moves as it was.
    override fun transformed(transform: Transform) = NormalFoot(
        edge.transformed(transform),
        surface.transformed(transform),
        distance,
        if (transform.reflects) -side else side,
        within,
    )

    /** Where the foot runs by the edge's parameter: the stretch it was given, a whole turn of a closed curve, or all of a traced one. */
    private val stretch: ClosedFloatingPointRange<Double> by lazy {
        within ?: edge.period?.let { 0.0..it } ?: when (edge) {
            is IntersectionCurve -> 0.0..edge.trace.lengths.last()
            is TouchingBranch -> 0.0..edge.span
            is BSplineCurve -> edge.knots.first()..edge.knots.last()
            else -> fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "chamfers along an open ${edge::class.simpleName} are not built yet",
                listOf(edge.point(0.0)),
            )
        }
    }

    /**
     * Where the foot runs, a quarter of its stretch on past either end, or as far as it lies from the edge where that is
     * more, as beside a short edge that ends in an inside corner: on an edge that does not close, or over the
     * stretch it was given of one that does, as a chamfer carried past a seam onto a face that lies beside only part of
     * the edge's turn; null over a whole turn.
     */
    internal val open: ClosedFloatingPointRange<Double>? by lazy {
        if (onSplineArc) return@lazy within
        stretch.takeIf { edge.period == null || within != null }?.let {
            val quarter = (it.endInclusive - it.start) * OPEN_REACH
            val past = { end: Double -> maxOf(quarter, distance / edge.derivative(end).length) }
            it.start - past(it.start)..it.endInclusive + past(it.endInclusive)
        }
    }

    // A circular edge continues past the spline patch that supports its contact.
    internal val onSplineArc: Boolean get() = within != null && edge is Circle && surface is BSplineSurface

    /** [u] held where the foot runs, brought first round the turn of a closed edge to the side of it nearer that stretch. */
    internal fun held(u: Double): Double = open?.let { nearStretch(u).coerceIn(it) } ?: u

    private fun nearStretch(u: Double): Double {
        val turn = edge.period ?: return u
        val span = within ?: return u
        return wrapped(u, (span.start + span.endInclusive - turn) / 2, turn)
    }

    /**
     * The span of the edge's parameter after which the foot comes round to where it started, beside the whole of an
     * edge that closes: a periodic curve's period, or the knots' span of a B-spline whose ends meet. Null beside an
     * edge that does not close, or beside part of one.
     */
    internal val turn: Double? by lazy {
        period
            ?: (edge as? BSplineCurve)?.takeIf {
                within == null && it.point(it.from).distanceTo(it.point(it.to)) <= Tolerance.DEFAULT.linear
            }
                ?.let { it.to - it.from }
    }

    /** Where the edge's parameter starts a turn: zero on a periodic curve, else the start of its stretch. */
    internal val turnStart: Double get() = if (period != null) 0.0 else stretch.start

    /** How far the edge's parameter runs over a whole turn of a closed curve, else over the foot's stretch: what its chords are counted against. */
    internal val reach: Double get() = period ?: (stretch.endInclusive - stretch.start)

    /** Where the tangent's share along [axis] changes sign, bracketed between evenly spread parameters of the edge's reach. */
    override fun extremes(axis: Vec3): List<Double> = sampledExtremes(listOf(axis), stretch, EXTREME_SAMPLES, ::derivative).single()

    /** Those along each of [axes], as an edge's box asks: the tangent at each place sampled, a solved foot, measured once for all. */
    override fun extremes(axes: List<Vec3>, from: Double, to: Double): List<Double> =
        sampledExtremes(axes, stretch, EXTREME_SAMPLES, ::derivative).flatMap { along ->
            along.map { t -> period?.let { wrapped(t, from, it) } ?: t }.filter { it > from && it < to }.sorted()
        }

    override fun coincidesWith(other: Curve, tolerance: Tolerance): Boolean = other === this ||
        (
            other is NormalFoot && edge.coincidesWith(other.edge, tolerance) && abs(distance - other.distance) <= tolerance.linear &&
                surface == other.surface
            )

    override fun toString(): String = "NormalFoot($distance from $edge on ${surface::class.simpleName})"

    private companion object {
        const val STEPS = 40
        const val SETTLED = 1e-12
        const val EXTREME_SAMPLES = 128
        const val OPEN_REACH = 0.25
    }
}

/** The solution x of the 3 × 3 system whose rows are [a], [b] and [c], with right-hand side [rhs]. */
private fun solve(a: Vec3, b: Vec3, c: Vec3, rhs: Vec3): Vec3 {
    val bcx = b.y * c.z - b.z * c.y
    val bcy = b.z * c.x - b.x * c.z
    val bcz = b.x * c.y - b.y * c.x
    val determinant = a.x * bcx + a.y * bcy + a.z * bcz
    val cax = c.y * a.z - c.z * a.y
    val cay = c.z * a.x - c.x * a.z
    val caz = c.x * a.y - c.y * a.x
    val abx = a.y * b.z - a.z * b.y
    val aby = a.z * b.x - a.x * b.z
    val abz = a.x * b.y - a.y * b.x
    return Vec3(
        (bcx * rhs.x + cax * rhs.y + abx * rhs.z) / determinant,
        (bcy * rhs.x + cay * rhs.y + aby * rhs.z) / determinant,
        (bcz * rhs.x + caz * rhs.y + abz * rhs.z) / determinant,
    )
}

/**
 * The surface of straight segments from each point of [first] to the point of [second] at the same parameter: a chamfer
 * along a curved edge. u is the curves' parameter, v runs from 0 on [first] to 1 on [second]; the natural normal is
 * the u and v derivatives crossed.
 */
data class Ruled(val first: Curve, val second: Curve, val within: ClosedFloatingPointRange<Double>? = null) : Surface {
    override val periodU: Double? get() = first.period ?: (first as? NormalFoot)?.turn

    /** Where u starts a turn of the curves, where they close. */
    private val turnStart: Double get() = (first as? NormalFoot)?.turnStart ?: 0.0

    /** The two curves at one parameter: their points, or their derivatives. */
    private class Pair2(val u: Double, val first: Vec3, val second: Vec3)

    // The last segment asked for and the last rates, one of each: a face is measured and meshed along one segment at a
    // time, and the curves, a chamfer's cuts, are found by a search each time they are asked.
    private var segment: Pair2? = null
    private var rates: Pair2? = null

    private val chordFirst = (first as? ChordSide)?.takeIf { it.contact === second }
    private val chordSecond = (second as? ChordSide)?.takeIf { it.contact === first }
    private val contactFirst = first as? ContactCurve
    private val contactSecond = second as? ContactCurve

    private fun segmentAt(u: Double): Pair2 = segment?.takeIf { it.u == u } ?: run {
        val a: Vec3
        val b: Vec3
        when {
            chordSecond != null -> {
                a = first.point(u)
                b = chordSecond.pointWithContact(u, a)
            }
            chordFirst != null -> {
                b = second.point(u)
                a = chordFirst.pointWithContact(u, b)
            }
            else -> {
                a = first.point(u)
                b = second.point(u)
            }
        }
        Pair2(u, a, b).also { segment = it }
    }

    private fun ratesAt(u: Double): Pair2 = rates?.takeIf { it.u == u } ?: run {
        val da: Vec3
        val db: Vec3
        when {
            chordSecond != null -> {
                da = first.derivative(u)
                db = chordSecond.derivativeWithContact(u, da)
            }
            chordFirst != null -> {
                db = second.derivative(u)
                da = chordFirst.derivativeWithContact(u, db)
            }
            else -> {
                da = first.derivative(u)
                db = second.derivative(u)
            }
        }
        Pair2(u, da, db).also { rates = it }
    }

    override fun point(uv: Vec2): Vec3 {
        val ends = segmentAt(uv.x)
        val a = ends.first
        val b = ends.second
        val v = uv.y
        return Vec3(a.x + (b.x - a.x) * v, a.y + (b.y - a.y) * v, a.z + (b.z - a.z) * v)
    }

    override fun derivatives(uv: Vec2): Pair<Vec3, Vec3> {
        val ends = segmentAt(uv.x)
        val turning = ratesAt(uv.x)
        val t1 = turning.first
        val t2 = turning.second
        val v = uv.y
        val oneMinusV = 1.0 - v
        val du = Vec3(t1.x * oneMinusV + t2.x * v, t1.y * oneMinusV + t2.y * v, t1.z * oneMinusV + t2.z * v)
        val dv = Vec3(ends.second.x - ends.first.x, ends.second.y - ends.first.y, ends.second.z - ends.first.z)
        return du to dv
    }

    /**
     * The derivatives crossed. Where the ruling has no length, as where a chamfer runs out to nothing at a point, the
     * ruling's way is that of the rulings beside it, on the side they have a length: the surface there is their limit.
     */
    override fun normal(uv: Vec2): Vec3 = derivatives(uv).let { (du, dv) ->
        if (dv.length > NO_RULING * (1.0 + du.length)) {
            return (du cross dv).takeIf { it.length > NO_RULING * (1.0 + du.length) * (1.0 + dv.length) }?.normalized() ?: limitNormal(uv)
        }
        // The rulings grow from nothing as fast as the curves part, which may be slowly: steps out double until one has a length.
        val beside = generateSequence(ACCELERATION_STEP * (1.0 + abs(uv.x))) { it * 2 }.take(SEARCH_DOUBLINGS).map { step ->
            listOf(uv.x - step, uv.x + step).map { u -> first.point(u).let { second.point(u) - it } }.maxBy { it.length }
        }.firstOrNull { it.length > NO_RULING * (1.0 + du.length) } ?: dv
        (du cross beside).takeIf { it.length > NO_RULING * (1.0 + du.length) * (1.0 + beside.length) }?.normalized() ?: limitNormal(uv)
    }

    /**
     * The normal where the surface has none of its own, the curves standing still or running along the ruling there:
     * the limit of the normals beside it, where the two sides agree on it. Where they point apart the surface folds
     * back on itself there and has no one normal.
     */
    private fun limitNormal(uv: Vec2): Vec3 {
        val sides = listOf(-1.0, 1.0).map { side ->
            generateSequence(ACCELERATION_STEP * (1.0 + abs(uv.x))) { it * 2 }.take(SEARCH_DOUBLINGS).map { step ->
                derivatives(Vec2(uv.x + side * step, uv.y)).let { (du, dv) -> du cross dv }
            }.firstOrNull { it.length > NO_RULING }?.normalized()
        }
        val (before, after) = sides
        return when {
            before != null && after != null && (before dot after) > 0.0 -> (before + after).normalized()
            before != null && after == null -> before
            after != null && before == null -> after
            else -> fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ruled surface folds back on itself", listOf(point(uv)))
        }
    }

    /** A point whose parameters were found, with them and the length of the ruling there. */
    private class Located(val p: Vec3, val uv: Vec2, val ruling: Double)

    // The last point whose parameters were found: a trace asks a point's distance and then its normal, and steps on to
    // the next point a small way off.
    private var located: Located? = null

    override fun parameters(p: Vec3): Vec2 {
        val last = located
        last?.takeIf { it.p == p }?.let { return it.uv }
        val near = last?.takeIf { it.p.distanceTo(p) <= it.ruling * WARM_REACH }
        val warm = near?.let { searched(p, it.uv.x, it.uv.y, onlySettled = true) }
        val found = warm ?: startAndSearch(p)
        located = Located(p, found, segmentAt(found.x).let { it.second.distanceTo(it.first) })
        return found
    }

    /**
     * Where a search for [p] starts: on the segment through the first curve's nearest parameter, unless that lies
     * past where the face runs ([within]), as the nearest point of curves that run on round a loop may lie by another
     * face; then on the nearest of segments spread over the face's stretch.
     */
    private fun startAndSearch(p: Vec3): Vec2 {
        val u = when (first) {
            is ChordSide -> first.roughParameter(p)
            is ContactCurve -> first.roughParameter(p)
            else -> first.parameter(p)
        }
        val kept = held(u)
        var startU = kept
        val range = within
        if (range != null && wrappedNear(u) != kept) {
            var bestDist = Double.POSITIVE_INFINITY
            val span = range.endInclusive - range.start
            for (i in 0..WITHIN_SEEDS) {
                val at = range.start + span * i / WITHIN_SEEDS
                val v = along(at, p).coerceIn(0.0, 1.0)
                val ends = segmentAt(at)
                val dx = ends.first.x + (ends.second.x - ends.first.x) * v - p.x
                val dy = ends.first.y + (ends.second.y - ends.first.y) * v - p.y
                val dz = ends.first.z + (ends.second.z - ends.first.z) * v - p.z
                val distSq = dx * dx + dy * dy + dz * dz
                if (distSq < bestDist) {
                    bestDist = distSq
                    startU = at
                }
            }
        }
        return checkNotNull(searched(p, startU, along(startU, p), onlySettled = false))
    }

    /**
     * How far [p] lies past the face the surface was made for, where it was given where that runs ([within]): from the
     * nearest point of its rulings over that stretch and between its two curves, along the surface's slope there, as
     * past a B-spline's border. Nothing within it, or where no stretch is given. The curves run on past it, round a
     * loop or into where a ball would touch another face, and the rulings run on past either curve to where they
     * may cross: what is wanted of the surface is near the face.
     */
    internal fun beyondFace(p: Vec3): Double {
        val range = within ?: railsRun() ?: return pastCuts(p)
        val uv = parameters(p)
        val held = Vec2(wrappedNear(uv.x).coerceIn(range), uv.y.coerceIn(0.0, 1.0))
        val offset = p - point(held)
        val normal = normal(held)
        return (offset - normal * (offset dot normal)).length
    }

    /**
     * How far [p] lies past where a chamfer's surface is searched, along its slope there: past the first or last ruling
     * its cuts have along an edge that does not close ([NormalFoot.open]), or further along a ruling than [across]
     * holds it. Nothing within. A point out there is found on the end it lies past, which it would else be taken to lie
     * on, so that a curve followed over that end would go on along it in ever shorter steps.
     */
    private fun pastCuts(p: Vec3): Double {
        val cut = foot ?: return 0.0
        val uv = parameters(p)
        val along = cut.open?.let { uv.x > it.start && uv.x < it.endInclusive } ?: true
        if (along && uv.y > -ACROSS_REACH && uv.y < 1.0 + ACROSS_REACH) return 0.0
        val (offset, normal) = (p - point(uv)) to normal(uv)
        return (offset - normal * (offset dot normal)).length
    }

    /**
     * Where both curves run, where a curve is a contact along an open spine ([ContactCurve.held]): past its end it has
     * no points, and the surface none. Null where neither says.
     */
    private val railsSpan: ClosedFloatingPointRange<Double>? by lazy {
        val a = contactFirst?.openSpan()
        val b = contactSecond?.openSpan()
        when {
            a != null && b != null -> max(a.first, b.first)..min(a.second, b.second)
            a != null -> a.first..a.second
            b != null -> b.first..b.second
            else -> null
        }
    }

    private fun railsRun(): ClosedFloatingPointRange<Double>? = railsSpan

    /** Where a search holds the curves' parameter ([held]), as far as it is known: the stretch its rulings are had over. */
    internal val runs: ClosedFloatingPointRange<Double>? get() = tabledStretch ?: railsRun()

    /** [u] brought round a closed curve's turn to the side nearer where the face runs. */
    private fun wrappedNear(u: Double): Double = within?.let { range ->
        periodU?.let { wrapped(u, (range.start + range.endInclusive) / 2 - it / 2, it) }
    } ?: u

    /**
     * Newton's steps from [start], and whether a step came to move the point less than [SETTLED]. A start taken from
     * a point found a small way off that does not settle so is dropped for one from the segment through the first
     * curve's nearest parameter, as is taken for every point not so near the last: what is found does not hang on what
     * was asked before. Each step counts how the surface bends towards the point or away, the miss along its second
     * derivatives: across the rulings as the rates of the two curves differ, and along them by how the rate along u
     * changed over the last step, the curves' acceleration having no closed form. Without that a point as far off as
     * a chamfer is wide is closed in on by a fixed share a step, and over a third of the searches had not settled in
     * eight steps.
     */
    private fun searched(p: Vec3, startU: Double, startV: Double, onlySettled: Boolean): Vec2? = withRuledSearch { state ->
        state.reset(startU, startV)
        val scale = SETTLED * (1.0 + p.largestComponent)
        var settled = false
        var steps = 0
        while (steps++ < NEAREST_STEPS) {
            RuledWork.steps += 1
            if (!solveStep(p, state)) break
            val done = advanceStep(p, state, scale)
            settled = state.settled
            if (done) break
        }
        if (onlySettled && !settled) null else Vec2(periodU?.let { wrapped(state.u, turnStart, it) } ?: state.u, across(state.v))
    }

    private fun solveStep(p: Vec3, s: RuledSearch): Boolean {
        val ends = segmentAt(s.u)
        val turning = ratesAt(s.u)
        val dvx = ends.second.x - ends.first.x
        val dvy = ends.second.y - ends.first.y
        val dvz = ends.second.z - ends.first.z
        val oneMinusV = 1.0 - s.v
        val dux = turning.first.x * oneMinusV + turning.second.x * s.v
        val duy = turning.first.y * oneMinusV + turning.second.y * s.v
        val duz = turning.first.z * oneMinusV + turning.second.z * s.v
        val twistX = turning.second.x - turning.first.x
        val twistY = turning.second.y - turning.first.y
        val twistZ = turning.second.z - turning.first.z
        if (s.hasLast && abs(s.lastAlongU) > TINY_STEP * (1.0 + abs(s.u))) {
            s.hasBend = true
            s.bendX = (dux - s.lastDux - twistX * s.lastAlongV) / s.lastAlongU
            s.bendY = (duy - s.lastDuy - twistY * s.lastAlongV) / s.lastAlongU
            s.bendZ = (duz - s.lastDuz - twistZ * s.lastAlongV) / s.lastAlongU
        }
        val mx = p.x - (ends.first.x + dvx * s.v)
        val my = p.y - (ends.first.y + dvy * s.v)
        val mz = p.z - (ends.first.z + dvz * s.v)
        val r = mx * dux + my * duy + mz * duz
        val sv = mx * dvx + my * dvy + mz * dvz
        val a = dux * dux + duy * duy + duz * duz
        val b = dux * dvx + duy * dvy + duz * dvz
        val c = dvx * dvx + dvy * dvy + dvz * dvz
        val bending = if (s.hasBend) mx * s.bendX + my * s.bendY + mz * s.bendZ else 0.0
        val twisting = mx * twistX + my * twistY + mz * twistZ
        val near = abs(bending) <= a * NEAR_SHARE && abs(twisting) <= sqrt(a * c) * NEAR_SHARE
        val ma = if (near) a - bending else a
        val mb = if (near) b - twisting else b
        val determinant = ma * c - mb * mb
        if (determinant <= 0.0 || ma <= 0.0) return false
        s.dux = dux
        s.duy = duy
        s.duz = duz
        s.duLen = sqrt(a)
        s.dvLen = sqrt(c)
        s.solvedU = (c * r - mb * sv) / determinant
        s.solvedV = (ma * sv - mb * r) / determinant
        return true
    }

    private fun advanceStep(p: Vec3, s: RuledSearch, scale: Double): Boolean {
        val heldU = held(s.u + s.solvedU)
        val alongU = periodU?.let { wrapped(heldU - s.u, -it / 2, it) } ?: (heldU - s.u)
        val atBound = abs(alongU - s.solvedU) > TINY_STEP * (1.0 + abs(s.u))
        val nextV = across(if (atBound) along(heldU, p) else s.v + s.solvedV)
        val movedV = nextV - s.v
        val measuredU = if (atBound) alongU else s.solvedU
        val measuredV = if (atBound) movedV else s.solvedV
        s.hasLast = true
        s.lastDux = s.dux
        s.lastDuy = s.duy
        s.lastDuz = s.duz
        s.lastAlongU = alongU
        s.lastAlongV = movedV
        val stay = heldU == s.u && nextV == s.v
        s.u = heldU
        s.v = nextV
        s.settled = abs(measuredU) * s.duLen + abs(measuredV) * s.dvLen <= scale
        return s.settled || stay
    }

    /** [v] held within a segment's length of the segment: further out the rulings may cross, where the surface has no normal. */
    private fun across(v: Double): Double = v.coerceIn(-ACROSS_REACH, 1.0 + ACROSS_REACH)

    private fun Curve.arcFoot(): NormalFoot? = (this as? NormalFoot)?.takeIf { it.onSplineArc }

    private fun Curve.onArc(): Boolean = if (this is ChordSide) contact.arcFoot() != null || other.arcFoot() != null else arcFoot() != null

    private val foot = second.arcFoot() ?: (first as? NormalFoot)

    // The cutter side needs both contacts, even where only one touches the spline.
    private val searchSpan = within?.let { range ->
        if (first.onArc() || second.onArc()) return@let range
        val reach = (range.endInclusive - range.start) * WITHIN_REACH
        range.start - reach..range.endInclusive + reach
    }

    private fun held(u: Double): Double {
        searchSpan?.let { return wrappedNear(u).coerceIn(it) }
        foot?.let { return it.held(u) }
        val afterFirst = contactFirst?.held(u) ?: u
        return contactSecond?.held(afterFirst) ?: afterFirst
    }

    private fun along(u: Double, p: Vec3): Double {
        val ends = segmentAt(u)
        val dx = ends.second.x - ends.first.x
        val dy = ends.second.y - ends.first.y
        val dz = ends.second.z - ends.first.z
        // A ruling of no length, where a chamfer runs out to nothing, is all one point: any way across it is that point.
        val square = dx * dx + dy * dy + dz * dz
        return if (square == 0.0) 0.0 else ((p.x - ends.first.x) * dx + (p.y - ends.first.y) * dy + (p.z - ends.first.z) * dz) / square
    }

    override fun signedDistance(p: Vec3): Double = parameters(p).let { (p - point(it)) dot normal(it) }

    /** Writes [normal] at the nearest point to [p] into [normalOut] from [at] and returns [signedDistance], evaluating the normal once. */
    internal fun gradientAndDistance(p: Vec3, normalOut: DoubleArray, at: Int): Double {
        val uv = parameters(p)
        val n = normal(uv)
        normalOut[at] = n.x
        normalOut[at + 1] = n.y
        normalOut[at + 2] = n.z
        val pt = point(uv)
        return (p.x - pt.x) * n.x + (p.y - pt.y) * n.y + (p.z - pt.z) * n.z
    }

    /**
     * A distance within which no point the search finds lies of [p] ([parameters]): the search holds u to where the
     * face runs ([held]) and v within a ruling's length of the segment ([across]), so each point it finds is
     * (1 - v) a + v b, a and b on the two curves over that stretch, and lies in the box spanned at v = -1 and v = 2 by
     * the boxes of the curves there. Nothing where a curve does not say where it runs. A curve asked where it meets the
     * surface is not searched for at its points over the far side of the handle: the cuts of a cutter's side were
     * searched for there at points tens of millimetres off, where the search never settles.
     */
    internal fun clearance(p: Vec3): Double {
        val boxes = searchedBoxes ?: return 0.0
        var leastSq = Double.POSITIVE_INFINITY
        for (i in boxes.indices) {
            val box = boxes[i]
            val ox = max(max(box.minX - p.x, p.x - box.maxX), 0.0)
            val oy = max(max(box.minY - p.y, p.y - box.maxY), 0.0)
            val oz = max(max(box.minZ - p.z, p.z - box.maxZ), 0.0)
            val dSq = ox * ox + oy * oy + oz * oz
            if (dSq < leastSq) leastSq = dSq
        }
        return if (leastSq.isFinite()) sqrt(leastSq) else 0.0
    }

    /**
     * The boxes of the searched patch over [CLEARANCE_PIECES] equal stretches of u, each spanned at v = -1 and v = 2 by
     * the boxes of the curves over that stretch. One box for the whole patch of a chamfer along a rim loop holds the
     * whole part, and a line tens of millimetres off was searched along at every knot.
     */
    private val searchedBoxes: List<Aabb>? by lazy {
        val range = searchSpan ?: foot?.open ?: first.period?.let { 0.0..it } ?: return@lazy null
        val piece = (range.endInclusive - range.start) / CLEARANCE_PIECES
        val ends = List(CLEARANCE_PIECES + 1) { if (it == CLEARANCE_PIECES) range.endInclusive else range.start + piece * it }
        ends.zipWithNext { from, to ->
            val (a, b) = (first.boxOver(from..to) ?: return@lazy null) to (second.boxOver(from..to) ?: return@lazy null)
            // (1 - v) a + v b is linear in v, so it is furthest out at v = -1, 2 a - b, or at v = 2, 2 b - a.
            val beyond = { near: Aabb, far: Aabb -> Aabb(near.min * 2.0 - far.max, near.max * 2.0 - far.min) }
            val box = beyond(a, b).union(beyond(b, a))
            box.grown(BOX_SLACK * (1.0 + box.max.largestComponent + box.min.largestComponent))
        }
    }

    override fun uRate(uv: Vec2, tangent: Vec3): Double {
        val (du, dv) = derivatives(uv)
        val normal = du cross dv
        return ((tangent cross dv) dot normal) / (normal dot normal)
    }

    /** The segment at u = [level], measured from the first curve; the plane through it meets the surface elsewhere too, beyond its reach. */
    override fun scan(level: Double): Scan {
        val (a, b) = first.point(level) to second.point(level)
        val across = ((b - a) cross normal(Vec2(level, HALF))).normalized()
        return Scan(a, across, null, { along(level, it) }, b.distanceTo(a) * SCAN_REACH) { v -> point(Vec2(level, v)) }
    }

    override fun scanLevel(uv: Vec2): Double = uv.x

    // Under a reflection the curves swap, so the normal, their derivatives crossed, keeps to the side it was on.
    override fun transformed(transform: Transform) = if (transform.reflects) {
        Ruled(second.transformed(transform), first.transformed(transform), within)
    } else {
        Ruled(first.transformed(transform), second.transformed(transform), within)
    }

    override fun coincidesWith(other: Surface, tolerance: Tolerance, at: Vec3): Boolean =
        other is Ruled && first.coincidesWith(other.first, tolerance) && second.coincidesWith(other.second, tolerance)

    /**
     * The two curves at [u]: their points, derivatives and accelerations, each acceleration measured from the
     * derivatives a small step either side, as a chamfer's cut, found by a search, has no closed form for it. Every
     * point of the ruling at [u] bends with these.
     */
    private class Rails(val ends: Pair2, val turning: Pair2, val first: Vec3, val second: Vec3)

    private fun railsAt(u: Double): Rails {
        val step = ACCELERATION_STEP * (1.0 + abs(u))
        val acceleration = { curve: Curve -> (curve.derivative(u + step) - curve.derivative(u - step)) / (2.0 * step) }
        val (ends, turning) = segmentAt(u) to ratesAt(u)
        return Rails(ends, turning, acceleration(first), acceleration(second))
    }

    /** The point at v = [v] along the ruling of [rails], its derivatives and its second derivatives. Along a ruling it does not bend. */
    private fun curved(rails: Rails, v: Double): BSplineSurface.Curved {
        val (ends, turning) = rails.ends to rails.turning
        return BSplineSurface.Curved(
            ends.first + (ends.second - ends.first) * v,
            turning.first * (1.0 - v) + turning.second * v,
            ends.second - ends.first,
            rails.first * (1.0 - v) + rails.second * v,
            turning.second - turning.first,
            Vec3.ZERO,
        )
    }

    private fun curved(uv: Vec2): BSplineSurface.Curved = curved(railsAt(uv.x), uv.y)

    /** How the normal turns at [uv] along each derivative (Weingarten), and the metric it is read in; null where singular. */
    private fun turnAt(at: BSplineSurface.Curved): Pair<Matrix2, Matrix2>? {
        val cross = at.du cross at.dv
        if (!cross.isFinite || cross.length == 0.0) return null
        val normal = cross.normalized()
        val metric = Matrix2(at.du dot at.du, at.du dot at.dv, at.du dot at.dv, at.dv dot at.dv)
        val det = metric.determinant
        if (!det.isFinite() || det == 0.0) return null
        val second = Matrix2(at.duu dot normal, at.duv dot normal, at.duv dot normal, at.dvv dot normal)
        return metric to metric.inverse() * second * -1.0
    }

    /** The larger of the two principal curvatures at [at], whichever way each bends. */
    private fun curvature(at: BSplineSurface.Curved): Double {
        val turn = turnAt(at)?.second ?: return Double.POSITIVE_INFINITY
        val mean = (turn.a + turn.d) / 2.0
        val kappa = abs(mean) + sqrt(maxOf(0.0, mean * mean - turn.determinant))
        return if (kappa.isFinite()) kappa else Double.POSITIVE_INFINITY
    }

    /**
     * A bound taken for the principal curvatures within [reach] of [p]: the most at the points of a grid over where
     * the face runs ([BendTable]) whose rulings and places along them lie about its nearest point, as far each way as
     * [reach] takes the derivatives there and on to the next of the grid, and half as much again. Where the grid has no
     * such stretch, or some of what it holds there lies past where the cuts reach, the most at a grid of points about
     * the nearest point alone, without bound where some of that lies past them. Measured, not proven, as a B-spline's
     * bends are ([SurfaceBends]).
     */
    internal fun bendBound(p: Vec3, reach: Double): Double {
        val uv = parameters(p)
        val (du, dv) = derivatives(uv)
        val lenU = du.length
        val lenV = dv.length
        val validU = lenU.isFinite() && lenU > 0.0
        val validV = lenV.isFinite() && lenV > 0.0
        if (!validU || !validV) return Double.POSITIVE_INFINITY
        val (spanU, spanV) = reach / lenU to reach / lenV
        val tabled = table?.most(uv, spanU, spanV)?.takeIf { it.isFinite() }
        return (tabled ?: nearBound(uv, spanU, spanV)) * BEND_MARGIN
    }

    /** The most at a grid of points within [spanU] and [spanV] of [uv]; without bound where some lies past where the cuts reach. */
    private fun nearBound(uv: Vec2, spanU: Double, spanV: Double): Double {
        val steps = -BOUND_STEPS..BOUND_STEPS
        return steps.maxOf { i ->
            // Where a cut does not reach so far past its edge's end, the surface is not there to bound.
            val rails = outcomeOf { railsAt(held(uv.x + spanU * i / BOUND_STEPS)) }.orNull() ?: return Double.POSITIVE_INFINITY
            steps.maxOf { j -> curvatureAt(rails, across(uv.y + spanV * j / BOUND_STEPS)) }
        }
    }

    private fun curvatureAt(rails: Rails, v: Double): Double =
        outcomeOf { curvature(curved(rails, v)) }.orNull() ?: Double.POSITIVE_INFINITY

    private val tabledStretch: ClosedFloatingPointRange<Double>? get() = searchSpan ?: foot?.open ?: periodU?.let { 0.0..it }

    /**
     * The principal curvatures at a grid over [stretch] of the curves' parameter and the rulings from one ruling's
     * length short of the first curve to one past the second. Only the rows a search reaches need both cuts solved.
     */
    private inner class BendTable(private val stretch: ClosedFloatingPointRange<Double>) {
        private val step = (stretch.endInclusive - stretch.start) / TABLE_RULINGS
        private val bends = Array(TABLE_RULINGS + 1) { i -> lazy { row(i) } }

        private fun row(index: Int): DoubleArray {
            RuledWork.bendRows++
            val rails = outcomeOf { railsAt(stretch.start + step * index) }.orNull()
            return DoubleArray(TABLE_PLACES + 1) { j ->
                rails?.let { curvatureAt(it, -ACROSS_REACH + ACROSS_STEP * j) } ?: Double.POSITIVE_INFINITY
            }
        }

        /**
         * The most at the grid's points within [spanU] and [spanV] of [uv] and the next of the grid beyond either way;
         * null where that runs past the grid's stretch or round a whole turn.
         */
        fun most(uv: Vec2, spanU: Double, spanV: Double): Double? {
            val u = periodU?.let { wrapped(uv.x, (stretch.start + stretch.endInclusive) / 2 - it / 2, it) } ?: uv.x
            val (low, high) = floor((u - spanU - stretch.start) / step).toInt() to ceil((u + spanU - stretch.start) / step).toInt()
            if (low < 0 || high > TABLE_RULINGS) return null
            val (from, to) = across(uv.y - spanV) to across(uv.y + spanV)
            val (near, far) = floor((from + ACROSS_REACH) / ACROSS_STEP).toInt() to ceil((to + ACROSS_REACH) / ACROSS_STEP).toInt()
            var most = 0.0
            val places = near.coerceAtLeast(0)..far.coerceAtMost(TABLE_PLACES)
            for (i in low..high) {
                val row = bends[i].value
                for (j in places) most = max(most, row[j])
            }
            return most
        }
    }

    private val table: BendTable? by lazy { tabledStretch?.let(::BendTable) }

    /** The second derivatives of the signed distance at [p]: the shape operator of the surface moved out to [p], read at its nearest point. */
    internal fun distanceHessian(p: Vec3): Matrix3 {
        val at = curved(parameters(p))
        val cross = at.du cross at.dv
        val normal = if (cross.isFinite && cross.length > 0.0) cross.normalized() else null
        val (metric, turn) = normal?.let { turnAt(at) }
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ruled surface has no normal at its point", listOf(p))
        val distance = (p - at.point) dot normal
        val seen = turn * (Matrix2.IDENTITY + turn * distance).inverse() * metric.inverse()
        return Matrix3.outer(at.du, at.du) * seen[0, 0] +
            Matrix3.outer(at.du, at.dv) * seen[0, 1] +
            Matrix3.outer(at.dv, at.du) * seen[1, 0] +
            Matrix3.outer(at.dv, at.dv) * seen[1, 1]
    }

    private companion object {
        /** How short a ruling, against the surface's rate along it, has no way of its own. */
        const val NO_RULING = 1e-12
        const val SEARCH_DOUBLINGS = 40

        const val NEAREST_STEPS = 8

        /** How small a step along u, against u's size, tells nothing of how the rate along u changes. */
        const val TINY_STEP = 1e-12

        /** How large the miss's share along the second derivatives may be, against the rates', for a step to count it. */
        const val NEAR_SHARE = 0.5

        /** How far past either end of where its face runs, against that stretch, a ruled surface is searched. */
        const val WITHIN_REACH = 0.25

        /** How many segments, spread over where its face runs, a search for a point the first curve finds elsewhere starts from the nearest of. */
        const val WITHIN_SEEDS = 16

        /** How far a point may lie from the last one found, against the ruling's length there, to be searched for from it. */
        const val WARM_REACH = 0.01

        /** The share of its size a searched box is grown by, for the rounding of the points it bounds. */
        const val BOX_SLACK = 1e-9

        /** How many equal stretches of u the searched patch is boxed over: along a part's rim loop, a few millimetres each. */
        const val CLEARANCE_PIECES = 64

        /** How little a step of the search moves the point, against its size, once it has settled. */
        const val SETTLED = 1e-12
        const val HALF = 0.5
        const val SCAN_REACH = 2.0
        const val ACCELERATION_STEP = 1e-5
        const val BOUND_STEPS = 2

        /** How many rulings over where the face runs, and places along each, the bends are found at once for all its searches. */
        const val TABLE_RULINGS = 256
        const val TABLE_PLACES = 12
        const val ACROSS_REACH = 1.0
        const val ACROSS_STEP = (1.0 + 2 * ACROSS_REACH) / TABLE_PLACES
        const val BEND_MARGIN = 1.5
    }
}

/**
 * A box holding this curve's points from [range]'s start to its end, where it is told in closed form: a line's, a
 * circle's or an ellipse's from its ends and its extremes along the axes, a chamfer's cut's from its edge's, as each of
 * its points lies its distance from the edge's point at the same parameter, and a cutter side's far curve's from its
 * contact's, as each point lies its lift from that one, and a ball's contact's from its spine's, as each point lies
 * its spine's distance from the surface off it, and on a surface whose signed distance is the distance ([measures])
 * that changes along the spine by no more than the spine moves. Null for any other curve.
 */
internal fun Curve.boxOver(range: ClosedFloatingPointRange<Double>): Aabb? = when (this) {
    is Line -> point(range.start).let { a ->
        point(range.endInclusive).let { b ->
            Aabb(minOf(a.x, b.x), minOf(a.y, b.y), minOf(a.z, b.z), maxOf(a.x, b.x), maxOf(a.y, b.y), maxOf(a.z, b.z))
        }
    }
    is Circle, is Ellipse -> analyticBoxOver(range.start, range.endInclusive)
    is NormalFoot -> edge.boxOver(range)?.grown(distance)
    is ChordSide -> contact.boxOver(range)?.grown(lift)
    is ContactCurve -> spine.boxOver(range)?.takeIf { surface.measures }?.let { box ->
        val offset = abs(surface.signedDistance(spine.point((range.start + range.endInclusive) / 2)))
        box.grown(offset + box.min.distanceTo(box.max)).takeIf { offset.isFinite() }
    }
    is IntersectionCurve -> boxOver(range)
    is BSplineCurve -> splineBoxOver(range.start, range.endInclusive)
    else -> null
}

private fun Curve.analyticBoxOver(start: Double, end: Double): Aabb {
    val a = point(start)
    val b = point(end)
    var minX = minOf(a.x, b.x)
    var minY = minOf(a.y, b.y)
    var minZ = minOf(a.z, b.z)
    var maxX = maxOf(a.x, b.x)
    var maxY = maxOf(a.y, b.y)
    var maxZ = maxOf(a.z, b.z)
    for (axis in BOX_AXES) {
        for (t in extremes(axis, start, end)) {
            val p = point(t)
            minX = minOf(minX, p.x)
            minY = minOf(minY, p.y)
            minZ = minOf(minZ, p.z)
            maxX = maxOf(maxX, p.x)
            maxY = maxOf(maxY, p.y)
            maxZ = maxOf(maxZ, p.z)
        }
    }
    return Aabb(minX, minY, minZ, maxX, maxY, maxZ)
}

private fun BSplineCurve.splineBoxOver(start: Double, end: Double): Aabb? {
    if (start < from || end > to || weights?.all { it > 0.0 } == false) return null
    val first = (degree until points.size).firstOrNull { knots[it + 1] > start } ?: (points.size - 1)
    val last = (degree until points.size).lastOrNull { knots[it] < end } ?: degree
    val low = first - degree
    val high = maxOf(first, last)
    val p0 = points[low]
    var minX = p0.x
    var minY = p0.y
    var minZ = p0.z
    var maxX = p0.x
    var maxY = p0.y
    var maxZ = p0.z
    for (i in low + 1..high) {
        val p = points[i]
        minX = minOf(minX, p.x)
        minY = minOf(minY, p.y)
        minZ = minOf(minZ, p.z)
        maxX = maxOf(maxX, p.x)
        maxY = maxOf(maxY, p.y)
        maxZ = maxOf(maxZ, p.z)
    }
    return Aabb(minX, minY, minZ, maxX, maxY, maxZ)
}

private val BOX_AXES = arrayOf(Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0))

/**
 * Whether the surface's signed distance changes no faster than a point moves: a plane's, a cylinder's, a sphere's and
 * a torus's is the distance from it, and a cone's is the distance from its axis less its radius at the height, over
 * the length of its slant, whose gradient is of unit length.
 */
private val Surface.measures: Boolean get() = this is Plane || this is Cylinder || this is Sphere || this is Torus || this is Cone

/**
 * For each of [axes], where the tangent's share along it changes sign, bracketed between [samples] + 1 evenly spread
 * parameters of [range]: the tangent at each of those is measured once for all the axes, and placed between two of them
 * by [monotoneRoot] from the shares already measured there.
 */
internal fun sampledExtremes(
    axes: List<Vec3>,
    range: ClosedFloatingPointRange<Double>,
    samples: Int,
    tangent: (Double) -> Vec3,
): List<List<Double>> {
    val start = range.start
    val span = range.endInclusive - start
    val knots = DoubleArray(samples + 1) { start + span * it / samples }
    val tangents = Array(samples + 1) { tangent(knots[it]) }
    return axes.map { axis ->
        val found = mutableListOf<Double>()
        var prev = tangents[0] dot axis
        for (i in 1..samples) {
            val curr = tangents[i] dot axis
            if ((prev <= 0.0) != (curr <= 0.0)) {
                found.add(monotoneRoot({ t -> tangent(t) dot axis }, knots[i - 1], knots[i], prev, curr))
            }
            prev = curr
        }
        found
    }
}

private class RuledSearch {
    var inUse = false
    var u = 0.0
    var v = 0.0
    var hasLast = false
    var lastDux = 0.0
    var lastDuy = 0.0
    var lastDuz = 0.0
    var lastAlongU = 0.0
    var lastAlongV = 0.0
    var hasBend = false
    var bendX = 0.0
    var bendY = 0.0
    var bendZ = 0.0
    var dux = 0.0
    var duy = 0.0
    var duz = 0.0
    var duLen = 0.0
    var dvLen = 0.0
    var solvedU = 0.0
    var solvedV = 0.0
    var settled = false

    fun reset(startU: Double, startV: Double) {
        u = startU
        v = startV
        hasLast = false
        hasBend = false
        settled = false
    }
}

private val ruledSearchScratch = perThread { RuledSearch() }

private inline fun <T> withRuledSearch(block: (RuledSearch) -> T): T {
    val cached = ruledSearchScratch.get()
    if (cached.inUse) return block(RuledSearch())
    cached.inUse = true
    return try {
        block(cached)
    } finally {
        cached.inUse = false
    }
}

/** The work ruled surfaces are asked for, counted the same on every machine. */
internal object RuledWork {
    /** How many rulings had their bends measured for a ruled surface's grid. */
    var bendRows: Long = 0L

    /** How many times a chamfer's cut was solved for at a parameter ([NormalFoot]), not kept from the last one asked. */
    var feet: Long = 0L

    /** How many times a cut's tangent was solved for at a parameter, not kept from the last one asked. */
    var rates: Long = 0L

    /** How many steps searches for points' parameters on ruled surfaces took. */
    var steps: Long = 0L
}

/** A chamfer face's offset is not built yet: it would let a ball roll along it. */
internal fun Ruled.notCrossable(): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "blends rolling across chamfers on curved edges are not built yet",
    listOf(first.point(0.0)),
)

/**
 * [this] ruled surface from [from] to [to] along its curves, and [across] its rulings, as a B-spline over the same
 * parameters, cubic along the curves and straight across: both curves fitted within [tolerance], cut at the same places,
 * [breaks] among them, where the fit takes the curves' points and directions as they are, and joined point to point,
 * each ruling carried on straight to the ends of [across].
 */
internal fun Ruled.asSpline(
    from: Double,
    to: Double,
    tolerance: Double,
    breaks: List<Double> = emptyList(),
    across: ClosedFloatingPointRange<Double> = 0.0..1.0,
): BSplineSurface {
    val cubic = 3
    val rails = listOf(first::point to first::derivative, second::point to second::derivative)
    val (one, other) = hermitesThrough(rails, from, to, tolerance, breaks)
    val (low, high) = across.start to across.endInclusive
    val net = one.points.zip(other.points) { a, b -> listOf(a + (b - a) * low, a + (b - a) * high) }
    return BSplineSurface(cubic, 1, one.knots, listOf(low, low, high, high), net)
}
