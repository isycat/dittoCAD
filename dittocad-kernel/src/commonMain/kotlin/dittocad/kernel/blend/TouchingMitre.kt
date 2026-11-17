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
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * Two blends of one kind sharing face `s` at a corner of three faces, any of them on curved faces or edges or of varying
 * radius: each touches `s` along its contact, so the two surfaces touch where those contacts cross, and their seam is
 * the branch of their meeting leaving that point, down to the edge `g` between their other faces. Two chamfers cross
 * there instead, and their seam is the branch of their crossing between the same two points. Where they reach `g`
 * unevenly, the seam ends on the nearer one's contact with its other face, and that face cuts the farther one on to
 * where it reaches `g`, as two fillets of one radius do.
 */
internal class TouchingMitre(
    private val vertex: Vertex,
    private val a: Ending,
    private val b: Ending,
    between: (Face, Face) -> Edge,
    private val tolerance: Tolerance,
) {
    private val s = listOf(a.first, a.second).single { it === b.first || it === b.second }
    private val x = other(a, s)
    private val y = other(b, s)
    private val g = between(x, y)
    private val reach = maxOf(a.size, b.size) * MITRE_REACH
    private val names = listOf(s, x, y).map(Face::name)

    private fun other(ending: Ending, face: Face) = if (face === ending.first) ending.second else ending.first

    fun joint(): Joint {
        if (convex(a) != convex(b)) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a convex and a concave blend on curved edges or of varying radius meeting at a corner are not built yet",
                listOf(vertex.position),
                names,
            )
        }
        val start = Vertex(crossing(a.contactOn(s), b.contactOn(s)))
        val onX = crossing(a.contactOn(x), g.curve)
        val onY = crossing(b.contactOn(y), g.curve)
        val (reachX, reachY) = alongG(onX) to alongG(onY)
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

    /** How far along `g` from the corner [p] lies, measured by `g`'s parameter, the way `g` leaves the corner. */
    private fun alongG(p: Vec3): Double {
        val away = if (g.startVertex === vertex) 1.0 else -1.0
        val from = g.curve.parameter(vertex.position)
        val period = g.curve.period
        val step = g.curve.parameter(p) - from
        return away * (period?.let { wrapped(step, -it / 2, it) } ?: step) * g.curve.derivative(from).length
    }

    /** Whether [ending]'s edge is convex: its contact on `s` lies behind its other face's tangent plane at the edge. */
    private fun convex(ending: Ending): Boolean {
        val contact = ending.contactOn(s).let { it.point(it.parameter(vertex.position)) }
        val foot = ending.edge.curve.let { it.point(it.parameter(contact)) }
        return (other(ending, s).normalAt(foot) dot (contact - foot)) < 0.0
    }

    private fun crossing(first: Curve, second: Curve): Vec3 = crossingNear(first, second, vertex.position, tolerance)

    /**
     * The branch of the two blends' meeting that leaves their touching point [start] towards [to], traced only about the
     * two: the surfaces may touch again further on, as a rim's torus and a straight fillet's cylinder do where both are
     * level two radii below the face they share.
     */
    private fun seam(start: Vertex, to: Vec3): Curve {
        // Chamfers do not touch where their contacts cross: they cross there, at the angle between their surfaces.
        if (a.flat && b.flat) return between(a.surface, b.surface, start.position, to, tolerance)
        val margin = Vec3(1.0, 1.0, 1.0) * (start.position.distanceTo(to) * SEAM_MARGIN)
        val low = Vec3(minOf(start.position.x, to.x), minOf(start.position.y, to.y), minOf(start.position.z, to.z)) - margin
        val high = Vec3(maxOf(start.position.x, to.x), maxOf(start.position.y, to.y), maxOf(start.position.z, to.z)) + margin
        return branchToward(
            Meeting(a.surface, b.surface),
            Touch(a.surface, b.surface, start.position),
            to - start.position,
            Aabb(low, high),
        )
    }

    /** The seam ends on [near]'s contact with its other face, which cuts [far] on to [farFoot] on `g`. */
    private fun overrun(start: Vertex, near: Ending, far: Ending, farFoot: Vec3): Joint {
        val nearFace = other(near, s)
        val farFace = other(far, s)
        val contact = near.contactOn(nearFace)
        val around = contact.parameter(vertex.position)
        val window = reach / maxOf(contact.derivative(around).length, tolerance.linear)
        val meeting = Vertex(
            curveSurfaceContact(contact, around - window, around + window, far.surface, tolerance).parameters.map(contact::point)
                .minByOrNull { it.distanceTo(vertex.position) }
                ?: fail(FailureKind.INVALID_INPUT, "two blends at a corner miss each other", listOf(vertex.position), names),
        )
        val foot = Vertex(farFoot)
        val seam = along(seam(start, meeting.position), start, meeting, vertex.position)
        val ends = listOf(meeting.position, foot.position)
        val section = sectionNear(far.surface, nearFace.surface, meeting.position, far.size, tolerance, ends)
        val cut = along(section, meeting, foot, vertex.position)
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
        const val SEAM_MARGIN = 0.5
    }
}
