package dittocad.ui

import dittocad.model.document.Anchor
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.SketchFeature
import dittocad.model.document.SnapLink

/**
 * The row each row of a part lies inside, listed right under it a step in, found by lookup (Model: elements, links;
 * inferred, nothing stored): a sketch inside the sketch it is drawn in, and construction geometry held by links that read
 * nothing but one sketch's points inside that sketch, as a plane made on the fly through three of them (decision 6).
 * Made once for a part and its links as they are; asked by id, never by going through every row or link.
 */
class RowsInside private constructor(private val inside: Map<FeatureId, FeatureId>) {
    /** The rows lying inside each row, by its id. */
    private val within: Map<FeatureId, List<FeatureId>> by lazy { inside.entries.groupBy({ it.value }, { it.key }) }

    /** The row feature [id] lies inside; null where it lies in none. */
    operator fun get(id: FeatureId): FeatureId? = inside[id]

    /** [ids] and every row lying inside one of them, however deep. */
    fun withInside(ids: Set<FeatureId>): Set<FeatureId> {
        val found = HashSet(ids)
        val next = ArrayDeque(ids)
        while (next.isNotEmpty()) within[next.removeFirst()].orEmpty().forEach { if (found.add(it)) next += it }
        return found
    }

    override fun equals(other: Any?): Boolean = other is RowsInside && other.inside == inside

    override fun hashCode(): Int = inside.hashCode()

    companion object {
        /** Where the rows of [part] lie, [links] holding its construction where they do. */
        fun of(part: Part, links: List<SnapLink>): RowsInside {
            val sketches = part.features.mapNotNull { feature ->
                (feature.definition as? SketchFeature)?.sketch?.parent?.let { feature.id to it }
            }
            // Each feature's links, the sketches they read where they read nothing but sketches' points.
            val read = HashMap<FeatureId, MutableSet<FeatureId?>>()
            links.forEach { link ->
                val owner = (link.handle.of as? HandleOwner.Feature)?.feature?.takeIf { link.handle.part == part.id } ?: return@forEach
                read.getOrPut(owner, ::HashSet) += sketchesRead(link.to)?.singleOrNull()
            }
            val construction = read.mapNotNull { (id, sketches) ->
                sketches.singleOrNull()?.takeIf { part.featureOrNull(id)?.definition is ConstructionFeature }?.let { id to it }
            }
            return RowsInside((sketches + construction).toMap())
        }
    }
}

/** The sketches [place] reads points of, where it reads nothing else: a sketch's point, or places between or square to such. */
private fun sketchesRead(place: Anchor): Set<FeatureId>? = when (place) {
    is Anchor.Sketched -> setOf(place.sketch)
    is Anchor.Between -> place.ends.map(::sketchesRead).takeIf { null !in it }?.flatMapTo(HashSet()) { it.orEmpty() }
    is Anchor.Square -> place.places.map(::sketchesRead).takeIf { null !in it }?.flatMapTo(HashSet()) { it.orEmpty() }
    else -> null
}
