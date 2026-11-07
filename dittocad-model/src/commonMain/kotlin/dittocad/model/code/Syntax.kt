package dittocad.model.code

import dittocad.model.units.Unit

/** A range of characters in a program's source, end exclusive. */
data class Span(val start: Int, val end: Int) {
    infix fun to(other: Span) = Span(start, other.end)
}

/** A problem in a program, located in its source. */
data class CodeDiagnostic(val message: String, val span: Span)

/** Carries a diagnostic from deep in parsing or evaluation to the program's entry point. */
class CodeException(val diagnostic: CodeDiagnostic) : RuntimeException(diagnostic.message)

internal fun codeError(message: String, span: Span): Nothing = throw CodeException(CodeDiagnostic(message, span))

/** Code read or run, or the diagnostic that stopped it. */
sealed interface Checked<out T> {
    data class Accepted<T>(val value: T) : Checked<T>

    data class Rejected(val diagnostic: CodeDiagnostic) : Checked<Nothing>

    fun valueOrNull(): T? = (this as? Accepted)?.value
}

/** Runs [block], turning the diagnostic of a [CodeException] into a value. */
inline fun <T> checked(block: () -> T): Checked<T> = try {
    Checked.Accepted(block())
} catch (failure: CodeException) {
    Checked.Rejected(failure.diagnostic)
}

sealed interface Expr {
    val span: Span
}

/** A number, with the unit written after it; [numberSpan] covers the digits alone, for edits that change the value. */
data class NumberLiteral(val value: Double, val unit: Unit?, val numberSpan: Span, override val span: Span) : Expr

data class Name(val name: String, override val span: Span) : Expr

data class Argument(val name: String?, val value: Expr)

data class Call(val callee: String, val arguments: List<Argument>, val calleeSpan: Span, override val span: Span) : Expr

data class Binary(val operator: Char, val left: Expr, val right: Expr, override val span: Span) : Expr

data class Negation(val operand: Expr, override val span: Span) : Expr

data class ListLiteral(val items: List<Expr>, override val span: Span) : Expr

/** `for i in from until to { body }`: the list of [body] for each whole number from [from] below [until]. */
data class ForEach(val variable: String, val from: Expr, val until: Expr, val body: Expr, override val span: Span) : Expr

sealed interface Statement {
    val name: String
    val nameSpan: Span
    val span: Span
}

/** A named value the model exposes as a parameter: visual controls and other features can read and set it. */
data class ParamDeclaration(override val name: String, val value: Expr, override val nameSpan: Span, override val span: Span) : Statement

data class LetDeclaration(override val name: String, val value: Expr, override val nameSpan: Span, override val span: Span) : Statement

/** A solid the program contributes to the model as a body of its own. */
data class BodyDeclaration(override val name: String, val value: Expr, override val nameSpan: Span, override val span: Span) : Statement

data class FunctionDeclaration(
    override val name: String,
    val parameters: List<String>,
    val body: Expr,
    override val nameSpan: Span,
    override val span: Span,
) : Statement

data class Program(val source: String, val statements: List<Statement>)
