package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ConstructionPick
import dittocad.model.document.FeatureId

/**
 * A construction tool open as an operation (report 607): what is picked is its inputs, each click on the model added to
 * them or taken out, in any order, and once they place something it shows as [made], recomputed as the picks change;
 * Enter or Apply makes it one edit, Escape or Cancel takes it back and puts back what was picked [before]
 * (docs/ux-standards.md §11). Its way is the one [chosen], in its panel or by the way's letter, or with none chosen the
 * first of [tool]'s ways the picks place, [shown].
 */
class ConstructTool(val tool: HoldTool, chosen: Way?, val before: Selection) {
    var chosen: Way? by mutableStateOf(chosen)
        internal set
    var shown: Way? by mutableStateOf(null)
        internal set
    var made: FeatureId? by mutableStateOf(null)

    /** The way it places by: the one chosen, or the one the picks place. */
    val way: Way? get() = chosen ?: shown

    /** What it waits for while it places nothing: its way's picks, or with none chosen, anything a way takes. */
    val needs: String get() = (chosen ?: tool.opener)?.needs.orEmpty()
}

/** Whether a construction tool can open here: in a part with no sketch and no tool open. */
internal val Session.opensConstructTool: Boolean get() = view.sketch.feature == null && !inTool

/** Whether [way] can open as an operation here: a construction way, where a construction tool can open. */
internal fun Session.opensAsOperation(way: Way): Boolean = way.usable == null && opensConstructTool

/** Opens [tool] as an operation on what is picked now, its way [chosen] or inferred, showing what it places already. */
fun Session.openConstruct(tool: HoldTool, chosen: Way?) {
    if (!opensConstructTool) return
    toolEdit.open()
    view.construct = ConstructTool(tool, chosen, view.selection)
    constructPicked()
}

/** Chooses [way] for the construction tool open, or with null, the way the picks infer; shows what it places now. */
fun Session.chooseWay(way: Way?) {
    val tool = view.construct ?: return
    tool.chosen = way
    constructPicked()
}

/** A way's letter pressed in the construction tool open chooses that way; returns whether it did (docs/ux-standards.md §3). */
internal fun Session.wayKey(keys: String): Boolean {
    val tool = view.construct ?: return false
    val way = keys.singleOrNull()?.let { key -> tool.tool.ways.firstOrNull { it.letter == key } } ?: return false
    chooseWay(way)
    return true
}

/** Shows what the open operation places from what is picked now, or nothing where that places nothing yet. */
internal fun Session.constructPicked() {
    val tool = view.construct ?: return
    val placing = when (val chosen = tool.chosen) {
        null -> inferred(tool.tool)
        else -> chosen.datum(this)?.let { chosen to it }
    }
    tool.shown = placing?.first
    val datum = placing?.second
    val made = tool.made
    when {
        datum == null -> if (made != null) {
            toolEdit.restart()
            tool.made = null
        }
        else -> shownMade(tool, checkNotNull(tool.shown), datum)
    }
}

/** [datum], placed by [way] from the picks, shown by the open operation: made, or what it shows changed; tied where the way ties it. */
private fun Session.shownMade(tool: ConstructTool, way: Way, datum: ConstructionPick) {
    val made = tool.made
    val (definition, place) = tiedMade(datum, way) ?: run {
        if (made != null) toolEdit.restart()
        tool.made = null
        return view.announce(way.needs)
    }
    if (made == null) {
        tool.made = add(way.base, definition, select = false, tied = place)
    } else {
        changeDocument(
            document.updatingPart(active) { it.updating(made) { feature -> feature.copy(definition = definition) } }
                .tying(active, made, place(made)),
        )
    }
}

/** The first of [tool]'s ways that places something from what is picked, and what it places; asked cheaply first where it can. */
private fun Session.inferred(tool: HoldTool): Pair<Way, ConstructionPick>? =
    tool.ways.firstNotNullOfOrNull { way -> way.takeIf { it.offered?.invoke(this) != false }?.datum(this)?.let { way to it } }

/** Whether a tool open takes the clicks on the model as its picks: the cut tool, a construction way's operation, or a tool waiting. */
internal val PartView.toolTakesPicks: Boolean get() = cut != null || construct != null || waiting != null

/**
 * A click on the model while an operation is open, or a tool waits for its picks: what is under it is added to its picks, or taken out where it was
 * there; what it shows itself is no pick of its own.
 */
internal fun PartView.constructClicked(pick: Pick?) {
    if (!toolTakesPicks || (pick is Pick.OnDatum && pick.feature == construct?.made)) return
    select(pick?.let(::inItsPart), adding = true)
}

/**
 * [pick] for the tool waiting: where the document is looked at whole and the tool works within a part, the part clicked is
 * opened first, the tool waiting on in it, and the pick is that part's own.
 */
private fun PartView.inItsPart(pick: Pick): Pick {
    val tool = waiting?.takeIf { !inPart && it.command.picks?.kinds?.contains(PickKind.PART) == false } ?: return pick
    val (part, own) = session.ownPick(pick) ?: return pick
    waiting = null
    enterPart(part)
    waiting = tool
    return when (own) {
        is Pick.OnFace -> Pick.OnFace(shown.asDrawn(own.key))
        is Pick.OnEdge -> Pick.OnEdge(shown.asDrawn(own.key))
        is Pick.OnVertex -> Pick.OnVertex(shown.asDrawn(own.key))
        is Pick.OnDatum -> own
    }
}

/** Makes what the open operation shows one edit, selected, its value open to type where it has one, and closes it. */
fun Session.applyConstruct() {
    val tool = view.construct ?: return
    // Waiting for its picks, there is nothing to make yet: Enter says what it waits for, never nothing (report 658).
    val made = tool.made ?: return view.announce(tool.needs)
    val way = checkNotNull(tool.way)
    // Said as the picks place it, what it is measured from included, though it is made plain and tied to them.
    val datum = way.datum(this) ?: (part.featureOrNull(made)?.definition as? ConstructionFeature)?.datum
    toolEdit.apply()
    view.construct = null
    made(made)
    // Applied, it is done: it is not opened again as a tool.
    view.lastMade = null
    view.announce(datum?.let { way.says(way.title, it) } ?: way.title)
}

/** Takes back all the open operation showed, closes it and picks again what was picked as it opened. */
fun Session.cancelConstruct() {
    val tool = view.construct ?: return
    view.construct = null
    toolEdit.cancel()
    view.select(tool.before)
}
