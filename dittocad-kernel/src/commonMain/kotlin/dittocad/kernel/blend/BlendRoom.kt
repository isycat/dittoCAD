package dittocad.kernel.blend

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * How far a flat face can move along its outward normal before the fillets beside it no longer fit, worked out from the
 * geometry alone, with no fillet made: where the face rounds onto a flat face beside it, and that flat face rounds on its
 * far side along a parallel straight edge, the flat face between the two fillets must stay as wide as the two fillets
 * take of it ([ThinRib] refuses them once it is not). Moving the face moves its edge across the flat face beside it, at a
 * rate its turn to that face gives, and nothing else of the flat face: a rib's side pushed in, a groove's wall pulled out.
 * Any other way the fillets could stop the face is not worked out here.
 */
object BlendRoom {
    /** An edge rounded at [radius], between the faces called [first] and [second]. */
    class Rounded(val first: FaceName, val second: FaceName, val radius: Double)

    /**
     * The distances [face] of [body] can be moved to, from where it stands, before two of [rounded] no longer fit across
     * a flat face between them: without end each way where none of them stops it.
     */
    fun of(body: Body, face: FaceName, rounded: List<Rounded>, tolerance: Tolerance = Tolerance.DEFAULT): ClosedFloatingPointRange<Double> =
        rounded.filter { face == it.first || face == it.second }.fold(UNBOUNDED) { range, near ->
            val beside = if (face == near.first) near.second else near.first
            rounded.filter { it !== near && (beside == it.first || beside == it.second) }.fold(range) { kept, far ->
                stop(body, face, near, far, tolerance)?.let { kept.cutAt(it) } ?: kept
            }
        }

    /**
     * Where moving [face] along its normal brings its edge with the flat face [near] rounds it onto too near the far edge
     * of that face, rounded as [far] says, for both fillets: null where they are not two parallel straight edges of one
     * flat face.
     */
    private fun stop(body: Body, face: FaceName, near: Rounded, far: Rounded, tolerance: Tolerance): Double? {
        val meeting = meeting(body, face, near, far) ?: return null
        val (moved, flat, edge) = Triple(meeting.moved, meeting.flat, meeting.edge)
        val (other, farEdge) = meeting.other to meeting.farEdge
        val along = (edge.curve as Line).direction.normalized()
        val off = farEdge.startVertex.position - edge.startVertex.position
        val across = off - along * (off dot along)
        val width = across.length
        val up = flat.normalAt(edge.midpoint)
        val taken = near.radius * setback(moved.normalAt(edge.midpoint), up) + far.radius * setback(other.normalAt(farEdge.midpoint), up)
        // Moved a distance s, the face's edge crosses the flat face by s over how far its normal leans that way.
        val rate = if (width > tolerance.linear) moved.normalAt(edge.midpoint) dot (across / width) else 0.0
        val parallel = ((farEdge.curve as Line).direction.normalized() cross along).length <= tolerance.angular
        val fits = width >= taken - tolerance.linear
        return ((width - taken) * rate).takeIf { parallel && fits && abs(rate) > tolerance.angular }
    }

    /** The moved face, the flat face [near] rounds it onto, the face [far] rounds that onto, and the two edges they round. */
    private data class Meeting(val moved: Face, val flat: Face, val other: Face, val edge: Edge, val farEdge: Edge)

    /** How [near] and [far] meet [face] of [body] across one flat face: null where not across a flat face from a flat face. */
    private fun meeting(body: Body, face: FaceName, near: Rounded, far: Rounded): Meeting? {
        val beside = if (face == near.first) near.second else near.first
        val moved = body.faceNamed(face)?.takeIf { it.surface is Plane }
        val flat = body.faceNamed(beside)?.takeIf { it.surface is Plane }
        val other = body.faceNamed(if (beside == far.first) far.second else far.first)?.takeIf { it !== moved }
        if (moved == null || flat == null || other == null) return null
        val edge = shared(body, moved.name, flat.name)
        val farEdge = shared(body, other.name, flat.name)
        return if (edge != null && farEdge != null) Meeting(moved, flat, other, edge, farEdge) else null
    }

    /** The single straight edge the faces called [a] and [b] of [body] share; null where they share none or several. */
    private fun shared(body: Body, a: FaceName, b: FaceName): Edge? {
        val first = body.faceNamed(a) ?: return null
        return first.edges.singleOrNull { edge -> edge.curve is Line && body.facesOn(edge).any { it.name == b } }
    }

    /** How far from their edge a ball of radius 1 touches two faces of outward normals [a] and [b]: by half the turn between them. */
    private fun setback(a: Vec3, b: Vec3): Double = (a dot b).let { sqrt((1.0 - it) / (1.0 + it)) }

    /** This range ended at [stop], on the side of nothing it lies on. */
    private fun ClosedFloatingPointRange<Double>.cutAt(stop: Double) =
        if (stop >= 0.0) start..min(endInclusive, stop) else max(start, stop)..endInclusive

    private val UNBOUNDED = Double.NEGATIVE_INFINITY..Double.POSITIVE_INFINITY
}
