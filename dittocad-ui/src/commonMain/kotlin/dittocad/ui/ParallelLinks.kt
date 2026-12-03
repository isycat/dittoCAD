package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.model.document.Anchor
import dittocad.model.document.Document
import dittocad.model.document.HandleOwner
import dittocad.model.document.RotationAxis
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.rotationHolderOf
import dittocad.model.document.rotationsOf
import dittocad.model.evaluation.StandingFace
import dittocad.model.evaluation.firstStanding
import dittocad.model.evaluation.laidOutView
import kotlin.math.abs
import kotlin.math.atan2

/*
 * A parallel link (Model: links): a flat face's rotation linked to another flat face, so the face stays parallel to it
 * as it moves or turns. Made as any link is, by the handle it drives, the face's rotation, reaching a place on the other
 * face; followed as links are, the face rotated by as much as it now leans off the other.
 */

/** The parallel link of [face]'s rotation to the face [to] lies on. */
internal fun Session.parallelLink(face: Mover.Face, to: Anchor.OnFace): SnapLink =
    SnapLink(SnappedHandle(active, HandleOwner.Face(face.face, face.body), listOf(HandleName.FACING)), to)

/** Whether [link] is a parallel link. */
internal val SnapLink.parallel: Boolean get() = handle.of is HandleOwner.Face && handle.names == listOf(HandleName.FACING)

/**
 * [document] with the face [link] rotates turned to be parallel to the face it is linked to, the way it nearly faces:
 * about an edge of its own along the turn, else the line it was last rotated about where that still turns it
 * so, else a line through its middle; null
 * where it is parallel already, or either face is not there or not flat.
 */
internal fun Session.parallelFollowed(document: Document, link: SnapLink): Document? {
    val owner = link.handle.of as? HandleOwner.Face ?: return null
    val mover = Mover.Face(owner.face, owner.body)
    val (own, other) = facesOf(mover, link) ?: return null
    val middle = own.middle
    val normal = own.normal.normalized()
    val facing = other.normal.normalized().let { if (it dot normal < 0.0) -it else it }
    val across = normal cross facing
    if (across.length <= PARALLEL) return null
    val axis = across.normalized()
    val angle = atan2(across.length, normal dot facing)
    val line = edgeAlong(own.face, own.on.backAlong(axis))?.let(own.on::line) ?: lastLine(mover, axis) ?: Line(middle, axis)
    // About a line set apart from the axis the turn is the same: the line runs the same way.
    return faceTurned(document, mover, line, if (line.direction dot axis < 0.0) -angle else angle)
}

/**
 * [mover]'s face and the face [link] is to, both flat, in one part, each read where its solid stands; null where either
 * is not there.
 */
private fun Session.facesOf(mover: Mover.Face, link: SnapLink): Pair<StandingFace, StandingFace>? {
    val own = faceOf(mover)?.second?.takeIf { it.face.surface is Plane }
    val to = (link.to as? Anchor.OnFace)?.takeIf { it.part == link.handle.part }
    val other = to?.face?.firstStanding(resultOf(to.part).evaluation.bodies.laidOutView())?.takeIf { it.face.surface is Plane }
    return if (own == null || other == null) null else own to other
}

/** A line along a straight edge of [face] that runs along [axis], which stays where it is as the face turns about it. */
private fun edgeAlong(face: Face, axis: Vec3): Line? = face.edges.firstOrNull { edge ->
    val along = edge.endVertex.position - edge.startVertex.position
    edge.curve is Line && along.length > 0.0 && abs(abs(along.normalized() dot axis) - 1.0) <= ALONG
}?.let { Line(it.startVertex.position, axis) }

/** The line [mover]'s face was last rotated about, in the view's coordinates, where it runs along [axis]. */
private fun Session.lastLine(mover: Mover.Face, axis: Vec3): Line? {
    val last = part.rotationHolderOf(mover.face, null, mover.body)?.rotationsOf(mover.face)?.lastOrNull()?.about as? RotationAxis.Fixed
        ?: return null
    val holder = part.rotationHolderOf(mover.face, last, mover.body) ?: return null
    val frame = dittocad.model.evaluation.Locating.frameOf(part, holder.element, evaluation.parameters.inScope)
    val (x, y, z) = last.origin
    val (a, b, c) = last.direction
    val direction = frame.direction(Vec3(a, b, c)).normalized()
    return Line(frame.point(Vec3(x, y, z)), direction).takeIf { abs(abs(direction dot axis) - 1.0) <= PARALLEL }
}

// How far apart, as the sine of the angle between them, two faces may lean and still be parallel.
private const val PARALLEL = 1e-9

// How near, as the sine of the angle between them, an edge must run along the turn's axis to turn about it.
private const val ALONG = 1e-9
