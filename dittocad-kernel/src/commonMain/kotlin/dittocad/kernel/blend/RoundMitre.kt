package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Touch
import dittocad.kernel.geometry.branchToward
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * Two fillets of varying radius along straight edges sharing face `s` at a corner of three planar faces: each is a cone
 * touching `s` along its contact line, so the two touch where those lines cross, and their
 * seam is the branch leaving that point into the corner, down to the edge `g` between their other faces. Where they
 * reach `g` unevenly, the seam ends on the nearer one's contact with its other face, and that face cuts the farther one
 * on to where it reaches `g`, as two fillets of one radius do.
 */
internal class RoundMitre(
    private val vertex: Vertex,
    private val a: Ending,
    private val b: Ending,
    private val between: (Face, Face) -> Edge,
    private val tolerance: Tolerance,
) {
    private val s = listOf(a.first, a.second).single { it === b.first || it === b.second }
    private val x = other(a, s)
    private val y = other(b, s)
    private val g = between(x, y)
    private val reach = maxOf(a.size, b.size) * MITRE_REACH
    private val region = Aabb(vertex.position - Vec3(reach, reach, reach), vertex.position + Vec3(reach, reach, reach))

    private fun other(ending: Ending, face: Face) = if (face === ending.first) ending.second else ending.first

    private fun line(ending: Ending, face: Face) = ending.contactOn(face) as Line

    fun joint(): Joint {
        if (convex(a, x) != convex(b, y)) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a convex and a concave fillet of varying radius meeting at a corner are not built yet",
                listOf(vertex.position),
                listOf(s, x, y).map(Face::name),
            )
        }
        val start = Vertex(meet(line(a, s), line(b, s), tolerance))
        val away = if (g.startVertex === vertex) lineOf(g).direction else -lineOf(g).direction
        val onX = meet(line(a, x), lineOf(g), tolerance)
        val onY = meet(line(b, y), lineOf(g), tolerance)
        val (reachX, reachY) = ((onX - vertex.position) dot away) to ((onY - vertex.position) dot away)
        return when {
            abs(reachX - reachY) <= tolerance.linear -> {
                val foot = Vertex(onX)
                val seam = along(seam(start, foot.position), start, foot, vertex.position)
                Joint(
                    ends = mapOf(g to foot),
                    contacts = mapOf((a.edge to s) to start, (b.edge to s) to start, (a.edge to x) to foot, (b.edge to y) to foot),
                    blendEnds = mapOf(a.edge to listOf(seam), b.edge to listOf(seam)),
                )
            }
            reachX < reachY -> overrun(start, a, b, onY)
            else -> overrun(start, b, a, onX)
        }
    }

    /** Whether [ending]'s edge is convex: its contact on `s` lies behind the plane of its other face [face]. */
    private fun convex(ending: Ending, face: Face): Boolean {
        val contact = line(ending, s).origin
        val edge = lineOf(ending.edge)
        return (outwardNormal(face) dot (contact - edge.point(edge.parameter(contact)))) < 0.0
    }

    /** The branch of the two blends' meeting that leaves their touching point [start] towards [to]. */
    private fun seam(start: Vertex, to: Vec3): Curve =
        branchToward(Meeting(a.surface, b.surface), Touch(a.surface, b.surface, start.position), to - start.position, region)

    /** The seam ends on [near]'s contact with its other face, which cuts [far] on to [farFoot] on `g`. */
    private fun overrun(start: Vertex, near: Ending, far: Ending, farFoot: Vec3): Joint {
        val nearFace = other(near, s)
        val farFace = other(far, s)
        val contact = line(near, nearFace)
        val around = contact.parameter(vertex.position)
        val meeting = Vertex(
            curveSurfaceContact(contact, around - reach, around + reach, far.surface, tolerance).parameters.map(contact::point)
                .minByOrNull { it.distanceTo(vertex.position) }
                ?: fail(
                    FailureKind.INVALID_INPUT,
                    "two fillets at a corner miss each other",
                    listOf(vertex.position),
                    listOf(s, x, y).map(Face::name),
                ),
        )
        val foot = Vertex(farFoot)
        val seam = along(seam(start, meeting.position), start, meeting, vertex.position)
        val cut = along(sectionNear(far.surface, nearFace.surface, meeting.position, far.size, tolerance), meeting, foot, vertex.position)
        return Joint(
            ends = mapOf(g to foot),
            contacts = mapOf(
                (near.edge to s) to start,
                (far.edge to s) to start,
                (near.edge to nearFace) to meeting,
                (far.edge to farFace) to foot,
            ),
            links = mapOf(nearFace to listOf(cut)),
            blendEnds = mapOf(near.edge to listOf(seam), far.edge to listOf(seam, cut)),
        )
    }

    private companion object {
        const val MITRE_REACH = 8.0
    }
}
