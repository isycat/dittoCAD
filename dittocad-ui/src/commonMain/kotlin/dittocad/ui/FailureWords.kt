package dittocad.ui

import dittocad.ui.l10n.Strings

/**
 * What the model and the kernel say when something cannot be made, said in the language spoken. They say it in English,
 * with each name and size as it stands; here each sentence they have is found again by its words and said by its
 * message in [PROBLEM_CATALOGUE], the names and sizes kept where they were. A sentence not found stays as it was said. What
 * they say of their own working is left out ([PlainRefusals]).
 */
internal object FailureWords {
    private class Sentence(val english: String, val say: (Strings, List<String>) -> String) {
        val lead = english.takeWhile { it == ' ' }
        val trail = english.takeLastWhile { it == ' ' }
        val pieces = english.trim().split(HOLE)
        val whole = Regex(pieces.joinToString("(.+?)") { Regex.escape(it) })
        val length = pieces.sumOf { it.length }
    }

    private const val HOLE = "{}"
    private const val INSIDE_LEAST = 8
    private val SENTENCES: List<Sentence> by lazy {
        PROBLEM_CATALOGUE.map { Sentence(it.first, it.second) }.sortedByDescending { it.length }
    }
    private val SPACED = setOf(Language.English, Language.German, Language.Swedish, Language.Korean)
    private var memoOf: Pair<Strings, MutableMap<String, String>>? = null

    /** [text] as the model or the kernel said it, said in the language spoken. */
    fun said(text: String): String {
        if (PlainRefusals.ofWorking(text)) return PlainRefusals.said(text)
        if (Language.current == Language.English) return text
        val spoken = Language.spoken
        val memo = memoOf?.takeIf { it.first === spoken }?.second ?: HashMap<String, String>().also { memoOf = spoken to it }
        return memo.getOrPut(text) { translated(text, spoken) }
    }

    private fun translated(text: String, spoken: Strings): String {
        SENTENCES.forEach { sentence ->
            sentence.whole.matchEntire(text.trim())?.let { found ->
                return text.takeWhile { it == ' ' } + say(sentence, found.groupValues.drop(1), spoken) + text.takeLastWhile { it == ' ' }
            }
        }
        // Said in pieces, each sentence of them found where it stands.
        var rest = text
        SENTENCES.filter { it.length >= INSIDE_LEAST }.forEach { sentence ->
            rest = sentence.whole.replace(rest) { found -> say(sentence, found.groupValues.drop(1), spoken) }
        }
        return rest
    }

    /** The kinds of blend the kernel names by one English word, said in the language spoken; any other word stays. */
    private fun noun(word: String, spoken: Strings): String {
        val said = when (word) {
            "fillet" -> spoken.fillet()
            "chamfer" -> spoken.chamfer()
            "blend" -> spoken.problemWordBlend()
            "draft" -> spoken.draft()
            "shell" -> spoken.shell()
            "sweep" -> spoken.sweep()
            else -> return word
        }
        // German nouns keep their capital; the other languages write them in the middle of a sentence as they are.
        return if (Language.current == Language.German) said else said.replaceFirstChar(Char::lowercase)
    }

    private fun say(sentence: Sentence, arguments: List<String>, spoken: Strings): String {
        val words = sentence.say(spoken, arguments.map { if (it.length > INSIDE_LEAST) said(it) else noun(it, spoken) }).trim()
        return if (Language.current in SPACED) sentence.lead + words + sentence.trail else words
    }
}
