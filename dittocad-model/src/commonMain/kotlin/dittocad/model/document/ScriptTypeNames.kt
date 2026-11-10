package dittocad.model.document

/**
 * The type names of scripts saved before format version 41 rewritten to today's: the cubic measure `Volume` became
 * `VolumeMeasure`, and `DeclaredVolume`, what `volume(...)` gives, became `Volume`. Only names written as code change:
 * what is in a string or a comment, a volume named "Volume" among them, stays as it was written.
 */
internal object ScriptTypeNames {
    private val names = mapOf("Volume" to "VolumeMeasure", "DeclaredVolume" to "Volume")

    fun renamed(source: String): String = buildString {
        var at = 0
        while (at < source.length) {
            val skipped = skipped(source, at)
            when {
                skipped > at -> append(source, at, skipped).also { at = skipped }
                source[at].isLetter() || source[at] == '_' -> {
                    val end = (at until source.length).firstOrNull { !source[it].isLetterOrDigit() && source[it] != '_' } ?: source.length
                    val word = source.substring(at, end)
                    append(names[word]?.takeIf { at == 0 || source[at - 1] != '`' } ?: word)
                    at = end
                }
                else -> append(source[at]).also { at++ }
            }
        }
    }

    /** Where the comment, string or character literal starting at [at] ends; [at] itself where none starts there. */
    private fun skipped(source: String, at: Int): Int = when {
        source.startsWith("//", at) -> source.indexOf('\n', at).let { if (it < 0) source.length else it }
        source.startsWith("/*", at) -> source.indexOf("*/", at + 2).let { if (it < 0) source.length else it + 2 }
        source.startsWith(RAW, at) -> source.indexOf(RAW, at + RAW.length).let { if (it < 0) source.length else it + RAW.length }
        source[at] == '"' || source[at] == '\'' -> quotedEnd(source, at)
        else -> at
    }

    private fun quotedEnd(source: String, at: Int): Int {
        val quote = source[at]
        var i = at + 1
        while (i < source.length && source[i] != quote && source[i] != '\n') i += if (source[i] == '\\') 2 else 1
        return minOf(i + 1, source.length)
    }

    /** What opens and closes a raw string. */
    private const val RAW = "\"\"\""
}
