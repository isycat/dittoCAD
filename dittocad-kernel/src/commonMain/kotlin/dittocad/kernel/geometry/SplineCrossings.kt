package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.abs

/** Work counted inside [SplineCrossings]: candidate segment pairs tested and sample evaluations in line/circle root searches. */
internal object SplineCrossingsWork {
    @Volatile
    var segmentChecks: Long = 0L

    @Volatile
    var rootEvaluations: Long = 0L
}

/**
 * Where curves lying in the plane z = 0 cross, a spline among them: found between samples along each knot span, then
 * settled to the last bit a double holds, by halving where one value changes sign, by Newton's method where two
 * splines meet.
 */
object SplineCrossings {
    /** Parameters along [spline], [PER_SPAN] to each span between its knots, its ends among them. */
    fun samples(spline: BSplineCurve): List<Double> {
        val knots = spline.knots.distinct().filter { it >= spline.from && it <= spline.to }
        return knots.zipWithNext().flatMap { (a, b) -> (0 until PER_SPAN).map { a + (b - a) * it / PER_SPAN } } + spline.to
    }

    /**
     * The parameter between [a] and [b] where [f] is nothing, [f] below nothing at [a] where [belowAtA] and above it at
     * [b], or the other way round: halved until the two sides are next to each other.
     */
    fun halved(a: Double, b: Double, belowAtA: Boolean, f: (Double) -> Double): Double {
        var (low, high) = if (belowAtA) a to b else b to a
        repeat(HALVINGS) {
            val middle = (low + high) / 2
            if (middle == low || middle == high) return middle
            val value = f(middle)
            if (value == 0.0) return middle
            if (value < 0.0) low = middle else high = middle
        }
        return (low + high) / 2
    }

    /** Where [spline] crosses the whole line through [a] and [b]. */
    fun withLine(spline: BSplineCurve, a: Vec2, b: Vec2): List<Vec2> = roots(spline) { p -> (b - a) cross (Vec2(p.x, p.y) - a) }

    /** Where [spline] crosses the whole circle round [centre] of [radius]. */
    fun withCircle(spline: BSplineCurve, centre: Vec2, radius: Double): List<Vec2> =
        roots(spline) { p -> Vec2(p.x, p.y).distanceTo(centre) - radius }

    /** Where [f] of [spline]'s point passes through nothing along it: each change of sign between samples, halved down to one. */
    private fun roots(spline: BSplineCurve, f: (Vec3) -> Double): List<Vec2> {
        val places = samples(spline)
        val of = { t: Double ->
            SplineCrossingsWork.rootEvaluations++
            f(spline.point(t))
        }
        val params = ArrayList<Double>()
        var fa = of(places[0])
        for (i in 0 until places.lastIndex) {
            val a = places[i]
            val b = places[i + 1]
            val fb = of(b)
            when {
                fa == 0.0 -> params += a
                fa * fb < 0.0 -> params += halved(a, b, fa < 0.0, of)
            }
            fa = fb
        }
        if (fa == 0.0) params += places.last()
        return params.map { spline.point(it).let { p -> Vec2(p.x, p.y) } }
    }

    /** Where splines [a] and [b] cross, each crossing once. */
    fun of(a: BSplineCurve, b: BSplineCurve): List<Vec2> {
        val (sa, sb) = samples(a) to samples(b)
        if (sa.size < 2 || sb.size < 2) return emptyList()
        val (pa, pb) = sa.map(a::point) to sb.map(b::point)
        val size = Aabb.of(pa).union(Aabb.of(pb)).size.length
        val boxesB = List(sb.size - 1) { j -> segmentBox(pb[j], pb[j + 1]) }
        val treeB = BoxTree(boxesB)
        val found = ArrayList<Vec3>()
        for (i in 0 until sa.lastIndex) {
            val candidates = treeB.overlapping(segmentBox(pa[i], pa[i + 1]), 0.0)
            for (j in candidates) {
                SplineCrossingsWork.segmentChecks++
                val hit = segmentsCross(pa[i], pa[i + 1], pb[j], pb[j + 1]) ?: continue
                settled(a, b, sa[i] + (sa[i + 1] - sa[i]) * hit.first, sb[j] + (sb[j + 1] - sb[j]) * hit.second)?.let(found::add)
            }
        }
        return found.fold(emptyList<Vec3>()) { kept, p -> if (kept.any { it.distanceTo(p) <= size * SAME }) kept else kept + p }
            .map { Vec2(it.x, it.y) }
    }

    private fun segmentBox(p: Vec3, q: Vec3): Aabb = Aabb(
        Vec3(minOf(p.x, q.x), minOf(p.y, q.y), minOf(p.z, q.z)),
        Vec3(maxOf(p.x, q.x), maxOf(p.y, q.y), maxOf(p.z, q.z)),
    )

    /** Where the segments from [p] to [q] and from [r] to [s] cross, as the share of the way along each; null where they do not. */
    private fun segmentsCross(p: Vec3, q: Vec3, r: Vec3, s: Vec3): Pair<Double, Double>? {
        val (d, e) = (q - p) to (s - r)
        val across = d.x * e.y - d.y * e.x
        if (across == 0.0) return null
        val f = r - p
        val u = (f.x * e.y - f.y * e.x) / across
        val v = (f.x * d.y - f.y * d.x) / across
        return (u to v).takeIf { u in 0.0..1.0 && v in 0.0..1.0 }
    }

    /** Where [a] at [s] and [b] at [t] meet, from there by Newton's method on both parameters; null where it does not settle. */
    private fun settled(a: BSplineCurve, b: BSplineCurve, s: Double, t: Double): Vec3? {
        var (u, v) = s to t
        repeat(NEWTON_STEPS) {
            val gap = a.point(u) - b.point(v)
            val (da, db) = a.derivative(u) to b.derivative(v)
            val determinant = -da.x * db.y + db.x * da.y
            if (determinant == 0.0) return null
            val du = (-db.y * gap.x + db.x * gap.y) / determinant
            val dv = (-da.y * gap.x + da.x * gap.y) / determinant
            u = (u - du).coerceIn(a.from, a.to)
            v = (v - dv).coerceIn(b.from, b.to)
            if (abs(du) + abs(dv) == 0.0) return a.point(u)
        }
        val (p, q) = a.point(u) to b.point(v)
        return p.takeIf { it.distanceTo(q) <= SETTLED * (1.0 + abs(p.x) + abs(p.y)) }
    }

    // How many samples each knot span is looked at in; how often a span is halved, and Newton's method stepped, at most.
    private const val PER_SPAN = 32
    private const val HALVINGS = 200
    private const val NEWTON_STEPS = 40

    // Two crossings this near, as a share of the curves' size, are one; a meeting this near, for its size, has settled.
    private const val SAME = 1e-9
    private const val SETTLED = 1e-12
}
