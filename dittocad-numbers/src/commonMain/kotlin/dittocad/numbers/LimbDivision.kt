package dittocad.numbers

/** [a] divided by [b], which is not zero: the quotient and the remainder, as magnitudes. */
internal fun divideLimbs(a: IntArray, b: IntArray): Pair<IntArray, IntArray> = when {
    compareLimbs(a, b) < 0 -> NO_LIMBS to a
    b.size == 1 -> {
        val quotient = a.copyOf()
        val remainder = divideInPlace(quotient, quotient.size, b[0].unsigned())
        trimmed(quotient) to limbsOf(remainder)
    }
    else -> divideKnuth(a, b)
}

/** Divides the lowest [size] limbs of [limbs] in place by [divisor], below 2^32 and not zero, and returns the remainder. */
internal fun divideInPlace(limbs: IntArray, size: Int, divisor: Long): Long {
    var remainder = 0L
    for (i in size - 1 downTo 0) {
        val current = (remainder shl LIMB_BITS) or limbs[i].unsigned()
        val quotient = if (current >= 0) current / divisor else (current.toULong() / divisor.toULong()).toLong()
        remainder = current - quotient * divisor
        limbs[i] = quotient.toInt()
    }
    return remainder
}

/**
 * Long division of magnitudes with a divisor of two or more limbs, Knuth's Algorithm D (The Art of Computer Programming,
 * volume 2, 4.3.1): each quotient limb is estimated from the leading limbs and corrected at most twice.
 */
private fun divideKnuth(a: IntArray, b: IntArray): Pair<IntArray, IntArray> {
    val n = b.size
    val shift = b[n - 1].countLeadingZeroBits()
    val v = normalized(b, shift, n)
    val u = normalized(a, shift, a.size + 1)
    val quotient = IntArray(a.size - n + 1)
    val top = v[n - 1].unsigned()
    val next = v[n - 2].unsigned()
    for (j in a.size - n downTo 0) {
        val leading = (u[j + n].unsigned() shl LIMB_BITS) or u[j + n - 1].unsigned()
        var estimate = (leading.toULong() / top.toULong()).toLong()
        var rest = leading - estimate * top
        while (estimate > LIMB_MASK || unsignedGreater(estimate * next, (rest shl LIMB_BITS) or u[j + n - 2].unsigned())) {
            estimate--
            rest += top
            if (rest > LIMB_MASK) break
        }
        quotient[j] = (if (subtractMultiple(u, j, v, estimate)) estimate - 1 else estimate).toInt()
    }
    val remainder = IntArray(n) { i -> if (shift == 0) u[i] else (u[i] ushr shift) or (u[i + 1] shl (LIMB_BITS - shift)) }
    return trimmed(quotient) to trimmed(remainder)
}

/**
 * Subtracts [factor] times [v] from the limbs of [u] starting at [offset]. Where that goes below zero it adds [v] back
 * once and says so: the factor was one too large.
 */
private fun subtractMultiple(u: IntArray, offset: Int, v: IntArray, factor: Long): Boolean {
    var borrow = 0L
    for (i in v.indices) {
        val product = factor * v[i].unsigned()
        val difference = u[i + offset].unsigned() - borrow - (product and LIMB_MASK)
        u[i + offset] = difference.toInt()
        borrow = (product ushr LIMB_BITS) - (difference shr LIMB_BITS)
    }
    val last = u[offset + v.size].unsigned() - borrow
    u[offset + v.size] = last.toInt()
    if (last >= 0) return false
    var carry = 0L
    for (i in v.indices) {
        val sum = u[i + offset].unsigned() + v[i].unsigned() + carry
        u[i + offset] = sum.toInt()
        carry = sum ushr LIMB_BITS
    }
    u[offset + v.size] = (u[offset + v.size].unsigned() + carry).toInt()
    return true
}

/** [limbs] shifted left by [shift] bits, below one limb, into an array of [size] limbs. */
private fun normalized(limbs: IntArray, shift: Int, size: Int): IntArray {
    val result = IntArray(size)
    if (shift == 0) {
        limbs.copyInto(result)
    } else {
        var carry = 0
        for (i in limbs.indices) {
            result[i] = (limbs[i] shl shift) or carry
            carry = limbs[i] ushr (LIMB_BITS - shift)
        }
        if (limbs.size < size) result[limbs.size] = carry
    }
    return result
}

/** Whether [a] is greater than [b], both read as unsigned 64-bit numbers. */
private fun unsignedGreater(a: Long, b: Long): Boolean = (a xor Long.MIN_VALUE) > (b xor Long.MIN_VALUE)
