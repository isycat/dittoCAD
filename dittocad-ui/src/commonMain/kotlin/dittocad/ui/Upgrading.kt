package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.evaluation.Upgrades

/**
 * The document read from a file of an older version, once evaluated, holding what it holds as files write it now, made
 * as the file made it ([Upgrades]); null where it was read as written now, or this is done.
 */
internal fun Session.upgradedOnOpen(): Document? = document.upgradeFrom?.let { from ->
    document.copy(
        upgradeFrom = null,
        parts = document.parts.map { part -> if (part.link != null) part else Upgrades.of(part, resultOf(part.id).evaluation, from) },
    )
}
