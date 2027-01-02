package dittocad.ui

import dittocad.model.evaluation.unlinkingFeature

/** Make independent, as menus, the palette and the key settings name it. */
val MAKE_INDEPENDENT_TITLE: String get() = Language.spoken.makeIndependent()

/**
 * Whether what is selected is an instance that can be made a thing of its own: a linked copy of a feature, as Clone for
 * each interaction makes, an element instance, a part instance or an assembly instance; or a part or an assembly
 * imported from another file, made a part of this document's own.
 */
internal fun Session.instanceSelected(): Boolean = when (val selection = view.selection) {
    is Selection.Feature -> part.featureOrNull(selection.id)?.link != null
    is Selection.Element -> canUnlinkInstance(selection.id)
    is Selection.Part -> canUnlinkPart(selection.id) || document.partsById[selection.id]?.from != null
    is Selection.Assembly -> canUnlinkAssembly(selection.id) || importsToDetach(selection.id).isNotEmpty()
    else -> false
}

/** Makes the instance selected a thing of its own, holding what it held, where it stood, and keeps it selected. */
fun Session.makeIndependent() {
    when (val selection = view.selection) {
        is Selection.Feature -> if (part.featureOrNull(selection.id)?.link != null) change(part.unlinkingFeature(selection.id))
        is Selection.Element -> if (canUnlinkInstance(selection.id)) unlinkInstance(selection.id)
        // Imported from another file, it is made a part of this document's own.
        is Selection.Part -> if (canUnlinkPart(selection.id)) unlinkPart(selection.id) else makeImportsLocal(listOf(selection.id))
        is Selection.Assembly -> if (canUnlinkAssembly(selection.id)) {
            unlinkAssembly(selection.id)
        } else {
            makeImportsLocal(importsToDetach(selection.id))
        }
        else -> Unit
    }
}
