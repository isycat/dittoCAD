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
}
