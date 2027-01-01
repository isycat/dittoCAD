package dittocad.ui

import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ElementId
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.ImageFeature
import dittocad.model.document.PartId
import dittocad.model.document.snapLinksOf
import dittocad.model.document.standsAsMade
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Locating
import dittocad.model.evaluation.elementMaking
import dittocad.model.evaluation.linksOf
import dittocad.model.evaluation.patternHolding

/**
 * A thing a move moves: a volume or a construction plane, line or point, by the feature that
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
        evaluation.bodies.keys.any { it.creator == selection.id } || constructionMoves(selection.id)
    }.orEmpty()
    is Selection.Rows -> selection.rows.flatMap { moversOf(it) }.distinct()
    is Selection.Assembly, Selection.Empty -> emptyList()
    else -> view.bodiesOf(selection).filter { toolOf(it.value) == null && it in evaluation.bodies }.sorted().map(::moverOf).distinct()
}

/**
 * Whether [feature] is an image, or a construction plane, line or point a move can carry: one placed, that no link holds.
 * One linked stands where its links say, so it moves with what it is linked to until it is unlinked; an image is linked
 * only to the plane it lies in, and moves within it.
 */
private fun Session.constructionMoves(feature: FeatureId): Boolean = feature in evaluation.datums &&
    part.featureOrNull(feature)?.definition.let { it is ImageFeature || (it is ConstructionFeature && !constructionLinked(feature)) }

/** Whether a link holds construction [feature], one made by snapping or one its definition reads. */
internal fun Session.constructionLinked(feature: FeatureId): Boolean =
    part.linksOf(feature).isNotEmpty() || document.snapLinksOf(active, HandleOwner.Feature(feature)).isNotEmpty()

/** Whether [mover] is construction or an image, which makes no volume: it is neither scaled nor given an origin apart from its place. */
internal fun Session.isConstruction(mover: Mover): Boolean =
    mover is Mover.Volume && part.featureOrNull(mover.feature)?.definition?.datum != null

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

/** Whether [feature] is construction with no location of its own yet: its own numbers alone place it. */
internal fun Session.constructionAsMade(feature: FeatureId): Boolean =
    part.featureOrNull(feature)?.let { it.definition is ConstructionFeature && it.standsAsMade } == true

/**
 * Where linked construction [feature] stands now, in the coordinates its location is written in, said to the document's
 * places; null where no link holds it, or it has no place of its own numbers' to show in its stead.
 */
internal fun Session.heldPlaceOf(feature: FeatureId): String? {
    val made = part.featureOrNull(feature)?.takeIf { (it.definition as? ConstructionFeature)?.let(::originOf) != null } ?: return null
    if (!constructionLinked(feature)) return null
    val at = when (val geometry = evaluation.datums[feature] ?: return null) {
        is DatumGeometry.Plane -> geometry.frame.origin
        is DatumGeometry.Line -> geometry.origin
        is DatumGeometry.Point -> geometry.at
    }
    val scope = evaluation.frameOf(made.element)
    return Locating.lengthsWritten(scope.inverse().point(at)).joinToString { shownAt(definitionShown(it), Units.decimals) }
}

/** The rotation linked construction [feature] stands at now, said as [heldPlaceOf] says its place; null for a point, which has none. */
internal fun Session.heldRotationOf(feature: FeatureId): String? {
    if (heldPlaceOf(feature) == null || evaluation.datums[feature] is DatumGeometry.Point) return null
    val rotation = (evaluation.links.features[feature] ?: part.feature(feature)).rotation
    return rotation.joinToString { shownAt(definitionShown(it), Units.decimals) }
}
