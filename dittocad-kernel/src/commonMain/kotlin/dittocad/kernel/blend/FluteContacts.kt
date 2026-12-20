package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

// A straight ruling joins the two contacts of a ball whose setback at the bottom of the flute is the requested distance.
internal class FluteContacts(val cone: Cone, val bore: Cylinder, by: Double, private val fit: Double) {
    private val slope = kotlin.math.abs(cone.slope)
    private val scale = hypot(1.0, slope)
    val axis = cone.frame.z * sign(cone.slope)
    val radius = cone.frame.offAxis(bore.frame.origin)
    private val centre = cone.frame.origin + axis * ((radius - cone.radius) / slope)
    private val across = bore.frame.origin - centre
    val radial = (across - axis * (across dot axis)).normalized()
    private val tangent = axis cross radial
    private val origin = centre + radial * radius
    private val ball = by * (scale + 1) / slope
    private val reach = ball / scale
    private val orbit = bore.radius + ball
    val inside = radius - orbit + reach
    val furthest = (hypot(radius, orbit) - radius + ball * scale) / slope

    // In projection the Jacobian divided by the radius is at least ball - reach minus the turning term.
    val regular: Boolean
        get() {
            val turning = reach * orbit / (radius - orbit) / (4 * scale * scale)
            return radius > orbit && ball - reach > turning
        }

    private inner class Ruling(t: Double) {
        private val q = tangent * sin(t) - radial * cos(t)
        private val u = tangent * cos(t) + radial * sin(t)
        private val r = radial * radius + q * orbit
        private val c = r.length
        private val dc = (r dot u) * orbit / c
        val start = origin + q * bore.radius + axis * ((c - radius + ball * scale) / slope)
        val span = q * ball + r * (reach / c) - axis * (reach * slope)
        val speed = u * bore.radius + axis * (dc / slope)
        val change = u * (ball + reach * orbit / c) - r * (reach * dc / (c * c))

        private fun at(p: Vec3) = (((p - origin) dot q) - bore.radius) / (span dot q)

        fun lift(p: Vec3) = start + span * at(p)

        fun error(p: Vec3) = (lift(p) - p) dot u

        fun liftedRate(p: Vec3, along: Vec3): Vec3 {
            val normal = (speed + change * at(p)) cross span
            return along - axis * ((normal dot along) / (normal dot axis))
        }
    }

    private fun angle(d: Vec3) = atan2(d dot tangent, -(d dot radial))

    private fun ruling(p: Vec3): Ruling {
        val end = angle(p - origin)
        if (end == 0.0 || bore.frame.offAxis(p) <= bore.radius) return Ruling(end)
        val error = OfNumber { Ruling(it).error(p) }
        return Ruling(monotoneRoot(error, min(0.0, end), max(0.0, end)))
    }

    fun lift(p: Vec3) = ruling(p).lift(p)

    fun depth(p: Vec3) = (p - centre) dot axis

    private fun foot(p: Vec3): Vec3 {
        val d = p - centre - axis * depth(p)
        return d * (1 - reach / d.length) - radial * radius
    }

    fun outside(p: Vec3) = foot(p).length - orbit

    class End(val station: Double, val tip: Vertex, val kept: Edge)

    fun end(edge: Edge, from: Vertex): End {
        val curve = edge.curve
        val t = monotoneRoot({ outside(curve.point(it)) }, edge.start, edge.end)
        val vertex = Vertex(curve.point(t))
        val kept = if (edge.startVertex === from) {
            Edge(curve, t, edge.end, vertex, edge.endVertex)
        } else {
            Edge(curve, edge.start, t, edge.startVertex, vertex)
        }
        return End(angle(foot(vertex.position)), vertex, kept)
    }

    fun trace(side: Cylinder, a: Vertex, b: Vertex): Edge {
        val circle = Circle(side.frame, side.radius)
        val start = circle.parameter(a.position)
        val turn = wrapped(circle.parameter(b.position) - start, -PI, TWO_PI)
        fun point(t: Double) = circle.point(start + turn * t)
        fun rate(t: Double): Vec3 {
            val p = point(t)
            return ruling(p).liftedRate(p, circle.derivative(start + turn * t) * turn)
        }
        val seam = hermiteThrough({ lift(point(it)) }, ::rate, 0.0, 1.0, fit)
        return Edge(seam, 0.0, 1.0, a, b)
    }

    private fun last(from: Double, to: Double): BSplineCurve = hermiteThrough(
        { Ruling(it).run { start + span } },
        { Ruling(it).run { speed + change } },
        from,
        to,
        fit,
    )

    fun last(a: End, b: End) = Edge(last(a.station, b.station), a.station, b.station, a.tip, b.tip)

    fun surface(): Ruled {
        val range = -PI / 2..PI / 2
        val first = hermiteThrough({ Ruling(it).start }, { Ruling(it).speed }, range.start, range.endInclusive, fit)
        return Ruled(first, last(range.start, range.endInclusive), range)
    }
}
