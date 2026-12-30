package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A trigonometric polynomial of degree two: `c0 + c1 cos θ + s1 sin θ + c2 cos 2θ + s2 sin 2θ`. */
internal data class Harmonic(val c0: Double, val c1: Double = 0.0, val s1: Double = 0.0, val c2: Double = 0.0, val s2: Double = 0.0) :
    OfNumber {
    override operator fun invoke(t: Double): Double = c0 + c1 * cos(t) + s1 * sin(t) + c2 * cos(2 * t) + s2 * sin(2 * t)

    fun rate(theta: Double): Double = -c1 * sin(theta) + s1 * cos(theta) - 2 * c2 * sin(2 * theta) + 2 * s2 * cos(2 * theta)

    /** The second derivative. */
    fun bendAt(theta: Double): Double = -c1 * cos(theta) - s1 * sin(theta) - SECOND_BEND * (c2 * cos(2 * theta) + s2 * sin(2 * theta))

    operator fun plus(other: Harmonic) = Harmonic(c0 + other.c0, c1 + other.c1, s1 + other.s1, c2 + other.c2, s2 + other.s2)

    operator fun minus(other: Harmonic) = Harmonic(c0 - other.c0, c1 - other.c1, s1 - other.s1, c2 - other.c2, s2 - other.s2)

    operator fun times(scale: Double) = Harmonic(c0 * scale, c1 * scale, s1 * scale, c2 * scale, s2 * scale)

    /** The product of two harmonics of degree one, by the double-angle identities. */
    infix fun product(other: Harmonic): Harmonic {
        require(c2 == 0.0 && s2 == 0.0 && other.c2 == 0.0 && other.s2 == 0.0) { "only harmonics of degree one multiply here" }
        return Harmonic(
            c0 * other.c0 + (c1 * other.c1 + s1 * other.s1) / 2,
            c0 * other.c1 + other.c0 * c1,
            c0 * other.s1 + other.c0 * s1,
            (c1 * other.c1 - s1 * other.s1) / 2,
            (c1 * other.s1 + s1 * other.c1) / 2,
        )
    }

    /** A bound on the second derivative's size. */
    private val bend: Double get() = abs(c1) + abs(s1) + SECOND_BEND * (abs(c2) + abs(s2))

    /**
     * The angles of the minima that stay above zero, yet by so little that the value there is [slight], or by no more
     * than rounding can hide: there the harmonic comes down to zero within what can be told, a double zero rounding
     * lifted off it.
     */
    fun grazes(slight: (Double) -> Boolean): List<Double> {
        val minima = minima()
        if (minima.isEmpty()) return emptyList()
        val threshold = noise * GRAZE_NOISES
        val found = ArrayList<Double>(minima.size)
        for (angle in minima) {
            val value = this(angle)
            if (value > 0.0 && (value <= threshold || slight(angle))) found += angle
        }
        return found
    }

    /** The angles where the harmonic is least: the zeros of its rate where it bends upwards. */
    fun minima(): List<Double> {
        val roots = Harmonic(0.0, s1, -c1, DOUBLE_ANGLE * s2, -DOUBLE_ANGLE * c2).zeros()
        if (roots.isEmpty()) return emptyList()
        val found = ArrayList<Double>(roots.size)
        for (zero in roots) if (bendAt(zero.at) > 0.0) found += zero.at
        return found
    }

    /** The rounding error an evaluation can carry. */
    private val noise: Double get() = (abs(c0) + abs(c1) + abs(s1) + abs(c2) + abs(s2)) * ROUNDING

    /**
     * The zeros within one turn from zero, isolated by halving: a span whose midpoint value exceeds what the slope and
     * the second derivative's bound allow over its half-width holds none, a span whose slope cannot reach zero holds
     * at most one, found where the sign changes. A span narrower than [ROOT_WIDTH] that is neither is a double zero.
     * A harmonic that does not vary has no zero to isolate: it is nowhere zero, or zero at every angle alike. The second
     * derivative over a span is bounded by its size at the middle and the third's bound over the half-width, so a span
     * beside a zero of higher order, where slope and second derivative vanish together, is settled once it is a
     * fraction as wide as it is far from the zero, not the square of that. A span the harmonic stays within rounding
     * of zero over is a double zero whole, however wide.
     */
    fun zeros(): List<Zero> = when {
        !noise.isFinite() || !twist.isFinite() -> fail(FailureKind.INVALID_RESULT, "a surface coefficient is not finite")
        bend == 0.0 -> emptyList()
        else -> isolated()
    }

    /** A bound on the third derivative's size. */
    private val twist: Double get() = abs(c1) + abs(s1) + THIRD_BEND * (abs(c2) + abs(s2))

    private fun isolated(): List<Zero> {
        val kept = ArrayList<Zero>()
        for (i in 0 until START_SPANS) {
            collectZeros(TWO_PI * i / START_SPANS, TWO_PI * (i + 1) / START_SPANS, kept)
        }
        return doubled(kept)
    }

    private fun addZero(out: MutableList<Zero>, at: Double, double: Boolean) {
        if (out.isEmpty() || at - out[out.lastIndex].at > MERGE) out += Zero(at, double)
    }

    /**
     * Near a double zero the values lie within rounding of zero over a span as wide as √(noise / bend), where their
     * slope is no larger than √(noise · bend): zeros found there are one double zero, at their middle. Near a zero of
     * order three, where the bend vanishes too, they lie within rounding over ∛(noise / twist), which is wider.
     */
    private fun doubled(found: List<Zero>): List<Zero> {
        if (found.isEmpty()) return emptyList()
        val flat = sqrt(noise * bend) * FLAT_SLOPES
        val spread = maxOf(DOUBLE_SPREAD, cbrt(noise / twist) * FLAT_SLOPES)
        val result = ArrayList<Zero>(found.size)
        var i = 0
        while (i < found.size) {
            val first = found[i]
            if (!first.double && abs(rate(first.at)) > flat) {
                result += first
                i++
                continue
            }
            var sum = first.at
            var count = 1
            var lastAt = first.at
            i++
            while (i < found.size) {
                val next = found[i]
                val nextFaint = next.double || abs(rate(next.at)) <= flat
                if (!nextFaint || next.at - lastAt > spread) break
                sum += next.at
                count++
                lastAt = next.at
                i++
            }
            result += Zero(sum / count, double = true)
        }
        return result
    }

    private fun collectZeros(from: Double, to: Double, out: MutableList<Zero>) {
        val middle = (from + to) / 2
        val half = (to - from) / 2
        val value = this(middle)
        val slope = rate(middle)
        val bent = minOf(bend, abs(bendAt(middle)) + twist * half)
        when {
            abs(value) > abs(slope) * half + bent * half * half / 2 + noise -> return
            abs(slope) > bent * half + noise -> {
                val atFrom = this(from)
                val atTo = this(to)
                if ((atFrom <= 0.0) != (atTo <= 0.0)) addZero(out, monotoneRoot(this, from, to, atFrom, atTo), double = false)
            }
            half < ROOT_WIDTH -> addZero(out, middle, double = true)
            // Beside a zero of the fourth order, as (1 + cos θ)² has where a plane touches a torus that closes its hole,
            // value and slope both lie within rounding over a span a million times wider than a root: no halving tells
            // its parts apart, and halved down to a root's width it was hundreds of millions of spans, a move that never
            // came back (door stop Body10.face3). The span is zero within what can be told, all of it.
            abs(value) <= noise && abs(slope) * half + bent * half * half / 2 <= noise -> addZero(out, middle, double = true)
            else -> {
                collectZeros(from, middle, out)
                collectZeros(middle, to, out)
            }
        }
    }

    /** A zero at angle [at]; a [double] zero touches zero rather than crossing it. */
    data class Zero(val at: Double, val double: Boolean)

    private companion object {
        const val START_SPANS = 16
        const val ROUNDING = 8e-16
        const val ROOT_WIDTH = 1e-12
        const val MERGE = 4e-12
        const val FLAT_SLOPES = 4.0
        const val DOUBLE_SPREAD = 1e-6

        /** How many times an evaluation's rounding a minimum may stand above zero and still be a zero rounding lifted. */
        const val GRAZE_NOISES = 64.0

        /** The third derivative of cos 2θ and sin 2θ against their size. */
        const val THIRD_BEND = 8.0

        /** The rate of cos 2θ and sin 2θ against their size. */
        const val DOUBLE_ANGLE = 2.0

        /** cos 2θ and sin 2θ have second derivatives four times their size. */
        const val SECOND_BEND = 4.0
    }
}

/** The harmonic as a function of the angle from [start]. */
internal fun Harmonic.from(start: Double): Harmonic {
    val c = cos(start)
    val s = sin(start)
    val c2x = cos(2 * start)
    val s2x = sin(2 * start)
    return Harmonic(c0, c1 * c + s1 * s, -c1 * s + s1 * c, c2 * c2x + s2 * s2x, -c2 * s2x + s2 * c2x)
}
