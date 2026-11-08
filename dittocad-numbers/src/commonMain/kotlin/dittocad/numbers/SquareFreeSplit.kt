package dittocad.numbers

/** A number as square² · free, with free square-free: its square root is square·√free. */
internal class SquareFreeSplit(val square: BigInt, val free: Long)

/**
 * [n], positive, split into a square and a square-free part, or null when that cannot be settled cheaply or the free
 * part would not fit in 64 bits. Primes below 2^16 are divided out; what remains has no factor below 2^16, so once it is
 * below 2^48 it is one, a prime, the square of a prime or the product of two, and a square exactly when its integer
 * root squares back to it.
 */
internal fun squareFreeSplit(n: BigInt): SquareFreeSplit? {
    n.toLongOrNull()?.let { return splitSmall(it) }
    var rest = n
    var square = BigInt.ONE
    var free = BigInt.ONE
    for (prime in SMALL_PRIMES) {
        val p = prime.toLong()
        var multiplicity = 0
        while (rest.remainderBy(p) == 0L) {
            rest = rest.dividedBy(p)
            multiplicity++
        }
        if (multiplicity % 2 == 1) free *= BigInt.of(p)
        square *= BigInt.of(p).pow(multiplicity / 2)
        if (rest.bitLength <= Long.SIZE_BITS - 2) break
    }
    val split = rest.toLongOrNull()?.let(::splitSmall) ?: return null
    return (free * BigInt.of(split.free)).toLongOrNull()?.let { SquareFreeSplit(square * split.square, it) }
}

private fun splitSmall(n: Long): SquareFreeSplit? {
    var rest = n
    var square = 1L
    var free = 1L
    for (prime in SMALL_PRIMES) {
        val p = prime.toLong()
        if (p * p * p > rest) break
        var multiplicity = 0
        while (rest % p == 0L) {
            rest /= p
            multiplicity++
        }
        if (multiplicity % 2 == 1) free *= p
        repeat(multiplicity / 2) { square *= p }
    }
    if (rest >= 1L shl UNFACTORED_BITS) return null
    val root = BigInt.of(rest).isqrt().toLongOrNull() ?: return null
    return if (root * root == rest) SquareFreeSplit(BigInt.of(square * root), free) else SquareFreeSplit(BigInt.of(square), free * rest)
}

/** The remainder of this value, not negative, divided by [divisor], positive and below 2^32. */
internal fun BigInt.remainderBy(divisor: Long): Long = divideInPlace(magnitude.copyOf(), magnitude.size, divisor)

/** The primes below 2^16, by Eratosthenes' sieve, made once. */
private val SMALL_PRIMES: IntArray by lazy {
    val composite = BooleanArray(SIEVE_LIMIT)
    for (candidate in 2 until SIEVE_ROOT) {
        if (!composite[candidate]) for (multiple in candidate * candidate until SIEVE_LIMIT step candidate) composite[multiple] = true
    }
    (2 until SIEVE_LIMIT).filter { !composite[it] }.toIntArray()
}

private const val SIEVE_LIMIT = 1 shl 16
private const val SIEVE_ROOT = 1 shl 8

/** Below the cube of the sieve's limit, a number with no prime factor below that limit has at most two. */
private const val UNFACTORED_BITS = 48
