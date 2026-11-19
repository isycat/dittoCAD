package dittocad.ui

import dittocad.model.document.ParameterRenaming
import dittocad.model.document.renamingParameter

/**
 * Renames [scope]'s parameter [from] to [to], every expression, size and script that reads it following, as one edit
 * that can be undone; nothing is left reading [from]. Returns why it cannot be, changing nothing, or null once renamed.
 */
fun Session.renameParameter(scope: ParameterScope, from: String, to: String): String? = when (val renaming = renamingOf(scope, from, to)) {
    is ParameterRenaming.Renamed -> null.also { changeDocument(renaming.document) }
    is ParameterRenaming.Refused -> renaming.reason
}

/** Why [scope]'s parameter [from] cannot be renamed [to], for a field to show as it is typed; null where it can. */
fun Session.parameterRenameProblem(scope: ParameterScope, from: String, to: String): String? =
    (renamingOf(scope, from, to) as? ParameterRenaming.Refused)?.reason

private fun Session.renamingOf(scope: ParameterScope, from: String, to: String) =
    document.renamingParameter((scope as? ParameterScope.OfPart)?.part, from, to, scripts, (scope as? ParameterScope.OfAssembly)?.assembly)
