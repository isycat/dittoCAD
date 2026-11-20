package dittocad.code

import dittocad.code.units.Unit
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * Reads maths: an expression of numbers with units, parameter names, `+ - * /`, parentheses and the shared functions
 * and constants, as `40 mm`, `width / 2`, `sqrt(area)` or `2 * PI`. It is how the window writes parameters and dimensions.
 */
fun parseMaths(text: String): Checked<Expression> = MathsRead.of(text)

/**
 * The texts read last, each in a slot by its hash, with what each read as: a text read again is answered at once. Every
 * size, handle and field reads its expressions as it is drawn, each frame the view turns, and the same few texts were
 * read anew each time (the RC buggy's chamfer edited while turning, 2.3 MB of its 18, 2026-11-20). What is read never
 * changes, so any thread may take it; two threads storing at once keep either.
 */
@OptIn(ExperimentalAtomicApi::class)
object MathsRead {
    private const val SLOTS = 512
    private val slots = Array(SLOTS) { AtomicReference<Pair<String, Checked<Expression>>?>(null) }
    private val reads = AtomicLong(0)

    /** How many texts have been read rather than found read. */
    val count: Long get() = reads.load()

    internal fun of(text: String): Checked<Expression> {
        val slot = slots[(text.hashCode() and Int.MAX_VALUE) % SLOTS]
        slot.load()?.let { (was, read) -> if (was == text) return read }
        reads.incrementAndFetch()
        return checked { MathsReader(text).whole() }.also { slot.store(text to it) }
    }
}

/**
 * [text] with every parameter name [from] it reads written [to], the rest as written; [text] itself where it does not
 * read as maths, and so reads no name.
 */
fun renamedInMaths(text: String, from: String, to: String): String {
    val names = checked { MathsReader(text).also { it.whole() }.names }.valueOrNull() ?: return text
    return names.filter { text.substring(it.start, it.end) == from }.sortedByDescending { it.start }
        .fold(text) { written, at -> written.replaceRange(at.start, at.end, to) }
}

/** The expression written as maths, parenthesised where reading it back needs it, so it reads back unchanged. */
fun Expression.toMaths(): String = when (this) {
    is Expression.Literal -> listOfNotNull(number.text, unit?.symbol).joinToString(" ")
    is Expression.Name -> name
    is Expression.Negation -> "-" + operand.let { if (it is Expression.Binary) "(${it.toMaths()})" else it.toMaths() }
    is Expression.Binary -> {
        val left = left.toMaths().let { if (this.left.bindsLooser(operator, isRight = false)) "($it)" else it }
        val right = right.toMaths().let { if (this.right.bindsLooser(operator, isRight = true)) "($it)" else it }
        "$left ${operator.symbol} $right"
    }
    is Expression.Call -> if (function.isConstant) function.written else "${function.written}(${arguments.joinToString { it.toMaths() }})"
}

/** Whether this operand of [operator] needs parentheses: arithmetic groups to the left, as maths reads it. */
fun Expression.bindsLooser(operator: Operator, isRight: Boolean): Boolean = this is Expression.Binary &&
    (this.operator.precedence < operator.precedence || (isRight && this.operator.precedence == operator.precedence))

private enum class MathsToken { NUMBER, NAME, SYMBOL, END }

private class MathsReader(private val text: String) {
    private var at = 0
    private var kind = MathsToken.END
    private var start = 0

    /** Where each parameter name read so far is written. */
    val names = ArrayList<Span>()

    init {
        advance()
    }

    private val token: String get() = text.substring(start, at)
    private val span: Span get() = Span(start, at)

    private fun advance() {
        while (at < text.length && text[at].isWhitespace()) at++
        start = at
        kind = when {
            at >= text.length -> MathsToken.END
            text[at].isDigit() -> MathsToken.NUMBER.also { at = numberEnd(at) }
            text[at].isLetter() || text[at] == '_' -> MathsToken.NAME.also {
                while (at < text.length && (text[at].isLetterOrDigit() || text[at] == '_')) at++
            }
            // The degree sign is the unit it reads as, typed as 90° as well as 90 deg.
            text[at] == DEGREE_SIGN -> MathsToken.NAME.also { at++ }
            text[at] in SYMBOLS -> MathsToken.SYMBOL.also { at++ }
            else -> sourceError("unexpected character '${text[at]}'", Span(at, at + 1))
        }
    }

    /** The end of the digits, fraction and exponent starting at [from], as `25.4` or `1e-3`. */
    private fun numberEnd(from: Int): Int {
        val whole = digitsEnd(from)
        val fraction = if (whole + 1 < text.length && text[whole] == '.' && text[whole + 1].isDigit()) digitsEnd(whole + 1) else whole
        val sign = if (fraction + 1 < text.length && text[fraction + 1] in "+-") fraction + 2 else fraction + 1
        val hasExponent = fraction < text.length && text[fraction] in "eE" && sign < text.length && text[sign].isDigit()
        return if (hasExponent) digitsEnd(sign) else fraction
    }

    private fun digitsEnd(from: Int): Int = (from until text.length).firstOrNull { !text[it].isDigit() } ?: text.length

    private fun describe(): String = if (kind == MathsToken.END) "the end" else "'$token'"

    private fun isSymbol(symbol: Char) = kind == MathsToken.SYMBOL && text[start] == symbol

    private fun expect(symbol: Char): Span {
        if (!isSymbol(symbol)) sourceError("expected '$symbol' but found ${describe()}", span)
        return span.also { advance() }
    }

    fun whole(): Expression {
        val expression = sum()
        if (kind != MathsToken.END) sourceError("unexpected ${describe()} after the expression", span)
        return expression
    }

    private fun sum(): Expression = operations(::product, Operator.PLUS, Operator.MINUS)

    private fun product(): Expression = operations(::unary, Operator.TIMES, Operator.DIVIDE)

    private fun operations(operand: () -> Expression, vararg operators: Operator): Expression {
        var left = operand()
        while (true) {
            val operator = operators.firstOrNull { isSymbol(it.symbol) } ?: return left
            advance()
            left = Expression.Binary(operator, left, operand())
        }
    }

    private fun unary(): Expression = if (isSymbol('-')) {
        advance()
        Expression.Negation(unary())
    } else {
        primary()
    }

    private fun primary(): Expression = when {
        kind == MathsToken.NUMBER -> number()
        kind == MathsToken.NAME -> nameOrCall()
        isSymbol('(') -> {
            advance()
            sum().also { expect(')') }
        }
        else -> sourceError("expected a value but found ${describe()}", span)
    }

    private fun number(): Expression.Literal {
        val number = Decimal.of(token) ?: sourceError("'$token' is not a number", span)
        advance()
        val unit = if (kind == MathsToken.NAME) Unit.bySymbol(token) else null
        if (unit != null) advance()
        return Expression.Literal(number, unit)
    }

    private fun nameOrCall(): Expression {
        val (name, at) = token to span
        advance()
        if (!isSymbol('(')) {
            return MathFunction.named(name)?.takeIf { it.isConstant }?.let { Expression.Call(it, emptyList()) }
                ?: Expression.Name(name).also { names += at }
        }
        val function = MathFunction.named(name) ?: sourceError("there is no function '$name'", at)
        advance()
        val arguments = buildList<Expression> {
            while (!isSymbol(')')) {
                add(sum())
                if (!isSymbol(')')) expect(',')
            }
        }
        val close = expect(')')
        if (arguments.size != function.arity) {
            sourceError("'$name' takes ${function.arity} argument(s), not ${arguments.size}", at to close)
        }
        return Expression.Call(function, arguments)
    }

    private companion object {
        const val SYMBOLS = "+-*/(),"
    }
}

private const val DEGREE_SIGN = '°'
