package dittocad.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle

/**
 * Where in each of [labels], rows of one menu in order, the letter that picks it stands (docs/ux-standards.md §4): the
 * first letter of the first word whose first letter no row before it took, else the first letter of it no row before it
 * took. A row whose letters are all taken takes one from a row before it that can move to another of its own, in the
 * same order of choice, so every row has a letter wherever the letters allow: a row added never leaves an older one
 * without its letter. Null only where no letter can be found for it. Worked out from the labels as shown, so the keys follow the
 * language they are shown in: a translated menu has its own letters, with nothing to mark by hand.
 */
fun mnemonicsOf(labels: List<String>): List<Int?> {
    val choices = labels.map { label ->
        val starts = label.indices.filter { at -> label[at].isLetter() && (at == 0 || !label[at - 1].isLetterOrDigit()) }
        (starts + label.indices.filter { label[it].isLetter() }).distinctBy { label[it].uppercaseChar() }
    }
    val holder = mutableMapOf<Char, Int>()
    val at = arrayOfNulls<Int>(labels.size)
    fun letter(row: Int, choice: Int) = labels[row][choice].uppercaseChar()

    // A letter for [row]: a free one in its order of choice, else one whose holder finds another, each row asked once.
    fun place(row: Int, asked: MutableSet<Int>): Boolean {
        choices[row].firstOrNull { letter(row, it) !in holder }?.let { choice ->
            at[row] = choice
            holder[letter(row, choice)] = row
            return true
        }
        for (choice in choices[row]) {
            val other = holder.getValue(letter(row, choice))
            if (!asked.add(other)) continue
            if (place(other, asked)) {
                at[row] = choice
                holder[letter(row, choice)] = row
                return true
            }
        }
        return false
    }
    labels.indices.forEach { row ->
        if (choices[row].firstOrNull { letter(row, it) !in holder } != null) {
            place(row, mutableSetOf(row))
        }
    }
    labels.indices.filter { at[it] == null }.forEach { row -> place(row, mutableSetOf(row)) }
    return at.toList()
}

/** [label] with its letter at [at] marked by an `&` before it, as an answer's or a hold menu row's is; as it is for none. */
fun markedAt(label: String, at: Int?): String = if (at == null) label else label.substring(0, at) + "&" + label.substring(at)

/** [marked] as it reads, the letter after its `&` underlined, as every answer's and menu row's key is shown. */
fun underlinedMark(marked: String): AnnotatedString = buildAnnotatedString {
    val at = marked.indexOf(MARK)
    if (at < 0 || at + 1 >= marked.length) {
        append(marked.replace(MARK, ""))
    } else {
        append(marked.substring(0, at))
        withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { append(marked[at + 1]) }
        append(marked.substring(at + 2))
    }
}

private const val MARK = "&"
