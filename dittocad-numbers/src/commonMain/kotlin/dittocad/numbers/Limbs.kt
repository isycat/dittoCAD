package dittocad.numbers

/** Bits in one limb of a magnitude. */
internal const val LIMB_BITS = 32

/** The low limb's bits of a 64-bit value. */
internal const val LIMB_MASK = 0xFFFFFFFFL

internal val NO_LIMBS = IntArray(0)

/** The limb as the unsigned value it holds. */
internal fun Int.unsigned(): Long = toLong() and LIMB_MASK

/** [limbs] without leading zero limbs: the array itself when it has none. */
internal fun trimmed(limbs: IntArray): IntArray {
    var size = limbs.size
    while (size > 0 && limbs[size - 1] == 0) size--
    return if (size == limbs.size) limbs else limbs.copyOf(size)
}

/** The limbs of [value] read as an unsigned 64-bit number. */
internal fun limbsOf(value: Long): IntArray = when {
    value == 0L -> NO_LIMBS
    value ushr LIMB_BITS == 0L -> intArrayOf(value.toInt())
    else -> intArrayOf(value.toInt(), (value ushr LIMB_BITS).toInt())
}

internal fun bitLengthOf(limbs: IntArray): Int =
    if (limbs.isEmpty()) 0 else (limbs.size - 1) * LIMB_BITS + LIMB_BITS - limbs.last().countLeadingZeroBits()

internal fun compareLimbs(a: IntArray, b: IntArray): Int {
    if (a.size != b.size) return a.size.compareTo(b.size)
    var i = a.size - 1
    while (i >= 0 && a[i] == b[i]) i--
    return if (i < 0) 0 else a[i].unsigned().compareTo(b[i].unsigned())
}

internal fun addLimbs(a: IntArray, b: IntArray): IntArray {
    val long = if (a.size >= b.size) a else b
    val short = if (a.size >= b.size) b else a
    val sum = IntArray(long.size + 1)
    var carry = 0L
    for (i in long.indices) {
        val limb = long[i].unsigned() + (if (i < short.size) short[i].unsigned() else 0L) + carry
        sum[i] = limb.toInt()
        carry = limb ushr LIMB_BITS
    }
    sum[long.size] = carry.toInt()
    return trimmed(sum)
}

/** [a] - [b], where a is at least b. */
internal fun subtractLimbs(a: IntArray, b: IntArray): IntArray {
    val difference = IntArray(a.size)
    var borrow = 0L
    for (i in a.indices) {
        val limb = a[i].unsigned() - (if (i < b.size) b[i].unsigned() else 0L) - borrow
        difference[i] = limb.toInt()
        borrow = limb ushr SIGN_BIT
    }
    return trimmed(difference)
}

internal fun multiplyLimbs(a: IntArray, b: IntArray): IntArray {
    if (a.isEmpty() || b.isEmpty()) return NO_LIMBS
    val product = IntArray(a.size + b.size)
    for (i in a.indices) {
        val factor = a[i].unsigned()
        if (factor == 0L) continue
        var carry = 0L
        for (j in b.indices) {
            val limb = factor * b[j].unsigned() + product[i + j].unsigned() + carry
            product[i + j] = limb.toInt()
            carry = limb ushr LIMB_BITS
        }
        product[i + b.size] = carry.toInt()
    }
    return trimmed(product)
}

/** The position of the sign bit of a [Long]: a right shift by it leaves 1 for a negative value and 0 otherwise. */
internal const val SIGN_BIT = Long.SIZE_BITS - 1
