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

    operator fun plus(other: Expansion): Expansion {
        var sum = terms
        for (term in other.terms) sum = grow(sum, term)
        return Expansion(sum.withoutZeros())
    }

    operator fun unaryMinus() = Expansion(DoubleArray(terms.size) { -terms[it] })

    operator fun minus(other: Expansion): Expansion = this + (-other)

    operator fun times(factor: Double) = Expansion(scale(terms, factor).withoutZeros())

    operator fun times(other: Expansion): Expansion {
        var product = ZERO
        for (term in other.terms) product += this * term
        return product
    }

    companion object {
        private val ZERO = Expansion(DoubleArray(0))

        fun of(value: Double) = Expansion(doubleArrayOf(value).withoutZeros())

        fun product(a: Double, b: Double): Expansion {
            val high = a * b
            return Expansion(doubleArrayOf(productError(a, b, high), high).withoutZeros())
        }

        private fun DoubleArray.withoutZeros(): DoubleArray = filter { it != 0.0 }.toDoubleArray()

        private fun grow(expansion: DoubleArray, value: Double): DoubleArray {
            val result = DoubleArray(expansion.size + 1)
            var carry = value
            for (index in expansion.indices) {
                val sum = carry + expansion[index]
                result[index] = sumError(carry, expansion[index], sum)
                carry = sum
            }
            result[expansion.size] = carry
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

        /** The exact rounding error of `a + b`, given `sum = a + b`. */
        private fun sumError(a: Double, b: Double, sum: Double): Double {
            val bVirtual = sum - a
            val aVirtual = sum - bVirtual
            return (a - aVirtual) + (b - bVirtual)
        }

        /** The exact rounding error of `a * b`, given `product = a * b`. */
        private fun productError(a: Double, b: Double, product: Double): Double {
            val aSplit = SPLITTER * a
            val aHigh = aSplit - (aSplit - a)
            val aLow = a - aHigh
            val bSplit = SPLITTER * b
            val bHigh = bSplit - (bSplit - b)
            val bLow = b - bHigh
            val error1 = product - aHigh * bHigh
            val error2 = error1 - aLow * bHigh
            val error3 = error2 - aHigh * bLow
            return aLow * bLow - error3
        }

        private const val SPLITTER = 134217729.0 // 2^27 + 1
    }
}
