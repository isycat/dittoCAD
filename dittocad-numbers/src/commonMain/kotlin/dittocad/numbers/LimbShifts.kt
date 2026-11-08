package dittocad.numbers

internal fun shiftLeftLimbs(limbs: IntArray, bits: Int): IntArray {
    if (limbs.isEmpty() || bits == 0) return limbs
    val whole = bits / LIMB_BITS
    val part = bits % LIMB_BITS
    val shifted = IntArray(limbs.size + whole + 1)
    if (part == 0) {
        limbs.copyInto(shifted, whole)
    } else {
        var carry = 0
        for (i in limbs.indices) {
            shifted[i + whole] = (limbs[i] shl part) or carry
            carry = limbs[i] ushr (LIMB_BITS - part)
        }
        shifted[limbs.size + whole] = carry
    }
    return trimmed(shifted)
}

internal fun shiftRightLimbs(limbs: IntArray, bits: Int): IntArray {
    val whole = bits / LIMB_BITS
    if (whole >= limbs.size) return NO_LIMBS
    val part = bits % LIMB_BITS
    val shifted = IntArray(limbs.size - whole)
    if (part == 0) {
        limbs.copyInto(shifted, 0, whole)
    } else {
        for (i in shifted.indices) {
            val high = if (i + whole + 1 < limbs.size) limbs[i + whole + 1] shl (LIMB_BITS - part) else 0
            shifted[i] = (limbs[i + whole] ushr part) or high
        }
    }
    return trimmed(shifted)
}

/** Whether any of the lowest [bits] bits of [limbs] is set. */
internal fun anyLowBitSet(limbs: IntArray, bits: Int): Boolean {
    val whole = minOf(bits / LIMB_BITS, limbs.size)
    if ((0 until whole).any { limbs[it] != 0 }) return true
    val part = bits % LIMB_BITS
    return part != 0 && whole < limbs.size && limbs[whole] and ((1 shl part) - 1) != 0
}
