package dittocad.exchange.mesh

/**
 * A mesh's corners, each the index of its point, kept as the step from the corner before, zigzagged so a step back is
 * small too, seven bits to a byte: a welded mesh's neighbouring corners lie near in its points, so most take one or two
 * bytes of an index's four. The meshes kept for printing held 30 MB of the RC buggy's corners as indices at rest
 * (2026-12-02).
 */
internal class PackedCorners private constructor(private val bytes: ByteArray, val count: Int) {
    /** Every corner, in order. */
    fun all(): IntArray {
        val out = IntArray(count)
        var at = 0
        var last = 0
        for (k in 0 until count) {
            var zigzag = 0
            var shift = 0
            while (true) {
                val byte = bytes[at++].toInt()
                zigzag = zigzag or ((byte and LOW) shl shift)
                if (byte and MORE == 0) break
                shift += SEVEN
            }
            last += (zigzag ushr 1) xor -(zigzag and 1)
            out[k] = last
        }
        return out
    }

    companion object {
        fun of(corners: IntArray): PackedCorners {
            var bytes = ByteArray(corners.size + corners.size / 2 + 1)
            var at = 0
            var last = 0
            for (corner in corners) {
                val step = corner - last
                last = corner
                var zigzag = (step shl 1) xor (step shr Int.SIZE_BITS - 1)
                if (at + MOST_BYTES > bytes.size) bytes = bytes.copyOf(bytes.size * 2)
                while (zigzag and LOW.inv() != 0) {
                    bytes[at++] = (zigzag and LOW or MORE).toByte()
                    zigzag = zigzag ushr SEVEN
                }
                bytes[at++] = zigzag.toByte()
            }
            return PackedCorners(bytes.copyOf(at), corners.size)
        }

        /** The bits of a byte that hold a step's: the rest says more bytes follow. */
        private const val SEVEN = Byte.SIZE_BITS - 1
        private const val LOW = 0x7F
        private const val MORE = 0x80

        /** The most bytes one corner takes: an index's bits, seven to a byte. */
        private const val MOST_BYTES = (Int.SIZE_BITS + SEVEN - 1) / SEVEN
    }
}
