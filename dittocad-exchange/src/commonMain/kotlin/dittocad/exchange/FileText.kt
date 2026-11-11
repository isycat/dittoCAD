package dittocad.exchange

/**
 * A text file's characters from its bytes: UTF-8 where the bytes are UTF-8, and ISO 8859-1 where they are not. STEP
 * and DXF files from older writers keep accented names as single Latin-1 bytes, which read as
 * UTF-8 would each be a replacement character. Every byte sequence is one or the other, so nothing is lost.
 */
fun fileText(bytes: ByteArray): String {
    // Valid UTF-8 encodes back to the same bytes; anything else would have replacement characters in it.
    val utf8 = bytes.decodeToString()
    return if (utf8.encodeToByteArray().contentEquals(bytes)) {
        utf8
    } else {
        CharArray(bytes.size) {
            (bytes[it].toInt() and BYTE).toChar()
        }.concatToString()
    }
}

private const val BYTE = 0xFF
