package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.hasHolding
import dittocad.kernel.math.hasOverlapping
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.ulp

/** Where a bounded curve meets a surface: isolated [parameters] sorted ascending, or the whole span lying on it. */
data class CurveContact(val parameters: List<Double>, val liesOnSurface: Boolean) {
    companion object {
        val NONE = CurveContact(emptyList(), false)
        val LIES_ON = CurveContact(emptyList(), true)
    }
}

private const val SPAN_SAMPLES = 8
private const val ROOT_SAMPLES_PER_TURN = 48

/** The most places a curve is asked its distance from a surface at: a line a hundred metres long, by its length. */
private const val ROOT_SAMPLES_MOST = 1_000_000
private const val ROOT_STEPS = 80
private const val EXTREME_STEPS = 60

/** The share of the tolerance within which the distance at an extreme found is the extreme's ([extreme]). */
private const val EXTREME_SHARE = 0.01
private const val GOLDEN = 0.6180339887498949

private data class ContactKey(val curve: Curve, val start: Double, val end: Double, val surface: Surface, val tolerance: Tolerance)

private val recentContacts = perThread { Recent<ContactKey, CurveContact>(MEETINGS_KEPT) { key, _ -> knotsHeld(key.curve) } }

private fun cachesContact(curve: Curve, surface: Surface): Boolean = surface is BSplineSurface ||
    surface is OffsetSurface ||
    curve is IntersectionCurve ||
    curve is BSplineCurve ||
    curve is ContactCurve

/** The contact of [curve] between [start] and [end] with [surface]. */
fun curveSurfaceContact(curve: Curve, start: Double, end: Double, surface: Surface, tolerance: Tolerance): CurveContact {
    if (curve is IntersectionCurve && (curve.first === surface || curve.second === surface)) return CurveContact.LIES_ON
    if (!cachesContact(curve, surface)) return computedContact(curve, start, end, surface, tolerance)
    val memory = recentContacts.get()
    val key = ContactKey(curve, start, end, surface, tolerance)
    memory[key]?.let { return it }
    return computedContact(curve, start, end, surface, tolerance).also { memory[key] = it }
}

private fun computedContact(curve: Curve, start: Double, end: Double, surface: Surface, tolerance: Tolerance): CurveContact {
    // A floor's edge and a wall swept straight up from the floor meet where the edge meets the wall's profile.
    sweptContact(curve, start, end, surface, tolerance)?.let { return CurveContact(it, false) }
    val crossed = when {
        curve !is Line -> null
        surface is BSplineSurface -> lineSplineRoots(curve, start, end, surface, tolerance)
        surface is OffsetSurface -> lineOffsetRoots(curve, start, end, surface, tolerance)
        else -> null
    }
    return crossed?.let { CurveContact(withinSpan(it, curve, start, end, tolerance).sorted(), false) }
        ?: searchedContact(curve, start, end, surface, tolerance)
}

/**
 * How near [curve] between [start] and [end] comes to [surface] where it neither crosses nor touches it: the least of
 * its distances from it, at the knots a search for where they meet asks and refined between the knots either side of
 * the nearest, as an extreme of the distance is.
 */
fun curveSurfaceNearest(curve: Curve, start: Double, end: Double, surface: Surface, tolerance: Tolerance): Double {
    val along = AlongSurface(surface, tolerance)
    val distance = { t: Double -> abs(along.signedDistance(curve.point(t))) }
    val knots = soughtAt(curve, start, end)
    val nearest = knots.indices.minBy { distance(knots[it]) }
    val span = knots[maxOf(nearest - 1, 0)]..knots[minOf(nearest + 1, knots.lastIndex)]
    return minOf(distance(knots[nearest]), distance(extreme(distance, span, false, fastest(curve), tolerance.linear)))
}

/** Whether [curve] keeps within the linear [tolerance] of [surface] all the way between [start] and [end]. */
internal fun liesOnSurface(curve: Curve, start: Double, end: Double, surface: Surface, tolerance: Tolerance): Boolean {
    val along = AlongSurface(surface, tolerance)
    val liesAt = { t: Double -> abs(along.signedDistance(curve.point(t))) <= tolerance.linear }
    return liesAt(start) && liesAt(end) && liesAt((start + end) * HALF_WAY) &&
        (1 until SPAN_SAMPLES).all { index ->
            index == SPAN_SAMPLES / 2 || liesAt(start + (end - start) * index / SPAN_SAMPLES)
        }
}

/** The contact by the curve's own roots where it has them, a closed form where the pair has one, and else a search along the curve. */
private fun searchedContact(curve: Curve, start: Double, end: Double, surface: Surface, tolerance: Tolerance): CurveContact {
    if (missesBoundedHull(curve, start, end, surface, tolerance)) return CurveContact.NONE
    if (liesOnSurface(curve, start, end, surface, tolerance)) return CurveContact.LIES_ON
    val certified = when (curve) {
        is IntersectionCurve -> tracedRoots(curve, start, end, surface, tolerance)
        is ContactCurve -> contactRoots(curve, start, end, surface, tolerance)
        else -> null
    }
    if (certified != null) return CurveContact(certified, false)
    val roots = when (surface) {
        is Plane -> planeRoots(curve, surface)
        is Cylinder -> when {
            curve is Line -> lineCylinderRoots(curve, surface, tolerance)
            curve is Circle && (curve.frame.z cross surface.frame.z).length <= tolerance.angular ->
                squareCircleCylinderRoots(curve, surface, tolerance)
            else -> null
        }
        is Sphere -> when (curve) {
            is Line -> lineSphereRoots(curve, surface, tolerance)
            is Circle -> circleSphereRoots(curve, surface)
            is Ellipse, is TorusSection, is IntersectionCurve, is ContactCurve, is MitreSeam, is TubeSeam, is NormalFoot, is ChordSide,
            is TouchingBranch, is SectionAcross, is ConicalSpiral, is EasedSpine, is Parabola, is BSplineCurve,
            -> null
        }
        is Cone -> (curve as? Line)?.let { lineConeRoots(it, surface, tolerance) }
        is Torus -> (curve as? Line)?.let { lineTorusRoots(it, surface, tolerance) }
        is Pipe, is Ruled, is BSplineSurface, is OffsetSurface -> null
    } ?: boundedNumericRoots(curve, start, end, surface, tolerance)
    return CurveContact(withinSpan(roots, curve, start, end, tolerance).sorted(), false)
}

private fun withinSpan(roots: List<Double>, curve: Curve, start: Double, end: Double, tolerance: Tolerance): List<Double> {
    val slack = tolerance.linear / max(curve.derivative(start).length, tolerance.linear)
    val period = curve.period
    val moved = if (period == null) roots else roots.map { wrapped(it, start - slack, period) }
    return moved.filter { it >= start - slack && it <= end + slack }.map { it.coerceIn(start, end) }
}

private fun planeRoots(curve: Curve, plane: Plane): List<Double>? {
    val normal = plane.frame.z
    val height = curveCentre(curve)?.let(plane::signedDistance) ?: return null
    return when (curve) {
        is Line -> {
            val rate = curve.direction dot normal
            if (rate == 0.0) emptyList() else listOf(-height / rate)
        }

        is Circle -> harmonicRoots(
            curve.radius * (curve.frame.x dot normal),
            curve.radius * (curve.frame.y dot normal),
            height,
        )

        is Ellipse -> harmonicRoots(
            curve.major * (curve.frame.x dot normal),
            curve.minor * (curve.frame.y dot normal),
            height,
        )

        // The height along a parabola is a quadratic in its parameter.
        is Parabola -> quadraticRoots((curve.bend dot normal) / 2.0, curve.derivative(0.0) dot normal, height)

        is TorusSection, is IntersectionCurve, is ContactCurve, is MitreSeam, is TubeSeam, is NormalFoot, is ChordSide, is TouchingBranch,
        is SectionAcross, is ConicalSpiral, is EasedSpine, is BSplineCurve,
        -> null
    }
}

private fun curveCentre(curve: Curve): Vec3? = when (curve) {
    is Line -> curve.origin
    is Circle -> curve.frame.origin
    is Ellipse -> curve.frame.origin
    is TorusSection -> curve.origin
    is Parabola -> curve.start
    is IntersectionCurve, is ContactCurve, is MitreSeam, is TubeSeam, is NormalFoot, is ChordSide, is TouchingBranch,
    is SectionAcross, is ConicalSpiral,
    is EasedSpine, is BSplineCurve,
    -> null
}

/**
 * Where a traced curve meets [surface] between [start] and [end]. Along a span the signed distance changes no faster
 * than arc length, so a span whose end values add to more than its arc holds no root. The distance's slope along the
 * curve changes no faster than the distance function's Hessian and the curve's curvature allow, so a span whose slope
 * keeps one sign by more than that holds at most one root, where the distance changes sign. Other spans are halved; one
 * no longer than the tolerance whose distance is within it is a tangency, and gives one root.
 */
private fun tracedRoots(curve: IntersectionCurve, start: Double, end: Double, surface: Surface, tolerance: Tolerance): List<Double> {
    val breaks = listOf(start) + curve.knots.flatMap { knot -> curve.period?.let { listOf(knot, knot + it, knot - it) } ?: listOf(knot) }
        .filter { it > start && it < end }.sorted() + end
    return certifiedRoots(curve, breaks, surface, tolerance) { t -> curve.trace.locate(t).second.curvature }
}

/** Where a contact curve meets [surface], by the same certified halving over spans of its proven curvature. */
private fun contactRoots(curve: ContactCurve, start: Double, end: Double, surface: Surface, tolerance: Tolerance): List<Double> {
    val span = if (curve.period == null) minOf(start, end) to maxOf(start, end) else null
    val pieces = curve.pieces(span)
    val period = curve.period
    val knots = pieces.map { it.first }.flatMap { knot -> period?.let { listOf(knot, knot + it, knot - it) } ?: listOf(knot) }
    val breaks = listOf(start) + knots.filter { it > start && it < end }.sorted() + end
    val bends = DoubleArray(pieces.size) { Double.NaN }
    return certifiedRoots(curve, breaks, surface, tolerance) { t ->
        val at = period?.let { wrapped(t, 0.0, it) } ?: t
        val idx = pieceIndex(pieces, at)
        var bend = bends[idx]
        if (bend.isNaN()) {
            val piece = pieces[idx]
            bend = piece.third / (curve.point(piece.first).distanceTo(curve.point(piece.second)) * ARC_PER_CHORD)
            bends[idx] = bend
        }
        bend
    }
}

private fun pieceIndex(pieces: List<Triple<Double, Double, Double>>, at: Double): Int {
    var lo = 0
    var hi = pieces.lastIndex
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (at <= pieces[mid].second) hi = mid else lo = mid + 1
    }
    return lo
}

/**
 * Roots of the signed distance along [curve] between consecutive [breaks], each span's curvature bound given by [bendAt].
 * Where halving stops at spans no longer than the tolerance, each within the tolerance of the surface, the curve touches
 * the surface or crosses it so shallowly that no span proves which: a run of such spans side by side is one contact
 * ([contactOf]), not one at each span. A curve on a round touching a ball along their common circle lies within a micron
 * of the ball for ten microns either side of the touch, and was met there at a dozen points a span apart, each a vertex.
 * A span whose slopes are too flat to prove a root and whose distance provably stays within the tolerance all along,
 * by its ends and its slope's rate, is near the surface whole: a curve lying along a surface for millimetres, as a blend's contact along the rim of a wall exactly as
 * wide as the blend, is not halved to microns all along it. Halving stops at [SPANS_MOST] spans.
 */
private fun certifiedRoots(
    curve: Curve,
    breaks: List<Double>,
    surface: Surface,
    tolerance: Tolerance,
    bendAt: (Double) -> Double,
): List<Double> {
    // Each end of a span is the end of the next, and is halved from again: its point, distance and slope are found once.
    val points = LinkedHashMap<Double, Vec3>()
    val distances = LinkedHashMap<Double, Double>()
    val slopes = LinkedHashMap<Double, Double>()
    val along = AlongSurface(surface, tolerance)
    val point = { t: Double -> points.getOrPut(t) { curve.point(t) } }
    val distance = OfNumber { t -> distances.getOrPut(t) { along.signedDistance(point(t)) } }
    val slope = OfNumber { t -> slopes.getOrPut(t) { along.gradient(point(t)) dot curve.derivative(t).normalized() } }
    var halved = 0

    // One span: what it holds, or null where it is halved ([halvings]).
    fun span(from: Double, to: Double, curvature: Double): List<Met>? {
        val p = point(from)
        val q = point(to)
        val g0 = distance(from)
        val g1 = distance(to)
        val arc = p.distanceTo(q) * ARC_PER_CHORD
        // A span further from the surface than it is long reaches it nowhere: its slopes are not needed.
        if (abs(g0) + abs(g1) > arc) return emptyList()
        val far = max(abs(g0), abs(g1)) + arc
        val bending = surface.curvatureBound((p + q) * HALF_WAY, far)
        val hessian = if (bending * far < HESSIAN_REACH) bending / (1.0 - bending * far) else Double.POSITIVE_INFINITY
        val s0 = slope(from)
        val s1 = slope(to)
        val changes = (g0 <= 0.0) != (g1 <= 0.0)
        return when {
            (s0 > 0.0) == (s1 > 0.0) && min(abs(s0), abs(s1)) > (hessian + curvature) * arc ->
                if (changes) listOf(Met.Root(monotoneRoot(distance, from, to))) else emptyList()
            !changes && keepsOff(g0, g1, (hessian + curvature) * arc * arc * EIGHTH) -> emptyList()
            // Slopes so flat that no span longer than a tenth of a touch's reach would prove a root, and a distance that
            // strays from the straight between its ends by no more than their rate allows: the span lies along the surface.
            max(abs(s0), abs(s1)) <= (hessian + curvature) * tolerance.linear * TOUCH_REACH * FLAT_SHARE &&
                max(abs(g0), abs(g1)) + (hessian + curvature) * arc * arc * EIGHTH <= tolerance.linear -> listOf(Met.Near(listOf(from, to)))
            arc <= tolerance.linear || cannotHalve(from, to) ->
                listOfNotNull(Met.Near(listOf(from, to)).takeIf { min(abs(g0), abs(g1)) <= tolerance.linear })
            ++halved > SPANS_MOST -> fail(
                FailureKind.LIMIT_EXCEEDED,
                "where a ${curve::class.simpleName} meets a ${surface::class.simpleName} is sought over more than $SPANS_MOST spans",
                listOf(p, q),
            )
            else -> null
        }
    }

    val met = CertifiedWalk(curve, surface, tolerance).walk(breaks, point, distance) { from, to ->
        val curvature = bendAt((from + to) / 2)
        halvings(from, to) { a, b -> span(a, b, curvature) }
    }
    return collectMetRoots(met.joined()) { run ->
        stretchOf(run, breaks, point, distance, tolerance) ?: contactOf(run, breaks, distance, slope)
    }
}

private fun collectMetRoots(runs: List<Met>, nearRoots: (Met.Near) -> List<Double>): List<Double> {
    val kept = ArrayList<Double>(runs.size)
    for (run in runs) {
        when (run) {
            is Met.Root -> if (kept.isEmpty() || run.t - kept.last() > 0.0) kept.add(run.t)
            is Met.Near -> for (root in nearRoots(run)) if (kept.isEmpty() || root - kept.last() > 0.0) kept.add(root)
        }
    }
    return kept
}

private class CertifiedWalk(curve: Curve, surface: Surface, tolerance: Tolerance) {
    private val hull = if (curve is IntersectionCurve) surface.boundedHull() else null
    private val curveSlack = if (curve is IntersectionCurve) curve.errorBound + tolerance.linear else 0.0
    private val unitLipschitz = surface is Plane || surface is Cylinder || surface is Sphere || surface is Torus

    fun walk(breaks: List<Double>, point: (Double) -> Vec3, distance: OfNumber, search: (Double, Double) -> List<Met>): List<Met> {
        val found = ArrayList<Met>()
        var i = 0
        val last = breaks.lastIndex
        while (i < last) {
            val from = breaks[i]
            val to = breaks[i + 1]
            val skipped = when {
                hull != null && !spanHitsHull(point(from), point(to), hull, curveSlack) -> i + 1
                unitLipschitz -> lipschitzSkip(breaks, i, abs(distance(from)), point)
                else -> i
            }
            if (skipped > i) {
                i = skipped
                continue
            }
            found += search(from, to)
            i++
        }
        return found
    }
}

private fun spanHitsHull(p: Vec3, q: Vec3, hull: Aabb, margin: Double): Boolean = min(p.x, q.x) <= hull.maxX + margin &&
    hull.minX <= max(p.x, q.x) + margin &&
    min(p.y, q.y) <= hull.maxY + margin &&
    hull.minY <= max(p.y, q.y) + margin &&
    min(p.z, q.z) <= hull.maxZ + margin &&
    hull.minZ <= max(p.z, q.z) + margin

private fun lipschitzSkip(breaks: List<Double>, start: Int, clearance: Double, point: (Double) -> Vec3): Int {
    if (clearance <= 0.0) return start
    var i = start
    var arc = 0.0
    var p = point(breaks[i])
    val last = breaks.lastIndex
    while (i < last) {
        val q = point(breaks[i + 1])
        arc += p.distanceTo(q) * ARC_PER_CHORD
        if (arc >= clearance) break
        p = q
        i++
    }
    return i
}

/**
 * What [span] holds between [from] and [to], in order along it, each span it gives null for halved and its halves taken
 * in turn. The halves wait on a list of their own, never the call stack: a span whose arc stops shrinking as it is
 * halved is halved until its own cap ends it, which no stack holds as calls. Asks before each span whether the work is
 * still wanted.
 */
internal fun <T> halvings(from: Double, to: Double, span: (Double, Double) -> List<T>?): List<T> {
    val met = ArrayList<T>()
    val initial = 2 * 2 * 2 * 2
    var lows = DoubleArray(initial)
    var highs = DoubleArray(initial)
    lows[0] = from
    highs[0] = to
    var top = 1
    while (top > 0) {
        stillWanted()
        top--
        val a = lows[top]
        val b = highs[top]
        val held = span(a, b)
        if (held != null) {
            met += held
            continue
        }
        val middle = (a + b) * HALF_WAY
        if (middle != a && middle != b) {
            if (top + 2 > lows.size) {
                val bigger = lows.size * 2
                lows = lows.copyOf(bigger)
                highs = highs.copyOf(bigger)
            }
            lows[top] = middle
            highs[top] = b
            top++
            lows[top] = a
            highs[top] = middle
            top++
        }
    }
    return met
}

private fun cannotHalve(from: Double, to: Double): Boolean = ((from + to) * HALF_WAY).let { it == from || it == to }

/**
 * Whether a distance [from] and [to] at a span's ends, of one sign, keeps off the surface all along: both ends further
 * off than it can [bend] back by between them. No root, however flat it lies.
 */
private fun keepsOff(from: Double, to: Double, bend: Double): Boolean = from != 0.0 && to != 0.0 && min(abs(from), abs(to)) > bend

/** These, with each run of [Met.Near] spans side by side joined into one. */
private fun List<Met>.joined(): List<Met> {
    val kept = ArrayList<Met>(size)
    val run = ArrayList<Double>()
    val close = { if (run.isNotEmpty()) kept += Met.Near(run.toList()).also { run.clear() } }
    for (next in this) {
        when {
            next is Met.Near && run.isNotEmpty() && run.last() == next.from -> run += next.places.drop(1)
            next is Met.Near -> close().also { run += next.places }
            else -> close().also { kept += next }
        }
    }
    close()
    return kept
}

/** What a span of a curve says of its contact with a surface: a proven [Root], or a run of spans [Near] it that prove none. */
private sealed interface Met {
    class Root(val t: Double) : Met

    /** Spans side by side, by their ends in order. */
    class Near(val places: List<Double>) : Met {
        val from: Double get() = places.first()
        val to: Double get() = places.last()
    }
}

/**
 * Where a curve comes onto a surface along a [run] of spans near it and where it leaves it, where those lie further
 * apart than [TOUCH_REACH] tolerances: a stretch the curve runs along the surface, met at both; else none. It comes onto
 * it and leaves it at the first and last ends of its spans it does not only pass on its way ([passedBy]). Beyond the run
 * the curve lies further off than at its ends; the curve's own ends, first and last of [breaks], have nothing beyond
 * them, and stay. A curve that touches a surface and curves slowly away from it comes onto it and leaves it at one
 * place, however long the run.
 */
private fun stretchOf(
    run: Met.Near,
    breaks: List<Double>,
    point: (Double) -> Vec3,
    distance: OfNumber,
    tolerance: Tolerance,
): List<Double>? {
    val beyond = { t: Double -> if (t == breaks.first() || t == breaks.last()) distance(t) else 2.0 * distance(t) }
    val marks = listOf(run.from to beyond(run.from)) + run.places.map { it to distance(it) } + (run.to to beyond(run.to))
    val passed = passedBy(marks, tolerance).toSet()
    val (onto, off) = run.places.filter { it !in passed }.let { it.first() to it.last() }
    return listOf(onto, off).takeIf { point(onto).distanceTo(point(off)) > tolerance.linear * TOUCH_REACH }
}

/**
 * The contact a [run] of spans near the surface stands for, one where the curve comes onto the surface and leaves it
 * at places within [TOUCH_REACH] tolerances of each other. Where the curve turns towards the surface and away again
 * along it, it touches, at the turn: where its slope to the surface is nought. Where it does not turn, it crosses where
 * its distance changes sign, or comes nearest at the end of the run nearer the surface. A run from the curve's own end,
 * first or last of [breaks], meets the surface at that end, where it lies within the tolerance: a curve on a round that
 * ends where the round runs smoothly into a plane touches the plane there, its distance from it growing as the square of
 * the way along, and a sign that rounding gives that distance placed the touch a tenth of a micron along the curve, a
 * vertex of its own beside the corner.
 */
private fun contactOf(run: Met.Near, breaks: List<Double>, distance: OfNumber, slope: OfNumber): List<Double> {
    val (from, to) = run.from to run.to
    val (g0, g1) = distance(from) to distance(to)
    return listOf(
        when {
            from == breaks.first() && abs(g0) <= abs(g1) -> from
            to == breaks.last() && abs(g1) <= abs(g0) -> to
            (slope(from) > 0.0) != (slope(to) > 0.0) -> monotoneRoot(slope, from, to)
            (g0 <= 0.0) != (g1 <= 0.0) -> monotoneRoot(distance, from, to)
            abs(g0) <= abs(g1) -> from
            else -> to
        },
    )
}

private const val HALF_WAY = 0.5
private const val EIGHTH = 0.125
private const val HESSIAN_REACH = 0.5

/** How many spans a search for where a curve meets a surface halves at most. */
private const val SPANS_MOST = 200_000

/**
 * Solutions of `a cos t + b sin t + c = 0`. A tangency within rounding gives one root, at the extreme itself: the
 * arc cosine places it only to about the square root of the rounding error, further from the true point of touching
 * than the tolerance, and a second vertex there leaves a sliver of an edge. It is told by the level, not by the angle:
 * the level `-c` lies within [HARMONIC_SLACK] of the amplitude, either side of it. Told by the angle, a circle of
 * 1 mm that touched a plane 40 mm from the origin was given two roots 1.6e-7 apart, since the rounding of 40 is
 * already more than an angle of 1e-7 allows.
 */
private fun harmonicRoots(a: Double, b: Double, c: Double): List<Double> {
    val amplitude = hypot(a, b)
    if (amplitude == 0.0) return emptyList()
    val ratio = -c / amplitude
    val phase = atan2(b, a)
    return when {
        abs(ratio) > 1.0 + HARMONIC_SLACK -> emptyList()
        ratio >= 1.0 - HARMONIC_SLACK -> listOf(phase)
        ratio <= -1.0 + HARMONIC_SLACK -> listOf(phase + PI)
        else -> acos(ratio).let { offset -> listOf(phase - offset, phase + offset) }
    }
}

/** How near the amplitude a level lies, as a share of it, to touch rather than cross: above the rounding of a model's sizes. */
private const val HARMONIC_SLACK = 1e-12

/** What rounding leaves of a place, as a share of how far out it lies, once it has been turned and moved. */
internal val PLACE_ROUNDING = 64 * 1.0.ulp

private fun lineCylinderRoots(line: Line, cylinder: Cylinder, tolerance: Tolerance): List<Double> {
    val axis = cylinder.frame.z
    val ox = line.origin.x - cylinder.frame.origin.x
    val oy = line.origin.y - cylinder.frame.origin.y
    val oz = line.origin.z - cylinder.frame.origin.z
    val dirAlong = line.direction dot axis
    val dx = line.direction.x - axis.x * dirAlong
    val dy = line.direction.y - axis.y * dirAlong
    val dz = line.direction.z - axis.z * dirAlong
    val offAlong = ox * axis.x + oy * axis.y + oz * axis.z
    val ax = ox - axis.x * offAlong
    val ay = oy - axis.y * offAlong
    val az = oz - axis.z * offAlong
    val rate = dx * dx + dy * dy + dz * dz
    if (rate <= tolerance.angular * tolerance.angular) return emptyList()
    val nearest = -(ax * dx + ay * dy + az * dz) / rate
    val cx = ax + dx * nearest
    val cy = ay + dy * nearest
    val cz = az + dz * nearest
    val closest = sqrt(cx * cx + cy * cy + cz * cz)
    val gap = closest - cylinder.radius
    return when {
        gap > tolerance.linear -> emptyList()
        gap >= -tolerance.linear -> listOf(nearest)
        else -> {
            val half = sqrt((cylinder.radius * cylinder.radius - closest * closest) / rate)
            listOf(nearest - half, nearest + half)
        }
    }
}

/**
 * Where a line meets a cone, in closed form: along the line the square of the distance from the axis less the square
 * of the cone's radius at that height is a quadratic. A line touching the cone gives one root; a root beyond the
 * apex, where the cone is not, gives none.
 */
private fun lineConeRoots(line: Line, cone: Cone, tolerance: Tolerance): List<Double> {
    val way = Vec3(line.direction dot cone.frame.x, line.direction dot cone.frame.y, line.direction dot cone.frame.z)
    // Measured from the line's point nearest the apex, so a line that starts far off loses nothing to rounding.
    val apex = Vec3(0.0, 0.0, if (cone.slope == 0.0) 0.0 else -cone.radius / cone.slope)
    val near = -((cone.frame.toLocal(line.origin) - apex) dot way) / (way dot way)
    val from = cone.frame.toLocal(line.point(near))
    val wide = cone.radius + cone.slope * from.z
    val widening = cone.slope * way.z
    val square = way.x * way.x + way.y * way.y - widening * widening
    val linear = 2.0 * (from.x * way.x + from.y * way.y - wide * widening)
    // Where the quadratic turns the line is nearest the cone or deepest in it: within the tolerance of it there, it touches.
    val turn = (-linear / (2.0 * square)).takeIf { it.isFinite() && abs(cone.signedDistance(line.point(near + it))) <= tolerance.linear }
    val roots = turn?.let(::listOf) ?: quadraticRoots(square, linear, from.x * from.x + from.y * from.y - wide * wide)
    return roots.filter { wide + widening * it >= -tolerance.linear }.map { near + it }
}

/**
 * Where a line meets a torus. Along the line the product of its squared distances from the tube's middle circle, on
 * either side of the axis, each less the tube's radius squared, is a quartic: between two of the up to three places
 * it turns, the roots of a cubic, it only rises or falls, so each crossing lies between two of them or the ends of
 * the line's stretch within a ball that holds the torus, and a touch lies at one of them. However long the line, the
 * torus is asked at no more than five places before its roots are closed in on.
 */
private fun lineTorusRoots(line: Line, torus: Torus, tolerance: Tolerance): List<Double> {
    val way = Vec3(line.direction dot torus.frame.x, line.direction dot torus.frame.y, line.direction dot torus.frame.z)
    val a = way dot way
    // Measured from the line's point nearest the torus's middle, so a line that starts far off loses nothing to rounding.
    val near = -(torus.frame.toLocal(line.origin) dot way) / a
    val from = torus.frame.toLocal(line.point(near))
    val reach = BALL * (torus.major + torus.minor)
    val within = quadraticRoots(a, 0.0, (from dot from) - reach * reach).sorted().takeIf { it.size == 2 } ?: return emptyList()
    val c = (from dot from) + torus.major * torus.major - torus.minor * torus.minor
    val around = 4.0 * torus.major * torus.major
    val (e, f) = (way.x * way.x + way.y * way.y) to 2.0 * (from.x * way.x + from.y * way.y)
    val quartic = OfNumber { t -> (a * t * t + c).let { it * it } - around * ((e * t + f) * t + from.x * from.x + from.y * from.y) }
    val distance = OfNumber { t -> torus.signedDistance(line.point(near + t)) }
    val turns = cubicRoots(0.0, (2.0 * a * c - around * e) / (2.0 * a * a), -around * f / (4.0 * a * a))
        .filter { it > within.first() && it < within.last() }
    val touches = turns.filter { abs(distance(it)) <= tolerance.linear }
    // A touch the line passes through the surface at stands for the crossing there.
    val crossings = (within + turns - touches.toSet()).sorted().map { it to quartic(it) }.zipWithNext().mapNotNull { (low, high) ->
        val crosses = low.second * high.second < 0.0 && touches.none { it > low.first && it < high.first }
        if (crosses) monotoneRoot(quartic, low.first, high.first, low.second, high.second) else null
    }
    // A spindle's quartic is nothing on its inner lobe too, which is no part of the surface the tube's outside makes.
    return (touches + crossings.filter { abs(distance(it)) <= tolerance.linear }).sorted().map { near + it }
}

/** How many times as far as a torus reaches from its middle a line is looked along for it: clear of it at both ends. */
private const val BALL = 2.0

/** The crossings are ordered along the line. A tangent has no interval inside the surface. */
internal fun throughRound(line: Line, surface: Surface, fit: Tolerance): List<Double> = when (surface) {
    is Cylinder -> lineCylinderRoots(line, surface, fit)
    is Sphere -> lineSphereRoots(line, surface, fit)
    is Cone -> lineConeRoots(line, surface, fit).sorted()
    else -> emptyList()
}

/** Where a line meets a sphere, in closed form; a line touching it gives one root. */
private fun lineSphereRoots(line: Line, sphere: Sphere, tolerance: Tolerance): List<Double> {
    val ox = line.origin.x - sphere.frame.origin.x
    val oy = line.origin.y - sphere.frame.origin.y
    val oz = line.origin.z - sphere.frame.origin.z
    val d = line.direction
    val nearest = -(ox * d.x + oy * d.y + oz * d.z)
    val cx = ox + d.x * nearest
    val cy = oy + d.y * nearest
    val cz = oz + d.z * nearest
    val closest = sqrt(cx * cx + cy * cy + cz * cz)
    val gap = closest - sphere.radius
    return when {
        gap > tolerance.linear -> emptyList()
        gap >= -tolerance.linear -> listOf(nearest)
        else -> {
            val half = sqrt(sphere.radius * sphere.radius - closest * closest)
            listOf(nearest - half, nearest + half)
        }
    }
}

/** Where a circle meets a sphere: the squared distance from the centre along the circle is harmonic in its angle. */
private fun circleSphereRoots(circle: Circle, sphere: Sphere): List<Double> {
    val offset = circle.frame.origin - sphere.frame.origin
    return harmonicRoots(
        2.0 * circle.radius * (circle.frame.x dot offset),
        2.0 * circle.radius * (circle.frame.y dot offset),
        (offset dot offset) + circle.radius * circle.radius - sphere.radius * sphere.radius,
    )
}

/**
 * Where a circle in a plane square to a cylinder's axis meets it: the meeting of two circles in that plane, solved in
 * closed form. A tangency, or two crossings nearer each other than the tolerance, gives the one point on the line of centres; root finding would place it only to about the
 * square root of the rounding error, and two such estimates of one point can land further apart than the tolerance.
 */
private fun squareCircleCylinderRoots(circle: Circle, cylinder: Cylinder, tolerance: Tolerance): List<Double> {
    val axis = cylinder.frame.z
    val offset = cylinder.frame.origin - circle.frame.origin
    val toCentre = offset - axis * (offset dot axis)
    val apart = toCentre.length
    val r1 = circle.radius
    val r2 = cylinder.radius
    val external = apart - (r1 + r2)
    val internal = apart - abs(r1 - r2)
    if (apart <= tolerance.linear || external > tolerance.linear || internal < -tolerance.linear) return emptyList()
    // Half the chord between the crossings, by Heron's product of the gaps, each worked out from the sizes themselves:
    // squaring sizes of millimetres and taking them from each other would leave rounding of their squares in it.
    val chord = -external * (apart + r1 - r2) * (apart + r2 - r1) * (apart + r1 + r2)
    val half = sqrt(maxOf(0.0, chord)) / (2.0 * apart)
    // Two circles that just touch overlap by the rounding of where they lie, and that alone sets crossings further apart
    // than the tolerance: a cylinder and its mirror image touching along a line were cut there twice, turned about.
    val placed = PLACE_ROUNDING * (circle.frame.origin.length + cylinder.frame.origin.length + r1 + r2)
    val touches = abs(external) <= placed || abs(internal) <= placed
    return when {
        // Crossings further apart than the tolerance are two however near the circles come to touching: the curves
        // where the faces meet end at each, and an edge between them that runs within the tolerance is still an edge.
        !touches && 2.0 * half > tolerance.linear -> {
            val unit = toCentre / apart
            val sideways = circle.frame.z cross unit
            val foot = circle.frame.origin + unit * ((apart * apart + r1 * r1 - r2 * r2) / (2.0 * apart))
            listOf(circle.parameter(foot + sideways * half), circle.parameter(foot - sideways * half))
        }
        abs(external) <= tolerance.linear -> listOf(circle.parameter(circle.frame.origin + toCentre * (r1 / apart)))
        else -> {
            val side = if (r1 >= r2) 1.0 else -1.0
            listOf(circle.parameter(circle.frame.origin + toCentre * (side * r1 / apart)))
        }
    }
}

/**
 * Roots of the signed distance along a smooth curve, tangencies included, by bracketing between sampled extremes. By
 * the distance's values alone an extreme is placed only to about the square root of their rounding, which for a curve
 * that touches with a radius of a few millimetres is more than the tolerance, and the vertex put there is not the one
 * the faces' other edges come to. So an extreme that lies on the surface, a touch, is placed where the distance's rate
 * along the curve changes sign ([touchNear]).
 */
private fun missesBoundedHull(curve: Curve, start: Double, end: Double, surface: Surface, tolerance: Tolerance): Boolean {
    val hull = surface.boundedHull() ?: return false
    val box = curve.boxOver(minOf(start, end)..maxOf(start, end)) ?: return false
    return !box.overlaps(hull, tolerance.linear)
}

private fun missesBoundedPieces(curve: Curve, start: Double, end: Double, surface: Surface, tolerance: Tolerance): Boolean {
    val hull = surface.boundedHull() ?: return false
    val box = curve.boxOver(minOf(start, end)..maxOf(start, end)) ?: return false
    return !box.overlaps(hull, tolerance.linear) || missesSplinePieces(box, surface, tolerance.linear)
}

private fun boundedNumericRoots(curve: Curve, start: Double, end: Double, surface: Surface, tolerance: Tolerance): List<Double> =
    if (missesBoundedPieces(curve, start, end, surface, tolerance)) emptyList() else numericRoots(curve, start, end, surface, tolerance)

private fun numericRoots(curve: Curve, start: Double, end: Double, surface: Surface, tolerance: Tolerance): List<Double> {
    stillWanted()
    val along = AlongSurface(surface, tolerance)
    val distance = { t: Double ->
        stillWanted()
        CurveContactWork.distances += 1
        along.signedDistance(curve.point(t))
    }
    val rate = OfNumber { t -> along.gradient(curve.point(t)) dot curve.derivative(t) }
    if (curve !is BSplineCurve && (end - start) / TWO_PI * ROOT_SAMPLES_PER_TURN > ROOT_SAMPLES_MOST) {
        fail(
            FailureKind.LIMIT_EXCEEDED,
            "where a ${curve::class.simpleName} meets a ${surface::class.simpleName} is sought at more than $ROOT_SAMPLES_MOST places along it",
            listOf(curve.point(start), curve.point(end)),
        )
    }
    val knots = narrowed(soughtAt(curve, start, end), curve, surface, tolerance)
    val near = nearSpans(curve, knots, surface, tolerance)
    val values = nearValues(knots, near, distance)
    val valueAt = { index: Int -> values[index] ?: distance(knots[index]) }
    val speed = fastest(curve)
    val placed = { from: Double, to: Double, maximum: Boolean ->
        val found = extreme(distance, from..to, maximum, speed, tolerance.linear)
        val height = distance(found)
        if (abs(height) <= tolerance.linear) touchNear(rate, found, from, to).let { it to distance(it) } else found to height
    }
    val extremes = (betweenExtremes(knots, near, valueAt, placed) + endExtremes(knots, near, valueAt, rate, placed)).distinctBy { it.first }
    val extremeSet = extremes.mapTo(LinkedHashSet(extremes.size)) { it.first }
    val passed = passedAmong(values.map { (index, value) -> knots[index] to value }, extremes, Span(start, end, extremeSet), tolerance)
    val rawRoots = spanRoots(knots, near, values, extremes.sortedBy { it.first }, RootSearch(curve, distance, rate, tolerance))
    endOn(knots, near, values, tolerance)?.let(rawRoots::add)
    val roots = rawRoots.distinct().filter { it !in passed && along.pointOnSurface(curve.point(it), tolerance.linear) }
    return stretchEnds(deduplicated(roots, curve, tolerance, distance, Span(start, end, extremeSet)), distance, tolerance)
}

private class RootSearch(val curve: Curve, val distance: (Double) -> Double, val rate: OfNumber, val tolerance: Tolerance)

private fun nearValues(knots: List<Double>, near: List<Int>, distance: (Double) -> Double): Map<Int, Double> {
    val steps = knots.lastIndex
    val values = LinkedHashMap<Int, Double>()
    var lastValued = -1
    for (spanIdx in near) {
        val lo = max(spanIdx - 1, lastValued + 1)
        val hi = min(spanIdx + 2, steps)
        for (idx in lo..hi) values[idx] = distance(knots[idx])
        if (hi > lastValued) lastValued = hi
    }
    return values
}

private fun betweenExtremes(
    knots: List<Double>,
    near: List<Int>,
    valueAt: (Int) -> Double,
    placed: (Double, Double, Boolean) -> Pair<Double, Double>,
): List<Pair<Double, Double>> {
    val steps = knots.lastIndex
    val between = ArrayList<Pair<Double, Double>>()
    var prevCandidate = 0
    for (spanIdx in near) {
        for (index in max(spanIdx, prevCandidate + 1)..min(spanIdx + 1, steps - 1)) {
            prevCandidate = index
            // Two knots either side of an extreme may lie as far from the surface as each other: it is sought on to the next.
            val level = index + 1 < steps && valueAt(index + 1) == valueAt(index)
            val last = if (level) index + 2 else index + 1
            val turns = (valueAt(index) - valueAt(index - 1)) * (valueAt(last) - valueAt(index)) < 0.0
            if (turns) between.add(placed(knots[index - 1], knots[last], valueAt(index) > valueAt(index - 1)))
        }
    }
    return between
}

// An extreme between the first two knots, or the last two, has no knot beyond it to show the turn: the rate at the end does.
private fun endExtremes(
    knots: List<Double>,
    near: List<Int>,
    valueAt: (Int) -> Double,
    rate: OfNumber,
    placed: (Double, Double, Boolean) -> Pair<Double, Double>,
): List<Pair<Double, Double>> {
    val steps = knots.lastIndex
    val atEnds = ArrayList<Pair<Double, Double>>(2)
    if (near.firstOrNull() == 0) {
        val leaving = rate(knots[0])
        if ((valueAt(1) - valueAt(0)) * leaving < 0.0) atEnds.add(placed(knots[0], knots[1], leaving > 0.0))
    }
    if (near.lastOrNull() == steps - 1) {
        val leaving = -rate(knots[steps])
        if (-(valueAt(steps) - valueAt(steps - 1)) * leaving < 0.0) {
            atEnds.add(placed(knots[steps - 1], knots[steps], leaving > 0.0))
        }
    }
    return atEnds
}

private fun spanRoots(
    knots: List<Double>,
    near: List<Int>,
    values: Map<Int, Double>,
    sortedExtremes: List<Pair<Double, Double>>,
    search: RootSearch,
): ArrayList<Double> {
    val rawRoots = ArrayList<Double>()
    val marks = ArrayList<Pair<Double, Double>>()
    var eIdx = 0
    for (index in near) {
        val k0 = knots[index]
        val k1 = knots[index + 1]
        while (eIdx < sortedExtremes.size && sortedExtremes[eIdx].first <= k0) eIdx++
        marks.clear()
        marks.add(k0 to values.getValue(index))
        var cur = eIdx
        while (cur < sortedExtremes.size && sortedExtremes[cur].first < k1) {
            marks.add(sortedExtremes[cur])
            cur++
        }
        eIdx = cur
        marks.add(k1 to values.getValue(index + 1))
        rawRoots.addAll(rootsBetween(marks, search.curve, search.distance, search.rate, search.tolerance))
    }
    return rawRoots
}

/** The curve's end where the last of [knots] lies on the surface, by its distance among [values], its span [near] it. */
private fun endOn(knots: List<Double>, near: List<Int>, values: Map<Int, Double>, tolerance: Tolerance): Double? {
    val last = knots.lastIndex
    return knots[last].takeIf { near.lastOrNull() == last - 1 && abs(values.getValue(last)) <= tolerance.linear }
}

/**
 * [roots] with each stretch along which the curve lies on the surface given by its two ends alone: a curve meets a
 * surface it runs along where it comes onto it and where it leaves it, not at each place it was asked along the way. A
 * file's fitted edge with a straight stretch along a flat side was otherwise met there every few tenths of a millimetre,
 * and split at each, and the cuts along the side ended at points that were none of the other solid's.
 */
private fun stretchEnds(roots: List<Double>, distance: (Double) -> Double, tolerance: Tolerance): List<Double> {
    if (roots.size <= 2) return roots
    val alongBetween = roots.zipWithNext { a, b ->
        (1 until STRETCH_SAMPLES).all { abs(distance(a + (b - a) * it / STRETCH_SAMPLES)) <= tolerance.linear }
    }
    // A root is kept unless the curve lies on the surface on both sides of it.
    return roots.filterIndexed { index, _ -> index == 0 || index == roots.lastIndex || !(alongBetween[index - 1] && alongBetween[index]) }
}

/**
 * The places of [marks], a curve's signed distances from a surface at places in order along it, that the curve only
 * passes on its way onto the surface or away from it: within the tolerance of it, with the places either side on the
 * same side of it, one nearer and one further. A curve meets a surface where it comes nearest it, crosses it or lies on
 * it, not at each place on the way there that lies within the tolerance. So a curve that touches a surface and curves
 * away from it slowly is met at the touch alone, however far along it stays within the tolerance; and one that runs
 * along a surface and leaves it is met where it leaves, at the last place it lies on it, not at the last place the
 * tolerance still holds. A file's spline edge that touched a wall at its start and stayed within the tolerance of it
 * for a fifth of a millimetre was otherwise met again there too, and split at a point a micron off the wall.
 */
private fun passedBy(marks: List<Pair<Double, Double>>, tolerance: Tolerance): List<Double> =
    marks.windowed(AROUND).filter { (before, at, after) -> passes(before.second, at.second, after.second, tolerance) }.map { it[1].first }

/**
 * The places among the distances asked at [knots] and the [extremes] found between them that the curve only passes
 * ([passedBy]): neither an extreme, nor an end of the [span], where a corner is.
 */
private fun passedAmong(
    knots: List<Pair<Double, Double>>,
    extremes: List<Pair<Double, Double>>,
    span: Span,
    tolerance: Tolerance,
): Set<Double> = passedBy((knots + extremes).distinctBy { it.first }.sortedBy { it.first }, tolerance)
    .filterTo(LinkedHashSet()) { t -> t != span.start && t != span.end && t !in span.extremes }

/** A place along a curve and the places either side of it. */
private const val AROUND = 3

/** Whether a curve whose signed distance from a surface is [before], [at] and [after] at three places in turn only nears it or only leaves it at the middle one, within the tolerance. */
private fun passes(before: Double, at: Double, after: Double, tolerance: Tolerance): Boolean =
    at != 0.0 && abs(at) <= tolerance.linear && before * at >= 0.0 && after * at >= 0.0 &&
        (abs(before) - abs(at)) * (abs(at) - abs(after)) > 0.0

/** At how many places between two roots the curve is asked whether it lies on the surface all the way. */
private const val STRETCH_SAMPLES = 4

// An offset may fold, so only a foot on the wall within linear precision can seed the next point.
private class AlongSurface(private val surface: Surface, tolerance: Tolerance) {
    private val reach = tolerance.linear * NEAR_SURFACE
    private val offsetFit = min(tolerance.linear, Tolerance.DEFAULT.linear)
    private var last: Vec2? = null

    private inline fun <T> OffsetSurface.atFoot(p: Vec3, result: (Vec3, Vec3) -> T): T {
        val uv = last?.let { parametersNear(p, it, offsetFit) } ?: parameters(p)
        val normal = normal(uv)
        val foot = point(uv)
        last = uv.takeIf { foot.distanceTo(p) <= offsetFit }
        return result(foot, normal)
    }

    fun pointOnSurface(p: Vec3, within: Double): Boolean = when (surface) {
        is BSplineSurface -> {
            val uv = surface.parametersWithin(p, within, last) ?: return false
            last = uv
            p.distanceTo(surface.point(uv)) <= within
        }
        is OffsetSurface -> {
            if (!surface.base.pieceTree.hasHolding(p, within + abs(surface.distance))) return false
            surface.atFoot(p) { foot, _ -> p.distanceTo(foot) <= within }
        }
        else -> p.distanceTo(surface.point(surface.parameters(p))) <= within
    }

    fun signedDistance(p: Vec3): Double {
        if (surface is OffsetSurface) return surface.atFoot(p) { foot, normal -> (p - foot) dot normal }
        val spline = surface as? BSplineSurface ?: return surface.signedDistance(p)
        if (!p.isFinite) return Double.NaN
        val uv = last?.let { spline.parametersNear(p, it, reach) } ?: spline.parameters(p)
        val distance = (p - spline.point(uv)) dot spline.normal(uv)
        last = uv.takeIf { abs(distance) <= reach }
        return distance
    }

    fun gradient(p: Vec3): Vec3 {
        if (surface is OffsetSurface) {
            TracingWork.gradients++
            return surface.atFoot(p) { _, normal -> normal }
        }
        val spline = surface as? BSplineSurface ?: return surface.gradient(p)
        if (!p.isFinite) return Vec3.ZERO
        val uv = last?.let { spline.parametersNear(p, it, reach) } ?: spline.parameters(p)
        val distance = (p - spline.point(uv)) dot spline.normal(uv)
        last = uv.takeIf { abs(distance) <= reach }
        return spline.distanceGradient(p, uv = uv)
    }
}

/** How many tolerances off a spline surface a point may lie to be found from the last point's nearest ([AlongSurface]). */
private const val NEAR_SURFACE = 100.0

/**
 * The parameters from [start] to [end], both among them, at which a curve is asked its distance from a surface:
 * [ROOT_SAMPLES_PER_TURN] to a turn of a curve that turns with its parameter. A B-spline's parameter is whatever its
 * file chose, a helix of twenty turns as soon over nothing to one as another over its length: each of its pieces is
 * asked in one stretch more than its degree, since along a piece its distance from a plane is a polynomial of that degree.
 */
private fun soughtAt(curve: Curve, start: Double, end: Double): List<Double> = if (curve is BSplineCurve) {
    val stretches = curve.degree + 1
    curve.pieces(start, end).zipWithNext().flatMap { (from, to) -> List(stretches) { from + (to - from) * it / stretches } } + end
} else {
    val turns = max((end - start) / TWO_PI, 1.0 / ROOT_SAMPLES_PER_TURN)
    val steps = (turns * ROOT_SAMPLES_PER_TURN).toInt() + 1
    // The last is the span's end itself, not one worked out to within a rounding of it: a touch there is told by being there.
    List(steps) { start + (end - start) * it / steps } + end
}

/**
 * The roots of [distance] between consecutive [marks], each a parameter with the distance there, between which it only
 * rises or only falls: a mark on the surface, and a crossing between two marks either side of it. A mark within the
 * tolerance that nears the surface towards a crossing more than [TOUCH_REACH] tolerances on is no contact of its own but
 * that crossing's approach, where two surfaces about to touch let a curve run within the tolerance of one for a while:
 * the crossing is the root. Nearer, the two are one touch, placed at the mark, where the mark lies on the surface as
 * nearly as an extreme is found ([EXTREME_SHARE]). A mark further off is only a place the curve was asked at on its
 * way to the crossing, or the bottom of a dip it crosses into and out of: either way the crossing is the root. A
 * pin's seam crossing a disk's bottom round at six degrees was met at a knot a third of a micron under the round,
 * three microns short of the crossing, and the cut along the round, which ended at the crossing, missed the seam's
 * vertex by a micron and a half; and where the seam dipped a micron into the round for a tenth of a millimetre, the
 * two cuts across it, one each way, met it at one touch between them. The last mark is no root here: it is the next
 * span's first, or the curve's end, a root where it lies on the surface ([numericRoots]).
 */
private fun rootsBetween(
    marks: List<Pair<Double, Double>>,
    curve: Curve,
    distance: (Double) -> Double,
    rate: OfNumber,
    tolerance: Tolerance,
): List<Double> = marks.zipWithNext().mapNotNull { (a, b) ->
    val crosses = a.second * b.second < 0.0
    val crossing = { monotoneRoot(distance, a.first, b.first, a.second, b.second) }
    val on = abs(a.second) <= tolerance.linear
    val touch = abs(a.second) <= tolerance.linear * EXTREME_SHARE
    when {
        on && crosses && (!touch || a.second * rate(a.first) < 0.0) -> crossing().takeIf { t ->
            // Where the distance jumps, as across a pipe's spine, its sign changes with no crossing.
            abs(distance(t)) <= tolerance.linear &&
                (!touch || curve.point(a.first).distanceTo(curve.point(t)) > tolerance.linear * TOUCH_REACH)
        } ?: a.first
        on -> a.first
        crosses -> crossing()
        else -> null
    }
}

/**
 * [knots] with others between them where [curve] runs further from one to the next than [surface] is wide ([girth]) and
 * may meet it on the way: each such stretch is halved until it is no longer than that, or is shown clear of the surface.
 * Only within a B-spline's own knots: a search carried five hundred units past them made two million places there.
 * An arc of two hundred millimetres' radius asked every few degrees went into a round of half a millimetre's and
 * out of it between two places asked, both outside, and was said to miss it.
 */
private fun narrowed(knots: List<Double>, curve: Curve, surface: Surface, tolerance: Tolerance): List<Double> {
    val girth = surface.girth ?: return knots
    val speed = curve.speedLimit()?.takeIf { it > 0.0 } ?: return knots
    if (knots.zipWithNext().all { (from, to) -> (to - from) * speed <= girth }) return knots
    val made = mutableListOf(knots.first())
    fun halve(from: Double, to: Double) {
        stillWanted()
        val half = (to - from) / 2 * speed
        val middle = (from + to) / 2
        if (2 * half > girth && surface.clearance(curve.point(middle), half + tolerance.linear) < half + tolerance.linear) {
            halve(from, middle)
            halve(middle, to)
        } else {
            made += to
        }
    }
    // Past its own knots a B-spline is its end pieces run on as polynomials, off to anywhere at any speed: a stretch out
    // there is no shape to pass through a round, and is asked as it was.
    val own = (curve as? BSplineCurve)?.let { it.knots.first()..it.knots.last() }
    knots.zipWithNext().forEach { (from, to) -> if (own == null || (from in own && to in own)) halve(from, to) else made += to }
    return made
}

/** The least width a curve can pass through this surface over, in and out again: the radius of its tube; null where it has none. */
private val Surface.girth: Double? get() = when (this) {
    is Cylinder -> radius
    is Sphere -> radius
    is Torus -> minor
    is Pipe -> radius
    is Plane, is Cone, is Ruled, is BSplineSurface, is OffsetSurface -> null
}

/**
 * The spans between consecutive [knots] along [curve] that [surface] may come within the tolerance of, each by the
 * place of its first knot. Where the surface says how clear of it a point lies and the curve how fast it runs, the
 * knots the curve cannot reach the surface by are passed over: a ray is asked its distance where it nears a face, not
 * all along. Past its border a surface with one is no surface, and a root of its slope carried on out there is none.
 */
private fun nearSpans(curve: Curve, knots: List<Double>, surface: Surface, tolerance: Tolerance): List<Int> {
    // A spline's control polygon bounds its speed only within its knot range.
    val extended = curve is BSplineCurve && (knots.first() < curve.from || knots.last() > curve.to)
    if (surface is Cone && extended) {
        return knots.indices.toList().dropLast(1)
    }
    val speed = curve.speedLimit() ?: return boxedNearSpans(curve, knots, surface, tolerance) ?: knots.indices.toList().dropLast(1)
    val proven = (surface as? OffsetSurface)?.bends
    val last = knots.lastIndex
    val endKnot = knots[last]
    val near = ArrayList<Int>()
    var at = 0
    while (at < last) {
        stillWanted()
        val knot = knots[at]
        val p = curve.point(knot)
        val step = (knots[at + 1] - knot) * speed
        val clear = if (proven != null) {
            provenClear(proven, p, step, (endKnot - knot) * speed, tolerance) / speed
        } else {
            (surface.clearance(p, step + tolerance.linear) - tolerance.linear) / speed
        }
        val next = firstPast(knots, at + 1, knot, clear)
        if (next == at + 1) near.add(at)
        at = max(next - 1, at + 1)
    }
    return near
}

private fun firstPast(knots: List<Double>, from: Int, origin: Double, clear: Double): Int {
    var lo = from
    var hi = knots.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (knots[mid] - origin > clear) hi = mid else lo = mid + 1
    }
    return lo
}

/**
 * How far clear of a surface whose bends are [proven] [p] lies, proven ([SurfaceBends.clearOf]): nothing where it is not
 * shown clear by the [step] to the next place asked, else that step doubled while still shown clear, up to the [rest]
 * of the way. An offset's base, searched for its nearest, showed nothing of how far off its offset lies: a point on a
 * cup's inside wall lies the wall's thickness off its outside, and the search's bound, less that thickness, was none.
 */
private fun provenClear(proven: SurfaceBends, p: Vec3, step: Double, rest: Double, tolerance: Tolerance): Double {
    if (step <= 0.0 || !proven.clearOf(p, step + tolerance.linear)) return 0.0
    var clear = step
    while (clear < rest && proven.clearOf(p, 2 * clear + tolerance.linear)) clear *= 2
    return clear
}

/**
 * The spans between consecutive [knots] along a curve with no speed of its own that [surface] may come within the
 * tolerance of, where the curve tells a box it keeps within over a stretch ([boxOver]), as a chamfer's cut does from its
 * edge's: a stretch whose box keeps clear of the surface is passed over whole, else halved, down to single spans. Each
 * point of a cut asked for is a foot solved for, and along a rim most of them lie far from the flat face it is asked about.
 * Null where the curve tells no box, or the surface no clearance.
 */
private fun boxedNearSpans(curve: Curve, knots: List<Double>, surface: Surface, tolerance: Tolerance): List<Int>? {
    if (knots.size < 2 || !surface.clears) return null
    val near = ArrayList<Int>()
    fun visit(from: Int, to: Int) {
        stillWanted()
        val box = curve.boxOver(knots[from]..knots[to])
        if (box == null) {
            for (span in from until to) near.add(span)
            return
        }
        if (surface.clearOf(box) > tolerance.linear || missesSplinePieces(box, surface, tolerance.linear)) return
        if (to - from == 1) {
            near.add(from)
            return
        }
        val middle = (from + to) / 2
        visit(from, middle)
        visit(middle, to)
    }
    visit(0, knots.lastIndex)
    return near
}

/** Whether [Surface.clearance] or [boundedHull] tells how clear of this surface a box lies. */
private val Surface.clears: Boolean get() =
    this is Plane || this is Cylinder || this is Sphere || this is Cone || this is Torus || boundedHull() != null

/** Whether [box] misses every knot-span hull of a positive-weight B-spline or offset surface within [margin]. */
private fun missesSplinePieces(box: Aabb, surface: Surface, margin: Double): Boolean = when (surface) {
    is BSplineSurface -> surface.boundedHull() != null && !surface.pieceTree.hasOverlapping(box, margin)
    is OffsetSurface -> surface.boundedHull() != null && !surface.base.pieceTree.hasOverlapping(box, margin + abs(surface.distance))
    else -> false
}

/** The convex hull holding every point of [this] B-spline or its offset when its weights are positive. */
private fun Surface.boundedHull(): Aabb? = when (this) {
    is BSplineSurface -> hull.takeIf { weights == null || weights.all { row -> row.all { it > 0.0 } } }
    is OffsetSurface -> hull.takeIf { base.weights == null || base.weights.all { row -> row.all { it > 0.0 } } }
    else -> null
}

/** Euclidean gap between two axis-aligned boxes: zero when they overlap. */
private fun boxGap(a: Aabb, b: Aabb): Double {
    val dx = max(max(a.minX - b.maxX, b.minX - a.maxX), 0.0)
    val dy = max(max(a.minY - b.maxY, b.minY - a.maxY), 0.0)
    val dz = max(max(a.minZ - b.maxZ, b.minZ - a.maxZ), 0.0)
    return sqrt(dx * dx + dy * dy + dz * dz)
}

/**
 * A distance within which no point of [this] surface lies of any point of [box]: a plane's, the box's corners' least
 * distance from it on the side its middle lies, nought where the plane passes through it; a bounded B-spline's or its
 * offset's, the gap to its hull; another's, its clearance from the box's middle less half the box's diagonal.
 */
private fun Surface.clearOf(box: Aabb): Double {
    boundedHull()?.let { return boxGap(box, it) }
    val middle = (box.min + box.max) * 0.5
    val half = (box.max - box.min) * 0.5
    if (this is Plane) {
        val normal = frame.z
        val reach = abs(normal.x) * half.x + abs(normal.y) * half.y + abs(normal.z) * half.z
        return max(abs(signedDistance(middle)) - reach, 0.0)
    }
    return max(clearance(middle) - half.length, 0.0)
}

// The maximum absolute row sum bounds the spectral norm of the frame's Gram matrix less the identity.
private fun Cone.frameError(): Double {
    val (x, y, z) = Triple(frame.x, frame.y, frame.z)
    val xy = abs(x dot y)
    val xz = abs(x dot z)
    val yz = abs(y dot z)
    return PLACE_ROUNDING + maxOf(abs((x dot x) - 1) + xy + xz, abs((y dot y) - 1) + xy + yz, abs((z dot z) - 1) + xz + yz)
}

// Folding the radius at the apex bounds the distance to either nappe, including the one with negative radii.
internal fun Cone.distanceFloor(p: Vec3): Double {
    val error = frameError()
    val scale = sqrt(1.0 + slope * slope)
    if (error >= 1.0 || !scale.isFinite()) return 0.0
    val local = frame.toLocal(p)
    val gap = abs(hypot(local.x, local.y) - abs(radius + slope * local.z)) / scale
    // A frame with Gram error e stretches by at least sqrt(1-e), and its transpose misses the inverse by at most e/sqrt(1-e).
    val rounding = PLACE_ROUNDING * (p.length + frame.origin.length + abs(radius))
    val floor = (1.0 - error) * gap - error * (p - frame.origin).length - rounding
    return if (floor.isFinite() && floor > 0.0) floor else 0.0
}

/** A lower bound on the distance from [p] to this surface, or zero where none is known. */
private fun Surface.clearance(p: Vec3, needed: Double = 0.0): Double = when (this) {
    is Plane, is Cylinder, is Sphere, is Torus -> abs(signedDistance(p))
    is Cone -> distanceFloor(p)
    is BSplineSurface -> clearance(p, needed)
    // Each of its points lies the distance from one of its base's.
    is OffsetSurface -> maxOf(base.clearance(p, needed + abs(distance)) - abs(distance), 0.0)
    is Ruled -> clearance(p)
    // Each of its points lies the radius from a point of its spine, which lies no nearer [p] than the spine's least distance.
    is Pipe -> if (varies) 0.0 else spine.distanceFloor(p)?.let { maxOf(it - radius, 0.0) } ?: 0.0
    else -> 0.0
}

/**
 * A distance within which no point of [this] curve, the whole of it, lies of [p]: a line's and a circle's distance, a
 * traced curve's from its chords, and an ellipse's from its height off the ellipse's plane and a gap in the plane. The
 * ellipse lies in the ring between its two radii; and a point in the plane lies on the ellipse scaled by some s about its
 * centre, which holds the disc of the minor radius: the ellipse grown by (s − 1) times that radius lies within the
 * scaled one, and shrunk by (1 − s) times it holds it, so the point lies at least |s − 1| times the minor radius off it.
 * Null for any other curve.
 */
private fun Curve.distanceFloor(p: Vec3): Double? = when (this) {
    is Line -> (p - origin).let { offset -> (offset - direction * ((offset dot direction) / (direction dot direction))).length }
    is Circle -> frame.toLocal(p).let { local -> hypot(local.z, hypot(local.x, local.y) - radius) }
    is Ellipse -> frame.toLocal(p).let { local ->
        val out = hypot(local.x, local.y)
        val least = min(major, minor)
        val scale = hypot(local.x / major, local.y / minor)
        hypot(local.z, maxOf(out - max(major, minor), least - out, abs(scale - 1.0) * least))
    }
    // Each point of a traced curve lies within its error bound of one of its chords.
    is IntersectionCurve -> trace.chordsDistance(p) - trace.errorBound
    else -> null
}

/** The furthest the curve's point moves to a unit of its parameter, where one number says it. */
private fun Curve.speedLimit(): Double? = when (this) {
    is Line -> direction.length
    is Circle -> radius
    is Ellipse -> max(major, minor)
    is BSplineCurve -> speedLimit
    is TorusSection, is IntersectionCurve, is ContactCurve, is MitreSeam, is TubeSeam, is NormalFoot, is ChordSide, is TouchingBranch,
    is SectionAcross,
    is ConicalSpiral, is EasedSpine, is Parabola,
    -> null
}

/**
 * Where [rate], the rate of a distance along a curve, changes sign near [found], an extreme of the distance placed by
 * its values between [from] and [to]: a plain root of the rate, placed as closely as a crossing is. It is sought
 * between points either side of [found], first a billionth of the way to the nearer of [from] and [to] and then further
 * until the rate's signs differ there; [found] itself where they never do. Near a touch the points lie beside the
 * surface, where its normal is known; far from one it need not be, as on the axis of a pipe.
 */
internal fun touchNear(rate: OfNumber, found: Double, from: Double, to: Double): Double {
    val reach = min(found - from, to - found)
    // An extreme placed at an end of its span, or a rounding from one, has no room either side to bracket a sign change
    // in: the brackets would stay at nothing for good. It is where it was found.
    if (!(reach * FIRST_BRACKET > 0.0) || !reach.isFinite()) return found
    var width = reach * FIRST_BRACKET
    while (width <= reach) {
        if ((rate(found - width) > 0.0) != (rate(found + width) > 0.0)) return monotoneRoot(rate, found - width, found + width)
        width *= BRACKET_GROWTH
    }
    return found
}

private const val FIRST_BRACKET = 1e-9
private const val BRACKET_GROWTH = 8.0

/** The work searches along curves for where they meet surfaces take, counted the same on every machine. */
object CurveContactWork {
    /** How many times a curve's point was asked its distance from a surface in a search along it. */
    var distances: Long = 0L
}

/** The span roots are sought over, and the [extremes] of the distance found within it. */
private class Span(val start: Double, val end: Double, val extremes: Set<Double>)

/**
 * [roots] in order, each contact once. Two within the tolerance of each other are one. So are two a little further
 * apart, up to [TOUCH_REACH] tolerances, between which the curve stays on the surface: where a curve touches, rounding
 * lifts the distance at its extreme through nothing as often as not, and a crossing is then found beside the extreme,
 * off it by about the square root of that rounding, which for a circle of 1 mm is already more than the tolerance; and
 * the touch found again at the span's end, or at a knot, would stand twice, a sliver of an edge between. Of such a pair
 * the one at the span's end is kept, where a corner is; else the extreme, which is where the curve touches, unless the
 * other is the span's start. Two crossings that each lie on the surface as nearly as an extreme is found
 * ([EXTREME_SHARE]), with the curve further off it than that between them, are two: the curve dips through the
 * surface and out again, and the curves the surface meets the curve's faces on cross it at both.
 */
private fun deduplicated(roots: List<Double>, curve: Curve, tolerance: Tolerance, distance: (Double) -> Double, span: Span): List<Double> {
    val sorted = roots.sorted()
    val kept = ArrayList<Double>(sorted.size)
    var lastPoint: Vec3? = null
    for (root in sorted) {
        val rootPoint = curve.point(root)
        val prevPoint = lastPoint
        if (prevPoint == null) {
            kept.add(root)
            lastPoint = rootPoint
            continue
        }
        val last = kept.last()
        val apart = prevPoint.distanceTo(rootPoint)
        val touch = root in span.extremes && last !in span.extremes && last != span.start
        val nearTouch = apart <= tolerance.linear * TOUCH_REACH
        when {
            apart <= tolerance.linear -> if (touch) {
                kept[kept.lastIndex] = root
                lastPoint = rootPoint
            }
            nearTouch && dipsBetween(last, root, tolerance, distance) -> {
                kept.add(root)
                lastPoint = rootPoint
            }
            nearTouch && abs(distance((last + root) / 2)) <= tolerance.linear -> if (root == span.end || touch) {
                kept[kept.lastIndex] = root
                lastPoint = rootPoint
            }
            else -> {
                kept.add(root)
                lastPoint = rootPoint
            }
        }
    }
    return kept
}

/** Whether [from] and [to] each lie on the surface as nearly as an extreme is found, and the curve dips through it between them. */
private fun dipsBetween(from: Double, to: Double, tolerance: Tolerance, distance: (Double) -> Double): Boolean {
    val exact = tolerance.linear * EXTREME_SHARE
    val between = abs(distance((from + to) / 2))
    return between > exact && between <= tolerance.linear && abs(distance(from)) <= exact && abs(distance(to)) <= exact
}

/** How far apart, in tolerances, two roots found for one touch may lie. */
private const val TOUCH_REACH = 100.0

/**
 * The share of [TOUCH_REACH] within which slopes too flat to prove a root take a span near a surface whole: a touch
 * curving away more slowly than the bound still comes onto the surface and leaves it within the reach.
 */
private const val FLAT_SHARE = 0.1

/**
 * The greatest of [f] over [span], or the least where not [maximum], by golden section: each step keeps one of its
 * two inner points as an inner point of the next and asks [f] at one new point only. Asking it at both was twice the
 * work, and [f] is a point's distance from a surface, a search of a spline surface's spread each time. It stops
 * once what is left reaches no further along the curve, which runs no faster than [speed], than a share of [within]:
 * a curve's distance from a surface changes no faster than the curve runs, so over that little of it the distance
 * found is the extreme's to within that share ([EXTREME_SHARE]), and each step after was a search of a spline's spread
 * for nothing. It stops sooner, at the best point yet, once that tells which side of the surface the extreme lies on
 * and that it lies off it by more than [within] ([decided]): a contact is told by those alone, and the steps after
 * were most of a thread's.
 */
private fun extreme(
    f: (Double) -> Double,
    span: ClosedFloatingPointRange<Double>,
    maximum: Boolean,
    speed: Double,
    within: Double,
): Double {
    val fine = within * EXTREME_SHARE / speed
    var a = span.start
    var b = span.endInclusive
    val sign = if (maximum) 1.0 else -1.0
    var left = b - (b - a) * GOLDEN
    var right = a + (b - a) * GOLDEN
    var atLeft = sign * f(left)
    var atRight = sign * f(right)
    var steps = 0
    while (steps++ < EXTREME_STEPS && b - a > fine) {
        if (decided(maxOf(atLeft, atRight), (b - a) * speed, within)) return if (atLeft < atRight) right else left
        if (atLeft < atRight) {
            a = left
            left = right
            atLeft = atRight
            right = a + (b - a) * GOLDEN
            atRight = sign * f(right)
        } else {
            b = right
            right = left
            atRight = atLeft
            left = b - (b - a) * GOLDEN
            atLeft = sign * f(left)
        }
    }
    return (a + b) / 2
}

/** How fast [curve] runs along its parameter at most; without bound where it does not say. */
private fun fastest(curve: Curve): Double = curve.speedLimit()?.takeIf { it > 0.0 } ?: Double.POSITIVE_INFINITY

/**
 * Whether the extreme of a distance, the best yet [best] of it taken the way it is sought (a least negated), is told
 * from a contact: it lies past the surface by more than [within] at a point already, so the extreme does too; or no
 * point of what is left, at most [reach] further on along the curve, comes within [within] of the surface from the
 * side it lies on, as the distance changes no faster than the curve runs.
 */
private fun decided(best: Double, reach: Double, within: Double): Boolean = best > within || best + reach < -within

/**
 * A number worked out of a number, asked with the number itself: a function type boxed each number it was asked at and
 * each it gave, two objects a step of every root search.
 */
fun interface OfNumber {
    operator fun invoke(t: Double): Double
}

/** The root of [f] between [from] and [to], where [f] changes sign, by the Illinois method. */
fun monotoneRoot(f: OfNumber, from: Double, to: Double): Double = monotoneRoot(f, from, to, f(from), f(to))

/** The root of [f] between [from] and [to], where it is known to be [atFrom] and [atTo] and changes sign. */
internal fun monotoneRoot(f: OfNumber, from: Double, to: Double, atFrom: Double, atTo: Double): Double {
    var a = from
    var b = to
    var fa = atFrom
    var fb = atTo
    var steps = 0
    while (steps < ROOT_STEPS && !settled(a, b, fa, fb)) {
        val next = (a * fb - b * fa) / (fb - fa)
        val fNext = f(next)
        if (fNext * fb < 0.0) {
            a = b
            fa = fb
        } else {
            fa /= 2
        }
        b = next
        fb = fNext
        steps++
    }
    return if (fa == 0.0) a else b
}

private fun settled(a: Double, b: Double, fa: Double, fb: Double): Boolean =
    fa == 0.0 || fb == 0.0 || abs(b - a) <= ROOT_PRECISION * (1.0 + abs(a) + abs(b))

private const val ROOT_PRECISION = 1e-15

/** The real roots of a t² + b t + c. */
internal fun quadraticRoots(a: Double, b: Double, c: Double): List<Double> = when {
    a == 0.0 -> if (b == 0.0) emptyList() else listOf(-c / b)
    else -> {
        val discriminant = b * b - 4.0 * a * c
        if (discriminant < 0.0) {
            emptyList()
        } else {
            // The root away from cancellation first, the other from their product.
            val far = (-b - (if (b < 0.0) -1.0 else 1.0) * kotlin.math.sqrt(discriminant)) / (2.0 * a)
            if (far == 0.0) listOf(0.0) else listOf(far, c / (a * far))
        }
    }
}
