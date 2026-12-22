package dittocad.kernel.construct

import dittocad.kernel.blend.centreAt
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

// At the tube radius the rail on the plane shrinks to a point and the round becomes a spherical triangle.
internal class PinnedResize private constructor(
    private val old: Face,
    flat: Face,
    private val ring: Face,
    contacts: List<End>,
    val rail: Edge,
    override val surface: Sphere,
) : RoundAnew,
    RoundAnew.Made {
    private val centre = surface.frame.origin
    private val ends = contacts.associate { it.name to it.point }
    private val sections: Map<Curve, Vec3> = contacts.associate { it.curve to it.point }
    override val face = old.name
    override val turned = !old.forward
    override val distance = -surface.signedDistance(rail.midpoint)
    override val spine: Curve? = null
    private val foot = footNear(centre, flat.surface)
    private val corners = ends + (flat.name to foot)

    override fun touches(face: Face): Boolean = face.name == ring.name || face.name in ends

    override fun made(placing: RoundAnew.Placing): RoundAnew.Made = this

    override fun gone(p: Vec3): Vec3 = surface.gradient(p) * -surface.signedDistance(p)

    // The collapsed rail takes precedence over a section end at the same corner.
    fun corner(faces: List<Face>): Vec3? = faces.mapNotNull { corners[it.name] }.maxByOrNull { it == foot }

    override fun footNear(p: Vec3, on: Surface, beside: Curve?): Vec3 = centre - on.gradient(centre) * on.signedDistance(centre)

    override fun section(edge: Edge, beside: Curve?): Curve {
        val end = sections.getValue(edge.curve)
        return arc(edge, (foot - centre) cross (end - centre))
    }

    override fun touching(edge: Edge, beside: Face, on: Surface): Curve {
        val (a, b) = if (beside.name == ring.name) ends.values.toList() else listOf(foot, ends.getValue(beside.name))
        return arc(edge, (a - centre) cross (b - centre))
    }

    private fun arc(edge: Edge, axis: Vec3): Circle {
        val along = edge.curve.derivative((edge.start + edge.end) / 2)
        val forward = ((axis cross (edge.midpoint - centre)) dot along) > 0.0
        return Circle(Frame.fromZ(centre, (if (forward) axis else -axis).normalized()), surface.radius)
    }

    private class End(val curve: Circle, val name: FaceName, val point: Vec3)

    private class Support(val flat: Face, val ring: Face, val rail: Edge, val rim: Edge) {
        val torus = ring.surface as Torus
        val normal = flat.normalAt(rail.midpoint)

        fun centre(radius: Double, tolerance: Tolerance): Vec3? {
            if (abs(torus.minor - radius) > tolerance.linear) return null
            val near = rail.midpoint
            val origin = torus.frame.origin
            return torus.centreAt(flat.surface as Plane, normal, -radius, near, tolerance)
                ?.takeIf { ((it - origin) dot (near - origin)) > 0.0 }
        }

        fun contact(centre: Vec3, wall: Face, radius: Double, tolerance: Tolerance): Vec3? {
            val gap = wall.surface.signedDistance(centre)
            if (abs(abs(gap) - radius) > tolerance.linear) return null
            val point = centre - wall.surface.gradient(centre) * gap
            return point.takeIf { abs(torus.signedDistance(it)) <= tolerance.linear }
        }
    }

    private class Junction(
        val body: Body,
        val old: Face,
        val support: Support,
        val centre: Vec3,
        val radius: Double,
        val tolerance: Tolerance,
    ) {
        fun make(asked: Map<FaceName, Round>): PinnedResize? {
            val cuts = old.edges.filter { it !== support.rail && it !== support.rim }
            val ends = cuts.mapNotNull { end(it, asked) }
            if (cuts.size != 2 || ends.size != 2 || ends.first().name == ends.last().name) return null
            val (one, other) = ends.map { (it.point - centre).normalized() }
            val sum = one + other + support.normal
            if (abs((one cross other) dot support.normal) <= tolerance.angular || sum.length <= tolerance.angular) return null
            val middle = sum.normalized()
            val frame = Frame(centre, -middle, (one cross middle).normalized())
            return PinnedResize(old, support.flat, support.ring, ends, support.rail, Sphere(frame, radius))
        }

        private fun end(edge: Edge, asked: Map<FaceName, Round>): End? {
            val curve = edge.curve as? Circle ?: return null
            val neighbour = body.facesOn(edge).singleOrNull { it !== old }?.let { asked[it.name] } ?: return null
            val names = neighbour.sides.first + neighbour.sides.second
            val wall = names.takeIf { support.flat.name in it }?.singleOrNull { it != support.flat.name }?.let(body::faceCalled)
            return wall?.let { support.contact(centre, it, radius, tolerance) }?.let { End(curve, neighbour.face, it) }
        }
    }

    companion object {
        fun of(body: Body, round: Round, asked: Map<FaceName, Round>, radius: Double, tolerance: Tolerance): PinnedResize? {
            val old = body.faceCalled(round.face)?.takeIf { round.arc.convex && it.loops.size == 1 } ?: return null
            val support = support(body, old, round) ?: return null
            return support.centre(radius, tolerance)?.let { Junction(body, old, support, it, radius, tolerance).make(asked) }
        }

        private fun support(body: Body, old: Face, round: Round): Support? {
            val sides = listOf(round.sides.first, round.sides.second).mapNotNull { it.singleOrNull()?.let(body::faceCalled) }
            val flat = sides.singleOrNull { it.surface is Plane } ?: return null
            val ring = sides.singleOrNull { it.surface is Torus && it.forward } ?: return null
            val rail = old.edges.singleOrNull { flat in body.facesOn(it) }
            val rim = old.edges.singleOrNull { ring in body.facesOn(it) }
            return if (rail != null && rim != null && rail !== rim) Support(flat, ring, rail, rim) else null
        }
    }
}
