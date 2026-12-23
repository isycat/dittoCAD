package dittocad.code.kotlin

import com.sunnychung.lib.multiplatform.kotlite.model.CustomFunctionDefinition
import com.sunnychung.lib.multiplatform.kotlite.model.FunctionModifier
import com.sunnychung.lib.multiplatform.kotlite.model.GlobalProperty
import dittocad.code.Declaration
import dittocad.code.Span
import dittocad.code.Suggestion
import dittocad.code.SuggestionKind
import dittocad.code.Suggestions
import dittocad.code.units.Quantity
import dittocad.numbers.Notation

/**
 * What the library gives every script, as suggestions: its functions, one for each number of arguments they take;
 * those called on a value; its constants; and the units a number takes. Made once from the library's own definitions,
 * so it lists what a script can call and nothing else.
 */
internal class Catalogue(private val functions: List<CustomFunctionDefinition>, private val properties: List<GlobalProperty>) {
    private val callable = functions.filter { FunctionModifier.operator !in it.modifiers }

    val globals: List<Suggestion> = suggestionsOf(callable.filter { it.receiverType == null }, SuggestionKind.FUNCTION).map { it.second }

    // Each member's suggestion with the type of the value it is called on.
    private val receiving = suggestionsOf(callable.filter { it.receiverType != null }, SuggestionKind.MEMBER)

    val members: List<Suggestion> = receiving.map { it.second }

    val constants: List<Suggestion> = properties.map {
        Suggestion(it.declaredName, it.declaredName, "${it.declaredName}: ${it.type}", SuggestionKind.CONSTANT)
    }

    val units: List<Suggestion> = UNITS_BY_KOTLIN_NAME.map { (name, unit) ->
        Suggestion(name, name, ScriptType.of(unit.dimension)?.written ?: unit.dimension.toString(), SuggestionKind.UNIT)
    }

    /** The members a value of one of [types] has. */
    fun membersOf(types: Set<String>): List<Suggestion> = receiving.filter { it.first in types }.map { it.second }

    /**
     * What calling [name] with [arguments] may return, on a value of one of [receivers], or as a function where that is
     * null: the overloads whose parameters take the arguments' types, where those are known, or else all of that name.
     * Null where the library has nothing of that name to call.
     */
    fun returnsOf(receivers: Set<String>?, name: String, arguments: List<Set<String>?>): Set<String>? {
        val called = functions.filter { definition ->
            definition.functionName == name && takes(definition, arguments.size) &&
                if (receivers == null) definition.receiverType == null else definition.receiverType in receivers
        }
        val fitting = called.filter { definition ->
            arguments.withIndex().all { (index, types) -> types == null || parameterType(definition, index) in types }
        }
        return fitting.ifEmpty { called }.map { it.returnType }.toSet().ifEmpty { null }
    }

    /** What [name] read on a value of one of [receivers] is: a unit on a number, the measure it makes. */
    fun propertyOf(receivers: Set<String>, name: String): Set<String>? = UNITS_BY_KOTLIN_NAME[name]
        ?.takeIf { receivers.any { it in NUMBER_TYPES } }
        ?.let { unit -> ScriptType.of(unit.dimension)?.let { setOf(it.written) } }

    /** The type of the library's property [name], as `PI`'s. */
    fun propertyType(name: String): String? = properties.firstOrNull { it.declaredName == name }?.type

    private fun takes(definition: CustomFunctionDefinition, count: Int): Boolean {
        val parameters = definition.parameterTypes
        val vararg = parameters.lastOrNull()?.let { "vararg" in it.modifiers } == true
        return if (vararg) count >= parameters.size - 1 else count == parameters.size
    }

    // A vararg's type stands for every argument from it on.
    private fun parameterType(definition: CustomFunctionDefinition, index: Int): String =
        definition.parameterTypes.let { it.getOrNull(index) ?: it.last() }.type

    /** One suggestion for each name and number of arguments, with the type of the value it is called on, if any. */
    private fun suggestionsOf(definitions: List<CustomFunctionDefinition>, kind: SuggestionKind): List<Pair<String?, Suggestion>> =
        definitions.groupBy { Triple(it.receiverType, it.functionName, it.parameterTypes.size) }.values
            .map { overloads ->
                val first = overloads.first()
                // Overloads of one arity share a suggestion: each place lists what each takes there, `vararg tools: Solid | plane: Plane`.
                val parameters = first.parameterTypes.indices.joinToString(", ") { index ->
                    overloads.map { it.parameterTypes[index] }
                        .map { parameter ->
                            (if ("vararg" in parameter.modifiers) "vararg " else "") +
                                "${parameter.name}: ${parameter.type}"
                        }
                        .distinct()
                        .joinToString(" | ")
                }
                val returns = overloads.map { it.returnType }.distinct().joinToString(" | ")
                val receiver = first.receiverType?.let { "$it." }.orEmpty()
                first.receiverType to
                    Suggestion(first.functionName, "${first.functionName}(", "$receiver${first.functionName}($parameters): $returns", kind)
            }
            .sortedBy { it.second.label }
}

/**
 * A name a script declares, readable within [scope] from [from] on, written at [at]: with the [type] it is written
 * with (a function's, what it returns), or the pieces of the [value] it is set to, or [delegated] to.
 */
private class Declared(
    val name: String,
    val kind: SuggestionKind,
    val signature: String,
    val scope: Span,
    val from: Int,
    val at: Span,
    val type: String? = null,
    val value: IntRange? = null,
    val delegated: Boolean = false,
) {
    val insert: String get() = if (kind == SuggestionKind.FUNCTION) "$name(" else name
}

/** Whether [piece] reads a member of what is before it: `.`, `?.` or `!!.`. */
private fun isDot(piece: Piece?): Boolean =
    piece != null && piece.lexeme == Lexeme.SYMBOL && piece.text.endsWith(".") && piece.text.dropLast(1).all { it == '?' || it == '!' }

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
        val dot = code.lastOrNull { it.end <= start }?.takeIf(::isDot)
        val all = if (dot != null) {
            afterDot(code, source, code.indexOf(dot), parameters)
        } else {
            inScope(code, source, at, parameters) + catalogue.globals + catalogue.constants
        }
        val typed = source.substring(start, at)
        val matching = all.filter { it.label.startsWith(typed, ignoreCase = true) }
        // Those written as typed first, case and all; otherwise in the order above.
        return Suggestions(replacing, matching.sortedBy { if (it.label.startsWith(typed)) 0 else 1 })
    }

    /**
     * What may follow the dot at [dot]: the members of what is before it, and the units where it is a number; every
     * member and unit where the source does not tell what it is.
     */
    private fun afterDot(code: List<Piece>, source: String, dot: Int, parameters: Map<String, Quantity>): List<Suggestion> {
        val types = ReceiverTypes(code, Declarations(code, source).all(), catalogue, parameters).before(dot)
            ?: return catalogue.members + catalogue.units
        return catalogue.membersOf(types) + if (types.any { it in NUMBER_TYPES }) catalogue.units else emptyList()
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
            val kind = ModelKind.of(value)?.written ?: value.dimension.toString()
            Suggestion(name, name, "$kind = ${value.written(Notation(forTyping = true))}", SuggestionKind.PARAMETER)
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
                val after = text(index + 2)
                val parameter = after == "by" && Declarer.entries.any { it.isParameter && it.written == text(index + 3) }
                val kind = if (parameter) SuggestionKind.PARAMETER else SuggestionKind.VALUE
                val type = if (after == ":") word(index + 3)?.text else null
                val value = (index + 3).takeIf { (after == "=" || after == "by") && it < code.size }?.let { it..expressionEnd(it) }
                listOf(
                    Declared(name.text, kind, lineFrom(index), scope, name.end, Span(name.start, name.end), type, value, after == "by"),
                )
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
        val returned = if (text(close + 1) == ":") text(close + 2) else null
        val signature = source.substring(code[index].start, code[close].end) + returned?.let { ": $it" }.orEmpty()
        val scope = around[index] ?: whole
        val body = bodyAfter(close)
        val parameters = (open + 1 until close).mapNotNull { at ->
            word(at)?.takeIf { text(at + 1) == ":" && text(at - 1) in setOf("(", ",") }?.let { parameter ->
                val type = text(at + 2)
                Declared(
                    parameter.text,
                    SuggestionKind.VALUE,
                    "${parameter.text}: ${type.orEmpty()}",
                    body,
                    code[close].end,
                    Span(parameter.start, parameter.end),
                    type,
                )
            }
        }
        val function = Declared(name.text, SuggestionKind.FUNCTION, signature, scope, scope.start, Span(name.start, name.end), returned)
        return listOf(function) + parameters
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

/**
 * What the expression before a dot is, read from the source alone, as the names of the types it may have: a call is
 * what the function or member called returns, a number its kind, a unit on a number the measure it makes, and a name
 * what it is written as, set to or delegated to; a model parameter is its kind. Null where the source does not tell.
 */
private class ReceiverTypes(
    private val code: List<Piece>,
    private val declared: List<Declared>,
    private val catalogue: Catalogue,
    private val parameters: Map<String, Quantity>,
) {
    /** What the expression that ends just before the dot at [dot] may be. */
    fun before(dot: Int): Set<String>? = endingAt(dot - 1, 0)?.types

    /** What a run of calls and reads ending at [end] may be, and the piece it starts at. */
    private class Typed(val types: Set<String>, val start: Int)

    private fun endingAt(end: Int, depth: Int): Typed? {
        val piece = code.getOrNull(end)
        return when {
            piece == null || depth > DEPTH -> null
            piece.lexeme == Lexeme.NUMBER -> Typed(setOf(numberType(piece.text)), end)
            piece.lexeme == Lexeme.STRING -> Typed(setOf("String"), end)
            piece.text == ")" -> called(end, depth)
            piece.lexeme != Lexeme.WORD || piece.text in KEYWORDS -> null
            isDot(code.getOrNull(end - 1)) -> endingAt(end - 2, depth + 1)?.let { receiver ->
                catalogue.propertyOf(receiver.types, piece.text)?.let { Typed(it, receiver.start) }
            }
            else -> named(piece, depth)?.let { Typed(it, end) }
        }
    }

    /** A call ending at [close]: of the script's own function, or of the library's, on what is before its dot if any. */
    private fun called(close: Int, depth: Int): Typed? {
        val open = opening(close) ?: return null
        val name = code.getOrNull(open - 1)?.takeIf { it.lexeme == Lexeme.WORD && it.text !in KEYWORDS } ?: return null
        val arguments = arguments(open, close).map { (first, last) -> endingAt(last, depth + 1)?.takeIf { it.start == first }?.types }
        if (isDot(code.getOrNull(open - 2))) {
            val receiver = endingAt(open - 3, depth + 1) ?: return null
            return catalogue.returnsOf(receiver.types, name.text, arguments)?.let { Typed(it, receiver.start) }
        }
        val own = declared.lastOrNull { it.kind == SuggestionKind.FUNCTION && it.name == name.text }
        val types = if (own != null) own.type?.let { setOf(it) } else catalogue.returnsOf(null, name.text, arguments)
        return types?.let { Typed(it, open - 1) }
    }

    /** A name read where [piece] is: the script's declaration in scope there, else the model's parameter or the library's. */
    private fun named(piece: Piece, depth: Int): Set<String>? {
        val at = piece.start
        val own = declared.filter { it.kind != SuggestionKind.FUNCTION && it.name == piece.text }
            .filter { it.scope.start <= at && at <= it.scope.end && at >= it.from }
            .maxByOrNull { it.scope.start }
        return when {
            own != null -> typeOf(own, depth)
            piece.text in parameters -> ModelKind.of(parameters.getValue(piece.text))?.let { setOf(it.written) }
            else -> catalogue.propertyType(piece.text)?.let { setOf(it) }
        }
    }

    /** What a declared name is: the type written, what its delegate reads as, or what it is set to. */
    private fun typeOf(name: Declared, depth: Int): Set<String>? {
        if (name.type != null) return setOf(name.type)
        val typed = name.value?.let { value -> endingAt(value.last, depth + 1)?.takeIf { it.start == value.first } }
        return when {
            typed == null -> null
            !name.delegated -> typed.types
            else -> typed.types.mapNotNull { delegate -> catalogue.returnsOf(setOf(delegate), "getValue", listOf(null, null)) }
                .flatten().toSet().ifEmpty { null }
        }
    }

    /** The opening bracket of the one at [close], or null where it has none. */
    private fun opening(close: Int): Int? {
        var depth = 0
        return (close downTo 0).firstOrNull { at ->
            when (code[at].text) {
                ")" -> depth++
                "(" -> depth--
            }
            depth == 0
        }
    }

    /** The first and last pieces of each argument between the brackets at [open] and [close]. */
    private fun arguments(open: Int, close: Int): List<Pair<Int, Int>> {
        val arguments = mutableListOf<Pair<Int, Int>>()
        var depth = 0
        var first = open + 1
        for (at in open + 1..close) {
            val text = code[at].text
            if (depth == 0 && (text == "," || at == close)) {
                if (at > first) arguments += first to at - 1
                first = at + 1
            }
            depth += when (text) {
                "(", "[", "{" -> 1
                ")", "]", "}" -> -1
                else -> 0
            }
        }
        return arguments
    }

    private fun numberType(text: String): String = when {
        text.startsWith("0x", ignoreCase = true) || text.startsWith("0b", ignoreCase = true) ->
            if (text.endsWith("L")) "Long" else "Int"
        text.endsWith("L") -> "Long"
        text.endsWith("f") || text.endsWith("F") -> "Float"
        text.any { it == '.' || it == 'e' || it == 'E' } -> "Double"
        else -> "Int"
    }

    private companion object {
        // How many names and calls deep the source is read for what a value is.
        const val DEPTH = 32
    }
}

/**
 * Where names in a Kotlin script lead, from its source alone: each name to the declaration it reads, as Kotlin binds it
 * (the innermost in scope where it is read; a call to a function, any other name to a value), and every use of a
 * declaration renamed together, the uses in string templates (`"b$i"`, `"${size}"`) included.
 */
internal object KotlinNavigation {
    fun declarationAt(source: String, caret: Int, parameters: Set<String>): Declaration? {
        val read = Read(source)
        val at = read.wordAt(caret) ?: return null
        return read.bindingOf(at)?.let { Declaration.InSource(it.at) }
            ?: read.code[at].text.takeIf { it in parameters }?.let { Declaration.OfModel(it) }
    }

    fun renamed(source: String, caret: Int, name: String): String? {
        if (!NAME.matches(name) || name in KEYWORDS) return null
        val read = Read(source)
        val target = read.wordAt(caret)?.let(read::bindingOf) ?: return null
        val uses = read.code.indices.filter { read.code[it].text == target.name && read.isName(it) && read.bindingOf(it) === target }
            .map { Span(read.code[it].start, read.code[it].end) } + read.templateUses(target)
        val collisions = read.declared.any { it !== target && it.name == name && overlaps(it.scope, target.scope) }
        return if (collisions) {
            null
        } else {
            uses.sortedByDescending {
                it.start
            }.fold(source) { text, span -> text.replaceRange(span.start, span.end, name) }
        }
    }

    /** [source] with every read of the model's parameter [from] reading [to]; null where [to] would be read from the script there. */
    fun withModelNameRenamed(source: String, from: String, to: String): String? {
        if (!NAME.matches(to) || to in KEYWORDS) return null
        val read = Read(source)
        val uses = read.code.indices.filter {
            read.code[it].text == from && read.isName(it) && read.code.getOrNull(it + 1)?.text != "(" && read.bindingOf(it) == null
        }.map { Span(read.code[it].start, read.code[it].end) } + read.templateUses(from, null)
        val collisions = uses.any { read.bindingAt(it.start, to, call = false) != null }
        return if (collisions) {
            null
        } else {
            uses.sortedByDescending {
                it.start
            }.fold(source) { text, span -> text.replaceRange(span.start, span.end, to) }
        }
    }

    private fun overlaps(a: Span, b: Span) = a.start <= b.end && b.start <= a.end

    /** A source read for its names: its pieces past comments, and what it declares. */
    private class Read(val source: String) {
        val code = KotlinReader(source).pieces().filter { it.lexeme != Lexeme.COMMENT }
        val declared = Declarations(code, source).all()

        /** The index of the name at [caret], or null where there is none or it is a member read after a dot. */
        fun wordAt(caret: Int): Int? = code.indices.firstOrNull { code[it].lexeme == Lexeme.WORD && caret in code[it].start..code[it].end }
            ?.takeIf(::isName)

        fun isName(index: Int): Boolean =
            code[index].lexeme == Lexeme.WORD && code[index].text !in KEYWORDS && !isDot(code.getOrNull(index - 1))

        /** What the name at [index] reads: its own declaration where it is declared there, else the innermost in scope. */
        fun bindingOf(index: Int): Declared? {
            val word = code[index]
            declared.firstOrNull { it.at.start == word.start && it.name == word.text }?.let { return it }
            return bindingAt(word.start, word.text, call = code.getOrNull(index + 1)?.text == "(")
        }

        fun bindingAt(position: Int, name: String, call: Boolean): Declared? =
            declared.filter { it.name == name && (it.kind == SuggestionKind.FUNCTION) == call }
                .filter { it.scope.start <= position && position <= it.scope.end && position >= it.from }
                .maxByOrNull { it.scope.start }

        /** Where [target] is read in string templates: `$name`, and names inside `${...}`. */
        fun templateUses(target: Declared): List<Span> = templateUses(target.name, target)

        /** Where [name] is read in string templates bound to [target]: a declaration, or none for the model's parameter. */
        fun templateUses(name: String, target: Declared?): List<Span> = code.filter { it.lexeme == Lexeme.STRING }.flatMap { piece ->
            val text = source.substring(piece.start, piece.end)
            val simple = SIMPLE_TEMPLATE.findAll(text).map { it.groups[1]!!.range }
            val braced = BRACED_TEMPLATE.findAll(text).flatMap { template ->
                val inner = template.groups[1]!!.range
                NAME_IN.findAll(text.substring(inner.first, inner.last + 1))
                    .filter { it.range.first == 0 || text[inner.first + it.range.first - 1] != '.' }
                    .map { (inner.first + it.range.first)..(inner.first + it.range.last) }
            }
            (simple + braced).filter { range -> range.first == 0 || text.getOrNull(range.first - 2) != '\\' }
                .filter { text.substring(it.first, it.last + 1) == name }
                .map { Span(piece.start + it.first, piece.start + it.last + 1) }
                .filter { bindingAt(it.start, name, call = false) === target }
                .toList()
        }
    }

    private val NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private val NAME_IN = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private val SIMPLE_TEMPLATE = Regex("""\$([A-Za-z_][A-Za-z0-9_]*)""")
    private val BRACED_TEMPLATE = Regex("""\$\{([^}]*)}""")
}
