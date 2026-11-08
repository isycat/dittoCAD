package dittocad.numbers

/**
 * An integer of any size: its [signum] (-1, 0 or 1) and a magnitude of 32-bit limbs, least significant first, with no
 * leading zero limb. Immutable; the limbs are never changed once the value is made.
 */
class BigInt internal constructor(val signum: Int, internal val magnitude: IntArray) : Comparable<BigInt> {
    val isZero: Boolean get() = signum == 0

    /** The number of bits the magnitude takes: zero for zero, one for one, 64 for 2^63. */
    val bitLength: Int get() = bitLengthOf(magnitude)

    operator fun plus(other: BigInt): BigInt = when {
        other.signum == 0 -> this
        signum == 0 -> other
        signum == other.signum -> BigInt(signum, addLimbs(magnitude, other.magnitude))
        else -> {
            val order = compareLimbs(magnitude, other.magnitude)
            when {
                order > 0 -> BigInt(signum, subtractLimbs(magnitude, other.magnitude))
                order < 0 -> BigInt(other.signum, subtractLimbs(other.magnitude, magnitude))
                else -> ZERO
            }
        }
    }

    operator fun minus(other: BigInt): BigInt = this + -other

    operator fun unaryMinus(): BigInt = if (signum == 0) this else BigInt(-signum, magnitude)

    operator fun times(other: BigInt): BigInt =
        if (signum == 0 || other.signum == 0) ZERO else BigInt(signum * other.signum, multiplyLimbs(magnitude, other.magnitude))

    /** The quotient rounded toward zero, as Kotlin's integer division rounds. */
    operator fun div(other: BigInt): BigInt = divRem(other).first

    /** The remainder of [div], with the sign of this value. */
    operator fun rem(other: BigInt): BigInt = divRem(other).second

    /** The quotient rounded toward zero and the remainder, which has the sign of this value. */
    fun divRem(other: BigInt): Pair<BigInt, BigInt> {
        if (other.signum == 0) throw ArithmeticException("division by zero")
        val (quotient, remainder) = divideLimbs(magnitude, other.magnitude)
        return of(signum * other.signum, quotient) to of(signum, remainder)
    }

    /** This value times 2^[bits]. */
    infix fun shl(bits: Int): BigInt = when {
        signum == 0 || bits == 0 -> this
        bits < 0 -> this shr -bits
        else -> BigInt(signum, shiftLeftLimbs(magnitude, bits))
    }

    /** This value divided by 2^[bits], rounded down (toward negative infinity), as a shift of a two's complement number. */
    infix fun shr(bits: Int): BigInt {
        if (signum == 0 || bits == 0) return this
        if (bits < 0) return this shl -bits
        val shifted = of(signum, shiftRightLimbs(magnitude, bits))
        return if (signum < 0 && anyLowBitSet(magnitude, bits)) shifted - ONE else shifted
    }

    fun abs(): BigInt = if (signum < 0) -this else this

    override fun compareTo(other: BigInt): Int =
        if (signum != other.signum) signum.compareTo(other.signum) else signum * compareLimbs(magnitude, other.magnitude)

    override fun equals(other: Any?): Boolean = other is BigInt && signum == other.signum && magnitude.contentEquals(other.magnitude)

    override fun hashCode(): Int = HASH_FACTOR * magnitude.contentHashCode() + signum

    /** The value in decimal digits, with a leading minus sign when negative. */
    override fun toString(): String {
        if (signum == 0) return "0"
        val limbs = magnitude.copyOf()
        var size = limbs.size
        val groups = ArrayList<Long>()
        while (size > 0) {
            groups += divideInPlace(limbs, size, DECIMAL_GROUP)
            while (size > 0 && limbs[size - 1] == 0) size--
        }
        return buildString {
            if (signum < 0) append('-')
            append(groups.last())
            for (i in groups.size - 2 downTo 0) append(groups[i].toString().padStart(DECIMAL_GROUP_DIGITS, '0'))
        }
    }

    companion object {
        val ZERO = BigInt(0, NO_LIMBS)
        val ONE = BigInt(1, intArrayOf(1))
        val TEN = BigInt(1, intArrayOf(BASE_TEN))

        fun of(value: Long): BigInt = when {
            value > 0 -> BigInt(1, limbsOf(value))
            value < 0 -> BigInt(-1, limbsOf(-value))
            else -> ZERO
        }

        /** The integer written in [text] in decimal digits, with an optional sign; null when the text is not one. */
        fun parseOrNull(text: String): BigInt? {
            val negative = text.startsWith('-')
            val digits = if (negative || text.startsWith('+')) text.substring(1) else text
            if (digits.isEmpty() || digits.any { it !in '0'..'9' }) return null
            val limbs = IntArray(digits.length / DECIMAL_GROUP_DIGITS + 1)
            val head = digits.length % DECIMAL_GROUP_DIGITS
            val cuts = listOf(0) + (head until digits.length step DECIMAL_GROUP_DIGITS).filter { it > 0 } + digits.length
            cuts.zipWithNext { start, end ->
                multiplyAddInPlace(limbs, POWERS_OF_TEN[end - start], digits.substring(start, end).toLong())
            }
            return of(if (negative) -1 else 1, limbs)
        }

        /** The value with [signum] and [magnitude], which may have leading zero limbs; zero whatever the sign when it is empty. */
        internal fun of(signum: Int, magnitude: IntArray): BigInt {
            val limbs = trimmed(magnitude)
            return if (limbs.isEmpty()) ZERO else BigInt(signum, limbs)
        }
    }
}

/** Multiplies [limbs] in place by [factor] and adds [addend], both below 2^32; the limbs must have room for the result. */
private fun multiplyAddInPlace(limbs: IntArray, factor: Long, addend: Long) {
    var carry = addend
    for (i in limbs.indices) {
        val limb = limbs[i].unsigned() * factor + carry
        limbs[i] = limb.toInt()
        carry = limb ushr LIMB_BITS
    }
}

private const val HASH_FACTOR = 31
private const val BASE_TEN = 10

/** Nine decimal digits, the most that fit in one limb, are converted at a time. */
private const val DECIMAL_GROUP_DIGITS = 9
private const val DECIMAL_GROUP = 1_000_000_000L
private val POWERS_OF_TEN = LongArray(DECIMAL_GROUP_DIGITS + 1).also { powers ->
    powers[0] = 1
    for (i in 1..DECIMAL_GROUP_DIGITS) powers[i] = powers[i - 1] * BASE_TEN
}
