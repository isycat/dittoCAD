package dittocad.numbers

/**
 * π by Machin's formula, π = 16·atan(1/5) − 4·atan(1/239), summed in fixed point. Each truncated term is off by less
 * than three units, so with T terms the sum is within 48·(T₅ + 1) + 12·(T₂₃₉ + 1) units, less than 13·w + 120 at w
 * bits; the guard bits keep that below a quarter of the unit asked for. One shared node, so π is computed once for the
 * finest precision any value has needed so far.
 */
internal object PiNode : Constructive() {
    override fun compute(precision: Int): BigInt {
        val bits = maxOf(-precision, 0)
        val guard = (BigInt.of(ERROR_PER_BIT * (bits + GUARD_ALLOWANCE) + ERROR_BASE).bitLength) + 2
        val working = bits + guard
        val scaled = (arctangentOfInverse(MACHIN_FIRST, working) shl 4) - (arctangentOfInverse(MACHIN_SECOND, working) shl 2)
        return scaled.roundShr(working + precision)
    }

    override fun toString() = "π"
}

/** atan(1/[n])·2^[bits] by its alternating series, each term truncated: within three units per term of the true sum. */
private fun arctangentOfInverse(n: Int, bits: Int): BigInt {
    val square = n.toLong() * n
    var power = (BigInt.ONE shl bits).dividedBy(n.toLong())
    var sum = power
    var k = 1
    while (!power.isZero) {
        power = power.dividedBy(square)
        val term = power.dividedBy(2L * k + 1)
        sum = if (k % 2 == 1) sum - term else sum + term
        k++
    }
    return sum
}

/** This value, not negative, divided by [divisor], positive and below 2^32, rounded down. */
internal fun BigInt.dividedBy(divisor: Long): BigInt {
    if (isZero) return this
    val limbs = magnitude.copyOf()
    divideInPlace(limbs, limbs.size, divisor)
    return BigInt.of(signum, limbs)
}

private const val MACHIN_FIRST = 5
private const val MACHIN_SECOND = 239

/** The error bound 13·w + 120 units at w working bits, with w allowed up to 64 bits more than asked. */
private const val ERROR_PER_BIT = 13L
private const val ERROR_BASE = 120L
private const val GUARD_ALLOWANCE = 64
