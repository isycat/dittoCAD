package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.runtime.Composable
import com.isycat.compose.ditto.Action
import com.isycat.compose.ditto.Menu
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.MenuLine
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
import dittocad.model.evaluation.unlinkingMirror
import dittocad.model.evaluation.whyNotUnlinkableMirror

/**
 * Unlink for what [choices] are the links of: with one, it cuts it at once; with several, it opens the list of them,
 * as its key does, each cut on its own, or all at once by [all] ([LinkChoicesMenu]).
 */
internal fun unlinkAction(session: Session, choices: List<LinkChoice>, all: () -> Unit) =
    Action(UNLINK_TITLE, Icons.Outlined.LinkOff, enabled = choices.isNotEmpty()) {
        if (choices.size > 1) session.view.choosingLink = true else choices.singleOrNull()?.cut?.invoke() ?: all()
    }

/** [content], with the list of [choices] to cut under it while one is to be chosen, and last [all] of them at once. */
@Composable
internal fun LinkChoicesMenu(session: Session, choices: List<LinkChoice>, all: () -> Unit, content: @Composable () -> Unit) = Box {
    content()
    if (session.view.choosingLink && choices.size > 1) {
        Menu({ session.view.choosingLink = false }, tag = LINK_CHOICE) {
            choices.map { choice -> MenuItem(choice.label, onClick = choice.cut) } + MenuLine + MenuItem(ALL_LINKS, onClick = all)
        }
    }
}

/** Marks each link the list of them offers, by its place in it: the last cuts them all. */
const val LINK_CHOICE = "link-choice"

/** The list's last row, which cuts every link at once. */
val ALL_LINKS: String get() = Language.spoken.allLinks()

/**
 * One link Unlink can cut on its own: what it says it is, and the cut. An element may hold several, as its instance link
 * and its features' links (owner, 2026-11-16).
 */
class LinkChoice(val label: String, val cut: () -> Unit)

/** Each link [element] holds that can be cut now: its instance link, then every link of the features inside it. */
fun Session.linkChoices(element: ElementId): List<LinkChoice> {
    val instance = part.elementsById[element]?.link?.takeIf { canUnlinkInstance(element) }?.let { link ->
        LinkChoice(Language.spoken.instanceOf2(part.element(element).name, part.element(link.source).name)) { unlinkInstance(element) }
    }
    return listOfNotNull(instance) + inside(element).flatMap(::linkChoices)
}

/** Each link of [feature]'s that can be cut now: what it reads, the handles snapped to the model, and a pattern's copies. */
fun Session.linkChoices(feature: FeatureId): List<LinkChoice> {
    val name = part.feature(feature).name
    val read = part.linksOf(feature).filter { part.unlinking(feature, it, evaluation) != null }.map { link ->
        LinkChoice(Language.spoken.follows(name, linkWords(link))) {
            change(part.unlinking(feature, link, evaluation) ?: part)
        }
    }
    val snapped = document.snapLinksOf(active, HandleOwner.Feature(feature)).map { snap ->
        LinkChoice(Language.spoken.aHandleSnappedToTheModel(name)) { changeDocument(document.unlinkingSnap(snap)) }
    }
    // A mirror follows what it reflects; unlinked, it is a copy of that of its own, standing as its image stood.
    val mirror = feature.takeIf { part.whyNotUnlinkableMirror(it) == null }?.let {
        LinkChoice(Language.spoken.reflects2(name, linkedName((part.feature(it).definition as MirrorFeature).source))) {
            change(part.unlinkingMirror(feature) ?: part)
        }
    }
    return read + snapped + copyChoices(feature) + listOfNotNull(mirror)
}

/** What [link] reads, in the words the user knows it by. */
private fun Session.linkWords(link: Link): String = when (link) {
    is Link.Sketch -> "sketch ${linkedName(link.sketch)}"
    is Link.Plane -> "plane ${linkedName(link.plane)}"
    is Link.Face -> Language.spoken.aFaceOf(linkedName(makerOf(FaceName(link.face.made))))
}

private fun Session.linkedName(feature: FeatureId): String = part.featureOrNull(feature)?.name ?: feature.value

/**
 * Unlink as its button and its key run it on what is selected: the one link cut at once; with several, the list of
 * them opened to pick which to cut (owner, 2026-11-16).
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
