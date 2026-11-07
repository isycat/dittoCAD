package dittocad.model.code

/** Names an expression reads that it does not bind itself. */
fun Expr.readNames(): Set<String> = when (this) {
    is Name -> setOf(name)
    is NumberLiteral -> emptySet()
    is Call -> arguments.flatMap { it.value.readNames() }.toSet()
    is Binary -> left.readNames() + right.readNames()
    is Negation -> operand.readNames()
    is ListLiteral -> items.flatMap { it.readNames() }.toSet()
    is ForEach -> from.readNames() + until.readNames() + (body.readNames() - variable)
}

/** Names the program reads from outside itself: the model parameters it depends on. */
fun Program.readNames(): Set<String> {
    val declared = statements.map(Statement::name).toSet()
    return statements.flatMap { statement ->
        when (statement) {
            is FunctionDeclaration -> statement.body.readNames() - statement.parameters.toSet()
            is ParamDeclaration -> statement.value.readNames()
            is LetDeclaration -> statement.value.readNames()
            is BodyDeclaration -> statement.value.readNames()
        }
    }.toSet() -
        declared
}
