package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.TargetScope

/**
 * What [element] does with the one volume all it makes adds up to, as [makes] says: volumes of its own, or added to, cut
 * from or intersected with the volumes it meets, as a volume's Type sets it (owner, 2026-11-25). The volumes let in or
 * kept out by hand are kept.
 */
fun Session.setElementMakes(element: ElementId, makes: Makes) = change(
    part.copy(
        elements = part.elements.map {
            if (it.id == element) it.copy(operation = makes.operation(it.operation.targets ?: TargetScope())) else it
        },
    ),
)

/** Composite [element] set to act on [body], or not, as [setActsOn] sets a volume's. */
fun Session.setElementActsOn(element: ElementId, body: BodyId, on: Boolean) = change(
    part.copy(
        elements = part.elements.map { current ->
            val scope = current.operation.targets?.takeIf { current.id == element } ?: return@map current
            current.copy(operation = current.operation.withTargets(scope.switched(body, on)))
        },
    ),
)

/** This scope with [body] let in or kept out, as [Session.setActsOn] sets it: a volume's and a composite element's alike. */
internal fun TargetScope.switched(body: BodyId, on: Boolean): TargetScope = when {
    on && body in exclude -> copy(exclude = exclude - body)
    on -> copy(include = include + body)
    body in include -> copy(include = include - body)
    else -> copy(exclude = exclude + body)
}
