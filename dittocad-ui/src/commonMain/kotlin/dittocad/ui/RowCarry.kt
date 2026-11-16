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
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.OrderStep
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.ScopeOrder
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.orderOf
import dittocad.model.evaluation.reparentingSketch
import dittocad.model.evaluation.unreached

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

    /** Why the row cannot go where the pointer is, between rows the dependency graph keeps it from; null where it can. */
    var held: String? by mutableStateOf(null)
        private set

    /** Where in the window [held] is said: under the row that will not take it in, or on the line it cannot go to. */
    var heldAt: Offset? by mutableStateOf(null)
        private set

    // The places last asked about while carrying, and the answers, so moves of the pointer over them ask nothing anew.
    private var asked: Pair<Drop.Beside, RowPlace?>? = null
    private var askedInto: Pair<Into, String?>? = null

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

    /** Forgets the row of [item], and the place [into] it stood for, gone from the list; carried, it is let go where it stood. */
    fun forget(item: Selection, into: Into?) {
        rows.remove(item)
        into?.let(takers::remove)
        if (carried == item) {
            over = null
            letGo()
        }
    }

    /** Takes hold of [item]'s row. */
    fun take(item: Selection) {
        carried = item
        by = Offset.Zero
        over = null
        line = null
        held = null
        heldAt = null
        asked = null
        askedInto = null
    }

    /** Pulls the carried row [by] from where it stands, the pointer being at [pointer] in the window. */
    fun pull(by: Offset, pointer: Offset) {
        val item = carried ?: return
        this.by = by
        // The middle of a row that takes things in; else the nearer half of another row.
        val taker = takers.entries.firstOrNull { (into, bounds) -> pointer in bounds.middle(into) && moved(item, into) != null }
        val unreached = taker?.key?.let { unreachedInto(item, it) }
        val near = rows.entries.firstOrNull { (row, bounds) -> row != item && pointer in bounds }?.let { (row, bounds) ->
            Drop.Beside(row, after = pointer.y > bounds.center.y)
        }
        val placing = near?.let { placeBeside(item, it) }
        val inside = taker?.key?.takeIf { unreached == null }?.let(Drop::Inside)
        over = inside ?: near?.takeIf { placing is RowPlace.To && unreached == null }
        held = unreached ?: (placing as? RowPlace.Held)?.why?.takeIf { inside == null }
        line = near?.takeIf { taker == null && placing != null }?.let(::lineOf)
        heldAt = held?.let { taker?.value?.bottomLeft ?: line?.first }
    }

    // The line a row put where [drop] says would stand on: the top or the bottom of the row it goes beside.
    private fun lineOf(drop: Drop.Beside): Pair<Offset, Float>? = rows[drop.beside]?.let { bounds ->
        Offset(bounds.left, if (drop.after) bounds.bottom else bounds.top) to bounds.width
    }

    // Why [item] cannot go [into] a row, asked once while the pointer stays on that row.
    private fun unreachedInto(item: Selection, into: Into): String? {
        val known = askedInto?.takeIf { it.first == into } ?: (into to moved(item, into)?.let(session::unreachedIn))
        askedInto = known
        return known.second
    }

    // Where [item] would go by [drop], asked once while the pointer stays on that half of that row.
    private fun placeBeside(item: Selection, drop: Drop.Beside): RowPlace? {
        val known = asked?.takeIf { it.first == drop } ?: (drop to session.place(item, drop))
        asked = known
        return known.second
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
        held = null
        heldAt = null
        asked = null
        askedInto = null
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
    is Selection.Feature -> featureOrNull(item.id)?.takeIf { it.element != into }?.let {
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
    val (sketches, volumes) = own.partition { it.definition is SketchFeature }
    val applied = evaluation.order.mapNotNull { id ->
        part.featureOrNull(id)?.let { feature ->
            if (feature.element == scope) Selection.Feature(id) else feature.element?.let(childOf::get)?.let(Selection::Element)
        }
    }.distinct()
    val rest = children.sortedWith(compareBy({ it.priority }, { it.id })).map { Selection.Element(it.id) } +
        volumes.sortedWith(compareBy({ it.priority }, { it.id })).map { Selection.Feature(it.id) }
    val appliedSet = applied.toHashSet()
    return sketches.map { Selection.Feature(it.id) } + applied + rest.filterNot { it in appliedSet }
}

/** Where a carried row would go beside another: the part as it would then be, or why it cannot go there. */
sealed interface RowPlace {
    data class To(val part: Part) : RowPlace

    /** It cannot go there: the dependency graph keeps it on its side of another, as [why] says. */
    data class Held(val why: String) : RowPlace
}

/**
 * The part with [item] put beside the row [drop] names, at its level, and every element and volume there given the
 * priority of its place in the list as it then stands; a sketch, which no order touches, only changes level. Null where
 * nothing would change, or [item] cannot go there.
 */
fun Session.placing(item: Selection, drop: Drop.Beside): Part? = (place(item, drop) as? RowPlace.To)?.part

/**
 * Where [item] put beside the row [drop] names would go: there, unless what it builds on, or what builds on it, would
 * keep it from standing there once the part is ordered again (owner report 315: dragging respects the dependency graph,
 * as every operation does). Null where nothing would change, or it cannot go to that level.
 */
fun Session.place(item: Selection, drop: Drop.Beside): RowPlace? {
    val into = part.levelOf(drop.beside) ?: return null
    val moved = (if (part.levelOf(item) == into) part else part.movingInto(item, into.element)) ?: return null
    if (part.isSketch(item)) return moved.takeIf { it != part }?.let(RowPlace::To)
    unreachedIn(moved)?.let { return RowPlace.Held(it) }
    val wanted = orderAt(into.element, item, drop) ?: return null
    val (placed, order) = moved.leastRanked(item, wanted, into.element, evaluation, placings)
    val got = order.steps.map(::rowOf).filter { it in wanted }
    val before = wanted.takeWhile { it != item }.toSet()
    val lands = got.takeWhile { it != item }.toSet()
    return when {
        item !in got || lands == before -> placed.takeIf { it != part }?.let(RowPlace::To)
        // Kept further down than it was let go: by what it builds on, the nearest above it named.
        (lands - before).isNotEmpty() -> {
            val needed = reached(stepOf(item)) { order.needs[it].orEmpty() }
            val by = got.takeWhile { it != item }.lastOrNull { it in lands - before && stepOf(it) in needed } ?: (lands - before).last()
            RowPlace.Held("${placed.nameOf(item)} comes after ${placed.nameOf(by)}, which it builds on")
        }
        // Kept further up: by what builds on it, the nearest below it named.
        else -> {
            val by = got.dropWhile { it != item }.firstOrNull { other ->
                other in before - lands && stepOf(item) in reached(stepOf(other)) { order.needs[it].orEmpty() }
            } ?: (before - lands).first()
            RowPlace.Held("${placed.nameOf(by)} builds on ${placed.nameOf(item)}, so it comes after it")
        }
    }
}

/**
 * Why [moved], the part with a row gone to another level, cannot be: something there builds on what its level would no
 * longer hold, where it did before. Null where every volume still reaches what it builds on.
 */
internal fun Session.unreachedIn(moved: Part): String? = (moved.unreached() - part.unreached()).firstOrNull()?.let { (reader, read) ->
    "${moved.nameOf(Selection.Feature(reader))} builds on ${moved.nameOf(Selection.Feature(read))}, which it could not reach from there"
}

/** [unreachedIn] as a problem of the volume that could not reach what it builds on, to be shown where that volume is. */
internal fun Session.unreachedProblem(moved: Part): Problem? = unreachedIn(moved)?.let { why ->
    Problem(why, feature = (moved.unreached() - part.unreached()).firstOrNull()?.first)
}

/**
 * Where the one row selected, an element or a volume, would go a place [up] its level or down: beside the row listed next
 * to it there, as [place] tells it. Null where no one such row is selected, or no row is listed that side of it.
 */
internal fun Session.stepped(up: Boolean): Pair<Selection, RowPlace?>? =
    neighbour(up)?.let { (item, beside) -> item to place(item, Drop.Beside(beside, after = !up)) }

/** The one row selected, with the row listed a place [up] its level, or down, that it would go past; null where none is. */
private fun Session.neighbour(up: Boolean): Pair<Selection, Selection>? {
    val item = view.selection.rows.singleOrNull()?.takeIf { it is Selection.Feature || it is Selection.Element } ?: return null
    val level = part.levelOf(item)?.takeIf { !part.isSketch(item) } ?: return null
    val rows = listed(level.element).filterNot(part::isSketch).let { all ->
        // An edit of a volume's own faces is listed with that volume, in no row of its own to stand beside.
        val ids = all.mapNotNullTo(HashSet()) { (it as? Selection.Feature)?.id }
        all.filterNot { row -> row is Selection.Feature && part.featureOrNull(row.id)?.let { editedBy(it) in ids } == true }
    }
    val beside = rows.getOrNull(rows.indexOf(item).takeIf { it >= 0 }?.let { if (up) it - 1 else it + 1 } ?: return null) ?: return null
    return item to beside
}

/**
 * Whether the one row selected has a row listed a place [up] its level, or down, to go past: asked as often as the
 * window draws its commands, so it finds the row and works out nothing of where the move would put it.
 */
fun Session.canStep(up: Boolean): Boolean = neighbour(up) != null

/**
 * Moves the one row selected a place [up] its level or down, as carrying it there does: every row of the level takes the
 * priority of its place. Where what it builds on, or what builds on it, keeps it from going there, it stays and why is
 * said.
 */
fun Session.step(up: Boolean) {
    val (item, place) = stepped(up) ?: return
    when (place) {
        is RowPlace.To -> change(place.part)
        is RowPlace.Held -> refuse(Problem(place.why, feature = (item as? Selection.Feature)?.id))
        null -> Unit
    }
}

private fun stepOf(item: Selection): OrderStep = when (item) {
    is Selection.Feature -> OrderStep.Apply(item.id)
    is Selection.Element -> OrderStep.Include(item.id)
    else -> error("only volumes and elements are ordered")
}

/** The name [item], a volume or an element, is listed by, quoted. */
private fun Part.nameOf(item: Selection): String = when (item) {
    is Selection.Feature -> featureOrNull(item.id)?.name
    is Selection.Element -> elementsById[item.id]?.name
    else -> null
}.orEmpty().let { "\"$it\"" }

/** Level [scope]'s elements and volumes as the list would show them with [item] put where [drop] says; null where unchanged. */
private fun Session.orderAt(scope: ElementId?, item: Selection, drop: Drop.Beside): List<Selection>? {
    val shown = listed(scope).filterNot(part::isSketch)
    val others = shown.filterNot { it == item }
    val at = others.indexOf(drop.beside).takeIf { it >= 0 } ?: return null
    return others.toMutableList().apply { add(if (drop.after) at + 1 else at, item) }.takeIf { it != shown }
}

/**
 * The part with [item] standing where [wanted] lists it, changing as few priorities as that takes, and its order there:
 * [item]'s own alone where one will do, else [item]'s and those after it moved up together, else every row given the
 * priority of its place. Rows whose order the user never set keep sharing a priority, so dependencies and effects still
 * decide between them, and between them and what is made later, rather than the order they stood in when a row was
 * dragged.
 */
private fun Part.leastRanked(
    item: Selection,
    wanted: List<Selection>,
    scope: ElementId?,
    evaluation: Evaluation,
    placings: Placings,
): Pair<Part, ScopeOrder> {
    val ordered = { part: Part -> placings.ordered(part, scope, evaluation) }
    val kept = { (_, order): Pair<Part, ScopeOrder> ->
        val got = order.steps.map(::rowOf).filter { it in wanted }
        got == wanted.filter { it in got }
    }
    val at = wanted.indexOf(item)
    val before = wanted.take(at).map(::priorityOf)
    val after = wanted.drop(at + 1).map(::priorityOf)
    val above = before.lastOrNull()
    val below = after.firstOrNull()
    val alone = listOfNotNull(above, below, above?.plus(1), below?.minus(1), above?.let { a -> below?.let { (a + it) / 2 } })
        .distinct().asSequence().map { priority ->
            placings.alone(this, scope, evaluation, item, priority)
        }
    val shifted = sequenceOf(above ?: ((below ?: 0) - 1)).map { floor ->
        val later = wanted.drop(at + 1).filter { priorityOf(it) >= floor }.toSet()
        ordered(withPriority(item, floor + 1).shifting(later, 2))
    }
    return (alone + shifted).firstOrNull(kept) ?: ordered(ranked(wanted))
}

/**
 * The orders a dragged row is weighed by, each place it is held over trying a few: those of the part with the row alone
 * at a priority are kept while the part and its evaluation stand, since the next place tries the same few again.
 */
internal class Placings {
    private var of: Triple<Part, ElementId?, Evaluation>? = null
    private val alone = HashMap<Pair<Selection, Int>, Pair<Part, ScopeOrder>>()

    /** How many orders were worked out, over this one's life. */
    var worked = 0
        private set

    /** [part] and the order of its scope [scope], worked out anew. */
    fun ordered(part: Part, scope: ElementId?, evaluation: Evaluation): Pair<Part, ScopeOrder> {
        worked++
        return part to part.orderOf(scope, evaluation)
    }

    /** [part] with [item] alone at [priority], and its order: kept from the last time where nothing else changed. */
    fun alone(part: Part, scope: ElementId?, evaluation: Evaluation, item: Selection, priority: Int): Pair<Part, ScopeOrder> {
        if (of?.let { it.first === part && it.second == scope && it.third === evaluation } != true) {
            of = Triple(part, scope, evaluation)
            alone.clear()
        }
        return alone.getOrPut(item to priority) { ordered(part.withPriority(item, priority), scope, evaluation) }
    }
}

// The priority [item], a volume or an element, stands at.
private fun Part.priorityOf(item: Selection): Int = when (item) {
    is Selection.Feature -> featureOrNull(item.id)?.priority
    is Selection.Element -> elementsById[item.id]?.priority
    else -> null
} ?: 0

private fun Part.withPriority(item: Selection, priority: Int): Part = when (item) {
    is Selection.Feature -> updating(item.id) { it.copy(priority = priority) }
    is Selection.Element -> copy(elements = elements.map { if (it.id == item.id) it.copy(priority = priority) else it })
    else -> this
}

// The part with each of [rows] moved [by] priorities up, keeping their order among themselves.
private fun Part.shifting(rows: Set<Selection>, by: Int): Part = rows.fold(this) { part, row ->
    part.withPriority(
        row,
        part.priorityOf(row) + by,
    )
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
private fun Part.isSketch(item: Selection): Boolean = item is Selection.Feature && featureOrNull(item.id)?.definition is SketchFeature

/** The level [item] stands at: the element it is in, or the part's own. */
private fun Part.levelOf(item: Selection): Into? = when (item) {
    is Selection.Feature -> featureOrNull(item.id)?.let { Into(it.element) }
    is Selection.Element -> elements.firstOrNull { it.id == item.id }?.let { Into(it.parent) }
    else -> null
}
