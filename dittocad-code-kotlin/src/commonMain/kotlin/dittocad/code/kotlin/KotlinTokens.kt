package dittocad.code.kotlin

import dittocad.code.CodeToken
import dittocad.code.Span
import dittocad.code.TokenKind

/** A piece of source as first read: a word, a number, a string, a comment or a symbol. */
internal enum class Lexeme { WORD, NUMBER, STRING, COMMENT, SYMBOL }

/** A piece of source from [start] to [end], of [lexeme]; [text] is a word's name, without backticks. */
internal data class Piece(val start: Int, val end: Int, val lexeme: Lexeme, val text: String)

/**
 * Kotlin source read into pieces as an editor needs them: every character in one, nothing refused. A string or a
 * comment left open runs to where it would stop (a line's end, or the source's), and a character Kotlin has no use for
 * is a symbol of its own.
 */
internal class KotlinReader(private val source: String) {
    private var at = 0

    fun pieces(): List<Piece> = buildList {
        while (true) {
            while (at < source.length && source[at].isWhitespace()) at++
            if (at >= source.length) break
            add(next())
        }
    }

    private fun next(): Piece {
        val start = at
        val c = source[at]
        val lexeme = when {
            source.startsWith("//", at) -> lineComment()
            source.startsWith("/*", at) -> blockComment()
            source.startsWith("\"\"\"", at) -> rawString()
            c == '"' -> string()
            c == '\'' -> character()
            c.isDigit() -> number()
            c == '`' -> quotedName()
            c.isLetter() || c == '_' -> name()
            else -> symbol()
        }
        val text = source.substring(start, at).let { if (lexeme == Lexeme.WORD) it.trim('`') else it }
        return Piece(start, at, lexeme, text)
    }

    private fun lineComment(): Lexeme {
        at = source.indexOf('\n', at).let { if (it < 0) source.length else it }
        return Lexeme.COMMENT
    }

    /** A block comment, nested as Kotlin nests them. */
    private fun blockComment(): Lexeme {
        var depth = 0
        while (at < source.length) {
            when {
                source.startsWith("/*", at) -> {
                    depth++
                    at += 2
                }
                source.startsWith("*/", at) -> {
                    depth--
                    at += 2
                    if (depth == 0) return Lexeme.COMMENT
                }
                else -> at++
            }
        }
        return Lexeme.COMMENT
    }

    private fun rawString(): Lexeme {
        at += RAW_QUOTES
        while (at < source.length && !source.startsWith("\"\"\"", at)) {
            if (source.startsWith("\${", at)) template() else at++
        }
        at = minOf(source.length, at + RAW_QUOTES)
        // A raw string may end in more quotes than three: they are its own.
        while (at < source.length && source[at] == '"') at++
        return Lexeme.STRING
    }

    private fun string(): Lexeme {
        at++
        while (at < source.length && source[at] != '"' && source[at] != '\n') {
            when {
                source[at] == '\\' -> at += 2
                source.startsWith("\${", at) -> template()
                else -> at++
            }
        }
        if (at < source.length && source[at] == '"') at++
        at = minOf(at, source.length)
        return Lexeme.STRING
    }

    /** A template's expression in a string, `${...}`, to its closing brace, past any string inside it. */
    private fun template() {
        at += 2
        var depth = 1
        while (at < source.length && depth > 0) {
            when (source[at]) {
                '{' -> depth++
                '}' -> depth--
                '"' -> {
                    string()
                    continue
                }
                '\n' -> if (depth > 0) return
            }
            at++
        }
    }

    private fun character(): Lexeme {
        at++
        while (at < source.length && source[at] != '\'' && source[at] != '\n') at += if (source[at] == '\\') 2 else 1
        if (at < source.length && source[at] == '\'') at++
        at = minOf(at, source.length)
        return Lexeme.STRING
    }

    /** A number as Kotlin writes one: hexadecimal, binary or decimal, with underscores, a fraction, an exponent, a suffix. */
    private fun number(): Lexeme {
        val radix = when {
            source.startsWith("0x", at, ignoreCase = true) -> HEX
            source.startsWith("0b", at, ignoreCase = true) -> BINARY
            else -> DECIMAL
        }
        if (radix != DECIMAL) {
            at += 2
            while (at < source.length && (source[at].digitToIntOrNull(radix) != null || source[at] == '_')) at++
        } else {
            digits()
            if (at + 1 < source.length && source[at] == '.' && source[at + 1].isDigit()) {
                at++
                digits()
            }
            exponent()
        }
        while (at < source.length && source[at] in SUFFIXES) at++
        return Lexeme.NUMBER
    }

    private fun digits() {
        while (at < source.length && (source[at].isDigit() || source[at] == '_')) at++
    }

    private fun exponent() {
        if (at >= source.length || source[at] !in "eE") return
        val sign = if (at + 1 < source.length && source[at + 1] in "+-") 1 else 0
        if (at + 1 + sign < source.length && source[at + 1 + sign].isDigit()) {
            at += 1 + sign
            digits()
        }
    }

    private fun quotedName(): Lexeme {
        at++
        while (at < source.length && source[at] != '`' && source[at] != '\n') at++
        if (at < source.length && source[at] == '`') at++
        return Lexeme.WORD
    }

    private fun name(): Lexeme {
        while (at < source.length && (source[at].isLetterOrDigit() || source[at] == '_')) at++
        return Lexeme.WORD
    }

    /** One bracket, comma or semicolon, or a run of operator characters, as `->`, `..` or `?:`. */
    private fun symbol(): Lexeme {
        if (source[at] in OPERATOR_CHARACTERS) {
            while (at < source.length && operatorAt(at)) at++
        } else {
            at++
        }
        return Lexeme.SYMBOL
    }

    /** Whether an operator's character is at [index], and no comment starts there. */
    private fun operatorAt(index: Int): Boolean =
        source[index] in OPERATOR_CHARACTERS && !source.startsWith("//", index) && !source.startsWith("/*", index)

    private companion object {
        const val RAW_QUOTES = 3
        const val HEX = 16
        const val BINARY = 2
        const val DECIMAL = 10
        const val SUFFIXES = "LlFfUu"
        const val OPERATOR_CHARACTERS = "+-*/%=<>!&|?:.^~@#"
    }
}

/** Kotlin's words that are never names, and those that are words where scripts write them. */
internal val KEYWORDS = setOf(
    "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is", "null",
    "object", "package", "return", "super", "this", "throw", "true", "try", "typealias", "val", "var", "when", "while",
    "by", "catch", "finally", "import", "init", "constructor", "where",
    "abstract", "companion", "const", "data", "enum", "infix", "inline", "internal", "lateinit", "open", "operator",
    "override", "private", "protected", "public", "sealed", "suspend", "tailrec", "vararg",
)

/** A script's source as an editor colours it, with the model's [parameters] and those the script declares as parameters. */
internal fun kotlinTokens(source: String, parameters: Set<String>): List<CodeToken> {
    val pieces = KotlinReader(source).pieces()
    val code = pieces.filter { it.lexeme != Lexeme.COMMENT }
    val declared = declaredParameters(code) + parameters
    val kinds = code.indices.associate { index -> code[index].start to kindOf(code, index, declared) }
    return pieces.map { piece ->
        val kind = when (piece.lexeme) {
            Lexeme.COMMENT -> TokenKind.COMMENT
            else -> kinds.getValue(piece.start)
        }
        CodeToken(Span(piece.start, piece.end), kind)
    }
}

/** The parameters a script declares: `val size by param(...)` and its roles, or `param("size", ...)`. */
internal fun declaredParameters(code: List<Piece>): Set<String> {
    val declarers = Declarer.entries.filter { it.isParameter }.map { it.written }.toSet()
    fun isWord(piece: Piece?, texts: Set<String>? = null) = piece?.lexeme == Lexeme.WORD && (texts == null || piece.text in texts)
    return code.indices.mapNotNull { index ->
        val (first, second, third, fourth) = List(DELEGATION) { code.getOrNull(index + it) }
        when {
            isWord(first, DECLARING) && isWord(second) && isWord(third, BY) && isWord(fourth, declarers) -> second?.text
            isWord(first, declarers) && second?.text == "(" && third?.lexeme == Lexeme.STRING ->
                third.text.removeSurrounding("\"").takeIf { name -> name.isNotEmpty() && name.all { it.isLetterOrDigit() || it == '_' } }
            else -> null
        }
    }.toSet()
}

// `val size by param`: the pieces of a delegated declaration, and its words.
private const val DELEGATION = 4
private val DECLARING = setOf("val", "var")
private val BY = setOf("by")

private fun kindOf(code: List<Piece>, index: Int, parameters: Set<String>): TokenKind {
    val piece = code[index]
    val before = code.getOrNull(index - 1)
    val after = code.getOrNull(index + 1)
    return when (piece.lexeme) {
        Lexeme.NUMBER -> TokenKind.NUMBER
        Lexeme.STRING -> TokenKind.STRING
        Lexeme.SYMBOL, Lexeme.COMMENT -> TokenKind.OPERATOR
        Lexeme.WORD -> when {
            // A keyword in backticks is a name.
            piece.text in KEYWORDS && piece.end - piece.start == piece.text.length -> TokenKind.KEYWORD
            before?.text == "." && code.getOrNull(
                index - 2,
            )?.lexeme == Lexeme.NUMBER && piece.text in UNITS_BY_KOTLIN_NAME -> TokenKind.UNIT
            before?.text == "fun" || after?.text == "(" -> TokenKind.FUNCTION
            after?.text == "{" && before?.text !in setOf("class", "object", "interface") -> TokenKind.FUNCTION
            before?.text != "." && piece.text in parameters -> TokenKind.PARAMETER
            else -> TokenKind.IDENTIFIER
        }
    }
}
