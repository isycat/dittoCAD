package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.linkingSnap
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.centreAt
import dittocad.model.evaluation.faceMoving
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.pressingOrPulling
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.circleCentres
import dittocad.viewport.inPart
import dittocad.viewport.standingAlong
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
    faces.size == 2 && faces.all { it.isOn(Plane::class) && toolOf(it.body) == null }
}?.let { (to, moved) -> view.shown.asDrawn(to) to view.shown.asDrawn(moved) }

/** Whether two flat faces' planes are parallel, either way round, where they are drawn. */
internal fun parallel(one: FaceKey, other: FaceKey): Boolean =
    abs(abs(checkNotNull(one.plane).frame.z dot checkNotNull(other.plane).frame.z) - 1.0) <= Tolerance.DEFAULT.angular

/** The two faces picked, one of them round, the one to link to first and the one that follows second, where neither is a tool's. */
internal fun Session.roundToLink(): Pair<FaceKey, FaceKey>? = (view.selection as? Selection.Faces)?.faces?.takeIf { faces ->
    faces.size == 2 && faces.any { it.isOn(Cylinder::class) } &&
        faces.all { (it.isOn(Plane::class) || it.isOn(Cylinder::class)) && toolOf(it.body) == null }
}?.let { (to, moved) -> view.shown.asDrawn(to) to view.shown.asDrawn(moved) }

/** Whether two round faces' axes run the same way where they are drawn, so one can lie on the other's. */
internal fun alongAxes(one: FaceKey, other: FaceKey): Boolean {
    val (a, b) = (one.analytic as? Cylinder)?.frame?.z to (other.analytic as? Cylinder)?.frame?.z
    return a != null && b != null && (a cross b).length <= Tolerance.DEFAULT.angular
}

/**
 * Links [moved] to [to] as [way] says, moving it there now: one edit, refused, saying why, where it cannot be made. Each is
 * read where it is drawn; what is written to [moved]'s features is brought back into its part's frame.
 */
internal fun Session.linkFaces(to: FaceKey, moved: FaceKey, way: FaceLinkWay) {
    when (way) {
        FaceLinkWay.DISTANCE, FaceLinkWay.COINCIDENT -> linkPlane(to, moved, way)
        FaceLinkWay.PARALLEL -> linkParallel(to, moved)
        FaceLinkWay.CONCENTRIC -> linkConcentric(to, moved)
        FaceLinkWay.TANGENT -> if (moved.isOn(Plane::class)) linkFlatTangent(to, moved) else linkRoundTangent(to, moved)
    }
}

/**
 * Links flat [moved] in [to]'s plane, or at the distance it is from it now: the size that moves [moved], what made it or
 * its extension or cut ([linkArrow]), follows a place on [to], standing that distance off it.
 */
private fun Session.linkPlane(to: FaceKey, moved: FaceKey, way: FaceLinkWay) {
    val on = to.plane ?: return
    if (!moved.isOn(Plane::class)) return
    val middle = drawnMiddle(moved)
    linkArrow(to, moved, middle - on.frame.z * on.signedDistance(middle), way == FaceLinkWay.DISTANCE)
}

/**
 * What moves flat [moved], its arrow linked to [drawn], a point on [to] where it is drawn, standing as far off as now where
 * [off]: the size of what made it, where that moves it and would not chase itself, else its extension or cut, made where
 * it has none.
 */
private fun Session.linkArrow(to: FaceKey, moved: FaceKey, drawn: Vec3, off: Boolean) {
    val point = moved.inPart(drawn)

    fun linked(owner: FeatureId, name: String): Boolean {
        val arrow = handlesOf(this, active, HandleOwner.Feature(owner)).singleOrNull { it.name == name } ?: return false
        return linkingTo(to, owner, name, drawn, if (off) startingSize(arrow.length - arrow.lengthReaching(point)) else "")
    }
    val (maker, size) = facesMoveHandle(this, listOf(moved)) ?: (null to null)
    if (maker != null && size != null && linked(maker, size.name)) return
    val face = FaceName(moved.name.value)
    if (part.faceMoving(face, may = ::mayChange) == null) {
        change(part.pressingOrPulling(face, UNMOVED, faceMoveLevel(face)).first)
    }
    val owner = part.faceMoving(face, may = ::mayChange) ?: return
    if (!linked(owner, HandleName.DISTANCE)) refuseLoop(to)
}

/** Flat [moved]'s rotation linked to [to]'s, so it stays parallel to it, rotated so now. */
private fun Session.linkParallel(to: FaceKey, moved: FaceKey) {
    val mover = Mover.Face(referenceOf(moved), bodyOf(moved))
    val anchor = to.anchorAt(active, drawnMiddle(to), evaluation.bodies.laidOutView()) ?: return refuseLoop(to)
    val link = parallelLink(mover, anchor)
    val linked = document.linkingSnap(link)
    changeDocument(parallelFollowed(linked, link) ?: linked)
}

/** Round [moved]'s location linked so its axis runs through the centre of a rim of round [to], moved so now. */
private fun Session.linkConcentric(to: FaceKey, moved: FaceKey) {
    val axis = (moved.analytic as? Cylinder)?.frame ?: return
    val centre = to.circleCentres().firstOrNull() ?: return
    if (to.body == moved.body && insideWider(moved, to, axis.z)) {
        // Report 385: two holes of one body on one axis, the narrower running no further along it than the wider,
        // would leave the narrower's wall hanging in the wider's space.
        return refuse(
            Problem(
                "${Names.ofFace(
                    part,
                    moved.name.value,
                    evaluation,
                )} on the axis of ${Names.ofFace(part, to.name.value, evaluation)} " +
                    "would lie wholly inside the wider hole",
                remedy = Language.spoken.linkItToAnotherAxisOr(),
            ),
        )
    }
    val anchor = centreAt(active, BodyId(to.body), to.inPart(centre), evaluation.bodies.laidOutView()) ?: return refuseLoop(to)
    // The point of its axis across from the centre lands on it: the face moves across its axis, not along it.
    val onAxis = axis.origin + axis.z * ((centre - axis.origin) dot axis.z)
    linkPoint(moved, onAxis, anchor, to)
}

/**
 * Whether of holes [one] and [other], of one solid, along [drawn], a way where they are drawn, the narrower runs no further
 * along it than the wider: read where their solid stands, which they share.
 */
@OptIn(InPart::class)
private fun insideWider(one: FaceKey, other: FaceKey, drawn: Vec3): Boolean = insideWider(one.face, other.face, one.standingAlong(drawn))

// Of holes [one] and [other] of one solid, as [insideWider] says, along [axis] where the solid stands.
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
    val round = to.analytic as? Cylinder ?: return
    val middle = drawnMiddle(moved)
    val out = moved.normalAt(middle).normalized()
    val onAxis = round.frame.origin + round.frame.z * ((middle - round.frame.origin) dot round.frame.z)
    val side = if (((middle - onAxis) dot out) < 0.0) out else -out
    linkArrow(to, moved, onAxis - side * round.radius, off = false)
}

/**
 * Round [moved]'s location linked so it touches [to], flat or round, along a line: its nearest line to it lands on the
 * nearest point of [to], on the side it lies on now.
 */
private fun Session.linkRoundTangent(to: FaceKey, moved: FaceKey) {
    val round = moved.analytic as? Cylinder ?: return
    val axis = round.frame
    val (touch, target) = when (val other = to.analytic) {
        is Plane -> {
            val foot = drawnMiddle(to)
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
    val anchor = to.anchorAt(active, target, evaluation.bodies.laidOutView()) ?: return refuseLoop(to)
    linkPoint(moved, touch, anchor, to)
}

/** [moved]'s location linked so its point [drawn], where it is drawn now, lands on [anchor]; moved so now. */
private fun Session.linkPoint(moved: FaceKey, drawn: Vec3, anchor: Anchor, to: FaceKey) {
    val mover = Mover.Face(referenceOf(moved), bodyOf(moved))
    val from = moved.inPart(drawn) - originOf(mover)
    val handle = SnappedHandle(active, HandleOwner.Face(mover.face, mover.body), HandleName.LOCATION, listOf(from.x, from.y, from.z))
    val link = SnapLink(handle, anchor)
    if (linkCycles(link)) return refuseLoop(to)
    val linked = document.linkingSnap(link)
    changeDocument(following(linked, link) ?: linked)
}

private fun Session.refuseLoop(to: FaceKey) {
    refuse(
        Problem(Language.spoken.cannotBeLinkedToWithoutA(Names.ofFace(part, to.name.value, evaluation))),
    )
}

/** The body [face] is on, where it is a piece a cut split off: a link moves that piece's face alone. */
private fun Session.bodyOf(face: FaceKey): BodyId? = BodyId(face.body).takeIf { it in evaluation.derived }

private fun referenceOf(face: FaceKey) = FaceReference(face.name.value)

/** The link holding one of [one] and [other] at a distance from the other, where there is one. */
internal fun Session.distanceLinked(one: FaceKey, other: FaceKey): SnapLink? =
    listOf(one to other, other to one).firstNotNullOfOrNull { (moved, to) ->
        val owner = part.faceMoving(FaceName(moved.name.value), may = ::mayChange) ?: return@firstNotNullOfOrNull null
        document.snapLinks.lastOrNull { link ->
            link.handle.part == active && link.handle.of == HandleOwner.Feature(owner) && link.offset.isNotBlank() &&
                (link.to as? Anchor.OnFace)?.face?.made == to.name.value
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
    changeDocument(document.withOffset(link, written))
}

private const val UNMOVED = "0 mm"
