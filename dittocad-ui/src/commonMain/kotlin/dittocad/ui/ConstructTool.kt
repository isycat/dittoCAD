package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.FeatureId

/**
 * A way of a construction tool open as an operation (report 607): what is
 * picked is its inputs, each click on the model added to them or taken out, in any order, and once they place
 * something it shows as [made], recomputed as the picks change; Enter or Apply makes it one edit, Escape or Cancel takes
 * it back and puts back what was picked [before] (docs/ux-standards.md §11).
 */
class ConstructTool(val way: Way, val before: Selection) {
    var made: FeatureId? by mutableStateOf(null)
}

/** Whether [way] can open as an operation here: a construction way, in a part with no sketch and no tool open. */
internal fun Session.opensAsOperation(way: Way): Boolean = way.usable == null && view.sketch.feature == null && !inTool

/** Opens [way] as an operation on what is picked now, showing what it places where that is enough already. */
fun Session.openConstruct(way: Way) {
    if (!opensAsOperation(way)) return
    toolEdit.open()
    view.construct = ConstructTool(way, view.selection)
    constructPicked()
}

/** Shows what the open operation places from what is picked now, or nothing where that places nothing yet. */
internal fun Session.constructPicked() {
    val tool = view.construct ?: return
    val datum = tool.way.datum(this)
    val made = tool.made
    when {
        datum == null -> if (made != null) {
            toolEdit.restart()
            tool.made = null
        }
        made == null -> tool.made = add(tool.way.base, ConstructionFeature(datum), select = false)
        else -> update(made) { it.copy(definition = ConstructionFeature(datum)) }
    }
}

/** Whether a tool open takes the clicks on the model as its picks: the cut tool, a construction way's operation, or a tool waiting. */
internal val PartView.toolTakesPicks: Boolean get() = cut != null || construct != null || waiting != null

/**
 * A click on the model while an operation is open, or a tool waits for its picks: what is under it is added to its picks, or taken out where it was
 * there; what it shows itself is no pick of its own.
 */
internal fun PartView.constructClicked(pick: Pick?) {
    if (!toolTakesPicks || (pick is Pick.OnDatum && pick.feature == construct?.made)) return
    select(pick, adding = true)
}

/** Makes what the open operation shows one edit, selected, its value open to type where it has one, and closes it. */
fun Session.applyConstruct() {
    val tool = view.construct ?: return
    // Waiting for its picks, there is nothing to make yet: Enter says what it waits for, never nothing (report 658).
    val made = tool.made ?: return view.announce(tool.way.needs.ifEmpty { tool.way.title })
    val datum = (part.featureOrNull(made)?.definition as? ConstructionFeature)?.datum
    toolEdit.apply()
    view.construct = null
    made(made)
    // Applied, it is done: it is not opened again as a tool.
    view.lastMade = null
    view.announce(datum?.let { tool.way.says(tool.way.title, it) } ?: tool.way.title)
}

/** Takes back all the open operation showed, closes it and picks again what was picked as it opened. */
fun Session.cancelConstruct() {
    val tool = view.construct ?: return
    view.construct = null
    toolEdit.cancel()
    view.select(tool.before)
}
