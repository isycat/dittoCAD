package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.evaluation.Upgrades

/**
 * The document read from a file of an older version, once evaluated, holding what it holds as files write it now, made
 * as the file made it ([Upgrades]); null where it was read as written now, or this is done.
 */
internal fun Session.upgradedOnOpen(): Document? = document.upgradeFrom?.let { from ->
    val upgraded = document.parts.map { part ->
        if (part.link != null) {
            part to emptyList()
        } else {
            val evaluation = resultOf(part.id).evaluation
            Upgrades.linkingConstraints(Upgrades.of(part, evaluation, from), evaluation, from)
        }
    }
    document.copy(upgradeFrom = null, parts = upgraded.map { it.first }, snapLinks = document.snapLinks + upgraded.flatMap { it.second })
}
