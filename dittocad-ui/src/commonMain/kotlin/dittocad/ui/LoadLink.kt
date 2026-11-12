package dittocad.ui

/**
 * A link that opens a file from the web: the app's address with `#load=<url>`, the file's http(s) address written plainly
 * or URL-encoded as a whole.
 */
object LoadLink {
    private const val KEY = "load="

    /** The http(s) address a page's [hash] (with or without its `#`) asks to open; null where it asks for none. */
    fun urlOf(hash: String): String? {
        val value = hash.removePrefix("#").takeIf { it.startsWith(KEY) }?.removePrefix(KEY)?.trim() ?: return null
        // Written whole URL-encoded, the scheme's colon is too; written plainly, its own %20s stay for the fetch.
        val url = if (value.startsWith("http%3a", ignoreCase = true) || value.startsWith("https%3a", ignoreCase = true)) {
            decode(value)
        } else {
            value
        }
        return url.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
    }

    /** The file's name at [url], decoded, without its query or fragment: `case v10.step` for `.../case%20v10.step?x`. */
    fun fileNameOf(url: String): String =
        decode(url.substringBefore('#').substringBefore('?').trimEnd('/').substringAfterLast('/')).ifBlank { "file" }

    /** [text] with its %XX escapes read as UTF-8; an escape that is not one stays as written. */
    fun decode(text: String): String {
        val bytes = ArrayList<Byte>(text.length)
        var i = 0
        while (i < text.length) {
            val byte = escapeAt(text, i)
            if (byte != null) {
                bytes.add(byte)
                i += ESCAPE
            } else {
                // Plain text up to the next %, as UTF-8, so characters beyond one UTF-16 unit stay whole.
                val end = text.indexOf('%', i + 1).takeIf { it >= 0 } ?: text.length
                text.substring(i, end).encodeToByteArray().forEach(bytes::add)
                i = end
            }
        }
        return bytes.toByteArray().decodeToString()
    }

    /** The byte the %XX escape at [i] in [text] writes; null where none starts there. */
    private fun escapeAt(text: String, i: Int): Byte? = text.takeIf { it[i] == '%' && i + ESCAPE <= it.length }
        ?.substring(i + 1, i + ESCAPE)
        ?.takeIf { digits -> digits.all { it.isHexDigit() } }
        ?.toInt(HEX)
        ?.toByte()

    private const val HEX = 16

    // An escape's length: % and two hexadecimal digits.
    private const val ESCAPE = 3

    private fun Char.isHexDigit() = this in '0'..'9' || lowercaseChar() in 'a'..'f'
}
