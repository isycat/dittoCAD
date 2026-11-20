package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.FaceReference
import dittocad.model.document.HandleOwner
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.centreAt
import dittocad.model.evaluation.faceMoving
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.pressingOrPulling
import dittocad.viewport.FaceKey
import kotlin.math.abs

/**
 * Faces linked to faces (Model: links): each a link made as snapping makes one, stored on the attribute it drives, the
 * second face picked following the first. Parallel: the face's rotation. At a distance or in the plane: the length of
 * the face's extension or cut. Concentric and tangent: the face's location, a point of it on a place of the other.
 */
enum class FaceLinkWay(val word: String) {
    PARALLEL("parallel"),
    DISTANCE("distance"),
    COINCIDENT("coincident"),
    CONCENTRIC("concentric"),
    TANGENT("tangent"),
}

/** The two flat faces picked, the one to link to first and the one that follows second, where neither is a tool's. */
internal fun Session.facesToLink(): Pair<FaceKey, FaceKey>? = (view.selection as? Selection.Faces)?.faces?.takeIf { faces ->
    faces.size == 2 && faces.all { it.face.surface is Plane && toolOf(it.body) == null }
}?.let { (to, moved) -> to to moved }

/** Whether two flat faces' planes are parallel, either way round. */
internal fun parallel(one: FaceKey, other: FaceKey): Boolean =
    abs(abs((one.face.surface as Plane).frame.z dot (other.face.surface as Plane).frame.z) - 1.0) <= Tolerance.DEFAULT.angular

/** The two faces picked, one of them round, the one to link to first and the one that follows second, where neither is a tool's. */
internal fun Session.roundToLink(): Pair<FaceKey, FaceKey>? = (view.selection as? Selection.Faces)?.faces?.takeIf { faces ->
    faces.size == 2 && faces.any { it.face.surface is Cylinder } &&
        faces.all { (it.face.surface is Plane || it.face.surface is Cylinder) && toolOf(it.body) == null }
}?.let { (to, moved) -> to to moved }

/** Whether two round faces' axes run the same way, so one can lie on the other's. */
internal fun alongAxes(one: FaceKey, other: FaceKey): Boolean {
    val (a, b) = (one.face.surface as? Cylinder)?.frame?.z to (other.face.surface as? Cylinder)?.frame?.z
    return a != null && b != null && (a cross b).length <= Tolerance.DEFAULT.angular
}

/** Links [moved] to [to] as [way] says, moving it there now: one edit, refused, saying why, where it cannot be made. */
internal fun Session.linkFaces(to: FaceKey, moved: FaceKey, way: FaceLinkWay) {
    when (way) {
        FaceLinkWay.DISTANCE, FaceLinkWay.COINCIDENT -> linkPlane(to, moved, way)
        FaceLinkWay.PARALLEL -> linkParallel(to, moved)
        FaceLinkWay.CONCENTRIC -> linkConcentric(to, moved)
        FaceLinkWay.TANGENT -> if (moved.face.surface is Plane) linkFlatTangent(to, moved) else linkRoundTangent(to, moved)
    }
}

/**
 * Links flat [moved] in [to]'s plane, or at the distance it is from it now: the length of [moved]'s extension or cut,
 * made where it has none, follows a place on [to], standing that distance off it.
 */
private fun Session.linkPlane(to: FaceKey, moved: FaceKey, way: FaceLinkWay) {
    val on = to.face.surface as? Plane ?: return
    if (moved.face.surface !is Plane) return
    val middle = faceMiddle(moved)
    linkArrow(to, moved, middle - on.frame.z * on.signedDistance(middle), way == FaceLinkWay.DISTANCE)
}

/** Flat [moved]'s extension or cut, made where it has none, its arrow linked to [point] on [to], standing as far off as now where [off]. */
private fun Session.linkArrow(to: FaceKey, moved: FaceKey, point: Vec3, off: Boolean) {
    val face = FaceName(moved.face.name.value)
    if (part.faceMoving(face) == null) {
        change(part.pressingOrPulling(face, UNMOVED, part.features.firstOrNull { it.id == makerOf(moved) }?.element).first)
    }
    val owner = part.faceMoving(face) ?: return
    val arrow = handlesOf(this, active, HandleOwner.Feature(owner)).firstOrNull { it.name == HandleName.DISTANCE } ?: return
    val offset = if (off) startingSize(arrow.length - arrow.lengthReaching(point)) else ""
    if (!linkingAt(owner, HandleName.DISTANCE, point, offset)) refuseLoop(to)
}

/** Flat [moved]'s rotation linked to [to]'s, so it stays parallel to it, rotated so now. */
private fun Session.linkParallel(to: FaceKey, moved: FaceKey) {
    val mover = Mover.Face(referenceOf(moved), bodyOf(moved))
    val anchor = facePointAt(active, BodyId(to.body), to.face, faceMiddle(to), evaluation.bodies) ?: return refuseLoop(to)
    val link = parallelLink(mover, anchor)
    val linked = document.linkingSnap(link)
    changeDocument(parallelFollowed(linked, link) ?: linked)
}

/** Round [moved]'s location linked so its axis runs through the centre of a rim of round [to], moved so now. */
private fun Session.linkConcentric(to: FaceKey, moved: FaceKey) {
    val axis = (moved.face.surface as? Cylinder)?.frame ?: return
    val rim = to.face.edges.mapNotNull { it.curve as? Circle }.firstOrNull() ?: return
    val centre = rim.frame.origin
    if (to.body == moved.body && insideWider(moved.face, to.face, axis.z)) {
        // Report 385: two holes of one body on one axis, the narrower running no further along it than the wider,
        // would leave the narrower's wall hanging in the wider's space.
        return refuse(
            Problem(
                "${Names.ofFace(
                    part,
                    moved.face.name.value,
                    evaluation,
                )} on the axis of ${Names.ofFace(part, to.face.name.value, evaluation)} " +
                    "would lie wholly inside the wider hole",
                remedy = "link it to another axis, or remove the narrower hole",
            ),
        )
    }
    val anchor = centreAt(active, BodyId(to.body), centre, evaluation.bodies) ?: return refuseLoop(to)
    // The point of its axis across from the centre lands on it: the face moves across its axis, not along it.
    val onAxis = axis.origin + axis.z * ((centre - axis.origin) dot axis.z)
    linkPoint(moved, onAxis, anchor, to)
}

/** Whether of holes [one] and [other], along [axis], the narrower runs no further along it than the wider. */
private fun insideWider(one: Face, other: Face, axis: Vec3): Boolean {
    fun isHole(wall: Face) = wall.edges.first().midpoint.let { at ->
        val frame = (wall.surface as Cylinder).frame
        wall.normalAt(at) dot (at - frame.origin).let { it - frame.z * (it dot frame.z) } < 0.0
    }
    if (other.surface !is Cylinder || !isHole(one) || !isHole(other)) return false
    val (narrow, wide) = listOf(one, other).sortedBy { (it.surface as Cylinder).radius }
    fun reach(wall: Face) = wall.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map { it dot axis }
    val (inner, outer) = reach(narrow) to reach(wide)
    return inner.min() >= outer.min() - Tolerance.DEFAULT.linear && inner.max() <= outer.max() + Tolerance.DEFAULT.linear
}

/** Flat [moved]'s extension or cut linked so it touches round [to] along a line, on the side it lies on now. */
private fun Session.linkFlatTangent(to: FaceKey, moved: FaceKey) {
    val round = to.face.surface as? Cylinder ?: return
    val middle = faceMiddle(moved)
    val out = moved.face.normalAt(middle).normalized()
    val onAxis = round.frame.origin + round.frame.z * ((middle - round.frame.origin) dot round.frame.z)
    val side = if (((middle - onAxis) dot out) < 0.0) out else -out
    linkArrow(to, moved, onAxis - side * round.radius, off = false)
}

/**
 * Round [moved]'s location linked so it touches [to], flat or round, along a line: its nearest line to it lands on the
 * nearest point of [to], on the side it lies on now.
 */
private fun Session.linkRoundTangent(to: FaceKey, moved: FaceKey) {
    val round = moved.face.surface as? Cylinder ?: return
    val axis = round.frame
    val (touch, target) = when (val other = to.face.surface) {
        is Plane -> {
            val foot = faceMiddle(to)
            val onAxis = axis.origin + axis.z * ((foot - axis.origin) dot axis.z)
            val away = other.frame.z.let { if (((onAxis - foot) dot it) < 0.0) -it else it }
            val touch = onAxis - away * round.radius
            touch to touch - away * ((touch - foot) dot away)
        }
        is Cylinder -> {
            val onAxis = axis.origin + axis.z * ((other.frame.origin - axis.origin) dot axis.z)
            val apart = (other.frame.origin - onAxis).let { it - axis.z * (it dot axis.z) }
            if (apart.length <= Tolerance.DEFAULT.linear) return
            val towards = apart.normalized()
            (onAxis + towards * round.radius) to (onAxis + apart - towards * other.radius)
        }
        else -> return
    }
    val anchor = facePointAt(active, BodyId(to.body), to.face, target, evaluation.bodies) ?: return refuseLoop(to)
    linkPoint(moved, touch, anchor, to)
}

/** [moved]'s location linked so its point [at], where it stands now, lands on [anchor]; moved so now. */
private fun Session.linkPoint(moved: FaceKey, at: Vec3, anchor: Anchor, to: FaceKey) {
    val mover = Mover.Face(referenceOf(moved), bodyOf(moved))
    val from = at - originOf(mover)
    val handle = SnappedHandle(active, HandleOwner.Face(mover.face, mover.body), HandleName.LOCATION, listOf(from.x, from.y, from.z))
    val link = SnapLink(handle, anchor)
    if (linkCycles(link)) return refuseLoop(to)
    val linked = document.linkingSnap(link)
    changeDocument(following(linked, link) ?: linked)
}

private fun Session.refuseLoop(to: FaceKey) {
    refuse(
        Problem("${Names.ofFace(part, to.face.name.value, evaluation)} cannot be linked to without a loop: pick another face to link to"),
    )
}

/** The body [face] is on, where it is a piece a cut split off: a link moves that piece's face alone. */
private fun Session.bodyOf(face: FaceKey): BodyId? = BodyId(face.body).takeIf { it in evaluation.derived }

private fun referenceOf(face: FaceKey) = FaceReference(face.face.name.value)

/** The link holding one of [one] and [other] at a distance from the other, where there is one. */
internal fun Session.distanceLinked(one: FaceKey, other: FaceKey): SnapLink? =
    listOf(one to other, other to one).firstNotNullOfOrNull { (moved, to) ->
        val owner = part.faceMoving(FaceName(moved.face.name.value)) ?: return@firstNotNullOfOrNull null
        document.snapLinks.lastOrNull { link ->
            link.handle.part == active && link.handle.of == HandleOwner.Feature(owner) && link.offset.isNotBlank() &&
                (link.to as? Anchor.OnFace)?.face?.made == to.face.name.value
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

private const val UNMOVED = "0 mm"
