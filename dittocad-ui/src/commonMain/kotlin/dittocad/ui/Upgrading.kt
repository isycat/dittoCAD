package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.evaluation.Upgrades

/**
 * The document read from a file of an older version made as files write it now, as part of opening it: what its volumes
 * tell at once ([upgradedOnOpen]), and its file's fillets and chamfers made Fillets and Chamfers beside the engine ([blendsAsFeatures]), each left [told].
 */
internal fun Session.upgradeOnOpen(told: (String) -> Unit) {
    val from = document.upgradeFrom ?: return
    upgradedOnOpen()?.let { asOpened = it }
    if (Upgrades.findsBlends(from)) blendsAsFeatures(told)
}

/**
 * The document read from a file of an older version, once evaluated, holding what it holds as files write it now, made
 * as the file made it ([Upgrades]); null where it was read as written now, or this is done.
 */
private fun Session.upgradedOnOpen(): Document? = document.upgradeFrom?.let { from ->
    val upgraded = document.parts.map { part ->
        if (part.link != null) {
            part to emptyList()
        } else {
            val evaluation = resultOf(part.id).evaluation
            val (linked, links) = Upgrades.linkingConstraints(Upgrades.of(part, evaluation, from), evaluation, from)
            Upgrades.tyingConstruction(linked, evaluation, from).let { (tied, ties) -> tied to links + ties }
        }
    }
    document.copy(upgradeFrom = null, parts = upgraded.map { it.first }, snapLinks = document.snapLinks + upgraded.flatMap { it.second })
}
