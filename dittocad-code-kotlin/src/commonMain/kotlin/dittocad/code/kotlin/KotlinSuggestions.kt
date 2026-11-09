package dittocad.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.model.CustomFunctionDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.FunctionModifier
import com.sunnychung.lib.multiplatform.kotlite.model.GlobalProperty
import dittocad.code.Span
import dittocad.code.Suggestion
import dittocad.code.SuggestionKind
import dittocad.code.Suggestions
import dittocad.code.units.Quantity

/**
 * What the library gives every script, as suggestions: its functions, one for each number of arguments they take;
 * those called on a value; its constants; and the units a number takes. Made once from the library's own definitions,
 * so it lists what a script can call and nothing else.
 */
internal class Catalogue(functions: List<CustomFunctionDefinition>, constants: List<GlobalProperty>) {
    private val callable = functions.filter { FunctionModifier.operator !in it.modifiers }

    val globals: List<Suggestion> = suggestionsOf(callable.filter { it.receiverType == null }, SuggestionKind.FUNCTION)

    val members: List<Suggestion> = suggestionsOf(callable.filter { it.receiverType != null }, SuggestionKind.MEMBER)

    val constants: List<Suggestion> = constants.map {
        Suggestion(it.declaredName, it.declaredName, "${it.declaredName}: ${it.type}", SuggestionKind.CONSTANT)
    }

    val units: List<Suggestion> = UNITS_BY_KOTLIN_NAME.map { (name, unit) ->
        Suggestion(name, name, ScriptType.of(unit.dimension)?.written ?: unit.dimension.toString(), SuggestionKind.UNIT)
    }

    private fun suggestionsOf(definitions: List<CustomFunctionDefinition>, kind: SuggestionKind): List<Suggestion> =
        definitions.groupBy { Triple(it.receiverType, it.functionName, it.parameterTypes.size) }.values
            .map { overloads ->
                val first = overloads.first()
                val parameters = first.parameterTypes.indices.joinToString(", ") { index ->
                    val parameter = first.parameterTypes[index]
                    val types = overloads.map { it.parameterTypes[index].type }.distinct().joinToString(" | ")
                    (if ("vararg" in parameter.modifiers) "vararg " else "") + "${parameter.name}: $types"
                }
                val returns = overloads.map { it.returnType }.distinct().joinToString(" | ")
                val receiver = first.receiverType?.let { "$it." }.orEmpty()
                Suggestion(first.functionName, "${first.functionName}(", "$receiver${first.functionName}($parameters): $returns", kind)
            }
            .sortedBy { it.label }
}

/** A name a script declares, readable within [scope] from [from] on, written at [at]. */
private class Declared(val name: String, val kind: SuggestionKind, val signature: String, val scope: Span, val from: Int, val at: Span) {
    val insert: String get() = if (kind == SuggestionKind.FUNCTION) "$name(" else name
}

/**
 * The suggestions at a caret in a Kotlin script, from its source alone: the names declared in the braces round the caret
 * before it (functions anywhere in them), inner ones first, then the model's parameters, then [catalogue]'s.
 */
internal class KotlinSuggestions(private val catalogue: Catalogue) {
    fun at(source: String, caret: Int, parameters: Map<String, Quantity>): Suggestions {
        val at = caret.coerceIn(0, source.length)
        var start = at
        while (start > 0 && (source[start - 1].isLetterOrDigit() || source[start - 1] == '_')) start--
        val replacing = Span(start, at)
        val pieces = KotlinReader(source).pieces()
        if (pieces.any { it.holds(at) }) return Suggestions(replacing, emptyList())
        val code = pieces.filter { it.lexeme != Lexeme.COMMENT }
        val dot = code.lastOrNull { it.end <= start }?.takeIf { it.text == "." }
        val all = if (dot != null) {
            val receiver = code.lastOrNull { it.end <= dot.start }
            if (receiver?.lexeme == Lexeme.NUMBER) catalogue.units else catalogue.members + catalogue.units
        } else {
            inScope(code, source, at, parameters) + catalogue.globals + catalogue.constants
        }
        val typed = source.substring(start, at)
        val matching = all.filter { it.label.startsWith(typed, ignoreCase = true) }
        // Those written as typed first, case and all; otherwise in the order above.
        return Suggestions(replacing, matching.sortedBy { if (it.label.startsWith(typed)) 0 else 1 })
    }

    /** Whether [caret] is inside this string or comment, so nothing is suggested there. */
    private fun Piece.holds(caret: Int): Boolean = when (lexeme) {
        Lexeme.COMMENT -> caret > start && (caret < end || !text.startsWith("/*") || !text.endsWith("*/"))
        Lexeme.STRING -> caret > start && (caret < end || !closed())
        else -> false
    }

    private fun Piece.closed(): Boolean = text.length >= 2 && text.last() == text.first()

    /** The script's names readable at [caret], the innermost first, then the model's [parameters] it does not shadow. */
    private fun inScope(code: List<Piece>, source: String, caret: Int, parameters: Map<String, Quantity>): List<Suggestion> {
        val declared = Declarations(code, source).all()
            .filter { it.scope.start <= caret && caret <= it.scope.end && caret >= it.from && caret !in it.at.start..it.at.end }
            .sortedWith(compareByDescending<Declared> { it.scope.start }.thenBy { it.kind == SuggestionKind.FUNCTION }.thenBy { it.name })
            .distinctBy { it.name }
        val model = parameters.filterKeys { name -> declared.none { it.name == name } }.map { (name, value) ->
            Suggestion(name, name, "${ScriptType.of(value.dimension)?.written ?: "Double"} = $value", SuggestionKind.PARAMETER)
        }.sortedBy { it.label }
        val (functions, values) = declared.partition { it.kind == SuggestionKind.FUNCTION }
        return (values + functions).map { Suggestion(it.name, it.insert, it.signature, it.kind) }.let { own ->
            own.filter { it.kind != SuggestionKind.FUNCTION } + model + own.filter { it.kind == SuggestionKind.FUNCTION }
        }
    }
}

/**
 * The names a script declares, found from its pieces without running it: `val`s and `var`s, destructured ones too,
 * functions and their parameters, loop variables and lambdas' parameters, each with the braces it can be read in.
 */
private class Declarations(private val code: List<Piece>, private val source: String) {
    private val whole = Span(0, source.length)

    // Each opening brace's index with the span to its closing brace, or to the end where it is left open.
    private val blocks = HashMap<Int, Span>()

    // The braces round each piece, by the piece's index.
    private val around = arrayOfNulls<Span>(code.size)

    init {
        val open = ArrayDeque<Int>()
        code.forEachIndexed { index, piece ->
            when (piece.text) {
                "{" -> {
                    open.addLast(index)
                    blocks[index] = Span(piece.start, source.length)
                }
                "}" -> open.removeLastOrNull()?.let { blocks[it] = Span(code[it].start, piece.end) }
            }
        }
        // Each piece's braces, now that every block's end is known.
        open.clear()
        code.forEachIndexed { index, piece ->
            around[index] = open.lastOrNull()?.let { blocks[it] } ?: whole
            when (piece.text) {
                "{" -> open.addLast(index)
                "}" -> open.removeLastOrNull()
            }
        }
    }

    fun all(): List<Declared> = code.indices.flatMap { index ->
        when (code[index].text) {
            "val", "var" -> values(index)
            "fun" -> function(index)
            "for" -> loop(index)
            "{" -> lambda(index)
            else -> emptyList()
        }
    }

    private fun word(index: Int): Piece? = code.getOrNull(index)?.takeIf { it.lexeme == Lexeme.WORD && it.text !in KEYWORDS }

    private fun text(index: Int): String? = code.getOrNull(index)?.text

    private fun lineEnd(from: Int): Int = source.indexOf('\n', from).let { if (it < 0) source.length else it }

    /** The text of [index]'s line from it on, as a signature: at most a short line. */
    private fun lineFrom(index: Int): String {
        val line = source.substring(code[index].start, lineEnd(code[index].start)).trim()
        return if (line.length > SIGNATURE) line.take(SIGNATURE - 1) + "…" else line
    }

    private fun declared(piece: Piece, kind: SuggestionKind, signature: String, scope: Span, from: Int) =
        Declared(piece.text, kind, signature, scope, from, Span(piece.start, piece.end))

    private fun values(index: Int): List<Declared> {
        val scope = around[index] ?: whole
        val name = word(index + 1)
        return when {
            name != null -> {
                val delegated = text(index + 2) == "by" && Declarer.entries.any { it.isParameter && it.written == text(index + 3) }
                val kind = if (delegated) SuggestionKind.PARAMETER else SuggestionKind.VALUE
                listOf(declared(name, kind, lineFrom(index), scope, name.end))
            }
            text(index + 1) == "(" -> {
                val close = closing(index + 1)
                destructured(index + 2, close).map { declared(it, SuggestionKind.VALUE, lineFrom(index), scope, code[close].end) }
            }
            else -> emptyList()
        }
    }

    /** The names in a destructuring from [from] to [until], leaving out `_` and types. */
    private fun destructured(from: Int, until: Int): List<Piece> = (from until until).mapNotNull { at ->
        word(at)?.takeIf { it.text != "_" && text(at - 1) != ":" }
    }

    /** The index of the bracket closing the one at [open], or the last piece's where it is left open. */
    private fun closing(open: Int): Int {
        val opening = code[open].text
        val closing = if (opening == "(") ")" else "}"
        var depth = 0
        return (open until code.size).firstOrNull { at ->
            if (code[at].text == opening) depth++
            code[at].text == closing && --depth == 0
        } ?: code.lastIndex
    }

    private fun function(index: Int): List<Declared> {
        val open = (index + 1 until minOf(code.size, index + FUNCTION_HEAD)).firstOrNull { code[it].text == "(" }
        val name = open?.let { word(it - 1) } ?: return emptyList()
        val close = closing(open)
        val returns = if (text(close + 1) == ":") text(close + 2)?.let { ": $it" }.orEmpty() else ""
        val signature = source.substring(code[index].start, code[close].end) + returns
        val scope = around[index] ?: whole
        val body = bodyAfter(close)
        val parameters = (open + 1 until close).mapNotNull { at ->
            word(at)?.takeIf { text(at + 1) == ":" && text(at - 1) in setOf("(", ",") }?.let { parameter ->
                declared(parameter, SuggestionKind.VALUE, "${parameter.text}: ${text(at + 2).orEmpty()}", body, code[close].end)
            }
        }
        return listOf(declared(name, SuggestionKind.FUNCTION, signature, scope, scope.start)) + parameters
    }

    /** Where a function's parameters can be read: its block, or its expression body to where the expression ends. */
    private fun bodyAfter(close: Int): Span {
        val next = (close + 1 until code.size).firstOrNull { text(it) == "{" || text(it) == "=" }
        return when (next) {
            null -> Span(code[close].end, code[close].end)
            else -> blocks[next] ?: Span(code[next].end, code[expressionEnd(next + 1)].end)
        }
    }

    /**
     * The last piece of the expression from [from]: it runs on over line breaks inside brackets, after an operator or a
     * comma, and before a line that starts with a dot or an operator, as Kotlin reads it.
     */
    private fun expressionEnd(from: Int): Int {
        var depth = 0
        val end = (from until code.lastIndex).firstOrNull { at ->
            depth += when (code[at].text) {
                "(", "[", "{" -> 1
                ")", "]", "}" -> -1
                else -> 0
            }
            depth < 0 || (depth == 0 && endsLine(at))
        } ?: return code.lastIndex
        // A closing bracket the expression did not open closes what it is in: the expression ended before it.
        return if (depth < 0) end - 1 else end
    }

    /** Whether the line breaks after the piece at [at] and the expression stops there. */
    private fun endsLine(at: Int): Boolean {
        val (piece, next) = code[at] to code[at + 1]
        val continues = (piece.lexeme == Lexeme.SYMBOL && piece.text !in CLOSING) ||
            (next.lexeme == Lexeme.SYMBOL && next.text.first() in CONTINUING)
        return '\n' in source.substring(piece.end, next.start) && !continues
    }

    private fun loop(index: Int): List<Declared> {
        if (text(index + 1) != "(") return emptyList()
        val close = closing(index + 1)
        val names = if (text(index + 2) == "(") destructured(index + 3, closing(index + 2)) else listOfNotNull(word(index + 2))
        val body = blocks[close + 1] ?: Span(code[close].end, lineEnd(code[close].end))
        return names.map { declared(it, SuggestionKind.VALUE, lineFrom(index), body, code[close].end) }
    }

    /** A lambda's parameters, `{ a, (b, c) -> ... }`, readable in its braces after the arrow. */
    private fun lambda(index: Int): List<Declared> {
        val names = mutableListOf<Piece>()
        var at = index + 1
        while (at < code.size && text(at) != "->") {
            at = when {
                text(at) == "," -> at + 1
                text(at) == "(" -> closing(at).also { names += destructured(at + 1, it) } + 1
                word(at) != null -> {
                    if (text(at) != "_") names += code[at]
                    // A type after a colon belongs to the name before it.
                    at + if (text(at + 1) == ":") TYPED_NAME else 1
                }
                // Not a lambda's parameters.
                else -> code.size
            }
        }
        val arrow = code.getOrNull(at)
        val block = blocks[index]
        return if (arrow == null || block == null) {
            emptyList()
        } else {
            names.map { declared(it, SuggestionKind.VALUE, lineFrom(index).removePrefix("{").trim(), block, arrow.end) }
        }
    }

    private companion object {
        const val SIGNATURE = 60

        // How far after `fun` its parameters' bracket can be: type parameters, a receiver type and a name.
        const val FUNCTION_HEAD = 16

        // The pieces of a lambda's parameter with its type: its name, a colon and the type.
        const val TYPED_NAME = 3

        val CLOSING = setOf(")", "]", "}")
        const val CONTINUING = ".?:+-*/%&|="
    }
}
