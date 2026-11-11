package dittocad.model.document

/**
 * The type names of older scripts rewritten to today's. Before format version 41 the cubic measure `Volume` became
 * `VolumeMeasure`, and `DeclaredVolume`, what `volume(...)` gave, became `Volume`; before [SOLID_VOLUMES] what
 * `box(...)` and a Boolean gave, `Solid`, became `Volume` too. Only names written as code change: what is in a string
 * or a comment, a volume named "Volume" among them, stays as it was written.
 */
internal object ScriptTypeNames {
    private val before41 = mapOf("Volume" to "VolumeMeasure", "DeclaredVolume" to "Volume")
    private val beforeSolidVolumes = mapOf("Solid" to "Volume")

    /** The version from which a script's every volume is a `Volume`. */
    const val SOLID_VOLUMES = 49

    /** Whether a script saved by format version [written] has type names to rewrite. */
    fun renames(written: Int): Boolean = written < SOLID_VOLUMES

    /** [source], saved by format version [written], with the type names it wrote rewritten to today's. */
    fun renamed(source: String, written: Int): String {
        val names = (if (written < VOLUME_TYPES) before41 else emptyMap()) + beforeSolidVolumes
        return renamed(source, names)
    }

    private fun renamed(source: String, names: Map<String, String>): String = buildString {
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

    /** The version whose scripts call the cubic measure `VolumeMeasure`, and what `volume(...)` gives a `Volume`. */
    private const val VOLUME_TYPES = 41
}
