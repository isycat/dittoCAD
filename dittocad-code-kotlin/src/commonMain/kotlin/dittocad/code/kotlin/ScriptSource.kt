package dittocad.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.error.ParseException
import com.sunnychung.lib.multiplatform.kotlite.lexer.Lexer
import com.sunnychung.lib.multiplatform.kotlite.model.Token
import com.sunnychung.lib.multiplatform.kotlite.model.TokenType
import dittocad.code.Checked
import dittocad.code.Control
import dittocad.code.ControlId
import dittocad.code.ControlValue
import dittocad.code.Decimal
import dittocad.code.Diagnostic
import dittocad.code.Span
import dittocad.code.units.Unit

/** The name a script writes a unit with, after a number: `20.mm`, `1.inch` (`in` is a Kotlin keyword), `30.deg`. */
internal val Unit.kotlinName: String get() = if (this == Unit.INCH) "inch" else symbol

internal val UNITS_BY_KOTLIN_NAME: Map<String, Unit> = Unit.entries.associateBy { it.kotlinName }

/** The functions that declare what a script adds to the model, each with the name it declares first. */
internal enum class Declarer(val written: String) {
    PARAM("param"),
    BODY("body"),
}

/** A number literal of a script: where it is written and exactly what it says, with the unit written after it. */
internal data class SourceLiteral(val value: ControlValue, val numberStart: Int, val span: Span)

/** A number as the lexer reads it: where its digits are written, the kind of number, and its value. */
internal data class SourceNumber(val start: Int, val end: Int, val kind: TokenType, val value: Number)

/** A call that declares a parameter or a body, with the name it declares and the extent of the call. */
internal data class SourceDeclaration(val declarer: Declarer, val name: String, val span: Span)

/**
 * A script's source as the interpreter's lexer reads it: its literals, the names it uses and its declarations, found
 * without running it.
 */
internal class ScriptSource private constructor(val text: String, private val tokens: List<Token>) {
    private val significant = tokens.filter { it.type != TokenType.Comment && it.type != TokenType.NewLine }.let { all ->
        // The lexer reads a string's contents as code; whether each token is inside quotes is the state before it.
        val inside = all.runningFold(false) { quoted, token -> if (isQuote(token)) !quoted else quoted }
        all.filterIndexed { index, token -> isQuote(token) || !inside[index] }
    }

    private val lineStarts: List<Int> = listOf(0) + text.indices.filter { text[it] == '\n' }.map { it + 1 }

    val identifiers: Set<String> = significant.filter { it.type == TokenType.Identifier }.map { it.value.toString() }.toSet()

    val literals: List<SourceLiteral> = significant.indices.mapNotNull(::literalAt)

    /** Every number written as code, in order. */
    val numbers: List<SourceNumber> = significant.filter { it.type in NUMBERS }
        .map { SourceNumber(it.position.index, it.endExclusive.index, it.type, it.value as Number) }

    /**
     * The text with each number written as code replaced by its kind. Scripts of one shape differ only in the values
     * of their numbers, so they parse and type-check alike.
     */
    val shape: String by lazy {
        buildString {
            val end = numbers.fold(0) { from, number ->
                append(text, from, number.start).append(NUMBER_MARK).append(number.kind.ordinal)
                number.end
            }
            append(text, end, text.length)
        }
    }

    /**
     * Where offset [index] of this text is in [other], a text of the same [shape]: after the same number of numbers,
     * moved by how much longer or shorter they are written there.
     */
    fun offsetIn(other: ScriptSource, index: Int): Int {
        val before = numbers.binarySearch { it.start.compareTo(index) }.let { if (it >= 0) it else -it - 2 }
        if (before < 0) return index
        val (here, there) = numbers[before] to other.numbers[before]
        return when {
            index < here.end -> there.start + (index - here.start).coerceAtMost(there.end - there.start)
            else -> index - here.end + there.end
        }
    }

    /** The values [other], a text of the same [shape], writes for this text's numbers, by where this text writes them. */
    fun numbersIn(other: ScriptSource): Map<Int, Number> =
        if (other.text == text) emptyMap() else numbers.zip(other.numbers).associate { (here, there) -> here.start to there.value }

    val declarations: List<SourceDeclaration> = significant.indices.mapNotNull(::declarationAt)

    /** Every literal as a control: one a parameter is declared as alone is named after it; others by declaration and order. */
    val controls: List<Control> = literals.groupBy { literal -> declarations.firstOrNull { literal.span.start in it.span.range } }
        .flatMap { (declaration, inside) ->
            inside.mapIndexed { index, literal ->
                val id = when {
                    declaration == null -> "#${literals.indexOf(literal)}"
                    declaration.declarer == Declarer.PARAM && inside.size == 1 -> declaration.name
                    else -> "${declaration.name}#$index"
                }
                Control(ControlId(id), declaration?.name ?: "line ${lineOf(literal.span.start)}", literal.value, literal.span)
            }
        }
        .sortedBy { it.span.start }

    private val controlsByNumber: Map<Int, Control> = literals.associate { literal ->
        literal.numberStart to controls.first { it.span == literal.span }
    }

    /** The control of the literal whose digits start at [index]: where the interpreter says a number was written. */
    fun controlAt(index: Int): Control? = controlsByNumber[index]

    /** The call that declares [name] with [declarer]. */
    fun declaration(declarer: Declarer, name: String): SourceDeclaration? =
        declarations.firstOrNull { it.declarer == declarer && it.name == name }

    /** The span of the token that starts at [index], or of the one character there. */
    fun spanAt(index: Int): Span = significant.firstOrNull { it.position.index == index }?.let { Span(index, it.endExclusive.index) }
        ?: Span(index.coerceIn(0, text.length), (index + 1).coerceIn(0, text.length))

    /** The offset of [line] (from 1) and [column] (from 1) in the text. */
    fun indexOf(line: Int, column: Int): Int = (lineStarts.getOrElse(line - 1) { text.length } + column - 1).coerceIn(0, text.length)

    private fun lineOf(index: Int): Int = lineStarts.indexOfLast { it <= index } + 1

    private fun literalAt(at: Int): SourceLiteral? {
        val token = significant[at]
        if (token.type !in NUMBERS) return null
        val written = text.substring(token.position.index, token.endExclusive.index).removeSuffix("L")
        val number = Decimal.of(written) ?: return null
        val unit = UNITS_BY_KOTLIN_NAME[significant.getOrNull(at + 2)?.value?.toString()]?.takeIf { isSymbol(at + 1, ".") }
        val end = if (unit != null) significant[at + 2].endExclusive.index else token.endExclusive.index
        val negative = isSymbol(at - 1, "-") && significant.getOrNull(at - 2).let { it == null || !endsOperand(it) }
        val start = if (negative) significant[at - 1].position.index else token.position.index
        return SourceLiteral(ControlValue(number, unit, negative), token.position.index, Span(start, end))
    }

    /**
     * A declaration starting at token [at]: a property delegated to a declarer, `val name by param(...)`, or a
     * declarer given the name written out, `param("name", ...)` or `body("name", ...)`.
     */
    private fun declarationAt(at: Int): SourceDeclaration? {
        val delegated = isWord(at, "val") && significant.getOrNull(at + 1)?.type == TokenType.Identifier && isWord(at + 2, "by")
        val call = if (delegated) at + 3 else at
        val declarer = Declarer.entries.firstOrNull { isWord(call, it.written) }?.takeIf { isSymbol(call + 1, "(") } ?: return null
        val name = if (delegated) significant[at + 1].value.toString() else quotedAt(call + 2) ?: return null
        return closingParenthesis(call + 1)?.let { end ->
            SourceDeclaration(declarer, name, Span(significant[at].position.index, significant[end].endExclusive.index))
        }
    }

    private fun isWord(at: Int, word: String) = significant.getOrNull(at)?.takeIf { it.type == TokenType.Identifier }?.value == word

    /** The text between a quote at token [at] and one right after it. */
    private fun quotedAt(at: Int): String? = listOfNotNull(significant.getOrNull(at), significant.getOrNull(at + 1)).filter(::isQuote)
        .takeIf { it.size == 2 }?.let { (open, close) -> text.substring(open.endExclusive.index, close.position.index) }

    private fun closingParenthesis(open: Int): Int? = (open until significant.size).asSequence()
        .runningFold(open to 0) { (_, depth), index ->
            index to depth + when {
                isSymbol(index, "(") -> 1
                isSymbol(index, ")") -> -1
                else -> 0
            }
        }
        .drop(1)
        .firstOrNull { (_, depth) -> depth == 0 }
        ?.first

    private fun isSymbol(at: Int, symbol: String) = significant.getOrNull(at)?.let { it.type in SYMBOLS && it.value == symbol } == true

    private fun isQuote(token: Token) = token.type == TokenType.Symbol && token.value in QUOTES

    /** Whether a minus after [token] subtracts rather than negates: the token ends an operand. */
    private fun endsOperand(token: Token) = token.type in OPERAND_ENDS || token.value in CLOSING_SYMBOLS

    companion object {
        private val NUMBERS = setOf(TokenType.Integer, TokenType.Long, TokenType.Double)
        private val SYMBOLS = setOf(TokenType.Symbol, TokenType.Operator)
        private val OPERAND_ENDS = NUMBERS + setOf(TokenType.Identifier, TokenType.Char, TokenType.StringLiteral)
        private val QUOTES = setOf("\"", "\"\"\"")
        private val CLOSING_SYMBOLS = setOf(")", "]") + QUOTES

        /** Stands for a number in a [shape]; the lexer refuses it in a script, so no script text contains it. */
        private const val NUMBER_MARK = '\u0000'

        /** The source read by the interpreter's lexer, or the diagnostic for where the lexer stopped. */
        fun read(text: String): Checked<ScriptSource> = try {
            Checked.Accepted(ScriptSource(text, Lexer(FILE_NAME, text).readAllTokens()))
        } catch (failure: ParseException) {
            val at = failure.position?.index ?: 0
            Checked.Rejected(
                listOf(Diagnostic(failure.message.orEmpty(), Span(at.coerceAtMost(text.length), (at + 1).coerceAtMost(text.length)))),
            )
        }
    }
}

/** The name scripts carry in positions and diagnostics. */
internal const val FILE_NAME = "script"

private val Span.range: IntRange get() = start until end
