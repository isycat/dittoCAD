package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.FaceConstraintKind
import dittocad.model.document.HandleOwner
import dittocad.model.document.SnapLink
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.faceMoving
import dittocad.model.evaluation.pressingOrPulling
import dittocad.viewport.FaceKey

/**
 * Holds flat [moved] in [held]'s plane, or at the distance it is from it now, as a link (Model: links): the length of
 * [moved]'s extension or cut, made where it has none, follows a place on [held], standing that distance off it.
 */
internal fun Session.linkHold(held: FaceKey, moved: FaceKey, holds: FaceConstraintKind) {
    val on = held.face.surface as? Plane ?: return
    if (moved.face.surface !is Plane) return
    val face = FaceName(moved.face.name.value)
    if (part.faceMoving(face) == null) {
        change(part.pressingOrPulling(face, NONE, part.features.firstOrNull { it.id == makerOf(moved) }?.element).first)
    }
    val owner = part.faceMoving(face) ?: return
    val arrow = handlesOf(this, active, HandleOwner.Feature(owner)).firstOrNull { it.name == HandleName.DISTANCE } ?: return
    val middle = faceMiddle(moved)
    val point = middle - on.frame.z * on.signedDistance(middle)
    val offset = if (holds == FaceConstraintKind.DISTANCE) startingSize(arrow.length - arrow.lengthReaching(point)) else ""
    if (!linkingAt(owner, HandleName.DISTANCE, point, offset)) {
        refuse(Problem("${Names.ofFace(part, held.face.name.value)} cannot be linked to without a loop: pick another face to hold to"))
    }
}

/** The link holding one of [one] and [other] at a distance from the other, where there is one. */
internal fun Session.distanceLinked(one: FaceKey, other: FaceKey): SnapLink? =
    listOf(one to other, other to one).firstNotNullOfOrNull { (moved, held) ->
        val owner = part.faceMoving(FaceName(moved.face.name.value)) ?: return@firstNotNullOfOrNull null
        document.snapLinks.lastOrNull { link ->
            link.handle.part == active && link.handle.of == HandleOwner.Feature(owner) && link.offset.isNotBlank() &&
                (link.to as? Anchor.OnFace)?.face?.made == held.face.name.value
        }
    }

/** [link] standing [distance] off its place, the way it stands now. */
internal fun Session.settingOffset(link: SnapLink, distance: String) {
    val plain = distance.trim().firstOrNull()?.isDigit() == true && distance.trim().all { it.isLetterOrDigit() || it in ". " }
    val written = when {
        !link.offset.trim().startsWith("-") -> distance
        plain -> "-${distance.trim()}"
        else -> "-($distance)"
    }
    changeDocument(document.copy(snapLinks = document.snapLinks.map { if (it == link) link.copy(offset = written) else it }))
}

private const val NONE = "0 mm"
