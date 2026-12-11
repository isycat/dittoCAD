package dittocad.ui

import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.makerOf

/**
 * The edit context a selection group's picks all lie in, its lowest: the part, in the element [element] or, with null,
 * the part itself; or, where [inPart] is false, the document looked at whole, as for a group of parts.
 */
internal data class GroupContext(val inPart: Boolean, val element: ElementId?)

/**
 * The lowest edit context that holds everything [picked] holds: each face, edge, vertex, construction item or volume
 * lies in the element the feature that made it was made in, each element row in the element holding it; the context is
 * the deepest element holding all of those, else the part. Parts, assemblies, or picks of another part's volumes are
 * held only by the document looked at whole.
 */
internal fun Session.contextOf(picked: Selection): GroupContext {
    val rows = (picked as? Selection.Rows)?.rows ?: listOf(picked)
    val elsewhere = rows.any { it is Selection.Part || it is Selection.Assembly } ||
        bodiesOf(rows).any { view.drawing.ofAnother(it) }
    if (elsewhere) return GroupContext(inPart = false, element = null)
    return GroupContext(inPart = true, element = lowestHolding(rows.flatMap { holdersOf(it) }))
}

/** The volumes the faces, edges and vertices of [rows] lie on, by their scene id. */
private fun bodiesOf(rows: List<Selection>): List<String> = rows.flatMap { row ->
    when (row) {
        is Selection.Faces -> row.faces.map { it.body }
        is Selection.Edges -> row.edges.map { it.body }
        is Selection.Vertices -> row.vertices.map { it.body }
        is Selection.Mixed -> row.faces.map { it.body } + row.edges.map { it.body } + row.vertices.map { it.body }
        else -> emptyList()
    }
}

/** The elements each pick of [row] lies in, null for the part itself. */
private fun Session.holdersOf(row: Selection): List<ElementId?> = when (row) {
    is Selection.Faces -> row.faces.map { madeIn(makerOf(it)) }
    is Selection.Edges -> row.edges.map { madeIn(lastMaker(this, it.faces)) }
    is Selection.Vertices -> row.vertices.map { madeIn(lastMaker(this, it.faces)) }
    is Selection.Mixed -> row.faces.map { madeIn(makerOf(it)) } + row.edges.map { madeIn(lastMaker(this, it.faces)) } +
        row.vertices.map { madeIn(lastMaker(this, it.faces)) } + row.datums.map(::madeIn)
    is Selection.Body -> listOf(madeIn(toolOf(row.id.value) ?: row.id.creator))
    is Selection.Bodies -> row.ids.map { madeIn(toolOf(it.value) ?: it.creator) }
    is Selection.Feature -> listOf(madeIn(row.id))
    is Selection.Element -> listOf(part.elementsById[row.id]?.parent)
    is Selection.Regions -> listOf(madeIn(row.sketch))
    is Selection.SketchedPoints -> listOf(madeIn(row.sketch))
    else -> emptyList()
}

/** The element [feature] was made in; null for the part itself, or where it is not there. */
private fun Session.madeIn(feature: FeatureId?): ElementId? = feature?.let(part::featureOrNull)?.element

/** The deepest element holding each of [elements], null standing for the part itself; null where only the part holds them all. */
private fun Session.lowestHolding(elements: List<ElementId?>): ElementId? {
    if (elements.isEmpty() || null in elements) return null
    // Each from the part down to it: what they all start with holds them all.
    val chains = elements.distinct().map { element ->
        generateSequence(element) { part.elementsById[it]?.parent }.toList().asReversed()
    }
    val shared = chains.minOf { it.size }
    val depth = (0 until shared).firstOrNull { level -> chains.any { it[level] != chains.first()[level] } } ?: shared
    return chains.first().getOrNull(depth - 1)
}

/**
 * Enters the edit context that holds all [picked] holds ([contextOf]) where another is open, [picked] then selected
 * again, as entering selects what it opens. A feature open in its own context is left as it is: a tool is never ended
 * by a group's key.
 */
internal fun Session.enterContextOf(picked: Selection) {
    if (view.operation != null) return
    val (inPart, element) = contextOf(picked)
    if (inPart == view.inPart && (!inPart || element == view.editing)) return
    if (!inPart) {
        view.enterPart(null)
    } else {
        if (!view.inPart) view.enterPart(active)
        view.enter(element)
    }
    view.select(picked)
}

/**
 * Enters the edit context group [number] was set in where another is open, and finds its picks again in what that
 * context draws, as edits made while it was not open were not followed. A feature open in its own context is left as it
 * is: a tool is never ended by a group's key.
 */
internal fun Session.enterSetContextOf(number: Int) {
    val setIn = groupOf(number)?.setIn ?: return
    if (setIn == view.context || view.operation != null) return
    view.open(setIn)
    view.follow()
}

/** Opens [context] as one step: the document looked at whole, or the part with the element and feature it names entered. */
internal fun PartView.open(context: EditContext) = steps.taking {
    if (!context.inPart) {
        enterPart(null)
    } else {
        if (!inPart) enterPart(session.active)
        enter(context.element, context.operation)
    }
}
