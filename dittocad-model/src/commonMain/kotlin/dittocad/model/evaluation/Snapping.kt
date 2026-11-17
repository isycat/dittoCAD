package dittocad.model.evaluation

import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FaceReference
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/** A part dragged taken to where [joint] holds it to another part's face: every part's [placements] with it held. */
data class Snap(val joint: Joint, val placements: Map<PartId, Transform>)

/**
 * Joints inferred from geometry as a part is dragged: a face of the part come near a face of another part that it fits,
 * a flat face facing a flat face, a round face about another's axis or a ball about another's centre, takes the part
 * there, turned as little as it must be, and the joint that would hold it is what letting go offers.
 */
object Snapping {
    /**
     * Where [pull]'s part, dragged to where [document] places it now, snaps: to the nearest face of another part that one
     * of its faces fits within [reach] millimetres and a few degrees, the part then taken there as its joints and that
     * joint let it, every other part held where it is; null where no face fits near enough or the part cannot be taken
     * there. The joint is named when it is offered. Only faces of parts whose boxes come within [reach] of the part's are looked at.
     */
    fun snapped(
        document: Document,
        bodiesOf: (PartId) -> Collection<Body>,
        parameters: Map<String, Quantity>,
        pull: Pull,
        reach: Double,
        originOf: (PartId, ElementId?) -> Vec3 = { _, _ -> Vec3.ZERO },
    ): Snap? {
        val moving = pull.part
        val at = { part: PartId -> Joining.placementOf(document, part) }
        val mine = bodiesOf(moving).toList().ifEmpty { return null }
        val box = mine.map { Interference.placedBox(it.bounds, at(moving)) }.reduce { all, next -> all.union(next) }
        val joined = document.joints.flatMap { listOf(it.a, it.b) }.toSet()
        val ownFaces = mine.flatMap { body -> seen(moving, body, at(moving)) }
        val theirFaces = document.parts.map { it.id }.filter { it != moving }.flatMap { part ->
            bodiesOf(part).filter { Interference.placedBox(it.bounds, at(part)).overlaps(box, reach) }.flatMap { seen(part, it, at(part)) }
        }
        val fits = ownFaces.flatMap { one -> theirFaces.mapNotNull { other -> fitOf(one, other, reach)?.let { Triple(other, one, it) } } }
            .filter { (other, one) -> other.end !in joined || one.end !in joined }
            .sortedBy { it.third.second }
        val others = document.parts.map { it.id }.filter { it != moving }.toSet()
        return fits.take(TRIED).firstNotNullOfOrNull { (other, one, fit) ->
            val joint = Joint(UNNAMED, other.end, one.end, fit.first)
            val trying = document.copy(joints = document.joints + joint)
            val placed = Joining.dragged(trying, bodiesOf, parameters, pull, originOf, holding = others) ?: return@firstNotNullOfOrNull null
            // As far from where it was dragged as the fit was, and as a point that far from the face moves as it turns.
            val lever = at(moving).point(pull.grabbed).distanceTo(one.middle) + one.extent
            val went = placed.getValue(moving).point(pull.grabbed).distanceTo(at(moving).point(pull.grabbed))
            Snap(joint, placed).takeIf { went <= fit.second + reach + lever * ANGLE_REACH }
        }
    }

    /** A face of [part] where [at] places it: its end as a joint names it, its surface placed, its middle and how far it reaches. */
    private class Seen(val end: PartFace, val face: Face, val surface: Surface, val middle: Vec3, val extent: Double)

    /** The faces of [body] of [part] a joint can snap to, placed by [at]: flat, round and ball faces. */
    private fun seen(part: PartId, body: Body, at: Transform): List<Seen> = body.faces.mapNotNull { face ->
        if (face.surface !is Plane && face.surface !is Cylinder && face.surface !is Sphere) return@mapNotNull null
        val points = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        if (points.isEmpty()) return@mapNotNull null
        val middle = points.reduce { all, next -> all + next } * (1.0 / points.size)
        val extent = points.maxOf { it.distanceTo(middle) }
        Seen(PartFace(part, FaceReference(face.name.value)), face, face.surface.transformed(at), at.point(middle), extent)
    }

    /** How [one], of the part dragged, fits [other] within [reach], and how far it is from fitting; null where it does not. */
    private fun fitOf(one: Seen, other: Seen, reach: Double): Pair<JointKind, Double>? {
        val (a, b) = one.surface to other.surface
        return when {
            a is Plane && b is Plane -> {
                val facing = (a.frame.z dot b.frame.z) * (if (one.face.forward == other.face.forward) 1.0 else -1.0)
                val gap = abs(b.signedDistance(one.middle))
                val apart = one.middle - other.middle
                val across = (apart - b.frame.z * (apart dot b.frame.z)).length
                (JointKind.MATE to gap + (1.0 + facing) * one.extent)
                    .takeIf { facing <= -ALIGNED && gap <= reach && across <= one.extent + other.extent }
            }
            a is Cylinder && b is Cylinder -> {
                val along = abs(a.frame.z dot b.frame.z)
                val onAxis = a.frame.origin + a.frame.z * ((one.middle - a.frame.origin) dot a.frame.z)
                val off = (onAxis - b.frame.origin).let { it - b.frame.z * (it dot b.frame.z) }.length
                val apart = abs((one.middle - other.middle) dot b.frame.z)
                (JointKind.CONCENTRIC to off + (1.0 - along) * one.extent).takeIf {
                    along >= ALIGNED && off <= maxOf(reach, minOf(a.radius, b.radius)) && apart <= one.extent + other.extent + reach
                }
            }
            a is Sphere && b is Sphere -> {
                val off = a.frame.origin.distanceTo(b.frame.origin)
                (JointKind.BALL to off).takeIf { off <= maxOf(reach, minOf(a.radius, b.radius)) }
            }
            else -> null
        }
    }

    // Faces within this many degrees of fitting are turned to fit; a part dragged is turned no further than that.
    private const val SNAP_DEGREES = 15.0
    private val ALIGNED = cos(SNAP_DEGREES * PI / 180.0)

    // How far a point of a face this far from its middle moves as the face turns the most a snap turns it.
    private val ANGLE_REACH = 2.0 * kotlin.math.sin(SNAP_DEGREES * PI / 360.0)

    private const val UNNAMED = "Joint"

    // The nearest fits tried, each a solve, before the part is left where it was dragged.
    private const val TRIED = 3
}
