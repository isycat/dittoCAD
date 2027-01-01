package dittocad.exchange.picture

/**
 * A picture as its file gives it: the file's own [bytes], never written anew, and how many pixels [wide] and [high] it
 * is seen, a photograph turned the way its camera says. Equal to another of the same bytes.
 */
class Picture private constructor(val bytes: ByteArray, val wide: Int, val high: Int) {
    private val hash: Int by lazy { bytes.contentHashCode() }

    override fun equals(other: Any?): Boolean = this === other ||
        (other is Picture && other.bytes.size == bytes.size && other.hash == hash && other.bytes.contentEquals(bytes))

    override fun hashCode(): Int = hash

    override fun toString(): String = "$wide x $high, ${bytes.size} bytes #$hash"

    companion object {
        /** The endings of the files [of] reads, as people name them. */
        val EXTENSIONS: List<String> = listOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

        /** The picture in [bytes], told by what the file begins with, whatever it is named; null where it is none of these. */
        fun of(bytes: ByteArray): Picture? = PictureSize(bytes).read()?.takeIf { (wide, high) -> wide > 0 && high > 0 }
            ?.let { (wide, high) -> Picture(bytes, wide, high) }
    }
}
