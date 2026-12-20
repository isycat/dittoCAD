package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.evaluation.elementMaking
import dittocad.model.evaluation.patternHolding

/**
 * A thing a move moves (owner, 2026-11-18): a volume, by the feature that
 * makes it, an element, or a part among the document's parts. Each stands by one location and one rotation, and a move,
 * a drag, a snap, a point to point or a rotate ring sets only those; never its origin, which Set origin alone sets.
 */
sealed interface Mover {
    data class Volume(val feature: FeatureId) : Mover

    data class Element(val element: ElementId) : Mover

    data class Part(val part: PartId) : Mover

    /** A face, by its name, on [body] alone where it names one: its location and rotation, attributes of its element. */
    data class Face(val face: FaceReference, val body: BodyId? = null) : Mover
}

/**
 * The things [selection] stands for that a move can carry, each once: a part picked whole, an element, a volume's row,
 * or the volumes picked, by what makes each, an instance standing for its own; none where nothing there moves.
 */
internal fun Session.moversOf(selection: Selection = view.selection): List<Mover> = when (selection) {
    is Selection.Part -> listOf(Mover.Part(selection.id)).takeIf { movesAsPart(selection.id) }.orEmpty()
    is Selection.Element -> listOf(Mover.Element(selection.id)).takeIf { part.elementsById[selection.id]?.locked == false }.orEmpty()
    is Selection.Feature -> listOf(Mover.Volume(selection.id)).takeIf {
        evaluation.bodies.keys.any { it.creator == selection.id }
    }.orEmpty()
    is Selection.Rows -> selection.rows.flatMap { moversOf(it) }.distinct()
    is Selection.Assembly, Selection.Empty -> emptyList()
    else -> view.bodiesOf(selection).filter { toolOf(it.value) == null && it in evaluation.bodies }.sorted().map(::moverOf).distinct()
}

/** What moves volume [body]: the composite it is one solid of, the instance it stands in, or the feature that makes it. */
private fun Session.moverOf(body: BodyId): Mover = compositeOf(body)?.let { Mover.Element(it) }
    ?: part.elementMaking(body)?.takeIf { part.elementsById[it]?.link != null }?.let { Mover.Element(it) } ?: Mover.Volume(body.creator)

/**
 * Whether part [id] moves on its own: any part, the first too (regression case 654), but a pattern's copy, and the part
 * open for editing, the frame its own edit context is drawn in, where moving it would move nothing in view.
 */
private fun Session.movesAsPart(id: PartId): Boolean = document.patternHolding(id) == null && !(view.inPart && id == seenAs)

/** What [mover] is called, as a list names it. */
internal fun Session.moverName(mover: Mover): String = when (mover) {
    is Mover.Part -> document.partsById[mover.part]?.name.orEmpty()
    is Mover.Element -> part.elementsById[mover.element]?.name.orEmpty()
    is Mover.Volume -> part.featureOrNull(mover.feature)?.name.orEmpty()
    is Mover.Face -> faceMoverName(mover)
}
