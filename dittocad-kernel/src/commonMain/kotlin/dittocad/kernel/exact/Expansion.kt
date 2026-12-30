package dittocad.kernel.exact

/**
 * An exact real number held as a sum of doubles that do not overlap, smallest first (Shewchuk 1997).
 * Sums and products are exact; only overflow or underflow of a component can lose information.
 */
internal class Expansion private constructor(private val terms: DoubleArray) {
    val sign: Int
        get() {
            val top = terms.lastOrNull { it != 0.0 } ?: return 0
            return if (top > 0.0) 1 else -1
        }

    operator fun plus(other: Expansion): Expansion = sum(other, 1.0)

    /** This with [other] times [sign], each of its terms grown into this one's in turn in one array: a term's carry ends as the sum's next component. */
    private fun sum(other: Expansion, sign: Double): Expansion {
        if (other.terms.isEmpty()) return this
        if (terms.isEmpty()) return if (sign > 0.0) other else -other
        val sum = terms.copyOf(terms.size + other.terms.size)
        var size = terms.size
        for (term in other.terms) {
            var carry = term * sign
            for (index in 0 until size) {
                val next = carry + sum[index]
                sum[index] = sumError(carry, sum[index], next)
                carry = next
            }
            sum[size++] = carry
        }
        return Expansion(sum.withoutZeros())
    }

    operator fun unaryMinus() = if (terms.isEmpty()) ZERO else Expansion(DoubleArray(terms.size) { -terms[it] })

    operator fun minus(other: Expansion): Expansion = sum(other, -1.0)

    operator fun times(factor: Double) = if (factor == 0.0 || terms.isEmpty()) ZERO else Expansion(scale(terms, factor).withoutZeros())

    operator fun times(other: Expansion): Expansion {
        if (terms.isEmpty() || other.terms.isEmpty()) return ZERO
        var product = this * other.terms[0]
        for (index in 1 until other.terms.size) product += this * other.terms[index]
        return product
    }

    companion object {
        private val ZERO = Expansion(DoubleArray(0))

        fun of(value: Double) = if (value == 0.0) ZERO else Expansion(doubleArrayOf(value))

        fun product(a: Double, b: Double): Expansion {
            val high = a * b
            if (high == 0.0 && (a == 0.0 || b == 0.0)) return ZERO
            val low = productError(a, b, high)
            return when {
                high == 0.0 && low == 0.0 -> ZERO
                low == 0.0 -> Expansion(doubleArrayOf(high))
                high == 0.0 -> Expansion(doubleArrayOf(low))
                else -> Expansion(doubleArrayOf(low, high))
            }
        }

        private fun DoubleArray.withoutZeros(): DoubleArray {
            val kept = count { it != 0.0 }
            if (kept == size) return this
            if (kept == 0) return ZERO.terms
            val result = DoubleArray(kept)
            var next = 0
            for (term in this) if (term != 0.0) result[next++] = term
            return result
        }

        private fun scale(expansion: DoubleArray, factor: Double): DoubleArray {
            if (expansion.isEmpty()) return expansion
            val result = DoubleArray(expansion.size * 2)
            var carry = expansion[0] * factor
            result[0] = productError(expansion[0], factor, carry)
            for (index in 1 until expansion.size) {
                val product = expansion[index] * factor
                val low = productError(expansion[index], factor, product)
                val sum = carry + low
                result[2 * index - 1] = sumError(carry, low, sum)
                carry = product + sum
                result[2 * index] = sumError(product, sum, carry)
            }
            result[result.size - 1] = carry
            return result
        }
    }
}
