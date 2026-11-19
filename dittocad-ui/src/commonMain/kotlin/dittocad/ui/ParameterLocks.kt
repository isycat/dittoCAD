package dittocad.ui

import dittocad.model.document.lockedIn
import dittocad.model.document.withAssemblyParameterDrivable
import dittocad.model.document.withParameterDrivable

/** Makes [scope]'s parameter [name] [drivable], so a drag of a size it gives changes it, or locks it. */
fun Session.setParameterDrivable(scope: ParameterScope, name: String, drivable: Boolean) = changeDocument(
    when (scope) {
        is ParameterScope.OfPart -> document.updatingPart(scope.part) { it.withParameterDrivable(name, drivable) }
        is ParameterScope.OfAssembly -> document.withAssemblyParameterDrivable(scope.assembly, name, drivable)
        ParameterScope.OfDocument -> document.withParameterDrivable(name, drivable)
    },
)

/** The names of the parameters the active part's expressions read that are locked, which no drag changes. */
internal fun Session.lockedParameters(): Set<String> = document.lockedIn(part)
