package dittocad.code

import dittocad.code.units.Quantity

/** What a piece of a script's source is, for colouring it. */
enum class TokenKind {
    /** A word of the language: `val`, `fun`, `if`, `by`, `true`. */
    KEYWORD,

    /** A number as written: `20`, `0.5`, `1_000`, `1.5e3`. */
    NUMBER,

    /** The unit after a number and a dot: the `mm` of `20.mm`. */
    UNIT,

    /** A string or a character, quotes and all, unclosed ones to where they stop. */
    STRING,

    /** A comment, unclosed ones to the end of the source. */
    COMMENT,

    /** A function, where it is declared or called: `box` in `box(...)`, `move` in `.move(...)`, `twice` in `fun twice`. */
    FUNCTION,

    /** A parameter: one the script declares, as `size` in `val size by param(...)`, or one of the model's. */
    PARAMETER,

    /** Any other name. */
    IDENTIFIER,

    /** A bracket, a comma, an operator or anything else. */
    OPERATOR,
}

/** A piece of a script's source: where it is written and what it is. */
data class CodeToken(val span: Span, val kind: TokenKind)

/** What a suggestion offers. */
enum class SuggestionKind {
    /** A parameter, the script's own or the model's. */
    PARAMETER,

    /** A value the script names: a `val` or `var`, a function's parameter, a loop's or a lambda's. */
    VALUE,

    /** A function to call: the script's own, the modelling API's or the maths'. */
    FUNCTION,

    /** A constant, as `PI`. */
    CONSTANT,

    /** A unit, after a number and a dot. */
    UNIT,

    /** A function called on a value, after a dot. */
    MEMBER,
}

/** A suggestion: its [label] as listed, the [insert] that replaces what is typed, and a short [signature] beside it. */
data class Suggestion(val label: String, val insert: String, val signature: String, val kind: SuggestionKind)

/** What may be written at a caret: [items], best first, each replacing [replacing], the part of a name typed there. */
data class Suggestions(val replacing: Span, val items: List<Suggestion>)

/** Where a name in a script leads: to where the script declares it, or to the model's parameter of that name. */
sealed interface Declaration {
    /** Declared in the script, the name written at [span]. */
    data class InSource(val span: Span) : Declaration

    /** The model's parameter [name]. */
    data class OfModel(val name: String) : Declaration
}

/** Help in editing a language's scripts, cheap enough for every keystroke and never stopped by half-typed code. */
interface Assist {
    /** [source]'s tokens in order, with the model's [parameters] coloured as parameters; never fails. */
    fun tokens(source: String, parameters: Set<String> = emptySet()): List<CodeToken>

    /**
     * What may be written at [caret] in [source]: names in scope there (the script's parameters and values, then the
     * model's [parameters] with their values), its functions, the modelling API's and the maths', and constants; after
     * a number and a dot, units; after another dot, the functions called on values. Those starting with what is typed
     * there, in any case; none inside a string or a comment.
     */
    fun suggestions(source: String, caret: Int, parameters: Map<String, Quantity> = emptyMap()): Suggestions

    /**
     * Where the name at [caret] in [source] leads: the declaration in scope there that it reads, or the model's
     * parameter of that name among [parameters]; null for any other name, or none at the caret.
     */
    fun declarationAt(source: String, caret: Int, parameters: Set<String> = emptySet()): Declaration? = null

    /**
     * [source] with the name at [caret], which the source declares, and every use of that declaration renamed [name];
     * null where there is no such name, [name] is not a name, or it is one already declared where the renamed one is
     * read.
     */
    fun renamed(source: String, caret: Int, name: String): String? = null

    /**
     * [source] with every place it reads the model's parameter [from] reading [to] instead, the rest as written: names
     * the source declares itself, and words in strings or comments, stay. Null where [to] is not a name, or is declared
     * where one of those reads is, so renaming would change what it reads; a language that cannot say where its names
     * lead renames nothing.
     */
    fun withModelNameRenamed(source: String, from: String, to: String): String? = null
}
