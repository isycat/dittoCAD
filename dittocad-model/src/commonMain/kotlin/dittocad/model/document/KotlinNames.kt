package dittocad.model.document

/**
 * [name], as a user wrote it, as the name of a Kotlin value a script declares (report 604): its words in
 * lowerCamelCase, "through hole" as `throughHole` and "STEP part" as `stepPart`; one starting with a digit or a hard
 * keyword made a volume's name, `volume2Holes` and `classVolume`; one with no letter or digit, `volume`.
 */
fun kotlinValueName(name: String): String {
    val words = name.map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ').filter(String::isNotEmpty)
    val joined = words.mapIndexed { index, word ->
        if (index == 0) {
            word.takeIf { it.any(Char::isLowerCase) }?.replaceFirstChar(Char::lowercaseChar) ?: word.lowercase()
        } else {
            word.replaceFirstChar(Char::uppercaseChar)
        }
    }.joinToString("")
    return when {
        joined.isEmpty() -> VOLUME
        !joined.first().isLetter() -> VOLUME + joined
        joined in HARD_KEYWORDS -> joined + VOLUME.replaceFirstChar(Char::uppercaseChar)
        else -> joined
    }
}

private const val VOLUME = "volume"

// Kotlin's hard keywords: never a value's name.
private val HARD_KEYWORDS = setOf(
    "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null", "object",
    "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while",
)
