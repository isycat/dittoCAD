package dittocad.exchange.step

/** SHA-256 (FIPS 180-4) of [bytes], as 64 lowercase hex digits: the same on every platform, with nothing to load. */
internal fun sha256(bytes: ByteArray): String {
    val hash = INITIAL.copyOf()
    val bits = bytes.size.toLong() * Byte.SIZE_BITS
    val padded = ByteArray(((bytes.size + 1 + LENGTH_BYTES + BLOCK - 1) / BLOCK) * BLOCK)
    bytes.copyInto(padded)
    padded[bytes.size] = FIRST_PAD
    for (k in 0 until LENGTH_BYTES) padded[padded.size - 1 - k] = (bits ushr (Byte.SIZE_BITS * k)).toByte()
    val schedule = IntArray(ROUNDS)
    for (block in padded.indices step BLOCK) {
        for (t in 0 until WORDS) schedule[t] = word(padded, block + t * Int.SIZE_BYTES)
        for (t in WORDS until ROUNDS) {
            schedule[t] = schedule[t - WORDS] + sigma(schedule[t - LAG_0], S0) + schedule[t - LAG_1] + sigma(schedule[t - LAG_2], S1)
        }
        val v = hash.copyOf()
        for (t in 0 until ROUNDS) {
            val (a, e) = v[A] to v[E]
            val first = v[H] + sum(e, SUM1) + ((e and v[F]) xor (e.inv() and v[G])) + K[t] + schedule[t]
            val second = sum(a, SUM0) + ((a and v[B]) xor (a and v[C]) xor (v[B] and v[C]))
            for (i in v.size - 1 downTo 1) v[i] = v[i - 1]
            v[E] += first
            v[A] = first + second
        }
        for (i in hash.indices) hash[i] += v[i]
    }
    return hash.joinToString("") { it.toUInt().toString(HEX).padStart(Int.SIZE_BYTES * 2, '0') }
}

/** The big-endian word of [bytes] from [at]. */
private fun word(bytes: ByteArray, at: Int): Int =
    (0 until Int.SIZE_BYTES).fold(0) { word, k -> (word shl Byte.SIZE_BITS) or (bytes[at + k].toInt() and BYTE) }

/** The standard's Σ: [x] turned right by each of [turns], the three exclusive-or'd. */
private fun sum(x: Int, turns: IntArray): Int = x.rotateRight(turns[0]) xor x.rotateRight(turns[1]) xor x.rotateRight(turns[2])

/** The standard's σ: [x] turned right by the first two of [turns] and shifted right by the third, exclusive-or'd. */
private fun sigma(x: Int, turns: IntArray): Int = x.rotateRight(turns[0]) xor x.rotateRight(turns[1]) xor (x ushr turns[2])

/** The words of a block a scheduled word is made from, counting back from it, besides the one a block back. */
private const val LAG_0 = 15
private const val LAG_1 = 7
private const val LAG_2 = 2

private val SUM0 = intArrayOf(2, 13, 22)
private val SUM1 = intArrayOf(6, 11, 25)
private val S0 = intArrayOf(7, 18, 3)
private val S1 = intArrayOf(17, 19, 10)

/** The working variables a to h, by the standard's letters. */
private const val A = 0
private const val B = 1
private const val C = 2
private const val E = 4
private const val F = 5
private const val G = 6
private const val H = 7

private const val BLOCK = 64
private const val WORDS = 16
private const val ROUNDS = 64
private const val LENGTH_BYTES = 8
private const val FIRST_PAD = 0x80.toByte()
private const val BYTE = 0xFF
private const val HEX = 16

private fun words(hex: String): IntArray = hex.split(' ').map { it.toUInt(HEX).toInt() }.toIntArray()

/** The first 32 bits of the fractional parts of the square roots of the first eight primes. */
private val INITIAL = words("6a09e667 bb67ae85 3c6ef372 a54ff53a 510e527f 9b05688c 1f83d9ab 5be0cd19")

/** The first 32 bits of the fractional parts of the cube roots of the first 64 primes. */
private val K = words(
    "428a2f98 71374491 b5c0fbcf e9b5dba5 3956c25b 59f111f1 923f82a4 ab1c5ed5 d807aa98 12835b01 243185be 550c7dc3 " +
        "72be5d74 80deb1fe 9bdc06a7 c19bf174 e49b69c1 efbe4786 0fc19dc6 240ca1cc 2de92c6f 4a7484aa 5cb0a9dc 76f988da " +
        "983e5152 a831c66d b00327c8 bf597fc7 c6e00bf3 d5a79147 06ca6351 14292967 27b70a85 2e1b2138 4d2c6dfc 53380d13 " +
        "650a7354 766a0abb 81c2c92e 92722c85 a2bfe8a1 a81a664b c24b8b70 c76c51a3 d192e819 d6990624 f40e3585 106aa070 " +
        "19a4c116 1e376c08 2748774c 34b0bcb5 391c0cb3 4ed8aa4a 5b9cca4f 682e6ff3 748f82ee 78a5636f 84c87814 8cc70208 " +
        "90befffa a4506ceb bef9a3f7 c67178f2",
)
