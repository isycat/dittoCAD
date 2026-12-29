package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.Carrying
import dittocad.model.document.ElementId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.ScopeOrder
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
 * Where rows carried in the elements panel can go, and what letting them go there does. A volume or an element goes into
 * an element, another part, or beside another row, everything at that level taking the order the list then shows; a part
 * or an assembly into an assembly or beside another. An element gone into is [opened] to show it.
 */
class RowMoves(private val session: Session, private val opened: (ElementId) -> Unit = {}) {
    // The place last asked about while carrying, and the answer, so moves of the pointer over it ask nothing anew.
    private var asked: Triple<List<Selection>, Drop, String?>? = null

    /** Why [items] cannot go to [drop], null where they can; [NOWHERE] where that is no place for them and nothing need be said. */
    fun refuses(items: List<Selection>, drop: Drop): String? {
        asked?.takeIf { it.first == items && it.second == drop }?.let { return it.third }
        val each = items.map { whyNot(it, drop) }
        val why = each.firstOrNull { !it.isNullOrEmpty() } ?: NOWHERE.takeIf { each.all { it == NOWHERE } }
        asked = Triple(items, drop, why)
        return why
    }

    /** Moves [items] to [drop] in their order, as one edit, and picks them there; what cannot go stays. */
    fun move(items: List<Selection>, drop: Drop) {
        asked = null
        if (refuses(items, drop) != null) return
        asked = null
        val into = (drop as? Drop.Inside)?.into?.part
        session.oneStep.of {
            var at = drop
            items.forEach { item ->
                if (whyNot(item, at) == null) moveOne(item, at)
                // Each after the one before it, so that they keep their order.
                if ((at as? Drop.Beside)?.after == true) at = Drop.Beside(item, after = true)
            }
        }
        if (into == null) session.view.select(rowsOf(items))
    }

    private fun moveOne(item: Selection, drop: Drop) {
        if (memberOf(item) != null) {
            when (drop) {
                is Drop.Inside -> session.movedMember(item, drop.into)
                is Drop.Beside -> session.besideMember(item, drop)
            }?.let(session::changeDocument)
            return
        }
        when (drop) {
            is Drop.Inside -> drop.into.part?.let { session.carryAcross(item, it) }
                ?: moved(item, drop.into)?.let { next ->
                    drop.into.element?.let(opened)
                    session.change(next)
                }
            is Drop.Beside -> session.placing(item, drop)?.let(session::change)
        }
    }

    private fun whyNot(item: Selection, drop: Drop): String? = when {
        // A piece stands under its cut, and a half of a blend under its blend: neither goes anywhere, and says why.
        item is Selection.Body || item is Selection.Bodies -> PIECE_HELD
        item is Selection.Faces -> HALF_HELD
        memberOf(item) != null -> NOWHERE.takeUnless { takesMember(item, drop) }
        drop is Drop.Beside -> when (val place = session.place(item, drop)) {
            is RowPlace.To -> null
            is RowPlace.Held -> place.why
            null -> NOWHERE
        }
        drop is Drop.Inside && drop.into.part != null -> when (val across = session.across(item, drop.into.part)) {
            is Carrying.To -> null
            is Carrying.Held -> across.why
            null -> NOWHERE
        }
        else -> moved(item, (drop as Drop.Inside).into).let { if (it == null) NOWHERE else session.unreachedIn(it) }
    }

    private fun takesMember(item: Selection, drop: Drop): Boolean = when (drop) {
        is Drop.Inside -> drop.into.members != null && session.movedMember(item, drop.into) != null
        is Drop.Beside -> session.besideMember(item, drop) != null
    }

    /**
     * The part with [item] gone [into] a row: a sketch into another sketch, where it keeps its place in the world; a
     * sketch in another, let go on the part's row, out to the part's own level as well; anything else into an element.
     */
    private fun moved(item: Selection, into: Into): Part? {
        if (into.members != null) return null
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

    companion object {
        /** Said of a place that takes nothing of what is carried, where there is nothing to explain. */
        const val NOWHERE = ""
    }
}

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
