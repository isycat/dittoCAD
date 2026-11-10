package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.reparentingSketch

/**
 * Where a row carried in the elements panel goes: into [element], or to the part's own level where that is null; a
 * sketch's row taking a sketch carried, into [sketch].
 */
data class Into(val element: ElementId?, val sketch: FeatureId? = null)

/** Where a carried row would go if let go now. */
sealed interface Drop {
    /** Into an element, or the part's own level. */
    data class Inside(val into: Into) : Drop

    /** Beside the row standing for [beside], at its level: [after] it, or before it. */
    data class Beside(val beside: Selection, val after: Boolean) : Drop
}

/**
 * A volume's or an element's row carried in the elements panel, to move what it stands for. Let go on the middle of an
 * element's row it goes into that element, on the part's row to the part's own level; let go nearer another row's top or
 * bottom it goes before or after that row, at its level, and everything there takes the order the list then shows. Only
 * a place it can go to takes it; an element it goes into is [opened] to show it.
 */
class RowCarry(private val session: Session, private val opened: (ElementId) -> Unit = {}) {
    /** What is carried, while a row is. */
    var carried: Selection? by mutableStateOf(null)
        private set

    /** How far the carried row has been pulled from where it stands. */
    var by: Offset by mutableStateOf(Offset.Zero)
        private set

    /** Where what is carried would go if it were let go now; null where nowhere would take it. */
    var over: Drop? by mutableStateOf(null)
        private set

    /** Where a row would go between others, as the line it would stand on in the window: its start and length. */
    var line: Pair<Offset, Float>? by mutableStateOf(null)
        private set

    // Where each row that can take something into it, and each row that can be carried, stands in the window.
    private val takers = HashMap<Into, Rect>()
    private val rows = HashMap<Selection, Rect>()

    /** Notes where the row standing for [into] is in the window, so it can take what is carried. */
    fun stands(into: Into, bounds: Rect) {
        takers[into] = bounds
    }

    /** Notes where the row of [item], one that can be carried, is in the window, so a carried row can go beside it. */
    fun row(item: Selection, bounds: Rect) {
        rows[item] = bounds
    }

    /** Forgets the row of [item], and the place [into] it stood for, gone from the list. */
    fun forget(item: Selection, into: Into?) {
        rows.remove(item)
        into?.let(takers::remove)
    }

    /** Takes hold of [item]'s row. */
    fun take(item: Selection) {
        carried = item
        by = Offset.Zero
        over = null
        line = null
    }

    /** Pulls the carried row [by] from where it stands, the pointer being at [pointer] in the window. */
    fun pull(by: Offset, pointer: Offset) {
        val item = carried ?: return
        this.by = by
        // The middle of a row that takes things in; else the nearer half of another row.
        val inside = takers.entries.firstOrNull { (into, bounds) ->
            pointer in bounds.middle(into) && moved(item, into) != null
        }?.key?.let(Drop::Inside)
        val beside = rows.entries.firstOrNull { (row, bounds) -> row != item && pointer in bounds }?.let { (row, bounds) ->
            Drop.Beside(row, after = pointer.y > bounds.center.y)
        }?.takeIf { session.placing(item, it) != null }
        over = inside ?: beside
        line = beside?.takeIf { inside == null }?.let { drop ->
            rows[drop.beside]?.let { bounds -> Offset(bounds.left, if (drop.after) bounds.bottom else bounds.top) to bounds.width }
        }
    }

    /** Lets go of the carried row: what it stands for goes where it is over, and is selected there. */
    fun letGo() {
        val item = carried ?: return
        when (val drop = over) {
            is Drop.Inside -> moved(item, drop.into)?.also { drop.into.element?.let(opened) }
            is Drop.Beside -> session.placing(item, drop)
            null -> null
        }?.let { next ->
            session.change(next)
            session.view.select(item)
        }
        carried = null
        by = Offset.Zero
        over = null
        line = null
    }

    // An element's or a sketch's row takes things into it at its middle, leaving its top and bottom for going beside it;
    // the part's row, which nothing goes beside, takes them anywhere on it.
    private fun Rect.middle(into: Into): Rect = when {
        into.element == null && into.sketch == null -> this
        else -> Rect(left, top + height / EDGE_SHARE, right, bottom - height / EDGE_SHARE)
    }

    private companion object {
        // An element's row's top and bottom quarters place a row beside it rather than in it.
        const val EDGE_SHARE = 4f
    }

    /**
     * The part with [item] gone [into] a row: a sketch into another sketch, where it keeps its place in the world; a
     * sketch in another, let go on the part's row, out to the part's own level as well; anything else into an element.
     */
    private fun moved(item: Selection, into: Into): Part? {
        val sketch = (item as? Selection.Feature)?.id?.takeIf { sketchOf(session, it) != null }
        val parent = sketch?.let { sketchOf(session, it)?.parent }
        return when {
            into.sketch != null -> sketch?.takeIf { it != into.sketch && parent != into.sketch }
                ?.let { session.part.reparentingSketch(it, into.sketch, session.evaluation) }
            sketch != null && parent != null && into.element == null ->
                session.part.reparentingSketch(sketch, null, session.evaluation)
            else -> session.part.movingInto(item, into.element)
        }
    }
}

/** What carries rows in the elements panel; none outside it. */
val LocalRowCarry = staticCompositionLocalOf<RowCarry?> { null }

/**
 * The part with [item], a volume or an element, moved into [into], or to the part's own level where that is null; null
 * where it is there already, it is neither, or an element would go inside itself.
 */
fun Part.movingInto(item: Selection, into: ElementId?): Part? = when (item) {
    is Selection.Feature -> features.firstOrNull { it.id == item.id }?.takeIf { it.element != into }?.let {
        updating(item.id) { feature -> feature.copy(element = into) }
    }
    is Selection.Element -> elements.firstOrNull { it.id == item.id }
        ?.takeIf { it.parent != into && (into == null || into !in within(item.id)) }
        ?.let { copy(elements = elements.map { element -> if (element.id == item.id) element.copy(parent = into) else element }) }
    else -> null
}

/**
 * Whether what is picked on the model, faces, edges or corners, lives in [item]'s row (owner report 257): made by that
 * volume, or by a volume inside that element. Its row and those of the elements round it light faintly to say where.
 */
fun Session.holdsPick(item: Selection): Boolean {
    val makers = when (val picked = view.selection) {
        is Selection.Faces -> picked.faces.map { makerOf(it.face.name) }
        is Selection.Edges -> picked.edges.map { BodyId(it.body).creator }
        is Selection.Vertices -> picked.vertices.map { BodyId(it.body).creator }
        is Selection.Mixed ->
            picked.faces.map { makerOf(it.face.name) } + picked.edges.map { BodyId(it.body).creator } +
                picked.vertices.map { BodyId(it.body).creator }
        else -> return false
    }.toSet()
    return when (item) {
        is Selection.Feature -> item.id in makers
        is Selection.Element -> part.within(item.id).let { inside -> part.features.any { it.id in makers && it.element in inside } }
        else -> false
    }
}

/**
 * What stands at level [scope] in the elements panel, in its order: the sketches first, then the elements and volumes in
 * the order they apply, an element where it is taken in, then those that do not apply, by priority.
 */
fun Session.listed(scope: ElementId?): List<Selection> {
    val children = part.elements.filter { it.parent == scope }
    val childOf = children.flatMap { child -> part.within(child.id).map { it to child.id } }.toMap()
    val own = part.features.filter { it.element == scope }
    val (sketches, volumes) = own.partition { it.definition is FeatureDefinition.Sketch }
    val applied = evaluation.order.mapNotNull { id ->
        part.features.firstOrNull { it.id == id }?.let { feature ->
            if (feature.element == scope) Selection.Feature(id) else feature.element?.let(childOf::get)?.let(Selection::Element)
        }
    }.distinct()
    val rest = children.sortedWith(compareBy({ it.priority }, { it.id })).map { Selection.Element(it.id) } +
        volumes.sortedWith(compareBy({ it.priority }, { it.id })).map { Selection.Feature(it.id) }
    return sketches.map { Selection.Feature(it.id) } + applied + rest.filterNot { it in applied }
}

/**
 * The part with [item] put beside the row [drop] names, at its level, and every element and volume there given the
 * priority of its place in the list as it then stands; a sketch, which no order touches, only changes level. Null where
 * nothing would change, or [item] cannot go there.
 */
fun Session.placing(item: Selection, drop: Drop.Beside): Part? {
    val into = part.levelOf(drop.beside) ?: return null
    val moved = (if (part.levelOf(item) == into) part else part.movingInto(item, into.element)) ?: return null
    val placed = if (part.isSketch(item)) moved else orderAt(into.element, item, drop)?.let(moved::ranked)
    return placed?.takeIf { it != part }
}

/** Level [scope]'s elements and volumes as the list would show them with [item] put where [drop] says; null where unchanged. */
private fun Session.orderAt(scope: ElementId?, item: Selection, drop: Drop.Beside): List<Selection>? {
    val shown = listed(scope).filterNot(part::isSketch)
    val others = shown.filterNot { it == item }
    val at = others.indexOf(drop.beside).takeIf { it >= 0 } ?: return null
    return others.toMutableList().apply { add(if (drop.after) at + 1 else at, item) }.takeIf { it != shown }
}

/** The part with each of [order]'s elements and volumes given the priority of its place there. */
private fun Part.ranked(order: List<Selection>): Part {
    val rank = order.withIndex().associate { (index, item) -> item to index }
    return copy(
        features = features.map { feature -> rank[Selection.Feature(feature.id)]?.let { feature.copy(priority = it) } ?: feature },
        elements = elements.map { element -> rank[Selection.Element(element.id)]?.let { element.copy(priority = it) } ?: element },
    )
}

// A sketch, which no order touches.
private fun Part.isSketch(item: Selection): Boolean =
    item is Selection.Feature && features.firstOrNull { it.id == item.id }?.definition is FeatureDefinition.Sketch

/** The level [item] stands at: the element it is in, or the part's own. */
private fun Part.levelOf(item: Selection): Into? = when (item) {
    is Selection.Feature -> features.firstOrNull { it.id == item.id }?.let { Into(it.element) }
    is Selection.Element -> elements.firstOrNull { it.id == item.id }?.let { Into(it.parent) }
    else -> null
}
