package dittocad.ui

import dittocad.model.document.FeatureId

/**
 * The handle of [faces]' first, each face's own handle with the feature that sizes it, that pulls them all together:
 * dragged any distance, every face moves that far along its own normal, each by what moves it alone (its own volume's
 * size, or its own extension or cut), all in one change. A number two faces of one feature set moves by both, as a
 * block's top and bottom pulled out make it taller by twice the distance; one a parameter shared by several features
 * sets moves once, as its faces already move together. It goes as far as every face can, and is locked where any is.
 */
fun pulledTogether(faces: List<Pair<Handle, FeatureId?>>): Handle {
    val lead = faces.first().first
    val terms = faces.flatMap { (handle, maker) -> (handle.moves as? Moves.Numbers)?.terms.orEmpty().map { it to maker } }
        .groupBy { (term, _) -> term.number }.values.map { setting ->
            val ofOne = setting.groupBy { (_, maker) -> maker }.values.first().map { (term, _) -> term }
            ofOne.first().copy(perMillimetre = ofOne.sumOf { it.perMillimetre })
        }
    val moved = faces.mapNotNull { (handle, _) -> handle.reach?.let { (it.start - handle.length)..(it.endInclusive - handle.length) } }
        .reduceOrNull { a, b -> maxOf(a.start, b.start)..minOf(a.endInclusive, b.endInclusive) }
    val reach = moved?.let { lead.length + it.start..lead.length + maxOf(it.start, it.endInclusive) }
    val locked = faces.firstNotNullOfOrNull { (handle, _) -> handle.locked }
    val moves = if (faces.all { (handle, _) -> handle.drags }) Moves.Numbers(terms) else lead.moves
    return lead.copying(moves = moves, reach = reach, locked = locked)
}
