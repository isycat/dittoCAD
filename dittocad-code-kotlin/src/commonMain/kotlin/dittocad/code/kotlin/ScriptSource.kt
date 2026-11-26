package dittocad.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.error.ParseException
import com.sunnychung.lib.multiplatform.kotlite.lexer.Lexer
import com.sunnychung.lib.multiplatform.kotlite.model.Token
import com.sunnychung.lib.multiplatform.kotlite.model.TokenType
import dittocad.code.Checked
import dittocad.code.Control
import dittocad.code.ControlId
import dittocad.code.ControlOrigin
import dittocad.code.ControlType
import dittocad.code.ControlValue
import dittocad.code.Decimal
import dittocad.code.Diagnostic
import dittocad.code.ParameterRole
import dittocad.code.Span
import dittocad.code.units.Unit

/** The name a script writes a unit with, after a number: `20.mm`, `1.inch` (`in` is a Kotlin keyword), `30.deg`. */
internal val Unit.kotlinName: String get() = if (this == Unit.INCH) "inch" else symbol

internal val UNITS_BY_KOTLIN_NAME: Map<String, Unit> = Unit.entries.associateBy { it.kotlinName }

/** The functions that declare what a script adds to the model, each with the name it declares first. */
internal enum class Declarer(val written: String, val role: ParameterRole? = null) {
    PARAM("param"),
    X_PARAM("xParam", ParameterRole.X),
    Y_PARAM("yParam", ParameterRole.Y),
    Z_PARAM("zParam", ParameterRole.Z),
    WIDTH_PARAM("widthParam", ParameterRole.WIDTH),
    HEIGHT_PARAM("heightParam", ParameterRole.HEIGHT),
    VOLUME("volume"),
    FACE("face"),
    SKETCH("sketch"),
    ;

    /** Whether the declarer declares a parameter, of a role or none. */
    val isParameter: Boolean get() = this != VOLUME && this != FACE && this != SKETCH
}

/**
 * A number literal of a script: where it is written and exactly what it says, with the unit written after it, and the
 * type it has: a measure by its unit, else a whole or a decimal number as the lexer reads it.
 */
internal data class SourceLiteral(val value: ControlValue.Number, val numberStart: Int, val span: Span, val type: ControlType)

/** A top-level `val` whose whole value is one literal: its [name], and the type it is written with, if any. */
internal data class SourceValue(val name: String, val written: String?)

/** A top-level `val` whose whole value is a choice's entry, `true` or `Style.ROUND`: its [entry] and [type], at [span]. */
internal data class SourceChoice(val name: String, val entry: String, val type: ControlType, val span: Span)

/** A number as the lexer reads it: where its digits are written, the kind of number, and its value. */
internal data class SourceNumber(val start: Int, val end: Int, val kind: TokenType, val value: Number)

/** A call that declares a parameter or a volume, with the name it declares and the extent of the call. */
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

    /** The enums the script declares, each with its entries in the order it declares them. */
    private val enums: Map<String, List<String>> = significant.indices.mapNotNull(::enumAt).toMap()

    // The top-level `val`s whose whole value is one literal, by where the literal starts, `val gap = 2.mm`, and those
    // whose whole value is a choice's entry.
    private val values: Map<Int, SourceValue>
    private val choices: List<SourceChoice>

    init {
        val (numbers, entries) = topLevelValues()
        values = numbers
        choices = entries
    }

    /**
     * Every literal as a control, marked with how the script offers it: one a parameter is declared as alone is named
     * after the parameter, a top-level value's after the value, others by declaration and order; and each top-level
     * value that is a choice's entry, named after the value. Each has the type its value is written with, or else its
     * literal's.
     */
    val controls: List<Control> = literals.groupBy { literal -> declarations.firstOrNull { literal.span.start in it.span.range } }
        .flatMap { (declaration, inside) ->
            inside.mapIndexed { index, literal ->
                val value = values[literal.span.start]?.takeIf { declaration == null }
                val id = when {
                    value != null -> value.name
                    declaration == null -> "#${literals.indexOf(literal)}"
                    declaration.declarer.isParameter && inside.size == 1 -> declaration.name
                    else -> "${declaration.name}#$index"
                }
                val origin = when {
                    declaration?.declarer?.isParameter == true -> ControlOrigin.PARAMETER
                    value != null -> ControlOrigin.VALUE
                    else -> ControlOrigin.LITERAL
                }
                val label = declaration?.name ?: value?.name ?: "line ${lineOf(literal.span.start)}"
                val type = value?.written?.let(::numberTypeNamed) ?: literal.type
                Control(ControlId(id), label, literal.value, literal.span, origin, type)
            }
        }
        .plus(choices.map { Control(ControlId(it.name), it.name, ControlValue.Entry(it.entry), it.span, ControlOrigin.VALUE, it.type) })
        .sortedBy { it.span.start }

    /** The controls by id, found once a script read; the first of an id. */
    val controlsById: Map<ControlId, Control> by lazy { controls.asReversed().associateBy { it.id } }

    private val controlsByNumber: Map<Int, Control> = literals.associate { literal ->
        literal.numberStart to controls.first { it.span == literal.span }
    }

    /** The control of the literal whose digits start at [index]: where the interpreter says a number was written. */
    fun controlAt(index: Int): Control? = controlsByNumber[index]

    /** The call that declares [name] with [declarer]. */
    fun declaration(declarer: Declarer, name: String): SourceDeclaration? =
        declarations.firstOrNull { it.declarer == declarer && it.name == name }

    /** The call that declares the parameter [name], of whichever role. */
    fun parameterDeclaration(name: String): SourceDeclaration? = declarations.firstOrNull { it.declarer.isParameter && it.name == name }

    /**
     * The span of the token that starts at [index], or of the one character there; at the end of the script, where
     * something is missing, its last token's, so the place shows.
     */
    fun spanAt(index: Int): Span = significant.firstOrNull { it.position.index == index && it.type != TokenType.EOF }
        ?.let { Span(index, it.endExclusive.index) }
        ?: significant.lastOrNull { it.type != TokenType.EOF }
            ?.takeIf { index >= text.trimEnd().length }
            ?.let { Span(it.position.index, it.endExclusive.index) }
        ?: Span(index.coerceIn(0, text.length), (index + 1).coerceIn(0, text.length))

    /** The offset of [line] (from 1) and [column] (from 1) in the text. */
    fun indexOf(line: Int, column: Int): Int = (lineStarts.getOrElse(line - 1) { text.length } + column - 1).coerceIn(0, text.length)

    private fun lineOf(index: Int): Int = lineStarts.indexOfLast { it <= index } + 1

    private fun literalAt(at: Int): SourceLiteral? {
        val token = significant[at]
        if (token.type !in NUMBERS) return null
        // `1_000L` writes the decimal 1000: underscores only group its digits.
        val written = text.substring(token.position.index, token.endExclusive.index).removeSuffix("L").replace("_", "")
        val number = Decimal.of(written) ?: return null
        val unit = UNITS_BY_KOTLIN_NAME[significant.getOrNull(at + 2)?.value?.toString()]?.takeIf { isSymbol(at + 1, ".") }
        val end = if (unit != null) significant[at + 2].endExclusive.index else token.endExclusive.index
        val negative = isSymbol(at - 1, "-") && significant.getOrNull(at - 2).let { it == null || !endsOperand(it) }
        val start = if (negative) significant[at - 1].position.index else token.position.index
        val value = ControlValue(number, unit, negative)
        val type = when {
            unit != null -> ControlType.Measure(unit.dimension)
            token.type == TokenType.Double -> ControlType.DecimalNumber
            else -> ControlType.Whole
        }
        return SourceLiteral(value, token.position.index, Span(start, end), type)
    }

    /**
     * `val name = <value>` or `val name: Type = <value>` outside every brace, the value alone on its line: a literal,
     * by where it starts, or a choice's entry, `true`, `false` or one of an enum's the script declares. Names declared
     * twice are left out, so a value's control is named after it alone.
     */
    private fun topLevelValues(): Pair<Map<Int, SourceValue>, List<SourceChoice>> {
        val depths = significant.runningFold(0) { depth, token ->
            depth + when {
                token.type == TokenType.Symbol && token.value == "{" -> 1
                token.type == TokenType.Symbol && token.value == "}" -> -1
                else -> 0
            }
        }
        val found = significant.indices.mapNotNull { at -> if (depths[at] == 0) topLevelValueAt(at) else null }
        val repeated = found.groupBy { it.name }.filterValues { it.size > 1 }.keys
        val kept = found.filter { it.name !in repeated }
        val numbers = kept.mapNotNull { found -> found.literal?.let { it.span.start to SourceValue(found.name, found.written) } }.toMap()
        return numbers to kept.mapNotNull { it.choice }
    }

    /** What a top-level value at token [at] is: one literal, or one choice's entry. */
    private class TopLevel(val name: String, val written: String?, val literal: SourceLiteral?, val choice: SourceChoice?)

    private fun topLevelValueAt(at: Int): TopLevel? {
        val name = significant.getOrNull(at + 1)?.takeIf { isWord(at, "val") && it.type == TokenType.Identifier } ?: return null
        val (value, written) = valueAfter(at) ?: return null
        val literal = literals.firstOrNull { it.span.start == significant[value].position.index }
        val choice = if (literal == null) choiceAt(value, name.value.toString(), written) else null
        val end = literal?.span?.end ?: choice?.span?.end
        return if (end != null && aloneUpTo(end)) TopLevel(name.value.toString(), written, literal, choice) else null
    }

    /** Where the value of a `val` at token [at] starts, after `=`, with the type written before it, if any. */
    private fun valueAfter(at: Int): Pair<Int, String?>? {
        val typed = isSymbol(at + 2, ":") && significant.getOrNull(at + 3)?.type == TokenType.Identifier && isSymbol(at + 4, "=")
        val equals = if (typed) at + 4 else (at + 2).takeIf { isSymbol(it, "=") }
        val written = if (typed) significant[at + 3].value.toString() else null
        return equals?.plus(1)?.takeIf { it < significant.size }?.let { it to written }
    }

    /** Whether nothing follows [end] on its line but a semicolon. */
    private fun aloneUpTo(end: Int): Boolean {
        val next = significant.firstOrNull { it.position.index >= end }
        return next == null || next.position.lineNum > lineOf(end - 1) || next.value == ";"
    }

    /** A choice's entry written at token [at]: `true` or `false`, or `Enum.ENTRY` of an enum the script declares. */
    private fun choiceAt(at: Int, name: String, written: String?): SourceChoice? {
        val first = significant.getOrNull(at)?.takeIf { it.type == TokenType.Identifier } ?: return null
        val word = first.value.toString()
        val truth = (word == "true" || word == "false") && (written == null || written == "Boolean")
        val entries = enums[word]?.takeIf { (written == null || written == word) && isSymbol(at + 1, ".") }
        val entry = entries?.let { significant.getOrNull(at + 2)?.value?.toString()?.takeIf { it in entries } }
        return when {
            truth -> SourceChoice(name, word, ControlType.Truth, Span(first.position.index, first.endExclusive.index))
            entries != null && entry != null -> SourceChoice(
                name,
                entry,
                ControlType.Choice(word, entries),
                Span(first.position.index, significant[at + 2].endExclusive.index),
            )
            else -> null
        }
    }

    /** An enum declared at token [at], `enum class Style { ROUND, SQUARE }`: its name and its entries in order. */
    private fun enumAt(at: Int): Pair<String, List<String>>? {
        val name = significant.getOrNull(at + 2)?.takeIf {
            isWord(at, "enum") && isWord(at + 1, "class") && it.type == TokenType.Identifier
        }
        val open = name?.let { (at + 3 until significant.size).firstOrNull { index -> isSymbol(index, "{") } } ?: return null
        val entries = mutableListOf<String>()
        var index: Int? = open + 1
        while (index != null && significant.getOrNull(index)?.type == TokenType.Identifier) {
            entries += significant[index].value.toString()
            index = afterEntry(index + 1)
        }
        return name.value.toString() to entries
    }

    /** Where the next entry of an enum starts, after one whose name ends before token [at]; null after the last. */
    private fun afterEntry(at: Int): Int? {
        // An entry's arguments and body are its own.
        val arguments = if (isSymbol(at, "(")) closing(at, "(", ")")?.plus(1) else at
        val body = arguments?.let { if (isSymbol(it, "{")) closing(it, "{", "}")?.plus(1) else it }
        return body?.takeIf { isSymbol(it, ",") }?.plus(1)
    }

    /**
     * A declaration starting at token [at]: a property delegated to a declarer, `val name by param(...)`, or a
     * declarer given the name written out, `param("name", ...)` or `volume("name", ...)`.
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

    private fun closingParenthesis(open: Int): Int? = closing(open, "(", ")")

    /** The token that closes the bracket [opening] at token [open] with [closing], or null where it is left open. */
    private fun closing(open: Int, opening: String, closing: String): Int? = (open until significant.size).asSequence()
        .runningFold(open to 0) { (_, depth), index ->
            index to depth + when {
                isSymbol(index, opening) -> 1
                isSymbol(index, closing) -> -1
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

        /** The control type a number's `val` is written with, or null for a type that is not a number's. */
        fun numberTypeNamed(written: String): ControlType? = when (written) {
            "Int", "Long", "Short", "Byte" -> ControlType.Whole
            "Double", "Float" -> ControlType.DecimalNumber
            else -> ScriptType.measures.firstOrNull { it.written == written }?.dimension?.let(ControlType::Measure)
        }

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
