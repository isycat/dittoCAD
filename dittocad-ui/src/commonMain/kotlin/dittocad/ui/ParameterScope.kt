package dittocad.ui

import dittocad.code.ExactQuantity
import dittocad.code.units.Quantity
import dittocad.model.document.AssemblyId
import dittocad.model.document.Parameter
import dittocad.model.document.PartId
import dittocad.model.document.parametersIn
import dittocad.model.document.removingAssemblyParameter
import dittocad.model.document.withAssemblyParameter
import dittocad.model.evaluation.evaluateExpression

/**
 * Whose parameters a table shows: a part's own; an assembly's, which every part in it reads; or its document's, which
 * every part's expressions read.
 */
sealed interface ParameterScope {
    data class OfPart(val part: PartId) : ParameterScope

    data class OfAssembly(val assembly: AssemblyId) : ParameterScope

    data object OfDocument : ParameterScope
}

/** The parameters [scope] holds. */
fun Session.parametersOf(scope: ParameterScope): List<Parameter> = when (scope) {
    is ParameterScope.OfPart -> document.parts.firstOrNull { it.id == scope.part }?.parameters.orEmpty()
    is ParameterScope.OfAssembly -> document.assemblies.firstOrNull { it.id == scope.assembly }?.parameters.orEmpty()
    ParameterScope.OfDocument -> document.parameters
}

/**
 * The values [scope]'s expressions read: a part's own and those above it; an assembly's own, those of the assemblies it
 * is in and its document's; or the document's alone.
 */
internal fun Session.valuesFor(scope: ParameterScope): Map<String, Quantity> = when (scope) {
    is ParameterScope.OfPart -> resultOf(scope.part).evaluation.parameters.inScope
    is ParameterScope.OfAssembly -> valuesOf(document.parametersIn(scope.assembly))
    ParameterScope.OfDocument -> resultOf(active).evaluation.parameters.ofDocument
}

/** What each of [parameters] comes to, each reading the others; one with no value is left out. */
private fun valuesOf(parameters: List<Parameter>): Map<String, Quantity> {
    val known = HashMap<String, Quantity>()
    var left = parameters
    while (left.isNotEmpty()) {
        val found = left.mapNotNull { p -> evaluateExpression(p.expression, known).valueOrNull()?.let { p.name to it } }
        if (found.isEmpty()) break
        known += found
        left = left.filterNot { it.name in known }
    }
    return known
}

/** Sets [scope]'s parameter [name] to [expression], adding it where it has none. */
fun Session.setParameter(scope: ParameterScope, name: String, expression: String) = changeDocument(
    when (scope) {
        is ParameterScope.OfPart -> document.updatingPart(scope.part) { it.withParameter(name, expression) }
        is ParameterScope.OfAssembly -> document.withAssemblyParameter(scope.assembly, name, expression)
        ParameterScope.OfDocument -> document.withParameter(name, expression)
    },
)

fun Session.removeParameter(scope: ParameterScope, name: String) = changeDocument(
    when (scope) {
        is ParameterScope.OfPart -> document.updatingPart(scope.part) { part ->
            part.copy(parameters = part.parameters.filterNot { it.name == name })
        }
        is ParameterScope.OfAssembly -> document.removingAssemblyParameter(scope.assembly, name)
        ParameterScope.OfDocument -> document.copy(parameters = document.parameters.filterNot { it.name == name })
    },
)

/** The exact values [scope]'s expressions read, where they are known exactly. */
internal fun Session.exactFor(scope: ParameterScope): Map<String, ExactQuantity> = when (scope) {
    is ParameterScope.OfPart -> resultOf(scope.part).evaluation.parameters.exact
    is ParameterScope.OfAssembly -> emptyMap()
    ParameterScope.OfDocument -> resultOf(active).evaluation.parameters.let { values ->
        values.exact.filterKeys { it in values.ofDocument }
    }
}

/** Writes [scope]'s parameter [name] as the number it comes to, exactly where it is known so: resolving is the user's to ask for. */
fun Session.resolveParameter(scope: ParameterScope, name: String) {
    val values = resultOf((scope as? ParameterScope.OfPart)?.part ?: active).evaluation.parameters
    val known = when (scope) {
        is ParameterScope.OfPart -> values.inScope[name]
        is ParameterScope.OfAssembly -> valuesFor(scope)[name]
        ParameterScope.OfDocument -> values.ofDocument[name]
    }
    val exactly = if (scope is ParameterScope.OfAssembly) null else values.exact[name]
    val typed = exactly?.let(Units::typed) ?: known?.let(Units::typed) ?: return
    if (typed != parametersOf(scope).firstOrNull { it.name == name }?.expression) setParameter(scope, name, typed)
}

fun Session.removeParameter(name: String) = change(part.copy(parameters = part.parameters.filterNot { it.name == name }))

fun Session.setParameter(name: String, expression: String) = change(part.withParameter(name, expression))

/**
 * Writes parameter [name] as the number it is now, in the units shown, from its exact value where it has one: an
 * explicit loss of its definition (`width / 3` becomes `13.3333333333333 mm`), undone as any edit is. A parameter with
 * no value, or one whose kind of value cannot be written back as typed, is left as it is.
 */
fun Session.resolveParameter(name: String) {
    val values = evaluation.parameters
    val typed = values.exact[name]?.let(Units::typed) ?: values.inScope[name]?.let(Units::typed) ?: return
    if (typed != part.parameters.firstOrNull { it.name == name }?.expression) setParameter(name, typed)
}
