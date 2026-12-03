package dittocad.exchange.archive

/**
 * A text held packed in memory and given back whole when it is read: its UTF-8 bytes as runs of bytes taken as they are
 * and runs repeated from earlier in it. Equal to another of the same text, and hashed as the text is. What is kept of a
 * file read, its text written back as it was read, costs a fraction of the text: the RC buggy's STEP solids held 37 MB
 * of text in memory (2026-12-01).
 */
class PackedText private constructor(
    private val packed: ByteArray,
    private val bytes: Int,
    /** How many characters the text has. */
    val characters: Int,
    private val hash: Int,
) {
    /** Whether the text is empty. */
    val isEmpty: Boolean get() = bytes == 0

    /** How many bytes it is held in. */
    internal val heldBytes: Int get() = packed.size

    /** The text, unpacked. */
    fun text(): String = unpacked().decodeToString()

    override fun equals(other: Any?): Boolean = this === other ||
        (other is PackedText && other.bytes == bytes && other.hash == hash && other.packed.contentEquals(packed))

    override fun hashCode(): Int = hash

    override fun toString(): String = "$characters characters #$hash"

    private fun unpacked(): ByteArray {
        val out = ByteArray(bytes)
        val input = Reading(packed)
        var at = 0
        while (at < bytes) {
            val literals = input.number()
            packed.copyInto(out, at, input.at, input.at + literals)
            input.at += literals
            at += literals
            if (at == bytes) break
            val length = input.number() + Int.SIZE_BYTES
            val from = at - input.number()
            for (k in 0 until length) out[at + k] = out[from + k]
            at += length
        }
        return out
    }

    private class Reading(private val packed: ByteArray) {
        var at = 0

        // A whole number written seven bits a byte, lowest first, each byte but the last with its top bit set.
        fun number(): Int {
            var value = 0
            var shift = 0
            while (true) {
                val byte = packed[at++].toInt()
                value = value or ((byte and SEVEN_BITS) shl shift)
                if (byte and (SEVEN_BITS + 1) == 0) return value
                shift += SEVEN_BITS_WIDE
            }
        }
    }

    private class Writing(capacity: Int) {
        var out = ByteArray(capacity)
        var size = 0

        fun byte(value: Int) {
            if (size == out.size) out = out.copyOf(out.size * 2 + 1)
            out[size++] = value.toByte()
        }

        fun number(value: Int) {
            var left = value
            while (left > SEVEN_BITS) {
                byte((left and SEVEN_BITS) or (SEVEN_BITS + 1))
                left = left ushr SEVEN_BITS_WIDE
            }
            byte(left)
        }

        fun packed(): ByteArray = out.copyOf(size)
    }

    companion object {
        /** The empty text. */
        val EMPTY = of("")

        /**
         * [text] packed: each run of at least four bytes found earlier in it, found by the four bytes it starts with,
         * kept as how long it is and how far back; the rest as it is. Linear in the text's bytes. A text of ASCII alone,
         * as STEP files are, is packed from its characters, with no copy of its bytes made first.
         */
        fun of(text: String): PackedText {
            if (text.all { it.code < ASCII }) {
                val ascii = packed(text.length) { text[it].code }
                return PackedText(ascii, text.length, text.length, text.hashCode())
            }
            val data = text.encodeToByteArray()
            return PackedText(packed(data.size) { data[it].toInt() and BYTE_MASK }, data.size, text.length, text.hashCode())
        }

        /**
         * How many times packing [text] reads one of its characters: a few times each at most, as each run of four is
         * rolled on from the one before and those seen are kept beside where they were seen. A test counts it.
         */
        internal fun reads(text: String): Int {
            var reads = 0
            packed(text.length) {
                reads++
                text[it].code
            }
            return reads
        }

        // The bytes [byteAt] gives, [size] of them, packed. Each run of four is the one before it rolled on by a byte,
        // and the run seen in each place of the table is kept beside where it was seen, so a run is matched with no byte
        // asked again. Asking four bytes for each run, and four more for the one it was matched with, was a seventh of
        // reading the RC buggy.
        private inline fun packed(size: Int, byteAt: (Int) -> Int): ByteArray {
            val out = Writing(size / 2 + 1)
            // The last place each run of four bytes was seen, by the run, in a table of a place for every sixteen bytes of the
            // text: it finds as many runs as one of a place for each byte did on the RC buggy's solids, for a sixteenth of the garbage.
            val bits = bitsFor(size ushr SPARSE_SHIFT)
            val seen = IntArray(1 shl bits) { -1 }
            val seenRuns = IntArray(1 shl bits)
            var at = 0
            var anchor = 0
            var run = if (size >= Int.SIZE_BYTES) fourAt(0, byteAt) else 0
            while (at + Int.SIZE_BYTES <= size) {
                val slot = slotOf(run, bits)
                val earlier = seen[slot]
                val earlierRun = seenRuns[slot]
                seen[slot] = at
                seenRuns[slot] = run
                if (earlier < 0 || earlierRun != run) {
                    at++
                    if (at + Int.SIZE_BYTES <= size) run = rolled(run, byteAt(at + Int.SIZE_BYTES - 1))
                    continue
                }
                var length = Int.SIZE_BYTES
                while (at + length < size && byteAt(earlier + length) == byteAt(at + length)) length++
                out.number(at - anchor)
                for (k in anchor until at) out.byte(byteAt(k))
                out.number(length - Int.SIZE_BYTES)
                out.number(at - earlier)
                // Each place within the run is seen too, so later text finds the latest of it: half the bytes without.
                val last = minOf(at + length, size) - Int.SIZE_BYTES
                var within = run
                for (place in at + 1..last) {
                    within = rolled(within, byteAt(place + Int.SIZE_BYTES - 1))
                    val inner = slotOf(within, bits)
                    seen[inner] = place
                    seenRuns[inner] = within
                }
                at += length
                anchor = at
                if (at + Int.SIZE_BYTES <= size) run = fourAt(at, byteAt)
            }
            if (anchor < size) {
                out.number(size - anchor)
                for (k in anchor until size) out.byte(byteAt(k))
            }
            return out.packed()
        }

        // The run of four after [run], one byte on: its first byte gone and [next] after its last.
        private fun rolled(run: Int, next: Int): Int = (run ushr Byte.SIZE_BITS) or (next shl (Short.SIZE_BITS + Byte.SIZE_BITS))

        private inline fun fourAt(at: Int, byteAt: (Int) -> Int): Int = byteAt(at) or (byteAt(at + 1) shl Byte.SIZE_BITS) or
            (byteAt(at + 2) shl Short.SIZE_BITS) or (byteAt(at + Int.SIZE_BYTES - 1) shl (Short.SIZE_BITS + Byte.SIZE_BITS))

        // Fibonacci hashing: the run times 2³² over the golden ratio, its top [bits] bits, spread whatever bytes the text uses.
        private fun slotOf(run: Int, bits: Int): Int = (run * GOLDEN) ushr (Int.SIZE_BITS - bits)

        // The bits of a table of at least [size] places, and at least two.
        private fun bitsFor(size: Int): Int {
            var bits = 1
            while (1 shl bits < size) bits++
            return bits
        }

        private const val BYTE_MASK = 0xFF
        private const val ASCII = 0x80
        private const val GOLDEN = -0x61C88647
        private const val SEVEN_BITS = 0x7F
        private const val SEVEN_BITS_WIDE = 7
        private const val SPARSE_SHIFT = 4
    }
}
