package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.kernel.math.Transform
import dittocad.model.document.AT_ORIGIN
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.UNTURNED
import dittocad.model.evaluation.inCoordinatesOf
import dittocad.model.evaluation.levelFor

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
private fun Session.shownMade(tool: ConstructTool, way: Way, datum: Datum) {
    val made = tool.made
    val tied = tiedMade(way, datum)
    when {
        made == null -> tool.made = tied?.let { (definition, place) -> add(way.base, definition, select = false, tied = place) }
            ?: add(way.base, constructionMade(datum), select = false)
        tied != null -> changeDocument(
            document.updatingPart(active) { it.updating(made) { feature -> feature.copy(definition = tied.first) } }
                .tying(active, made, tied.second(made)),
        )
        else -> changeDocument(
            document.updatingPart(active) { it.updating(made) { feature -> feature.untied(keptIn(feature.element, datum)) } }
                .let { it.copy(snapLinks = it.snapLinks.filterNot { link -> link.handle.of == HandleOwner.Feature(made) }) },
        )
    }
}

/** This construction placed by [datum]'s numbers alone, standing at its own zero, unturned. */
private fun Feature.untied(datum: Datum) = copy(definition = ConstructionFeature(datum), location = AT_ORIGIN, rotation = UNTURNED)

/** Construction geometry [datum], picked where the part's coordinates are, as made at the level a new one is made at. */
internal fun Session.constructionMade(datum: Datum): ConstructionFeature =
    ConstructionFeature(keptIn(part.levelFor(ConstructionFeature(datum), view.editing, evaluation), datum))

/** [datum], picked where the part's coordinates are, in the coordinates of [level], as its numbers are kept there. */
private fun Session.keptIn(level: ElementId?, datum: Datum): Datum =
    inCoordinatesOf(datum, evaluation.frames[level] ?: Transform.IDENTITY) { Units.written.length(it) }

/** The first of [tool]'s ways that places something from what is picked, and what it places; asked cheaply first where it can. */
private fun Session.inferred(tool: HoldTool): Pair<Way, Datum>? =
    tool.ways.firstNotNullOfOrNull { way -> way.takeIf { it.offered?.invoke(this) != false }?.datum(this)?.let { way to it } }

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
