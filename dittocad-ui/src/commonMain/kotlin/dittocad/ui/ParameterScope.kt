package dittocad.ui

import dittocad.code.ExactQuantity
import dittocad.code.units.Quantity
import dittocad.model.document.Parameter
import dittocad.model.document.PartId

/** Whose parameters a table shows: a part's own, or its document's, which every part's expressions read. */
sealed interface ParameterScope {
    data class OfPart(val part: PartId) : ParameterScope

    data object OfDocument : ParameterScope
}

/** The parameters [scope] holds. */
fun Session.parametersOf(scope: ParameterScope): List<Parameter> = when (scope) {
    is ParameterScope.OfPart -> document.parts.firstOrNull { it.id == scope.part }?.parameters.orEmpty()
    ParameterScope.OfDocument -> document.parameters
}

/** The values [scope]'s expressions read: a part's own and its document's, or the document's alone. */
internal fun Session.valuesFor(scope: ParameterScope): Map<String, Quantity> = when (scope) {
    is ParameterScope.OfPart -> resultOf(scope.part).evaluation.parameters.inScope
    ParameterScope.OfDocument -> resultOf(active).evaluation.parameters.ofDocument
}

/** Sets [scope]'s parameter [name] to [expression], adding it where it has none. */
fun Session.setParameter(scope: ParameterScope, name: String, expression: String) = changeDocument(
    when (scope) {
        is ParameterScope.OfPart -> document.updatingPart(scope.part) { it.withParameter(name, expression) }
        ParameterScope.OfDocument -> document.withParameter(name, expression)
    },
)

fun Session.removeParameter(scope: ParameterScope, name: String) = changeDocument(
    when (scope) {
        is ParameterScope.OfPart -> document.updatingPart(scope.part) { part ->
            part.copy(parameters = part.parameters.filterNot { it.name == name })
        }
        ParameterScope.OfDocument -> document.copy(parameters = document.parameters.filterNot { it.name == name })
    },
)

/** The exact values [scope]'s expressions read, where they are known exactly. */
internal fun Session.exactFor(scope: ParameterScope): Map<String, ExactQuantity> = when (scope) {
    is ParameterScope.OfPart -> resultOf(scope.part).evaluation.parameters.exact
    ParameterScope.OfDocument -> resultOf(active).evaluation.parameters.let { values ->
        values.exact.filterKeys { it in values.ofDocument }
    }
}

/** Writes [scope]'s parameter [name] as the number it comes to, exactly where it is known so: resolving is the user's to ask for. */
fun Session.resolveParameter(scope: ParameterScope, name: String) {
    val values = resultOf((scope as? ParameterScope.OfPart)?.part ?: active).evaluation.parameters
    val known = if (scope == ParameterScope.OfDocument) values.ofDocument[name] else values.inScope[name]
    val typed = values.exact[name]?.let(Units::typed) ?: known?.let(Units::typed) ?: return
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
