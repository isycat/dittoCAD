package dittocad.kernel.construct

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.edgesWhere
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.furthestOff
import kotlin.concurrent.Volatile

/** Counted work inside [VanishingFaces]: nearby corner faces inspected and hollow edges sampled against a moved plane. */
internal object VanishingWork {
    @Volatile
    var cornerFacesChecked: Long = 0L

    @Volatile
    var edgesChecked: Long = 0L
}

/**
 * Faces a shell's walls leave no room for, so the hollow has none of them: a round less wide than the walls are thick,
 * whose offset turns inside out, and a flat face the walls beside it close over before they reach it, as a needle's
 * small flat tip, whose cone moved in comes to its point well short of the tip moved in. The hollow is then the hollow
 * of the body with those faces taken off as Delete takes them ([Heals]): the round gives back the sharp edge it
 * rounded, the flat tip closes to where the faces round it meet. A flat face is taken off only where its own plane,
 * moved in, leaves that hollow whole on its inner side, so the hollow is the one it bounds too.
 */
internal class VanishingFaces(private val thickness: Double, private val tolerance: Tolerance) {
    /**
     * The hollow [hollowOf] makes of [body], or where it refuses a corner whose faces' offsets do not meet, of the body
     * with the faces at that corner which vanish taken off. The faces in [open] stay. The first refusal stands where no
     * such face is there, or the hollow without them is not one the faces taken off bound.
     */
    fun hollow(body: Body, open: Set<FaceName>, hollowOf: (Body) -> Body): Body {
        val first = outcomeOf { hollowOf(body) }
        val refused = (first as? Outcome.Failed)?.failure ?: return (first as Outcome.Done).value
        return without(body, emptyList(), refused, open, hollowOf) ?: throw FailureException(refused)
    }

    /**
     * The hollow of [body] with the faces that vanish at the corners [refused] names taken off, after those [gone]
     * already, again at each corner the next try refuses: each try takes off at least one face, so the tries end. Null
     * where a refusal is not of such a corner, or no face there vanishes, or the hollow is not one a flat face taken off
     * bounds.
     */
    private tailrec fun without(body: Body, gone: List<Face>, refused: Failure, open: Set<FaceName>, hollowOf: (Body) -> Body): Body? {
        if (UNMET.none { refused.message.contains(it) }) return null
        val vanishing = atCorners(body, refused).filter { it.name !in open && (isInverted(it) || isSmallFlat(it)) }
        if (vanishing.isEmpty()) return null
        val taken = Heals.deleteFaces(body, vanishing.map(Face::name).toSet(), tolerance).orNull() ?: return null
        val all = gone + vanishing
        return when (val tried = outcomeOf { hollowOf(taken) }) {
            is Outcome.Done -> tried.value.takeIf { hollow -> all.filter { it.surface is Plane }.all { bounds(it, hollow) } }
            is Outcome.Failed -> without(taken, all, tried.failure, open, hollowOf)
        }
    }

    /** The faces of [body] round the corners [refused] names, looked up via `body.facesMeeting` in O(log F + k). */
    internal fun atCorners(body: Body, refused: Failure): List<Face> {
        val found = LinkedHashSet<Face>()
        val tol = tolerance.linear
        for (at in refused.at) {
            for (face in body.facesMeeting(Aabb(at, at), tol)) {
                VanishingWork.cornerFacesChecked++
                if (face.edges.any { it.startVertex.position.distanceTo(at) <= tol || it.endVertex.position.distanceTo(at) <= tol }) {
                    found += face
                }
            }
        }
        return found.toList()
    }

    /**
     * Whether [face] is a round whose offset by the walls' thickness turns inside out: a cylinder, ball or tube bulging
     * out of the body, its surface's own normal pointing away from its middle, narrower than the walls are thick.
     */
    private fun isInverted(face: Face): Boolean {
        val radius = when (val surface = face.surface) {
            is Cylinder -> surface.radius
            is Sphere -> surface.radius
            is Torus -> surface.minor
            else -> return false
        }
        return face.forward && radius < thickness - tolerance.linear
    }

    /**
     * Whether [face] is flat and lies within a ball as wide as the walls are thick: the faces round it, moved in, may
     * close over it before it is reached.
     */
    private fun isSmallFlat(face: Face): Boolean = face.surface is Plane && face.bounds.size.length <= 2 * thickness

    /**
     * Whether flat [face]'s plane, moved in by the walls' thickness, has all of [hollow] on its inner side: each edge
     * whose box pokes past [tolerance] along [outward] is sampled via `hollow.edgesWhere` in O(log E + k).
     */
    internal fun bounds(face: Face, hollow: Body): Boolean {
        if (hollow.faces.isEmpty()) return false
        val plane = face.surface as Plane
        val outward = face.normalAt(plane.frame.origin)
        val moved = plane.frame.origin - outward * thickness
        val out = { p: Vec3 -> (p - moved) dot outward }
        val tol = tolerance.linear
        val crossing = hollow.edgesWhere { box -> maxAlong(box, moved, outward) > tol }
        for (edge in crossing) {
            VanishingWork.edgesChecked++
            val ts = List(OffsetMove.EDGE_SAMPLES + 1) { edge.start + (edge.end - edge.start) * it / OffsetMove.EDGE_SAMPLES }
            if (furthestOff(ts) { out(edge.curve.point(it)) } > tol) return false
        }
        return true
    }

    private fun maxAlong(box: Aabb, origin: Vec3, outward: Vec3): Double {
        val x = if (outward.x >= 0.0) box.maxX else box.minX
        val y = if (outward.y >= 0.0) box.maxY else box.minY
        val z = if (outward.z >= 0.0) box.maxZ else box.minZ
        return (x - origin.x) * outward.x + (y - origin.y) * outward.y + (z - origin.z) * outward.z
    }

    private companion object {
        /** The refusals of a corner whose faces' offsets do not meet, as one a vanishing face leaves. */
        val UNMET = listOf(OFFSETS_CLOSE, UNMET_CORNER, FACES_UNMET)
    }
}
