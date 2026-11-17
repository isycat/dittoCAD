package dittocad.ui

/**
 * Where in each of [labels], rows of one menu in order, the letter that picks it stands (docs/ux-standards.md §4): the
 * first letter of the first word whose first letter no row before it took, else the first letter of it no row before it
 * took; null where every letter of it is taken. Worked out from the labels as shown, so the keys follow the language
 * they are shown in: a translated menu has its own letters, with nothing to mark by hand.
 */
fun mnemonicsOf(labels: List<String>): List<Int?> {
    val taken = mutableSetOf<Char>()
    return labels.map { label ->
        val starts = label.indices.filter { at -> label[at].isLetter() && (at == 0 || !label[at - 1].isLetterOrDigit()) }
        val letters = label.indices.filter { label[it].isLetter() }
        (starts + letters).firstOrNull { label[it].uppercaseChar() !in taken }?.also { taken += label[it].uppercaseChar() }
    }
}

/** [label] with its letter at [at] marked by an `&` before it, as an answer's or a hold menu row's is; as it is for none. */
fun markedAt(label: String, at: Int?): String = if (at == null) label else label.substring(0, at) + "&" + label.substring(at)
