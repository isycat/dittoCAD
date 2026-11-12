package dittocad.exchange.archive

/**
 * DEFLATE (RFC 1951) decompressed: stored, fixed-Huffman and dynamic-Huffman blocks, as ZIP's method 8 holds them. Pure
 * Kotlin, so a file opens the same on every platform.
 */
object Inflate {
    /** The bytes [data] decompresses to; [size], where known, sizes the output at once. */
    fun of(data: ByteArray, size: Int = data.size * GUESS): ByteArray {
        val input = LsbBits(data)
        val out = Output(maxOf(size, MIN_BUFFER))
        do {
            val last = input.read(1) == 1
            when (input.read(2)) {
                STORED -> stored(input, out)
                FIXED -> huffman(input, out, FIXED_LITERALS, FIXED_DISTANCES)
                DYNAMIC -> dynamic(input, out)
                else -> fail("a deflate block of a type that does not exist")
            }
        } while (!last)
        return out.bytes()
    }

    private fun stored(input: LsbBits, out: Output) {
        input.align()
        val length = input.bytes(2)
        ensure(length xor SHORT_MASK == input.bytes(2)) { "a stored deflate block's length is corrupt" }
        repeat(length) { out.put(input.bytes(1).toByte()) }
    }

    private fun dynamic(input: LsbBits, out: Output) {
        val literals = input.read(COUNT_BITS) + LITERALS_FROM
        val distances = input.read(COUNT_BITS) + 1
        val codeLengths = input.read(LENGTH_COUNT_BITS) + LENGTH_COUNT_FROM
        val lengthsOfLengths = IntArray(ORDER.size)
        repeat(codeLengths) { lengthsOfLengths[ORDER[it]] = input.read(LENGTH_BITS) }
        val lengthCode = Huffman(lengthsOfLengths)
        val lengths = IntArray(literals + distances)
        var i = 0
        while (i < lengths.size) {
            val symbol = lengthCode.decode(input)
            val (value, times) = when {
                symbol < COPY_PREVIOUS -> symbol to 1
                symbol == COPY_PREVIOUS -> {
                    ensure(i > 0) { "a deflate code length repeats before any is given" }
                    lengths[i - 1] to SHORT_RUN + input.read(2)
                }
                symbol == SHORT_ZEROS -> 0 to SHORT_RUN + input.read(SHORT_ZEROS_BITS)
                else -> 0 to LONG_RUN + input.read(LONG_ZEROS_BITS)
            }
            ensure(i + times <= lengths.size) { "deflate code lengths run past their count" }
            lengths.fill(value, i, i + times)
            i += times
        }
        huffman(input, out, Huffman(lengths.copyOfRange(0, literals)), Huffman(lengths.copyOfRange(literals, lengths.size)))
    }

    private fun huffman(input: LsbBits, out: Output, literals: Huffman, distances: Huffman) {
        while (true) {
            val symbol = literals.decode(input)
            if (symbol < END_OF_BLOCK) {
                out.put(symbol.toByte())
                continue
            }
            if (symbol == END_OF_BLOCK) return
            val l = symbol - END_OF_BLOCK - 1
            ensure(l < LENGTH_BASE.size) { "a deflate length code that does not exist" }
            val length = LENGTH_BASE[l] + input.read(LENGTH_EXTRA[l])
            val d = distances.decode(input)
            ensure(d < DISTANCE_BASE.size) { "a deflate distance code that does not exist" }
            out.copy(DISTANCE_BASE[d] + input.read(DISTANCE_EXTRA[d]), length)
        }
    }

    /** A canonical Huffman code from each symbol's code length, decoded bit by bit, most significant first. */
    private class Huffman(lengths: IntArray) {
        private val counts = IntArray(MAX_BITS + 1)
        private val symbols: IntArray

        init {
            lengths.forEach { counts[it]++ }
            counts[0] = 0
            val offsets = IntArray(MAX_BITS + 1)
            for (n in 1 until MAX_BITS) offsets[n + 1] = offsets[n] + counts[n]
            symbols = IntArray(lengths.size)
            lengths.forEachIndexed { symbol, n -> if (n != 0) symbols[offsets[n]++] = symbol }
        }

        fun decode(input: LsbBits): Int {
            var code = 0
            var first = 0
            var index = 0
            for (n in 1..MAX_BITS) {
                code = code or input.read(1)
                val count = counts[n]
                if (code - count < first) return symbols[index + (code - first)]
                index += count
                first = (first + count) shl 1
                code = code shl 1
            }
            fail("a deflate code that no symbol has")
        }
    }

    private const val GUESS = 4
    private const val MIN_BUFFER = 16
    private const val STORED = 0
    private const val FIXED = 1
    private const val DYNAMIC = 2
    private const val SHORT_MASK = 0xFFFF
    private const val COUNT_BITS = 5
    private const val LITERALS_FROM = 257
    private const val LENGTH_COUNT_BITS = 4
    private const val LENGTH_COUNT_FROM = 4
    private const val LENGTH_BITS = 3
    private const val COPY_PREVIOUS = 16
    private const val SHORT_ZEROS = 17
    private const val SHORT_ZEROS_BITS = 3
    private const val LONG_ZEROS_BITS = 7
    private const val SHORT_RUN = 3
    private const val LONG_RUN = 11
    private const val END_OF_BLOCK = 256
    private const val MAX_BITS = 15
    private const val FIXED_LITERAL_COUNT = 288
    private const val FIXED_DISTANCE_COUNT = 30
    private const val FIXED_DISTANCE_BITS = 5

    /** The order code lengths of code lengths are written in. */
    private val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
    private val LENGTH_BASE = intArrayOf(
        3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258,
    )
    private val LENGTH_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
    private val DISTANCE_BASE = intArrayOf(
        1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193,
        12289, 16385, 24577,
    )
    private val DISTANCE_EXTRA =
        intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)

    /** The fixed code's lengths: 8 bits, 9, 7 and 8 again, by the literal ranges RFC 1951 gives. */
    private val FIXED_LENGTHS = intArrayOf(144, 256, 280).let { (nine, seven, eight) ->
        val (eightBits, nineBits, sevenBits) = Triple(8, 9, 7)
        IntArray(FIXED_LITERAL_COUNT) {
            if (it <
                nine
            ) {
                eightBits
            } else if (it < seven) {
                nineBits
            } else if (it < eight) {
                sevenBits
            } else {
                eightBits
            }
        }
    }
    private val FIXED_LITERALS = Huffman(FIXED_LENGTHS)
    private val FIXED_DISTANCES = Huffman(IntArray(FIXED_DISTANCE_COUNT) { FIXED_DISTANCE_BITS })
}

/** An archive or a compressed stream that cannot be read, saying why. */
class ArchiveException(message: String) : Exception(message)

internal fun fail(message: String): Nothing = throw ArchiveException(message)

internal inline fun ensure(condition: Boolean, message: () -> String) {
    if (!condition) fail(message())
}

/** Bits read least significant first, as DEFLATE packs them. */
internal class LsbBits(private val data: ByteArray) {
    private var at = 0
    private var held = 0
    private var count = 0

    fun read(n: Int): Int {
        while (count < n) {
            ensure(at < data.size) { "deflate data ends early" }
            held = held or ((data[at++].toInt() and BYTE) shl count)
            count += Byte.SIZE_BITS
        }
        val value = held and ((1 shl n) - 1)
        held = held ushr n
        count -= n
        return value
    }

    fun align() {
        held = 0
        count = 0
    }

    fun bytes(n: Int): Int = (0 until n).fold(0) { value, k -> value or (read(Byte.SIZE_BITS) shl (Byte.SIZE_BITS * k)) }
}

/** The bits of a byte. */
internal const val BYTE = 0xFF

/** Bytes written in order, growing as needed, with copies from what was written before. */
internal class Output(size: Int) {
    private var buffer = ByteArray(size)
    var size = 0
        private set

    fun put(b: Byte) {
        if (size == buffer.size) buffer = buffer.copyOf(buffer.size * 2)
        buffer[size++] = b
    }

    fun put(bytes: ByteArray, from: Int, length: Int) {
        ensure(from >= 0 && length >= 0 && from + length <= bytes.size) { "compressed data runs past its end" }
        grow(length)
        bytes.copyInto(buffer, size, from, from + length)
        size += length
    }

    /** [length] bytes copied from [distance] back, overlapping as the copy runs. */
    fun copy(distance: Int, length: Int) {
        ensure(distance in 1..size) { "a copy from before the start of the data" }
        grow(length)
        var from = size - distance
        repeat(length) { buffer[size++] = buffer[from++] }
    }

    private fun grow(more: Int) {
        if (size + more > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + more))
    }

    fun bytes(): ByteArray = buffer.copyOf(size)
}
