package dittocad.ui

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Carrying
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.movingAcross
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.Locating

/**
 * What carrying [item], an element with all it holds or a volume with what is its own (its sketches and what acts on it
 * alone, as a copy takes), out of the part being edited into part [to] would give (regression case 650): it stands in the
 * world where it stood, at [to]'s own level, and keeps every link it has, or it does not go and says why. A volume
 * going to a part that stands elsewhere goes inside an element named for it that stands it where it was; what was
 * written keeps how it was written wherever the two parts stand alike.
 */
fun Session.across(item: Selection, to: PartId): Carrying? {
    val values = evaluation.parameters.inScope
    val placed = joined().placements
    val place = { id: PartId -> placed[id] ?: Joining.placementOf(document, id) }
    val target = document.partsById[to]
    val pieces = levelOf(item)?.let { level ->
        // What carries the coordinates of the level it leaves, through where the parts stand, to those of the part it joins.
        piecesOf(item, place(to).inverse() after place(active) after Locating.frameOf(part, level.element, values), values)
    }
    if (target == null || pieces == null) return null
    // Every id of the part being edited that goes; an element made to hold a volume is not one of them.
    val gone = (pieces.elements.map { it.id.value }.filter { ElementId(it) in part.elementsById } + pieces.features.map { it.id.value })
        .toSet()
    val taken = target.elements.map { it.name } + target.features.map { it.name }
    val named = pieces.copy(
        elements = pieces.elements.map { if (it.parent == null) it.copy(name = freeName(it.name, taken)) else it },
        features = pieces.features.map { if (it.element == null) it.copy(name = freeName(it.name, taken)) else it },
    )
    return document.movingAcross(active, gone, named, to)
}

/** The level [item] stands at in the part being edited, an element or the part's own; null where it is neither there. */
private fun Session.levelOf(item: Selection): Level? = when (item) {
    is Selection.Element -> part.elementsById[item.id]?.let { Level(it.parent) }
    is Selection.Feature -> part.featureOrNull(item.id)?.let { Level(it.element) }
    else -> null
}

/** A level of a part: [element], or the part's own where that is null. */
private data class Level(val element: ElementId?)

/** What goes for [item], as it will stand at the other part's own level, [carry] taking it there from where it stood. */
private fun Session.piecesOf(item: Selection, carry: Transform, values: Map<String, Quantity>): Part? = when (item) {
    is Selection.Element -> {
        val inside = part.within(item.id)
        Part(
            elements = part.elements.filter { it.id in inside }.map { element ->
                element.takeIf { it.id != item.id } ?: carried(element, carry, values).copy(parent = null)
            },
            features = part.features.filter { it.element in inside },
        )
    }
    is Selection.Feature -> part.featureOrNull(item.id)?.let { feature ->
        val with = (listOf(feature) + ownedBy(feature)).sortedBy { part.features.indexOf(it) }
        if (unmoved(carry)) {
            Part(features = with.map { it.copy(element = null) })
        } else {
            val holder = carried(Element(ElementId("E${part.nextElement}"), feature.name), carry, values)
            Part(elements = listOf(holder), features = with.map { it.copy(element = holder.id) })
        }
    }
    else -> null
}

/** [element] standing where [carry] takes it from where it stands; as written where [carry] moves nothing. */
private fun carried(element: Element, carry: Transform, values: Map<String, Quantity>): Element {
    if (unmoved(carry)) return element
    val now = carry after Locating.transformOf(element, values)
    val origin = Locating.vectorOf(element.origin, Dimension.LENGTH, values)
    return element.copy(
        location = Locating.lengthsWritten(now.point(origin)),
        rotation = Locating.anglesWritten(Locating.rotationOf(now)),
    )
}

/** Whether [carry] leaves everything where it is. */
private fun unmoved(carry: Transform): Boolean = carry.point(Vec3.ZERO).length <= UNMOVED &&
    listOf(Vec3.X, Vec3.Y, Vec3.Z).all { (carry.direction(it) - it).length <= UNMOVED }

/** Carries [item] into part [to], as [across] tells it; the part it went to is then selected. Nothing where it cannot go. */
fun Session.carryAcross(item: Selection, to: PartId): Boolean {
    val moved = across(item, to) as? Carrying.To ?: return false
    changeDocument(moved.document)
    view.select(Selection.Part(to))
    return true
}

private const val UNMOVED = 1e-9
