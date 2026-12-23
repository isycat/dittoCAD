package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.isNothing
import dittocad.model.document.locationsHeld
import dittocad.model.document.rotationsHeld

/**
 * The faces the part moves or turns from where what made them put them: those with a location or a rotation that is
 * not nothing, and those an extension or cut moves by a distance.
 */
internal fun Part.facesMoved(): Set<FaceReference> = features.filterNot { it.suppressed }.flatMapTo(LinkedHashSet()) { feature ->
    val pulled = (feature.definition as? FaceMoveFeature)?.takeUnless { isNothing(it.distance) }?.let { listOf(it.face) + it.others }
    feature.locationsHeld.filterNot { it.location.all(::isNothing) }.map { it.face } +
        feature.rotationsHeld.filterNot { isNothing(it.angle) }.map { it.face } +
        pulled.orEmpty()
}

/**
 * The first of [definition]'s edges that lay on a face of [moved], as that face and the other the edge lay between; none
 * where no edge of it lay on a moved face.
 */
internal fun movedEdgeOf(definition: BlendFeature, moved: Set<FaceReference>): Pair<FaceReference, FaceReference>? =
    definition.edges.firstNotNullOfOrNull { edge: EdgeReference ->
        when {
            edge.first in moved -> edge.first to edge.second
            edge.second in moved -> edge.second to edge.first
            else -> null
        }
    }

/**
 * Why a fillet or chamfer has no edge left where the part moved [face], which its edge lay between with [other]: the
 * two no longer meet, the move closed [other] up, or it closed [face] itself up. A face no longer there is not named,
 * as nothing can show it.
 */
internal fun edgeMovedAway(face: FaceReference, other: FaceReference, faceThere: Boolean, otherThere: Boolean): Problem = when {
    faceThere && otherThere -> Problem(
        "moved as it is, ${face.value} no longer meets ${other.value}, so the edge between them is gone",
        remedy = "move ${face.value} back until the two meet again, or pick another edge",
    )
    faceThere -> Problem(
        "moved as it is, ${face.value} has closed up the face beside it, so the edge between them is gone",
        remedy = "move ${face.value} back until that face is there again, or pick another edge",
    )
    else -> Problem(
        "a face its edge lay on was moved until it closed up, so the edge is gone",
        remedy = "move that face back until it is there again, or pick another edge",
    )
}

/**
 * Why none of [definition]'s edges is there, where [part] moved a face one of them lay on: read of the faces of that
 * edge alone, wherever they stand.
 */
internal fun Watched.movedAway(part: Part, definition: BlendFeature): Problem? {
    val (face, other) = movedEdgeOf(definition, part.facesMoved()) ?: return null
    val names = listOf(face, other).map { FaceName(it.value) }
    val on = havingStanding("faces of the edge of $definition a move took away") { _, body ->
        names.any { body.facesAnswering(it).isNotEmpty() }
    }.values.map { it.solid }
    val (faceThere, otherThere) = names.map { name -> on.any { it.facesAnswering(name).isNotEmpty() } }
    return edgeMovedAway(face, other, faceThere, otherThere)
}
