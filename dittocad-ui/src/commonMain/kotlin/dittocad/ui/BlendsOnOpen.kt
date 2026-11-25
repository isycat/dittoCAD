package dittocad.ui

import dittocad.model.evaluation.withBlendsAsFeatures

/**
 * Makes the fillets and chamfers of the solids this document reads from files Fillet and Chamfer features, as one made
 * here ([withBlendsAsFeatures]), beside the engine: the document shows as read meanwhile, and the one with its features
 * takes its place as part of opening it, nothing to undo or save, where nothing was changed since.
 */
internal fun Session.blendsAsFeatures() {
    val read = document
    evaluations.runAside({ read.withBlendsAsFeatures() }) { lifted ->
        if (document === read && lifted !== read) asOpened = lifted
    }
}
