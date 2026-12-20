package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.math.sqrt

internal class ContactSheet(
    private val frame: Directions,
    torus: Torus,
    private val radius: Double,
    private val cosine: Double,
    private val sine: Double,
    private val accuracy: Double,
) {
    private val a = torus.major
    private val b = torus.minor

    internal class Directions(val origin: Vec3, val out: Vec3, val across: Vec3, val up: Vec3)

    private class Span(val lo: Double, val hi: Double = lo) {
        val mid get() = (lo + hi) / 2.0
        val bound get() = maxOf(abs(lo), abs(hi))

        operator fun plus(o: Span) = Span((lo + o.lo).nextDown(), (hi + o.hi).nextUp())

        operator fun minus(o: Span) = Span((lo - o.hi).nextDown(), (hi - o.lo).nextUp())

        operator fun times(o: Span): Span {
            val a = lo * o.lo
            val b = lo * o.hi
            val c = hi * o.lo
            val d = hi * o.hi
            return Span(minOf(minOf(a, b), minOf(c, d)).nextDown(), maxOf(maxOf(a, b), maxOf(c, d)).nextUp())
        }

        operator fun div(o: Span) = this * Span((1.0 / o.hi).nextDown(), (1.0 / o.lo).nextUp())

        fun root() = Span(sqrt(lo).nextDown(), sqrt(hi).nextUp())
    }

    // Coefficient k encloses the kth derivative divided by k factorial.
    private class Jet(val c: List<Span>) {
        constructor(a: Double) : this(listOf(Span(a), Span(0.0), Span(0.0), Span(0.0), Span(0.0)))

        val value get() = c.first()
        val rate get() = c[1]
        val fourth get() = c.last().bound

        operator fun plus(o: Jet) = Jet(c.indices.map { c[it] + o.c[it] })

        operator fun minus(o: Jet) = Jet(c.indices.map { c[it] - o.c[it] })

        operator fun times(k: Double) = Jet(c.map { it * Span(k) })

        operator fun times(o: Jet) = Jet(c.indices.map { k -> (0..k).fold(Span(0.0)) { sum, j -> sum + c[j] * o.c[k - j] } })

        operator fun div(o: Jet): Jet {
            val result = mutableListOf(value / o.value)
            for (k in 1..c.lastIndex) {
                val rest = (1..k).fold(c[k]) { n, j -> n - result[k - j] * o.c[j] }
                result.add(rest / o.value)
            }
            return Jet(result)
        }

        fun root(): Jet {
            val result = mutableListOf(value.root())
            for (k in 1..c.lastIndex) {
                val rest = (1 until k).fold(c[k]) { n, j -> n - result[k - j] * result[j] }
                result.add(rest / (result.first() * Span(2.0)))
            }
            return Jet(result)
        }
    }

    private class Pole(val x: Jet, val y: Jet, val z: Jet, val w: Jet)

    private class State(val poles: List<Pole>, val forward: Boolean)

    private data class Meridian(val dr: Jet, val height: Jet, val radial: Jet, val axial: Jet)

    private class Finish(val from: Double, val to: Double) {
        fun along(t: Jet): Jet {
            val u = (t - Jet(from)) / Jet(to - from)
            val degree = 3.0
            return u * u * (Jet(degree) - u * 2.0)
        }
    }

    // The half-angle tangent parameter gives a rational meridian all the way to the pole.
    private fun meridian(t: Jet): Meridian {
        val one = Jet(1.0)
        val u = (one - t * t) / (one + t * t)
        val v = t * 2.0 / (one + t * t)
        return Meridian(u * b, v * b, v * -1.0, u)
    }

    private fun state(interval: Span, cone: Finish?): State? {
        val t = Jet(listOf(interval, Span(1.0), Span(0.0), Span(0.0), Span(0.0)))
        val (dr, z, radial, axial) = meridian(t)
        val p = Jet(a) * cosine
        val step = dr * (Jet(2.0 * a) + dr)
        val reach = (p * p + step).root()
        val length = step / (reach + p)
        val derivative = (Jet(a) + dr) * radial / reach
        val x = length * cosine
        val d = length * sine
        val v = derivative * cosine
        val h = (v * v + axial * axial).root()
        if (h.value.lo <= 0.0 || !h.value.lo.isFinite()) return null
        val r = Jet(radius)
        val s = (r * r - d * d).root()
        val alpha = d * derivative * sine / h
        val beta = (s * s - alpha * alpha).root()
        if (beta.value.lo <= 0.0 || !beta.value.lo.isFinite()) return null
        // The centre-to-rail vectors have length r and are perpendicular to the two rail tangents.
        val nx = (v * alpha + axial * beta) / (h * s)
        val nz = (axial * alpha - v * beta) / (h * s)
        val w = s / r
        val polar = d * d / r
        val start = Pole(x, d * -1.0, z, Jet(1.0))
        val pole = if (cone == null) {
            Pole(x * w - nx * polar, Jet(0.0), z * w - nz * polar, w)
        } else {
            val mix = cone.along(t)
            val keep = Jet(1.0) - mix
            val rim = Jet(a) + dr
            val weight = w * keep + (Jet(a) + x) * mix / rim
            val dx = d * d * mix / rim - nx * polar * keep
            Pole(x * weight + dx, Jet(0.0), z * weight - nz * polar * keep, weight)
        }
        val end = Pole(x, d, z, Jet(1.0))
        val rate = x.rate * (Span(0.0) - nz.value) + z.rate * nx.value
        val turn = nx.value * nz.rate - nz.value * nx.rate
        val clear = rate.lo > maxOf(0.0, turn.hi * (radius - s.value.lo))
        return State(listOf(start, pole, end), clear)
    }

    // The Hermite remainder is bounded by the fourth Taylor coefficient times the span to the fourth over sixteen.
    private fun fits(state: State, length: Double): Boolean {
        val scale = state.poles.minOf { it.w.value.lo }
        val sum = state.poles.maxOf { it.x.value.bound + it.y.value.bound + it.z.value.bound }
        val pos = state.poles.maxOf { it.x.fourth + it.y.fourth + it.z.fourth }
        val weight = state.poles.maxOf { it.w.fourth }
        val step = length * length / 4.0
        val error = step * step * (pos + sum / scale * weight)
        return state.forward && scale > 0.0 && error < accuracy * (scale - step * step * weight)
    }

    private class Node(val t: Double, val value: State)

    private fun nodes(a: Node, b: Node, cone: Finish?, result: MutableList<Node>): Boolean {
        val interval = Span(a.t, b.t)
        val proof = state(interval, cone)
        if (proof != null && fits(proof, b.t - a.t)) return result.add(b)
        if (interval.mid <= a.t || interval.mid >= b.t) return false
        val sample = state(Span(interval.mid), cone)?.takeIf { it.forward }
        return sample != null && Node(interval.mid, sample).let { nodes(a, it, cone, result) && nodes(it, b, cone, result) }
    }

    private fun controls(node: Node, step: Double): List<SheetControl> = node.value.poles.map { pole ->
        fun at(jet: Jet) = jet.value.mid + jet.rate.mid * step

        if (node.t == 1.0 && step == 0.0) {
            SheetControl(0.0, 0.0, b, 1.0)
        } else {
            SheetControl(at(pole.x), at(pole.y), at(pole.z), at(pole.w))
        }
    }

    private fun stations(to: Double, cone: Double?): List<Node>? {
        val transition = cone?.let { Finish(it, to) }
        val knots = listOfNotNull(0.0, cone, to)
        val stations = knots.map { t ->
            val stage = if (t == to) transition else null
            val point = state(Span(t), stage)?.takeIf(State::forward) ?: return null
            Node(t, point)
        }
        val result = mutableListOf(stations.first())
        val valid = stations.drop(1).all { next ->
            nodes(result.last(), next, if (next.t == to) transition else null, result)
        }
        return result.takeIf { valid }
    }

    private fun position(p: SheetControl) = with(frame) { origin + (out * p.x + across * p.y + up * p.z) / p.w }

    fun patch(to: Double, cone: Double? = null): BSplineSurface? {
        val list = stations(to, cone) ?: return null
        val degree = 3
        val net = listOf(controls(list.first(), 0.0)) + list.zipWithNext().flatMap { (left, right) ->
            val gap = (right.t - left.t) / degree
            listOf(controls(left, gap), controls(right, -gap), controls(right, 0.0))
        }
        val u = listOf(0.0) + list.flatMap { node -> List(degree) { node.t } } + to
        val v = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val valid = net.windowed(degree + 1, degree).all { SheetProjection(it).oneToOne() }
        val points = net.map { it.map(::position) }
        val weights = net.map { it.map(SheetControl::w) }
        return if (valid) BSplineSurface(degree, 2, u, v, points, weights) else null
    }
}
