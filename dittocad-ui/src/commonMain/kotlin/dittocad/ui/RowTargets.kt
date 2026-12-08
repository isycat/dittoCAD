package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.Feature
import dittocad.model.document.Operation
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.TargetChange

/**
 * Whether [feature] is a cut, an intersection or a cutting plane that meets no volume where it stands, and so changes
 * nothing: its row says so, as a suppressed one does. An add that meets none is a volume of its own.
 */
internal fun Session.meetsNothing(feature: Feature): Boolean = feature.definition.targets != null &&
    feature.definition.operation !is Operation.Add && evaluation.targetsOf(feature.id)?.targets?.isEmpty() == true

/**
 * What a row says of [feature] where an edit elsewhere changed the volumes it acts on, [change]: `now cuts "B" too`,
 * `no longer cuts "A"`, so a cut that a moved block now meets is never a surprise.
 */
internal fun Session.retargetedWords(feature: Feature, change: TargetChange): String {
    val verb = when (feature.definition.operation) {
        is Operation.Cut -> "cuts"
        is Operation.Add -> Language.spoken.addsTo()
        null -> "splits"
        else -> Language.spoken.actsOn()
    }
    val names = { bodies: List<BodyId> -> bodies.joinToString { "\"${Names.ofBody(part, it, evaluation.derived, evaluation)}\"" } }
    return listOfNotNull(
        change.gained.takeIf { it.isNotEmpty() }?.let { Language.spoken.nowToo(verb, names(it)) },
        change.lost.takeIf { it.isNotEmpty() }?.let { Language.spoken.noLonger(verb, names(it)) },
    ).joinToString("; ")
}
