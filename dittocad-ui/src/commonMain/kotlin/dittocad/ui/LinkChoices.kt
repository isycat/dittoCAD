package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import dittocad.kernel.topology.FaceName
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Link
import dittocad.model.document.MirrorFeature
import dittocad.model.document.snapLinksOf
import dittocad.model.document.unlinkingSnap
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.unlinking
import dittocad.model.evaluation.unlinkingFeature
import dittocad.model.evaluation.unlinkingMirror
import dittocad.model.evaluation.whyNotUnlinkableMirror

/**
 * Unlink for what [choices] are the links of: with one, it cuts it at once; with several, it opens the list of them,
 * as its key does, each cut on its own, or all at once by [all].
 */
@Composable
fun UnlinkButton(session: Session, choices: List<LinkChoice>, tip: String, all: () -> Unit) = Box {
    InspectorAction(
        UNLINK_TITLE,
        Icons.Outlined.LinkOff,
        enabled = choices.isNotEmpty(),
        tip = if (choices.size > 1) "$tip, one of ${choices.size}" else tip,
        modifier = Modifier.testTag(UNLINK_BUTTON),
    ) { if (choices.size > 1) session.view.choosingLink = true else choices.singleOrNull()?.cut?.invoke() ?: all() }
    DropdownMenu(expanded = session.view.choosingLink && choices.size > 1, onDismissRequest = { session.view.choosingLink = false }) {
        ClosesOnEscape { session.view.choosingLink = false }
        choices.forEach { choice ->
            MenuRow(choice.label, {
                session.view.choosingLink = false
                choice.cut()
            }, modifier = Modifier.testTag("$LINK_CHOICE:${choice.label}"))
        }
        MenuRow(ALL_LINKS, {
            session.view.choosingLink = false
            all()
        }, modifier = Modifier.testTag("$LINK_CHOICE:$ALL_LINKS"))
    }
}

/** The tag of the inspector's Unlink button, and of each link its list offers, before the link's words. */
const val UNLINK_BUTTON = "unlink-button"
const val LINK_CHOICE = "link-choice"

/** The list's last row, which cuts every link at once. */
const val ALL_LINKS = "All links"

/**
 * One link Unlink can cut on its own: what it says it is, and the cut. An element may hold several, as its instance link
 * and its features' links.
 */
class LinkChoice(val label: String, val cut: () -> Unit)

/** Each link [element] holds that can be cut now: its instance link, then every link of the features inside it. */
fun Session.linkChoices(element: ElementId): List<LinkChoice> {
    val instance = part.elementsById[element]?.link?.takeIf { canUnlinkInstance(element) }?.let { link ->
        LinkChoice("${part.element(element).name}: instance of ${part.element(link.source).name}") { unlinkInstance(element) }
    }
    return listOfNotNull(instance) + inside(element).flatMap(::linkChoices)
}

/** Each link of [feature]'s that can be cut now: what it reads, the handles snapped to the model, and a pattern's copies. */
fun Session.linkChoices(feature: FeatureId): List<LinkChoice> {
    val name = part.feature(feature).name
    val read = part.linksOf(feature).filter { part.unlinking(feature, it, evaluation) != null }.map { link ->
        LinkChoice("$name: follows ${linkWords(link)}") {
            change(part.unlinking(feature, link, evaluation) ?: part)
        }
    }
    val snapped = document.snapLinksOf(active, HandleOwner.Feature(feature)).map { snap ->
        LinkChoice("$name: a handle snapped to the model") { changeDocument(document.unlinkingSnap(snap)) }
    }
    // A clone made for one element, edited as one with its source (report 451), unlinks into a feature of its own.
    val clone = part.feature(feature).link?.let { link ->
        LinkChoice("$name: clone of ${linkedName(link.source)}") { change(part.unlinkingFeature(feature)) }
    }
    // A mirror follows what it reflects; unlinked, it is a copy of that of its own, standing as its image stood.
    val mirror = feature.takeIf { part.whyNotUnlinkableMirror(it) == null }?.let {
        LinkChoice("$name: reflects ${linkedName((part.feature(it).definition as MirrorFeature).source)}") {
            change(part.unlinkingMirror(feature) ?: part)
        }
    }
    return read + snapped + copyChoices(feature) + listOfNotNull(clone, mirror)
}

/** What [link] reads, in the words the user knows it by. */
private fun Session.linkWords(link: Link): String = when (link) {
    is Link.Sketch -> "sketch ${linkedName(link.sketch)}"
    is Link.Plane -> "plane ${linkedName(link.plane)}"
    is Link.Face -> "a face of ${linkedName(makerOf(FaceName(link.face.made)))}"
}

private fun Session.linkedName(feature: FeatureId): String = part.featureOrNull(feature)?.name ?: feature.value

/**
 * Unlink as its button and its key run it on what is selected: the one link cut at once; with several, the list of
 * them opened to pick which to cut.
 */
fun Session.unlinkSelected() {
    val choices = when (val selection = view.selection) {
        is Selection.Feature -> linkChoices(selection.id)
        is Selection.Element -> linkChoices(selection.id)
        is Selection.Body -> listOfNotNull(copyChoice(selection.id))
        else -> emptyList()
    }
    when {
        choices.size > 1 -> view.choosingLink = true
        choices.size == 1 -> choices.single().cut()
        else -> when (val selection = view.selection) {
            is Selection.Feature -> unlink(selection.id)
            is Selection.Element -> unlink(selection.id)
            is Selection.Part -> unlinkPart(selection.id)
            is Selection.Assembly -> unlinkAssembly(selection.id)
            else -> Unit
        }
    }
}
