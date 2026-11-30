package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.numbers.Message
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt

/** How far, in radians, a branch's tangent may turn over one piece of its trace. */
internal const val PIECE_BEND = 0.1

/** An arc whose tangent turns by at most [PIECE_BEND] is at most this much longer than its chord. */
internal const val ARC_PER_CHORD = 1.05

/** The gradient of the surface's signed distance at [p]: the unit normal at the nearest point. */
internal fun Surface.gradient(p: Vec3): Vec3 = if (this is BSplineSurface) distanceGradient(p) else normalNear(p) ?: normal(parameters(p))

/**
 * How the surface bends within [reach] of [p]: as [curvatureBound] says, but past a B-spline's side by more than
 * [reach], where none of its own points lies that near, as the surface carried straight on there does
 * ([BSplineSurface.carriedBound]). Telling which asks for the nearest point of [p], kept for the few points last met.
 */
internal fun Surface.bendAbout(p: Vec3, reach: Double, out: () -> Double = { beyond(p) }): Double =
    (this as? BSplineSurface)?.carriedBound(p, reach, out) ?: curvatureBound(p, reach)

/**
 * How far [p] lies past the border of a surface that has one, a B-spline's or its offset's, measured along the surface's slope there:
 * nothing where the nearest point to it lies inside the border. Out there its signed distance is from that slope carried on.
 */
internal fun Surface.beyond(p: Vec3): Double {
    if (this is Ruled) return beyondFace(p)
    val spline = splineBase ?: return 0.0
    val uv = parameters(p)
    val insideU = periodU != null || (uv.x > spline.spanU.start && uv.x < spline.spanU.endInclusive)
    if (insideU && uv.y > spline.spanV.start && uv.y < spline.spanV.endInclusive) return 0.0
    val (offset, normal) = (p - point(uv)) to normal(uv)
    return (offset - normal * (offset dot normal)).length
}

/**
 * Whether [p] lies more than [within] past a border of a surface the curve is of, beside a point that surface closes
 * to, no further from it than twice as far as [p] lies out. Past a border the curve runs on along the surface's slope
 * carried on, and at such a point, where the surface's sides and creases all end, there is no slope to carry: no point
 * of the curve is settled on out there, and one there is not asked after along it.
 */
internal fun IntersectionCurve.runsOnPast(p: Vec3, within: Double): Boolean =
    listOf(first, second).any { surface -> surface.beyond(p).let { it > within && surface.closesWithin(p, it) } }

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
private fun Surface.joined(p: Pair<Vec3, Vec2?>, q: Pair<Vec3, Vec2?>): Boolean {
    val (atP, atQ) = p.second to q.second
    return if (this is BSplineSurface && atP != null && atQ != null) joined(atP, atQ) else joined(p.first, q.first)
}

/** Whether neither surface's nearest point jumps a gap between [p] and [q]: past it the curve is another, on another slope. */
internal fun Meeting.joined(p: Vec3, q: Vec3): Boolean = first.joined(p, q) && second.joined(p, q)

/**
 * A point of a curve where two surfaces meet, with its parameters on each that is a spline where they are known
 * ([first] on the first surface, [second] on the second): the sheet of each the curve is followed along.
 */
internal class OnSheets(val point: Vec3, val first: Vec2? = null, val second: Vec2? = null)

/** Where two surfaces meet: what every branch of their curve asks of both at once. */
internal class Meeting(val first: Surface, val second: Surface) {
    /** How far [p] lies past the border of either surface, the further of the two. */
    fun beyond(p: Vec3): Double = maxOf(first.beyond(p), second.beyond(p))

    /** The sine of the angle at which the surfaces cross at [p]. */
    fun crossingSine(p: Vec3): Double = (first.gradient(p) cross second.gradient(p)).length

    /** The unit tangent of the curve at [p], in the sense of [along], where the surfaces' gradients there are [na] and [nb]. */
    fun tangentAt(p: Vec3, along: Vec3, na: Vec3 = first.gradient(p), nb: Vec3 = second.gradient(p)): Vec3 {
        val across = na cross nb
        if (across.length == 0.0) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "curves through points where two surfaces touch rather than cross are not built yet",
                listOf(p),
            )
        }
        return across.normalized().let { if ((it dot along) < 0.0) -it else it }
    }

    /** The unit tangents at [points], each in the sense the points run, judged by its neighbours. */
    fun tangents(points: List<Vec3>, closed: Boolean): List<Vec3> = points.indices.map { index ->
        val before = points[if (index == 0) (if (closed) points.lastIndex else 0) else index - 1]
        val after = points[if (index == points.lastIndex) (if (closed) 0 else index) else index + 1]
        tangentAt(points[index], after - before)
    }

    /**
     * A proven bound on the curvature of the curve between its points [p] and [q], or null where the surfaces cannot
     * be shown to cross all along it, the piece may bend by more than [PIECE_BEND], or a surface's nearest point jumps
     * a gap between them, taken on the sheet each point's parameters on a spline say where they are known. The curvature vector lies across the curve, its share along each surface's normal that
     * surface's normal curvature, so it is at most the sum of the surfaces' curvatures over the sine of their crossing
     * angle; that sine changes no faster than the normals turn.
     */
    fun pieceCurvature(p: OnSheets, q: OnSheets): Double? = bendBetween(p.point, q.point)?.takeIf {
        first.joined(p.point to p.first, q.point to q.first) && second.joined(p.point to p.second, q.point to q.second)
    }

    private fun bendBetween(p: Vec3, q: Vec3): Double? {
        val chord = p.distanceTo(q)
        val middle = (p + q) * HALF
        val bounded = { bending: Double, sine: (Vec3) -> Double ->
            val crossing = minOf(sine(p), sine(q)) - bending * chord * ARC_PER_CHORD
            (bending / crossing).takeIf { crossing > 0.0 && it * chord * ARC_PER_CHORD <= PIECE_BEND }
        }
        // Where a B-spline meets a plane, a cylinder or a sphere, their implicit value along the spline bounds the
        // curve's own bend, however nearly flush they lie ([SplineQuadricBends]).
        val wanted = PIECE_BEND / (chord * ARC_PER_CHORD)
        splineQuadric?.takeIf { minOf(crossingSine(p), crossingSine(q)) < Marcher.NEARLY_TOUCHING }?.bend(p, middle, chord, wanted)?.let {
            if (it <=
                wanted
            ) {
                return it
            }
        }
        // Past a side the piece is asked about from its start, whose nearest points are known: what lies within a chord
        // of its middle lies within half as much again of its start.
        val about = chord * (1.0 + HALF)
        val curvature = (if (first is Cylinder || second is Cylinder) along(p, q, chord) else null)
            ?: bounded(first.curvatureBound(middle, chord) + second.curvatureBound(middle, chord), ::crossingSine)
            ?: tubes?.let { pair ->
                // The curve is where either tube meets the level of their squared distances' difference ([TubePair]).
                pair.at(middle, chord)?.bendOfLevel?.let { level ->
                    listOf(first, second).mapNotNull { tube ->
                        bounded(level + tube.curvatureBound(middle, chord)) { x -> pair.crossingSine(tube, x) }
                    }.minOrNull()
                }
            }
            ?: bounded(first.bendAbout(p, about) + second.bendAbout(p, about), ::crossingSine)
        return curvature
    }

    /**
     * The bound of [bendBetween] from how each surface bends along the curve, not across it: the curve's curvature
     * vector has, along each surface's normal, that surface's normal curvature in the curve's direction, so it is at
     * most the sum of the two over the sine of their crossing angle. While the piece turns by no more than
     * [PIECE_BEND], its direction lies within that of its tangent at either end, which bounds each surface's normal
     * curvature and how fast its normal turns along it ([bendAlong]); a bound that keeps the turn within [PIECE_BEND]
     * then proves it. A curve running nearly along a cylinder's lines, as where two cylinders about nearly parallel
     * axes meet, bends as little as it does, never as much as the cylinders do around.
     */
    private fun along(p: Vec3, q: Vec3, chord: Double): Double? {
        val ends = listOf(p, q).map { (first.gradient(it) cross second.gradient(it)).let { across -> across / across.length } }
        if (ends.any { !it.x.isFinite() || !it.y.isFinite() || !it.z.isFinite() }) return null
        val bends = listOf(first, second).map { it.bendAlong(ends, (p + q) * HALF, chord) }
        val arc = chord * ARC_PER_CHORD
        val sine = minOf(crossingSine(p), crossingSine(q))
        // The piece turns by at most m where m ≥ arc · (Σ normal curvature) / (sine − arc · Σ normal turning), both
        // taken for directions within m of an end's: a quadratic in m, α m² + β m + γ ≤ 0, whose least root is the turn.
        val alpha = 2.0 * arc * bends.sumOf { it.perRadius }
        val beta = arc * bends.sumOf { it.fixed + 3.0 * it.perRadius * it.off } - sine
        val gamma = arc * bends.sumOf { it.fixed + it.perRadius * it.off * it.off }
        val discriminant = beta * beta - 4.0 * alpha * gamma
        if (beta >= 0.0 || discriminant < 0.0) return null
        val turn = 2.0 * gamma / (-beta + sqrt(discriminant))
        return (turn / arc).takeIf { turn <= PIECE_BEND }
    }

    /** Where both surfaces are tubes, the level of their squared distances' difference they meet on. */
    val tubes: TubePair? = TubePair.of(first, second)

    /** Where one surface is a B-spline and the other a plane, a cylinder or a sphere, the proven bends of the curve where they meet. */
    val splineQuadric: SplineQuadricBends? = SplineQuadricBends.of(first, second)

    /**
     * As [projection], from a point of the curve [beside] whose parameters on each spline are known, giving the point
     * with its own: steps from those follow the sheet the curve is on. A surface that lies on itself along a line, as a
     * coil whose turns touch, has two sheets there, and a point within the tolerance of both has its nearest on either.
     */
    fun projectionOnSheets(near: Vec3, direction: Vec3, beside: OnSheets): OnSheets? = drawn?.let { (formed, surface) ->
        overParameters(formed, surface, Aim(near, direction, beside.point, if (surface === first) beside.first else beside.second))
            ?.let { found -> if (surface === first) OnSheets(found.point, found.uv, null) else OnSheets(found.point, null, found.uv) }
    } ?: alongSheets(near, direction, beside) ?: settled(near, inPlane(near, direction))?.let(::OnSheets)

    /** Whether either surface is a B-spline, whose nearest point is searched for over its spread. */
    private val splined = first is BSplineSurface || second is BSplineSurface

    /** The curve's point in the plane through [near] square to [direction] by steps along each spline's sheet from [beside], as [projection] takes it. */
    private fun alongSheets(near: Vec3, direction: Vec3, beside: OnSheets): OnSheets? = if (splined) {
        val (onFirst, onSecond) = Sheet(first, beside.point, kept = false, beside.first) to
            Sheet(second, beside.point, kept = false, beside.second)
        settled(near, inPlane(near, direction, onFirst, onSecond))?.takeIf(::settledOnBoth)?.let {
            OnSheets(it, onFirst.uv, onSecond.uv)
        }
    } else {
        null
    }

    /** Whether [p] lies on both surfaces, as each one's nearest over its whole spread says, as nearly as a settled step leaves it. */
    private fun settledOnBoth(p: Vec3): Boolean =
        listOf(first, second).all { abs(it.signedDistance(p)) <= SETTLED * (1.0 + p.largestComponent) }

    /**
     * Whether [p] lies on both surfaces as nearly as its coordinates are written, and they cross there: it is then the
     * curve's point in any plane through it, as nearly as the angle they cross at lets one be told. Surfaces that lie
     * along each other there, their normals one but for rounding, meet in no curve through it.
     */
    private fun onBoth(p: Vec3): Boolean =
        listOf(first, second).all { abs(it.signedDistance(p)) <= ROUNDED * (1.0 + p.largestComponent) } &&
            (first.gradient(p).normalized() cross second.gradient(p).normalized()).length > ROUNDED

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
    private fun overParameters(formed: Surface, surface: Surface, aim: Aim): OnParameters? {
        val base = checkNotNull(surface.splineBase)
        val near = aim.near
        val direction = aim.direction
        // Each step's point and derivatives, and the parameters, as numbers, and the steps a loop: a sequence of pairs
        // and triples, boxed numbers and parameters among them, was made for every point of a curve found, and a trace
        // finds millions.
        val framed = DoubleArray(Framed.SIZE + AXES)
        val start = aim.from ?: surface.parameters(aim.beside)
        var u = start.x
        var v = start.y
        val spline = surface as? BSplineSurface
        spline?.framed(u, v, framed, keep = true)
        repeat(NEWTON_STEPS) {
            if (spline == null) surface.framed(u, v, framed)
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
            if (!inside(nextU, base.spanU, base.periodU) || !inside(nextV, base.spanV, base.periodV)) return null
            val movedX = framed[Framed.ALONG_U] * stepU + framed[Framed.ALONG_V] * stepV
            val movedY = framed[Framed.ALONG_U + 1] * stepU + framed[Framed.ALONG_V + 1] * stepV
            val movedZ = framed[Framed.ALONG_U + 2] * stepU + framed[Framed.ALONG_V + 2] * stepV
            val moved = sqrt(movedX * movedX + movedY * movedY + movedZ * movedZ)
            // The point stepped to: on a spline, its evaluation kept, as the next step and its normal read it.
            val largest = if (spline != null) {
                spline.framed(nextU, nextV, framed, keep = true)
                maxOf(abs(framed[Framed.POINT]), maxOf(abs(framed[Framed.POINT + 1]), abs(framed[Framed.POINT + 2])))
            } else {
                surface.point(Vec2(nextU, nextV)).largestComponent
            }
            if (moved <= SETTLED * (1.0 + largest)) {
                val next = Vec2(nextU, nextV)
                val p = surface.point(next)
                (surface as? OffsetSurface)?.known(p, next)
                // The point's parameters are these: its normal, asked for next, is not searched for.
                spline?.parametersNear(p, next, SETTLED * (1.0 + p.largestComponent))
                return OnParameters(p, next)
            }
            u = nextU
            v = nextV
        }
        return null
    }

    /** The vector [framed] holds from [from] on, dotted with [v] as [Vec3.dot] works it. */
    private fun DoubleArray.along(from: Int, v: Vec3): Double = this[from] * v.x + this[from + 1] * v.y + this[from + 2] * v.z

    /** The vector [framed] holds from [from] on, dotted with the one [other] holds from [at] on, as [Vec3.dot] works it. */
    private fun DoubleArray.along(from: Int, other: DoubleArray, at: Int): Double =
        other[at] * this[from] + other[at + 1] * this[from + 1] + other[at + 2] * this[from + 2]

    /** Whether [t] lies inside [span]: on a border is past it, unless the parameter closes round with [period]. */
    private fun inside(t: Double, span: ClosedFloatingPointRange<Double>, period: Double?): Boolean =
        if (period == null) t > span.start && t < span.endInclusive else t in span

    /** A point of the curve found over a surface's parameters, with them. */
    private class OnParameters(val point: Vec3, val uv: Vec2)

    /**
     * Where a point of the curve is sought: in the plane through [near] square to [direction], from [beside], a point
     * of the curve near it where one is known, on the part of a surface the curve is followed along, whose parameters
     * on the surface drawn over them are [from] where those are known.
     */
    private class Aim(val near: Vec3, val direction: Vec3, val beside: Vec3, val from: Vec2?)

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
            val across = nb cross direction
            (across * fa + (direction cross na) * fb + (na cross nb) * ((p - near) dot direction)) / (na dot across)
        }

    /**
     * The curve's point in the plane through [near] square to [direction]; a failure where it is not settled on, which
     * says how long the last steps taken still were: steps that shrink too slowly, that go back and forth, and that
     * wander are told apart by them.
     */
    fun projectOnto(near: Vec3, direction: Vec3, beside: Vec3 = near, from: Vec2? = null): Vec3 = projection(near, direction, beside, from)
        ?: unsettled(near, stepping(near, inPlane(near, direction)).toList().takeLast(STEPS_SAID))

    /**
     * The point of the curve nearest [near], by Newton's method with least-norm steps, or null where it does not settle.
     * Each step's point is found on a spline surface from the last step's ([Sheet]): Newton's method follows one sheet of
     * each distance from where it starts, and searching each surface's whole spread again at every step, as each step
     * of every knot of every trace did, was most of the collision search's work on the RC buggy.
     */
    fun nearest(near: Vec3): Vec3? {
        val (a, b) = Sheet(first, near) to Sheet(second, near)
        return settled(near) { p ->
            a.at(p)
            b.at(p)
            val na = a.gradient
            val fa = a.distance
            val nb = b.gradient
            val fb = b.distance
            val c = na dot nb
            (na * (fa - c * fb) + nb * (fb - c * fa)) / (1.0 - c * c)
        }
    }

    /**
     * One surface's sheet of the distance a Newton search follows from [start]: a spline's nearest point searched for from
     * the last one's, the first from the whole spread; any other surface's in closed form.
     */
    private class Sheet(private val surface: Surface, private var on: Vec2?, private val kept: Boolean = true) {
        /** The sheet of a spline's distance followed from [start], whose parameters are [from] where known. */
        constructor(surface: Surface, start: Vec3, kept: Boolean = true, from: Vec2? = null) :
            this(surface, (surface as? BSplineSurface)?.let { from ?: it.parameters(start) }, kept)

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
            if (spline == null || from == null) {
                gradient = surface.gradient(p)
                distance = surface.signedDistance(p)
                return
            }
            val uv = spline.parametersNear(p, from, Double.POSITIVE_INFINITY, kept).also { on = it }
            gradient = spline.distanceGradient(p, uv)
            distance = (p - spline.point(uv)) dot spline.normal(uv)
        }
    }

    /**
     * The trace of a branch whose points [guide] gives near the curve, for parameters over [span] (a whole turn of a
     * [closed] branch): knots at evenly spread parameters, each moved onto both surfaces, and pieces halved until the
     * bend of each is proven within [PIECE_BEND].
     */
    fun trace(span: ClosedFloatingPointRange<Double>, closed: Boolean, guide: (Double) -> Vec3): Trace {
        val exact = { s: Double -> nearest(guide(s)) ?: unsettled(guide(s)) }
        val width = span.endInclusive - span.start
        val starts = List(START_KNOTS + if (closed) 0 else 1) { span.start + width * it / START_KNOTS }.map { it to exact(it) }
        val ends = if (closed) starts.drop(1) + (span.endInclusive to starts.first().second) else starts.drop(1)
        val pieces = starts.zip(ends).flatMap { (start, end) -> halved(start, end, exact, 0) }
        val points = listOf(starts.first().second) + pieces.dropLast(if (closed) 1 else 0).map { it.end }
        return Trace(points, tangents(points, closed), closed, pieces.map { it.curvature })
    }

    fun transformed(transform: Transform) = Meeting(first.transformed(transform), second.transformed(transform))

    /** A piece of a trace ending at [end], with its curvature bound. */
    private class Piece(val end: Vec3, val curvature: Double)

    private fun halved(start: Pair<Double, Vec3>, end: Pair<Double, Vec3>, exact: (Double) -> Vec3, depth: Int): List<Piece> {
        pieceCurvature(start.second, end.second)?.let { return listOf(Piece(end.second, it)) }
        if (depth >= MAX_HALVINGS) lost(start.second, Message.of("no piece of it there, however short, was proven to bend little"))
        val middle = (start.first + end.first) / 2
        val at = middle to exact(middle)
        return halved(start, at, exact, depth + 1) + halved(at, end, exact, depth + 1)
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
        generateSequence(near to Double.MAX_VALUE) { (p, _) -> step(p).takeIf { it.length.isFinite() }?.let { (p - it) to it.length } }
            .drop(1).take(NEWTON_STEPS)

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
private const val TOUCHING_SINE = 1e-6

/** The failure where a curve would pass through a point at which its two surfaces touch rather than cross. */
internal fun touching(near: Vec3): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "curves through points where two surfaces touch rather than cross are not built yet",
    listOf(near),
)
