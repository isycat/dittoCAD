package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dittocad.model.document.BodyId
import dittocad.model.document.Carrying
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.OrderStep
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.ScopeOrder
import dittocad.model.evaluation.buildsOn
import dittocad.model.evaluation.orderOf
import dittocad.model.evaluation.reparentingSketch
import dittocad.model.evaluation.solvedFirst
import dittocad.model.evaluation.unreached

/**
 * Where a row carried in the elements panel goes: into [element], or to the part's own level where that is null; a
 * sketch's row taking a sketch carried, into [sketch]; an assembly's row taking a part or an assembly carried, into
 * [members]' level; another part's row taking an element or a volume carried, into that [part]'s own level (report 650).
 */
data class Into(val element: ElementId?, val sketch: FeatureId? = null, val members: AssemblyLevel? = null, val part: PartId? = null)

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
    private var askedAcross: Pair<Into, Carrying?>? = null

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
        askedAcross = null
    }

    /** Pulls the carried row [by] from where it stands, the pointer being at [pointer] in the window. */
    fun pull(by: Offset, pointer: Offset) {
        val item = carried ?: return
        this.by = by
        if (pulledApart(item, pointer)) return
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

    // An element or a volume held over another part's row: into that part, where it can go, else why it cannot.
    private fun pulledAcross(item: Selection, pointer: Offset): Boolean {
        val (into, bounds) = takers.entries.firstOrNull { (into, bounds) -> into.part != null && pointer in bounds } ?: return false
        val known = askedAcross?.takeIf { it.first == into } ?: (into to into.part?.let { session.across(item, it) })
        askedAcross = known
        over = Drop.Inside(into).takeIf { known.second is Carrying.To }
        line = null
        held = (known.second as? Carrying.Held)?.why
        heldAt = held?.let { bounds.bottomLeft }
        return true
    }

    // A part or an assembly carried: into an assembly's row at its middle, else beside another part's or assembly's row.
    private fun pullMember(item: Selection, pointer: Offset) {
        val taker = takers.entries.firstOrNull { (into, bounds) ->
            into.members != null && pointer in bounds.middle(into) && session.movedMember(item, into) != null
        }
        val near = rows.entries.firstOrNull { (row, bounds) -> row != item && memberOf(row) != null && pointer in bounds }
            ?.let { (row, bounds) -> Drop.Beside(row, after = pointer.y > bounds.center.y) }
        val beside = near?.takeIf { taker == null && session.besideMember(item, it) != null }
        over = taker?.key?.let(Drop::Inside) ?: beside
        line = beside?.let(::lineOf)
        held = null
        heldAt = null
    }

    // A part, an assembly or a piece carried, or a row held over another part's, each going by its own rules; else false.
    private fun pulledApart(item: Selection, pointer: Offset): Boolean = when {
        memberOf(item) != null -> true.also { pullMember(item, pointer) }
        item is Selection.Body || item is Selection.Bodies -> true.also { pullPiece(item, pointer) }
        // A half of a blend stands under its blend, as a piece under its cut.
        item is Selection.Faces -> true.also { pullPiece(item, pointer, HALF_HELD) }
        else -> pulledAcross(item, pointer)
    }

    // A piece goes nowhere, and says why wherever it is held over another row.
    private fun pullPiece(item: Selection, pointer: Offset, why: String = PIECE_HELD) {
        val near = rows.entries.firstOrNull { (row, bounds) -> row != item && pointer in bounds }
        over = null
        line = null
        held = why.takeIf { near != null }
        heldAt = near?.value?.bottomLeft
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
        if (memberOf(item) != null) {
            when (val drop = over) {
                is Drop.Inside -> session.movedMember(item, drop.into)
                is Drop.Beside -> session.besideMember(item, drop)
                null -> null
            }?.let { next ->
                session.changeDocument(next)
                session.view.select(item)
            }
        } else {
            val across = (over as? Drop.Inside)?.into?.part
            if (across != null) session.carryAcross(item, across)
            when (val drop = over?.takeIf { across == null }) {
                is Drop.Inside -> moved(item, drop.into)?.also { drop.into.element?.let(opened) }
                is Drop.Beside -> session.placing(item, drop)
                null -> null
            }?.let { next ->
                session.change(next)
                session.view.select(item)
            }
        }
        carried = null
        by = Offset.Zero
        over = null
        line = null
        held = null
        heldAt = null
        asked = null
        askedInto = null
        askedAcross = null
    }

    // An element's or a sketch's row takes things into it at its middle, leaving its top and bottom for going beside it;
    // the part's row, which nothing goes beside, takes them anywhere on it.
    private fun Rect.middle(into: Into): Rect = when {
        (into.element == null && into.sketch == null && into.members == null) || into.part != null -> this
        else -> Rect(left, top + height / EDGE_SHARE, right, bottom - height / EDGE_SHARE)
    }

    private companion object {
        // A row's top and bottom thirds place a row beside it rather than in it: only its middle takes it in.
        const val EDGE_SHARE = 3f
    }

    /**
     * The part with [item] gone [into] a row: a sketch into another sketch, where it keeps its place in the world; a
     * sketch in another, let go on the part's row, out to the part's own level as well; anything else into an element.
     */
    private fun moved(item: Selection, into: Into): Part? {
        if (into.members != null || into.part != null) return null
        val sketch = (item as? Selection.Feature)?.id?.takeIf { sketchOf(session, it) != null }
        val parent = sketch?.let { session.rowsInside()[it] }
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
    is Selection.Element -> elementsById[item.id]
        ?.takeIf { it.parent != into && (into == null || into !in within(item.id)) }
        ?.let { copy(elements = elements.map { element -> if (element.id == item.id) element.copy(parent = into) else element }) }
    else -> null
}

/**
 * Whether what is picked on the model, faces, edges or corners, lives in [item]'s row (regression case 257): made by that
 * volume, or by a volume inside that element. Its row and those of the elements round it light faintly to say where.
 */
fun Session.holdsPick(item: Selection): Boolean {
    val makers = when (val picked = view.selection) {
        is Selection.Faces -> picked.faces.map { ownerOf(it) }
        is Selection.Edges -> picked.edges.map { BodyId(it.body).creator }
        is Selection.Vertices -> picked.vertices.map { BodyId(it.body).creator }
        is Selection.Mixed ->
            picked.faces.map { ownerOf(it) } + picked.edges.map { BodyId(it.body).creator } +
                picked.vertices.map { BodyId(it.body).creator }
        else -> return false
    }.toSet()
    // A composite seen as one solid holds what is picked on it; none of its children does (owner, 2026-11-20).
    val composites = view.selection.picks.let {
        it.faces.map { f -> f.body } + it.edges.map { e -> e.body } +
            it.vertices.map { v -> v.body }
    }
        .mapNotNullTo(HashSet()) { compositeOf(BodyId(it)) }
    val hidden = { element: ElementId? -> element != null && composites.any { it != element && element in part.within(it) } }
    return when (item) {
        is Selection.Feature -> item.id in makers && composites.none { part.featureOrNull(item.id)?.element in part.within(it) }
        is Selection.Element -> !hidden(item.id) &&
            part.within(item.id).let { inside -> part.features.any { it.id in makers && it.element in inside } }
        else -> false
    }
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
 * keep it from standing there once the part is ordered again (regression case 315: dragging respects the dependency graph,
 * as every operation does). Null where nothing would change, or it cannot go to that level.
 */
fun Session.place(item: Selection, drop: Drop.Beside): RowPlace? {
    val into = part.levelOf(drop.beside, rowsInside()) ?: return null
    val moved = part.movedBeside(item, into, evaluation, rowsInside()) ?: return null
    val wanted = orderAt(into.element, item, drop) ?: return null
    val held = unreachedIn(moved) ?: moved.heldFrom(into.element, item, wanted, RowsInside.of(moved, document.snapLinks))
    return when {
        held != null -> RowPlace.Held(held)
        part.solvedFirst(item) -> placeSolvedFirst(moved, into.element, item, wanted)
        else -> placeOrdered(moved, into.element, item, wanted)
    }
}

/**
 * Why [moved], the part with a row gone to another level, cannot be: something there builds on what its level would no
 * longer hold, where it did before. Null where every volume still reaches what it builds on.
 */
internal fun Session.unreachedIn(moved: Part): String? = (moved.unreached() - part.unreached()).firstOrNull()?.let { (reader, read) ->
    Language.spoken.buildsOnWhichItCouldNot(moved.nameOf(Selection.Feature(reader)), moved.nameOf(Selection.Feature(read)))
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
    val level = part.levelOf(item, rowsInside()) ?: return null
    val inside = rowsInside()
    val rows = listings.of(part, evaluation, inside, level) {
        listed(level.element).filter { part.levelOf(it, inside) == level }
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
        is RowPlace.Held -> refuse(
            Problem(place.why, feature = (item as? Selection.Feature)?.id, remedy = Language.spoken.moveWhatHoldsItThereFirst()),
        )
        null -> Unit
    }
}

/**
 * Level [scope]'s rows as the list would show them with [item], and what lies in it, put where [drop] says, after what
 * lies in the row it goes after; null where unchanged.
 */
private fun Session.orderAt(scope: ElementId?, item: Selection, drop: Drop.Beside): List<Selection>? {
    val shown = listed(scope)
    val inside = rowsInside()
    val carried = part.featuresIn(item, inside).takeIf { item is Selection.Feature }.orEmpty()
    val going = listOf(item) + shown.filter { it is Selection.Feature && it != item && it.id in carried }
    val others = shown.filterNot(going::contains)
    val at = others.indexOf(drop.beside).takeIf { it >= 0 } ?: return null
    val beside = part.featuresIn(drop.beside, inside).takeIf { drop.beside is Selection.Feature }.orEmpty()
    val end = if (drop.after) others.indexOfLast { it == drop.beside || (it is Selection.Feature && it.id in beside) } + 1 else at
    return others.toMutableList().apply { addAll(end, going) }.takeIf { it != shown }
}

/**
 * The part with [item] standing where [wanted] lists it, changing as few priorities as that takes, and its order there:
 * [item]'s own alone where one will do, else [item]'s and those after it moved up together, else every row given the
 * priority of its place. Rows whose order the user never set keep sharing a priority, so dependencies and effects still
 * decide between them, and between them and what is made later, rather than the order they stood in when a row was
 * dragged.
 */
internal fun Part.leastRanked(
    item: Selection,
    wanted: List<Selection>,
    scope: ElementId?,
    evaluation: Evaluation,
    placings: Placings,
): Pair<Part, ScopeOrder> {
    val ordered = { part: Part -> placings.ordered(part, scope, evaluation) }
    // Each looked up in a set: a level of a thousand rows, compared list against list, was a million comparisons a try.
    val wantedSet = wanted.toHashSet()
    val kept = { (placed, order): Pair<Part, ScopeOrder> ->
        val got = placed.coherent(order, order.steps.map(::rowOf)).filter(wantedSet::contains)
        val gotSet = got.toHashSet()
        got == wanted.filter(gotSet::contains)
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

// The part with each of [rows] moved [by] priorities up, keeping their order among themselves.
private fun Part.shifting(rows: Set<Selection>, by: Int): Part = copy(
    // In one pass over the part, not one for each row shifted.
    features = features.map { if (Selection.Feature(it.id) in rows) it.copy(priority = it.priority + by) else it },
    elements = elements.map { if (Selection.Element(it.id) in rows) it.copy(priority = it.priority + by) else it },
)
