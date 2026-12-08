package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.SnapLink
import dittocad.model.evaluation.frozenOf
import dittocad.model.evaluation.relinking

/** Links [feature] again through every link it was cut from, what it froze dropped. */
fun Session.relink(feature: FeatureId) = change(relinked(part, feature))

/** Links every feature in [element] and the elements inside it again, as [relink] does one. */
fun Session.relink(element: ElementId) = change(inside(element).fold(part, ::relinked))

private fun relinked(part: Part, feature: FeatureId): Part =
    part.frozenOf(feature).fold(part) { next, link -> next.relinking(feature, link) ?: next }

/**
 * Whether what is selected holds a link that can be cut now: a feature that follows a sketch, a face or a plane that
 * is there, or an element with one inside.
 */
internal fun Session.linkedSelection(): Boolean = when (val selection = view.selection) {
    // Being an instance is no link to cut: Make independent makes one a thing of its own.
    is Selection.Feature -> followsLinks(selection.id)
    is Selection.Element -> !isInstance(selection.id) && canUnlink(selection.id)
    is Selection.Body -> copyChoice(selection.id) != null
    else -> false
}

/** Whether what is selected holds a cut link it can follow again: a feature, or an element with one inside. */
internal fun Session.frozenSelection(): Boolean = when (val selection = view.selection) {
    is Selection.Feature -> isFrozen(selection.id)
    is Selection.Element -> canRelink(selection.id)
    else -> false
}

/**
 * The handles of what [link] holds that Link again waits with for a click on the model (CON-04): those it names, else
 * all that drag what it holds; null where nothing of it drags, as in another part than the one being edited.
 */
internal fun Session.handlesHeldBy(link: SnapLink): List<Handle>? = handlesOf(this, link.handle.part, link.handle.of).let { all ->
    all.filter { it.name in link.handle.names }.ifEmpty { all }.ifEmpty { null }
}

/**
 * Link again by a new pick (CON-04; Model: links): what [link] holds waits for a click on the model, which ties the
 * link part there instead of where it was tied, its offset kept; the link then brings what it holds there. The
 * heads-up names the part.
 */
fun Session.linkAgain(link: SnapLink) {
    val handles = handlesHeldBy(link) ?: return
    view.reaching = Reaching((link.handle.of as? HandleOwner.Feature)?.feature, handles.first(), handles, again = link)
}

/** What the heads-up asks while [link] waits to be linked again: a click, naming the part and what it holds. */
internal fun Session.linkAgainPrompt(link: SnapLink): String {
    val holder = (link.handle.of as? HandleOwner.Feature)?.feature?.let(::nameOf) ?: "it"
    return when (link.holds) {
        Language.spoken.locatedAt() -> Language.spoken.clickWhereIsToBeLocated(holder)
        Language.spoken.facing() -> Language.spoken.clickWhatIsToFace(holder)
        Language.spoken.aimedAt() -> Language.spoken.clickWhatIsToAimAt(holder)
        else -> Language.spoken.clickWhereToSnap(holder)
    }
}
