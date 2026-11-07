package dittocad.model.code

import dittocad.model.units.Unit

private enum class TokenKind { NUMBER, NAME, SYMBOL, END }

private data class Token(val kind: TokenKind, val text: String, val span: Span)

private val KEYWORDS = setOf("param", "let", "body", "fun", "for", "in", "until")
private val SYMBOLS = listOf("..", "+", "-", "*", "/", "(", ")", ",", "=", "[", "]", "{", "}", ":")

private class Lexer(private val source: String) {
    private var at = 0
    private val result = ArrayList<Token>()

    fun tokens(): List<Token> {
        while (at < source.length) {
            when {
                source[at].isWhitespace() -> at++
                source.startsWith("//", at) -> skipComment()
                startsNumber() -> add(TokenKind.NUMBER, numberEnd())
                source[at].isLetter() || source[at] == '_' -> add(TokenKind.NAME, nameEnd())
                else -> symbol()
            }
        }
        result += Token(TokenKind.END, "", Span(source.length, source.length))
        return result
    }

    private fun add(kind: TokenKind, end: Int) {
        result += Token(kind, source.substring(at, end), Span(at, end))
        at = end
    }

    private fun skipComment() {
        val newline = source.indexOf('\n', at)
        at = if (newline < 0) source.length else newline
    }

    private fun startsNumber(): Boolean =
        source[at].isDigit() || (source[at] == '.' && at + 1 < source.length && source[at + 1].isDigit())

    private fun symbol() {
        val symbol = SYMBOLS.firstOrNull { source.startsWith(it, at) }
            ?: codeError("unexpected character '${source[at]}'", Span(at, at + 1))
        add(TokenKind.SYMBOL, at + symbol.length)
    }

    private fun nameEnd(): Int = digitsOrLettersEnd(at)

    private fun digitsOrLettersEnd(from: Int): Int {
        var end = from
        while (end < source.length && (source[end].isLetterOrDigit() || source[end] == '_')) end++
        return end
    }

    private fun digitsEnd(from: Int): Int {
        var end = from
        while (end < source.length && source[end].isDigit()) end++
        return end
    }

    private fun numberEnd(): Int {
        var end = digitsEnd(at)
        if (end + 1 < source.length && source[end] == '.' && source[end + 1].isDigit()) end = digitsEnd(end + 1)
        return exponentEnd(end)
    }

    /** The end of an exponent such as `e-3` starting at [from], or [from] itself where none follows. */
    private fun exponentEnd(from: Int): Int {
        if (from >= source.length || source[from].lowercaseChar() != 'e') return from
        val sign = if (from + 1 < source.length && source[from + 1] in "+-") from + 2 else from + 1
        return if (sign < source.length && source[sign].isDigit()) digitsEnd(sign) else from
    }
}

/** A parse that reports its diagnostic as a value. */
sealed interface Parse<out T> {
    data class Parsed<T>(val value: T) : Parse<T>

    data class Rejected(val diagnostic: CodeDiagnostic) : Parse<Nothing>

    fun valueOrNull(): T? = (this as? Parsed)?.value
}

fun tryParseProgram(source: String): Parse<Program> = try {
    Parse.Parsed(parseProgram(source))
} catch (failure: CodeException) {
    Parse.Rejected(failure.diagnostic)
}

fun tryParseExpression(source: String): Parse<Expr> = try {
    Parse.Parsed(parseExpression(source))
} catch (failure: CodeException) {
    Parse.Rejected(failure.diagnostic)
}

/** Parses a program: declarations of parameters, values, functions and bodies, one after another. */
fun parseProgram(source: String): Program = Parser(source).program()

/** Parses one expression, as a parameter's value is written. */
fun parseExpression(source: String): Expr = Parser(source).wholeExpression()

private class Parser(private val source: String) {
    private val tokens = Lexer(source).tokens()
    private var position = 0

    private val current get() = tokens[position]

    private fun advance(): Token = tokens[position++]

    private fun at(text: String) = current.kind != TokenKind.NUMBER && current.text == text

    private fun expect(text: String): Token {
        if (!at(text)) codeError("expected '$text' but found ${describe(current)}", current.span)
        return advance()
    }

    private fun describe(token: Token) = if (token.kind == TokenKind.END) "the end" else "'${token.text}'"

    private fun name(): Token {
        val isName = current.kind == TokenKind.NAME && current.text !in KEYWORDS
        if (!isName) codeError("expected a name but found ${describe(current)}", current.span)
        return advance()
    }

    fun program(): Program {
        val statements = ArrayList<Statement>()
        while (current.kind != TokenKind.END) statements += statement()
        val names = statements.groupBy { it.name }.filterValues { it.size > 1 }
        names.values.firstOrNull()?.let { duplicates ->
            codeError("'${duplicates[1].name}' is declared twice", duplicates[1].nameSpan)
        }
        return Program(source, statements)
    }

    fun wholeExpression(): Expr {
        val expression = expression()
        if (current.kind !=
            TokenKind.END
        ) {
            codeError("unexpected ${describe(current)} after the expression", current.span)
        }
        return expression
    }

    private fun statement(): Statement {
        val keyword = advance()
        return when (keyword.text) {
            "param", "let", "body" -> {
                val name = name()
                expect("=")
                val value = expression()
                val span = keyword.span to value.span
                when (keyword.text) {
                    "param" -> ParamDeclaration(name.text, value, name.span, span)
                    "let" -> LetDeclaration(name.text, value, name.span, span)
                    else -> BodyDeclaration(name.text, value, name.span, span)
                }
            }
            "fun" -> function(keyword)
            else -> codeError("expected 'param', 'let', 'body' or 'fun' but found ${describe(keyword)}", keyword.span)
        }
    }

    private fun function(keyword: Token): FunctionDeclaration {
        val name = name()
        expect("(")
        val parameters = ArrayList<String>()
        while (!at(")")) {
            parameters += name().text
            if (!at(")")) expect(",")
        }
        expect(")")
        expect("=")
        val body = expression()
        return FunctionDeclaration(name.text, parameters, body, name.span, keyword.span to body.span)
    }

    private fun expression(): Expr {
        var left = term()
        while (at("+") || at("-")) {
            val operator = advance().text[0]
            val right = term()
            left = Binary(operator, left, right, left.span to right.span)
        }
        return left
    }

    private fun term(): Expr {
        var left = unary()
        while (at("*") || at("/")) {
            val operator = advance().text[0]
            val right = unary()
            left = Binary(operator, left, right, left.span to right.span)
        }
        return left
    }

    private fun unary(): Expr {
        if (at("-")) {
            val minus = advance()
            val operand = unary()
            return Negation(operand, minus.span to operand.span)
        }
        return primary()
    }

    private fun primary(): Expr = when {
        current.kind == TokenKind.NUMBER -> number()
        at("(") -> {
            advance()
            expression().also { expect(")") }
        }
        at("[") -> list()
        at("for") -> forEach()
        current.kind == TokenKind.NAME && current.text !in KEYWORDS -> nameOrCall()
        else -> codeError("expected a value but found ${describe(current)}", current.span)
    }

    private fun number(): NumberLiteral {
        val token = advance()
        val value = token.text.toDoubleOrNull() ?: codeError("'${token.text}' is not a number", token.span)
        val unit = if (current.kind == TokenKind.NAME) Unit.bySymbol(current.text) else null
        if (unit == null) return NumberLiteral(value, null, token.span, token.span)
        val unitToken = advance()
        return NumberLiteral(value, unit, token.span, token.span to unitToken.span)
    }

    private fun list(): ListLiteral {
        val open = expect("[")
        val items = ArrayList<Expr>()
        while (!at("]")) {
            items += expression()
            if (!at("]")) expect(",")
        }
        return ListLiteral(items, open.span to expect("]").span)
    }

    private fun forEach(): ForEach {
        val keyword = expect("for")
        val variable = name()
        expect("in")
        val from = expression()
        expect("until")
        val until = expression()
        expect("{")
        val body = expression()
        return ForEach(variable.text, from, until, body, keyword.span to expect("}").span)
    }

    private fun nameOrCall(): Expr {
        val name = advance()
        if (!at("(")) return Name(name.text, name.span)
        advance()
        val arguments = ArrayList<Argument>()
        while (!at(")")) {
            val named = current.kind == TokenKind.NAME && tokens[position + 1].text == ":"
            val label = if (named) advance().text.also { advance() } else null
            arguments += Argument(label, expression())
            if (!at(")")) expect(",")
        }
        return Call(name.text, arguments, name.span, name.span to expect(")").span)
    }
}
