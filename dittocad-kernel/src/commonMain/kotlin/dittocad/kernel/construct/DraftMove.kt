package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * The faces [drafted] tilted by [angle] about where they cross the neutral plane [neutral], each leaning so the body
 * narrows along the plane's normal, the direction it is pulled from a mould: a flat face turns about that line, and a
 * cylinder about the pull becomes a cone, a hole's widening as it goes. Every other face keeps its surface.
 */
internal class DraftMove(
    private val drafted: Set<FaceName>,
    private val angle: Double,
    private val neutral: Frame,
    private val tolerance: Tolerance,
) : SurfaceMove {
    private val pull = neutral.z

    // A tilt moves a face along its normal by nothing at the neutral plane: corners start where they were.
    override fun distanceOf(face: Face): Double = 0.0

    override fun surfaceOf(face: Face): Surface {
        if (face.name !in drafted) return face.surface
        return when (val surface = face.surface) {
            is Plane -> tilted(face, surface)
            is Cylinder -> coned(face, surface)
            else -> fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "drafting a ${surface::class.simpleName} face is not built yet",
                faces = listOf(face.name),
            )
        }
    }

    /** [plane] turned about where it crosses the neutral plane, its outward normal leaning [angle] towards the pull. */
    private fun tilted(face: Face, plane: Plane): Plane {
        val outward = if (face.forward) plane.frame.z else -plane.frame.z
        if (abs(outward dot pull) > tolerance.angular) {
            fail(
                FailureKind.INVALID_INPUT,
                "a face drafted must run along the pull, square to the neutral plane",
                faces = listOf(face.name),
                remedy = "draft faces that stand square to the neutral plane",
            )
        }
        // The pull lies in the face, so moving its origin along the pull reaches the line it turns about.
        val pivot = plane.frame.origin - pull * ((plane.frame.origin - neutral.origin) dot pull)
        val leaned = outward * cos(angle) + pull * sin(angle)
        return Plane(Frame.fromZ(pivot, if (face.forward) leaned else -leaned, plane.frame.x))
    }

    /** [cylinder], whose axis runs along the pull, as a cone narrowing along it, or a hole's widening, by [angle]. */
    private fun coned(face: Face, cylinder: Cylinder): Cone {
        if ((cylinder.frame.z cross pull).length > tolerance.angular) {
            fail(
                FailureKind.INVALID_INPUT,
                "a round face drafted must run along the pull, its axis square to the neutral plane",
                faces = listOf(face.name),
                remedy = "draft round faces whose axis is the pull's",
            )
        }
        val foot = cylinder.frame.origin - pull * ((cylinder.frame.origin - neutral.origin) dot pull)
        // An outside narrows along the pull; a hole, whose outward normal points at its axis, widens.
        val slope = if (face.forward) -tan(angle) else tan(angle)
        return Cone(Frame.fromZ(foot, pull, cylinder.frame.x), cylinder.radius, slope)
    }

    /**
     * A smooth edge between faces a draft leaves as they were stays as it was; between a drafted face and another that
     * meet smoothly along a straight edge, as a flat side meets a rounded corner, it runs straight between its moved
     * corners. Any other is not built yet.
     */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve {
        if (a.name !in drafted && b.name !in drafted) return edge.curve
        if (edge.curve !is Line || start.distanceTo(end) <= tolerance.linear) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "drafting faces that meet smoothly along a ${edge.curve::class.simpleName} is not built yet",
                listOf(edge.midpoint),
            )
        }
        val line = Line(start, (end - start).normalized())
        val (first, second) = surfaceOf(a) to surfaceOf(b)
        val middle = (start + end) * HALF
        if (abs(first.signedDistance(middle)) > tolerance.linear || abs(second.signedDistance(middle)) > tolerance.linear ||
            (first.gradient(middle) - second.gradient(middle) * if (a.forward == b.forward) 1.0 else -1.0).length > SMOOTH_NORMALS
        ) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "drafting faces that stop meeting smoothly along a straight edge is not built yet",
                listOf(edge.midpoint),
            )
        }
        return line
    }

    private companion object {
        const val HALF = 0.5
    }
}

/**
 * The cylinders about [pull] of this body, not among [drafted], whose straight edges along the pull all lie between
 * them and drafted faces they meet smoothly, at least one: rounds a draft of the faces round them carries, as a box's rounded uprights
 * between its drafted sides. A round the draft carries may in turn carry the next.
 */
internal fun Body.roundsCarried(drafted: Set<FaceName>, pull: Vec3, tolerance: Tolerance): Set<FaceName> {
    val users = faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
    val carried = HashSet<FaceName>()
    // A drafted face, or a round already carried, meeting the round smoothly along [edge].
    val carries = { other: Face, round: Face, edge: Edge ->
        val (a, b) = round.surface.gradient(edge.midpoint).normalized() to other.surface.gradient(edge.midpoint).normalized()
        (other.name in drafted || other.name in carried) && (a cross b).length <= tolerance.angular
    }
    do {
        val more = faces.filter { face ->
            val cylinder = face.surface as? Cylinder
            val along = face.edges.filter { edge -> ((edge.curve as? Line)?.direction?.cross(pull)?.length ?: 1.0) <= tolerance.angular }
            val others = { edge: Edge -> users[edge].orEmpty().filter { it !== face } }
            face.name !in drafted && face.name !in carried && cylinder != null &&
                (cylinder.frame.z cross pull).length <= tolerance.angular && along.isNotEmpty() &&
                along.all { edge -> others(edge).isNotEmpty() && others(edge).all { carries(it, face, edge) } }
        }
        carried += more.map { it.name }
    } while (more.isNotEmpty())
    return carried
}
