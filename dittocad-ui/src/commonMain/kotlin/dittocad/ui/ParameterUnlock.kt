package dittocad.ui

import dittocad.model.evaluation.assembliesHolding
import dittocad.model.evaluation.assembly

/**
 * Makes [name] drivable where the active part reads it from: its own parameter, else that of the nearest assembly it is
 * in that gives one, else the document's. One undo step.
 */
fun Session.unlockParameter(name: String) {
    val scope = when {
        part.parameters.any { it.name == name } -> ParameterScope.OfPart(active)
        else -> document.assembliesHolding(active).firstOrNull { id -> document.assembly(id).parameters.any { it.name == name } }
            ?.let(ParameterScope::OfAssembly) ?: ParameterScope.OfDocument
    }
    setParameterDrivable(scope, name, true)
}
