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

        operator fun plus(o: Span) = Span((lo + o.lo).nextDown(), (hi + o.hi).nextUp())

        operator fun minus(o: Span) = Span((lo - o.hi).nextDown(), (hi - o.lo).nextUp())

        operator fun times(o: Span): Span {
            val a = lo * o.lo
            val b = lo * o.hi
            val c = hi * o.lo
            val d = hi * o.hi
            return Span(minOf(minOf(a, b), minOf(c, d)).nextDown(), maxOf(maxOf(a, b), maxOf(c, d)).nextUp())
        }
    }

    // Coefficient k encloses the kth derivative divided by k factorial, packed as [lo0, hi0, ..., lo4, hi4].
    private class Jet(val c: DoubleArray) {
        constructor(a: Double) : this(
            DoubleArray(JET_LEN).also {
                it[0] = a
                it[1] = a
            },
        )

        val valueLo get() = c[0]
        val valueHi get() = c[1]
        val valueMid get() = (c[0] + c[1]) / 2.0
        val valueBound get() = maxOf(abs(c[0]), abs(c[1]))
        val rateLo get() = c[2]
        val rateHi get() = c[3]
        val rateMid get() = (c[2] + c[3]) / 2.0
        val fourth get() = maxOf(abs(c[JET_LEN - 2]), abs(c[JET_LEN - 1]))

        operator fun plus(o: Jet): Jet {
            val out = DoubleArray(JET_LEN)
            var i = 0
            while (i < JET_LEN) {
                out[i] = (c[i] + o.c[i]).nextDown()
                out[i + 1] = (c[i + 1] + o.c[i + 1]).nextUp()
                i += 2
            }
            return Jet(out)
        }

        operator fun minus(o: Jet): Jet {
            val out = DoubleArray(JET_LEN)
            var i = 0
            while (i < JET_LEN) {
                out[i] = (c[i] - o.c[i + 1]).nextDown()
                out[i + 1] = (c[i + 1] - o.c[i]).nextUp()
                i += 2
            }
            return Jet(out)
        }

        operator fun times(k: Double): Jet {
            val out = DoubleArray(JET_LEN)
            var i = 0
            while (i < JET_LEN) {
                val p = c[i] * k
                val q = c[i + 1] * k
                out[i] = minOf(p, q).nextDown()
                out[i + 1] = maxOf(p, q).nextUp()
                i += 2
            }
            return Jet(out)
        }

        operator fun times(o: Jet): Jet {
            val out = DoubleArray(JET_LEN)
            for (k in 0 until JET_ORDER) {
                var sLo = 0.0
                var sHi = 0.0
                for (j in 0..k) {
                    val aIdx = 2 * j
                    val bIdx = 2 * (k - j)
                    val aLo = c[aIdx]
                    val aHi = c[aIdx + 1]
                    val bLo = o.c[bIdx]
                    val bHi = o.c[bIdx + 1]
                    val p1 = aLo * bLo
                    val p2 = aLo * bHi
                    val p3 = aHi * bLo
                    val p4 = aHi * bHi
                    sLo = (sLo + minOf(minOf(p1, p2), minOf(p3, p4)).nextDown()).nextDown()
                    sHi = (sHi + maxOf(maxOf(p1, p2), maxOf(p3, p4)).nextUp()).nextUp()
                }
                out[2 * k] = sLo
                out[2 * k + 1] = sHi
            }
            return Jet(out)
        }

        operator fun div(o: Jet): Jet {
            val out = DoubleArray(JET_LEN)
            val invLo = (1.0 / o.c[1]).nextDown()
            val invHi = (1.0 / o.c[0]).nextUp()
            out.writeSpanMul(0, c[0], c[1], invLo, invHi)
            for (k in 1 until JET_ORDER) {
                var rLo = c[2 * k]
                var rHi = c[2 * k + 1]
                for (j in 1..k) {
                    val aIdx = 2 * (k - j)
                    val bIdx = 2 * j
                    val aLo = out[aIdx]
                    val aHi = out[aIdx + 1]
                    val bLo = o.c[bIdx]
                    val bHi = o.c[bIdx + 1]
                    val p1 = aLo * bLo
                    val p2 = aLo * bHi
                    val p3 = aHi * bLo
                    val p4 = aHi * bHi
                    rLo = (rLo - maxOf(maxOf(p1, p2), maxOf(p3, p4)).nextUp()).nextDown()
                    rHi = (rHi - minOf(minOf(p1, p2), minOf(p3, p4)).nextDown()).nextUp()
                }
                out.writeSpanMul(2 * k, rLo, rHi, invLo, invHi)
            }
            return Jet(out)
        }

        fun root(): Jet {
            val out = DoubleArray(JET_LEN)
            val r0Lo = sqrt(c[0]).nextDown()
            val r0Hi = sqrt(c[1]).nextUp()
            out[0] = r0Lo
            out[1] = r0Hi
            val d1 = r0Lo * 2.0
            val d2 = r0Hi * 2.0
            val invLo = (1.0 / maxOf(d1, d2).nextUp()).nextDown()
            val invHi = (1.0 / minOf(d1, d2).nextDown()).nextUp()
            for (k in 1 until JET_ORDER) {
                var rLo = c[2 * k]
                var rHi = c[2 * k + 1]
                for (j in 1 until k) {
                    val aIdx = 2 * (k - j)
                    val bIdx = 2 * j
                    val aLo = out[aIdx]
                    val aHi = out[aIdx + 1]
                    val bLo = out[bIdx]
                    val bHi = out[bIdx + 1]
                    val p1 = aLo * bLo
                    val p2 = aLo * bHi
                    val p3 = aHi * bLo
                    val p4 = aHi * bHi
                    rLo = (rLo - maxOf(maxOf(p1, p2), maxOf(p3, p4)).nextUp()).nextDown()
                    rHi = (rHi - minOf(minOf(p1, p2), minOf(p3, p4)).nextDown()).nextUp()
                }
                out.writeSpanMul(2 * k, rLo, rHi, invLo, invHi)
            }
            return Jet(out)
        }

        private fun DoubleArray.writeSpanMul(dst: Int, aLo: Double, aHi: Double, bLo: Double, bHi: Double) {
            val p1 = aLo * bLo
            val p2 = aLo * bHi
            val p3 = aHi * bLo
            val p4 = aHi * bHi
            this[dst] = minOf(minOf(p1, p2), minOf(p3, p4)).nextDown()
            this[dst + 1] = maxOf(maxOf(p1, p2), maxOf(p3, p4)).nextUp()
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
    private fun meridian(t: Jet, one: Jet): Meridian {
        val t2 = t * t
        val denom = one + t2
        val u = (one - t2) / denom
        val v = t * 2.0 / denom
        return Meridian(u * b, v * b, v * -1.0, u)
    }

    private fun state(interval: Span, cone: Finish?): State? {
        val t = Jet(
            DoubleArray(JET_LEN).also {
                it[0] = interval.lo
                it[1] = interval.hi
                it[2] = 1.0
                it[2 + 1] = 1.0
            },
        )
        val one = Jet(1.0)
        val (dr, z, radial, axial) = meridian(t, one)
        val ja = Jet(a)
        val p = ja * cosine
        val step = dr * (Jet(2.0 * a) + dr)
        val reach = (p * p + step).root()
        val length = step / (reach + p)
        val rim = ja + dr
        val derivative = rim * radial / reach
        val x = length * cosine
        val d = length * sine
        val v = derivative * cosine
        val h = (v * v + axial * axial).root()
        if (h.valueLo <= 0.0 || !h.valueLo.isFinite()) return null
        val r = Jet(radius)
        val s = (r * r - d * d).root()
        val alpha = d * derivative * sine / h
        val beta = (s * s - alpha * alpha).root()
        if (beta.valueLo <= 0.0 || !beta.valueLo.isFinite()) return null
        // The centre-to-rail vectors have length r and are perpendicular to the two rail tangents.
        val hs = h * s
        val nx = (v * alpha + axial * beta) / hs
        val nz = (axial * alpha - v * beta) / hs
        val w = s / r
        val polar = d * d / r
        val start = Pole(x, d * -1.0, z, one)
        val pole = if (cone == null) {
            Pole(x * w - nx * polar, Jet(0.0), z * w - nz * polar, w)
        } else {
            val mix = cone.along(t)
            val keep = one - mix
            val weight = w * keep + (ja + x) * mix / rim
            val dx = d * d * mix / rim - nx * polar * keep
            Pole(x * weight + dx, Jet(0.0), z * weight - nz * polar * keep, weight)
        }
        val end = Pole(x, d, z, one)
        val rate = Span(x.rateLo, x.rateHi) * (Span(0.0) - Span(nz.valueLo, nz.valueHi)) +
            Span(z.rateLo, z.rateHi) * Span(nx.valueLo, nx.valueHi)
        val turn = Span(nx.valueLo, nx.valueHi) * Span(nz.rateLo, nz.rateHi) -
            Span(nz.valueLo, nz.valueHi) * Span(nx.rateLo, nx.rateHi)
        val clear = rate.lo > maxOf(0.0, turn.hi * (radius - s.valueLo))
        return State(listOf(start, pole, end), clear)
    }

    // The Hermite remainder is bounded by the fourth Taylor coefficient times the span to the fourth over sixteen.
    private fun fits(state: State, length: Double): Boolean {
        val scale = state.poles.minOf { it.w.valueLo }
        val sum = state.poles.maxOf { it.x.valueBound + it.y.valueBound + it.z.valueBound }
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
        fun at(jet: Jet) = jet.valueMid + jet.rateMid * step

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

private val JET_ORDER get() = 5
private val JET_LEN get() = 2 * JET_ORDER
