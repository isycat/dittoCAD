package dittocad.kernel.exact

import dittocad.numbers.Rational
import kotlin.math.sqrt

/**
 * A number `a + b √d` with rational [a], [b] and a positive rational [d]: where two conics touch at two points on a line,
 * the points' coordinates are such numbers, and every sign decided on them is decided exactly.
 */
internal data class Surd(val a: Rational, val b: Rational, val d: Rational) {
    operator fun plus(other: Surd) = Surd(a + other.a, b + other.b, d)

    operator fun minus(other: Surd) = Surd(a - other.a, b - other.b, d)

    operator fun times(other: Surd) = Surd(a * other.a + b * other.b * d, a * other.b + b * other.a, d)

    operator fun times(scale: Rational) = Surd(a * scale, b * scale, d)

    operator fun plus(other: Rational) = Surd(a + other, b, d)

    /** The quotient, by the conjugate: `(a + b√d) / (c + e√d) = (a + b√d)(c − e√d) / (c² − e²d)`. */
    operator fun div(other: Surd): Surd {
        val norm = other.a * other.a - other.b * other.b * d
        val conjugate = Surd(other.a, -other.b, d)
        return (this * conjugate).let { Surd(it.a / norm, it.b / norm, d) }
    }

    /** The sign, exactly: of `a` and `b √d` compared by their squares where they differ in sign. */
    val signum: Int
        get() {
            val (sa, sb) = a.signum to b.signum
            return when {
                sb == 0 -> sa
                sa == 0 || sa == sb -> sb
                else -> (a * a - b * b * d).signum * sa
            }
        }

    fun toDouble(): Double = a.toDouble() + b.toDouble() * sqrt(d.toDouble())

    companion object {
        fun of(value: Rational, d: Rational) = Surd(value, Rational.ZERO, d)
    }
}
