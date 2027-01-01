package dittocad.exchange.picture

import kotlin.math.abs

/** Reads how many pixels wide and high the picture in [bytes] is from the start of its file, no pixel decoded. */
internal class PictureSize(private val bytes: ByteArray) {
    fun read(): Pair<Int, Int>? = when {
        starts(PNG) -> pair(PNG_SIZE, PNG_SIZE + Int.SIZE_BYTES) { number(it, Int.SIZE_BYTES) }
        starts(GIF) -> pair(GIF_SIZE, GIF_SIZE + 2) { reversed(it, 2) }
        // A bitmap written from the top down has its height below nothing.
        starts(BMP) -> pair(BMP_SIZE, BMP_SIZE + Int.SIZE_BYTES) { at -> reversed(at, Int.SIZE_BYTES)?.let(::abs) }
        starts(RIFF) && starts(WEBP, WEBP_AT) -> webp()
        starts(JPEG) -> jpeg()
        else -> null
    }

    private fun webp(): Pair<Int, Int>? = when {
        starts(LOSSY, CHUNK) -> pair(LOSSY_SIZE, LOSSY_SIZE + 2) { at -> reversed(at, 2)?.let { it and FOURTEEN_BITS } }
        starts(LOSSLESS, CHUNK) -> reversed(LOSSLESS_SIZE, Int.SIZE_BYTES)?.let {
            (it and FOURTEEN_BITS) + 1 to (it ushr FOURTEEN and FOURTEEN_BITS) + 1
        }
        starts(EXTENDED, CHUNK) -> pair(EXTENDED_SIZE, EXTENDED_SIZE + THREE) { at -> reversed(at, THREE)?.let { it + 1 } }
        else -> null
    }

    // A JPEG is one marked segment after another, each saying its length, the one that starts a frame holding the size.
    private fun jpeg(): Pair<Int, Int>? {
        val segments = generateSequence(2, ::afterSegment)
        val frame = segments.firstOrNull { number(it, 2) in FRAMES } ?: return null
        val sideways = segments.takeWhile { it < frame }.any { number(it, 2) == CAMERA && onItsSide(it + SEGMENT) }
        return pair(frame + FRAME_WIDE, frame + FRAME_HIGH) { number(it, 2) }
            ?.let { (wide, high) -> if (sideways) high to wide else wide to high }
    }

    // Where the segment after the one at [at] starts; null where none is marked there.
    private fun afterSegment(at: Int): Int? = when (number(at, 2)) {
        FILL -> at + 1
        in SEGMENTS -> number(at + 2, 2)?.let { at + 2 + it }
        else -> null
    }

    // Whether the camera's own notes from [at] say it was held on its side, so the picture is shown turned a quarter.
    private fun onItsSide(at: Int): Boolean {
        if (!starts(EXIF, at)) return false
        val notes = at + EXIF.size
        val read: (Int, Int) -> Int? = if (starts(LITTLE_ENDED, notes)) ::reversed else ::number
        val list = notes + (read(notes + Int.SIZE_BYTES, Int.SIZE_BYTES) ?: return false)
        val held = (0 until (read(list, 2) ?: 0)).map { list + 2 + it * NOTE }.firstOrNull { read(it, 2) == ORIENTATION }
        return held?.let { read(it + NOTE_VALUE, 2) } in ON_ITS_SIDE
    }

    private inline fun pair(wide: Int, high: Int, read: (Int) -> Int?): Pair<Int, Int>? =
        read(wide)?.let { first -> read(high)?.let { first to it } }

    private fun starts(with: ByteArray, at: Int = 0): Boolean =
        at >= 0 && at + with.size <= bytes.size && with.indices.all { bytes[at + it] == with[it] }

    // The whole number of [size] bytes at [at], its greatest byte first; null past the end of the file.
    private fun number(at: Int, size: Int): Int? = if (at < 0 || at > bytes.size - size) {
        null
    } else {
        (at until at + size).fold(0) { value, k -> value shl Byte.SIZE_BITS or byte(k) }
    }

    // The same, its least byte first.
    private fun reversed(at: Int, size: Int): Int? = if (at < 0 || at > bytes.size - size) {
        null
    } else {
        (at until at + size).reversed().fold(0) { value, k -> value shl Byte.SIZE_BITS or byte(k) }
    }

    private fun byte(at: Int): Int = bytes[at].toInt() and BYTE

    // Where each format keeps its size, by its own specification.
    private companion object {
        val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        const val PNG_SIZE = 16
        val GIF = "GIF8".encodeToByteArray()
        const val GIF_SIZE = 6
        val BMP = "BM".encodeToByteArray()
        const val BMP_SIZE = 18
        val RIFF = "RIFF".encodeToByteArray()
        val WEBP = "WEBP".encodeToByteArray()
        const val WEBP_AT = 8
        const val CHUNK = 12
        val LOSSY = "VP8 ".encodeToByteArray()
        const val LOSSY_SIZE = 26
        val LOSSLESS = "VP8L".encodeToByteArray()
        const val LOSSLESS_SIZE = 21
        val EXTENDED = "VP8X".encodeToByteArray()
        const val EXTENDED_SIZE = 24
        const val THREE = 3
        const val FOURTEEN = 14
        const val FOURTEEN_BITS = 0x3FFF
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte())
        const val FILL = 0xFFFF
        val SEGMENTS = 0xFFC0..0xFFFE

        // Those that start a frame: the others among them hold tables.
        val FRAMES = (0xFFC0..0xFFCF) - setOf(0xFFC4, 0xFFC8, 0xFFCC)
        const val FRAME_HIGH = 5
        const val FRAME_WIDE = 7
        const val CAMERA = 0xFFE1
        const val SEGMENT = 4
        val EXIF = byteArrayOf(0x45, 0x78, 0x69, 0x66, 0, 0)
        val LITTLE_ENDED = "II".encodeToByteArray()
        const val NOTE = 12
        const val NOTE_VALUE = 8
        const val ORIENTATION = 0x0112
        val ON_ITS_SIDE = 5..8
        const val BYTE = 0xFF
    }
}
