package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

// The ball runs on the cone and one flute. A chamfer joins its contacts with a line.
internal class FluteContacts(val cone: Cone, val bore: Cylinder, section: Section, private val fit: Double) {
    private val slope = abs(cone.slope)
    private val scale = hypot(1.0, slope)
    val axis = cone.frame.z * sign(cone.slope)
    val radius = cone.frame.offAxis(bore.frame.origin)
    private val centre = cone.frame.origin + axis * ((radius - cone.radius) / slope)
    private val across = bore.frame.origin - centre
    val radial = (across - axis * (across dot axis)).normalized()
    private val tangent = axis cross radial
    private val origin = centre + radial * radius
    private val rolled = section is Section.Round
    private val ball = if (rolled) section.size else section.size * (scale + 1) / slope
    private val reach = ball / scale
    private val orbit = bore.radius + ball
    private val inside = radius - orbit + reach
    val furthest = (hypot(radius, orbit) - radius + ball * scale) / slope

    // In projection the Jacobian divided by the radius is at least ball - reach minus the turning term.
    val regular: Boolean
        get() {
            val turning = reach * orbit / (radius - orbit) / (4 * scale * scale)
            return radius > orbit && ball - reach > turning
        }

    private inner class Ruling(private val t: Double) {
        val q = tangent * sin(t) - radial * cos(t)
        val u = tangent * cos(t) + radial * sin(t)
        private val r = radial * radius + q * orbit
        private val c = r.length
        private val dc = (r dot u) * orbit / c
        val start = origin + q * bore.radius + axis * ((c - radius + ball * scale) / slope)
        val span = q * ball + r * (reach / c) - axis * (reach * slope)
        val speed = u * bore.radius + axis * (dc / slope)
        val change = u * (ball + reach * orbit / c) - r * (reach * dc / (c * c))

        val hub = start + q * ball
        val velocity = speed + u * ball

        private fun drop(p: Vec3): Double {
            val x = (p - hub) dot radial
            val y = (p - hub) dot tangent
            return sqrt(max(0.0, ball * ball - x * x - y * y))
        }

        fun rolledPoint(p: Vec3) = p + axis * (((hub - p) dot axis) - drop(p))

        // At the envelope the radius to the wall is perpendicular to the velocity of the centre.
        fun residual(p: Vec3) = ((p - hub) dot u) - drop(p) * (dc / (slope * orbit))

        fun rolledRate(p: Vec3, along: Vec3): Vec3 {
            val normal = rolledPoint(p) - hub
            return along - axis * ((normal dot along) / (normal dot axis))
        }

        // Squaring distance along a land gives a finite limiting derivative at its vertical tangent.
        fun tangentRate(along: Vec3): Vec3 {
            val incline = dc / (slope * orbit)
            val square = 2 * ball * abs(along dot q) * (1 + orbit * incline * incline / bore.radius)
            return axis * -sqrt(square)
        }

        // Intersect the normal circle of the moving ball with the end plane.
        fun section(level: Double): Pair<Vec3, Vec3> {
            val h = depth(hub) - level
            val v = (velocity dot axis) / orbit
            val w = h * v
            val z = sqrt(ball * ball - h * h - w * w)
            val point = hub - axis * h + u * w - q * z
            val rate = (radius * cos(t) - v * v * slope * slope * orbit) / (c * slope)
            val dh = v * orbit
            val dw = dh * v + h * rate
            val dz = -(h * dh + w * dw) / z
            val tangent = u * (orbit + dw - z) - q * (w + dz)
            return point to tangent
        }

        private fun at(p: Vec3) = (((p - origin) dot q) - bore.radius) / (span dot q)

        fun lift(p: Vec3) = start + span * at(p)

        fun error(p: Vec3) = (lift(p) - p) dot u

        fun liftedRate(p: Vec3, along: Vec3): Vec3 {
            val normal = (speed + change * at(p)) cross span
            return along - axis * ((normal dot along) / (normal dot axis))
        }
    }

    private fun angle(d: Vec3) = atan2(d dot tangent, -(d dot radial))

    private fun onBore(p: Vec3) = abs(bore.frame.offAxis(p) - bore.radius) <= fit

    private fun ruling(p: Vec3): Ruling {
        val end = angle(p - origin)
        if (end == 0.0 || bore.frame.offAxis(p) <= bore.radius) return Ruling(end)
        val error = OfNumber { if (rolled) Ruling(it).residual(p) else Ruling(it).error(p) }
        return Ruling(monotoneRoot(error, min(0.0, end), max(0.0, end)))
    }

    fun lift(p: Vec3): Vec3 = when {
        !rolled -> ruling(p).lift(p)
        onBore(p) -> Ruling(angle(p - origin)).start
        else -> ruling(p).rolledPoint(p)
    }

    fun depth(p: Vec3) = (p - centre) dot axis

    private fun foot(p: Vec3): Vec3 {
        val d = p - centre - axis * depth(p)
        return d * (1 - reach / d.length) - radial * radius
    }

    fun outside(p: Vec3) = foot(p).length - orbit

    class End(val station: Double, val tip: Vertex, val kept: Edge)

    fun end(edge: Edge, from: Vertex, side: Cylinder): End? {
        if (rolled) return onCone(edge, side, from)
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

    // The imported spline may miss the cylinder. Split the cone's actual trace at the new contact.
    private fun onCone(edge: Edge, side: Cylinder, from: Vertex): End? {
        val circle = Circle(side.frame, side.radius)
        val start = circle.parameter(edge.startVertex.position)
        val turn = wrapped(circle.parameter(edge.endVertex.position) - start, -PI, TWO_PI)
        fun across(t: Double): Vec3 {
            val p = circle.point(start + turn * t)
            return p - centre - axis * depth(p)
        }
        fun point(t: Double): Vec3 {
            val d = across(t)
            return centre + d + axis * ((d.length - radius) / slope)
        }
        fun speed(t: Double): Vec3 {
            val along = circle.derivative(start + turn * t) * turn
            return along + axis * ((along dot across(t).normalized()) / slope)
        }
        if (outside(point(0.0)) * outside(point(1.0)) >= 0.0) return null
        val cut = monotoneRoot({ outside(point(it)) }, 0.0, 1.0)
        val vertex = Vertex(point(cut))
        val kept = if (edge.startVertex === from) {
            Edge(hermiteThrough(::point, ::speed, cut, 1.0, fit), cut, 1.0, vertex, edge.endVertex)
        } else {
            Edge(hermiteThrough(::point, ::speed, 0.0, cut, fit), 0.0, cut, edge.startVertex, vertex)
        }
        return End(angle(foot(vertex.position)), vertex, kept)
    }

    fun trace(side: Cylinder, a: Vertex, b: Vertex): Edge {
        val seam = Trace(side, a, b).run { hermiteThrough(::lifted, ::rate, 0.0, 1.0, fit) }
        return Edge(seam, 0.0, 1.0, a, b)
    }

    private inner class Trace(side: Cylinder, val a: Vertex, val b: Vertex) {
        private val circle = Circle(side.frame, side.radius)
        private val start = circle.parameter(a.position)
        private val turn = wrapped(circle.parameter(b.position) - start, -PI, TWO_PI)
        private val rail = rolled && side == bore
        private val from = rolled && !rail && onBore(a.position)
        private val to = rolled && !rail && onBore(b.position)

        private fun fraction(t: Double) = when {
            from -> t * t
            to -> t * (2 - t)
            else -> t
        }

        private fun parameter(t: Double) = start + turn * fraction(t)

        private var lastT = Double.NaN
        private var lastPoint: Vec3? = null
        private var lastRuling: Ruling? = null

        private fun pointAt(t: Double): Vec3 {
            val cached = lastPoint
            if (t == lastT && cached != null) return cached
            val p = circle.point(parameter(t))
            lastT = t
            lastPoint = p
            lastRuling = null
            return p
        }

        private fun rulingAt(t: Double, p: Vec3): Ruling {
            val cached = lastRuling
            if (t == lastT && cached != null) return cached
            val found = ruling(p)
            lastT = t
            lastPoint = p
            lastRuling = found
            return found
        }

        fun rate(t: Double): Vec3 {
            val p = pointAt(t)
            val along = circle.derivative(parameter(t)) * turn
            fun contact() = Ruling(angle(p - origin))
            return when {
                !rolled -> rulingAt(t, p).liftedRate(p, along)
                rail -> contact().run { speed * ((along dot u) / bore.radius) }
                from && t == 0.0 -> contact().tangentRate(along)
                to && t == 1.0 -> -contact().tangentRate(along)
                from -> rulingAt(t, p).rolledRate(p, along * (2 * t))
                to -> rulingAt(t, p).rolledRate(p, along * (2 * (1 - t)))
                else -> rulingAt(t, p).rolledRate(p, along)
            }
        }

        fun lifted(t: Double): Vec3 {
            val p = pointAt(t)
            return when {
                !rolled -> rulingAt(t, p).lift(p)
                t == 0.0 -> a.position
                t == 1.0 -> b.position
                rail -> Ruling(angle(p - origin)).start
                else -> rulingAt(t, p).rolledPoint(p)
            }
        }
    }

    private fun cachedRuling(): (Double) -> Ruling {
        var lastT = Double.NaN
        var lastRuling: Ruling? = null
        return { t ->
            val cached = lastRuling
            if (t == lastT && cached != null) {
                cached
            } else {
                Ruling(t).also {
                    lastT = t
                    lastRuling = it
                }
            }
        }
    }

    private fun last(from: Double, to: Double): BSplineCurve {
        val at = cachedRuling()
        return hermiteThrough(
            { at(it).run { start + span } },
            { at(it).run { speed + change } },
            from,
            to,
            fit,
        )
    }

    private fun last(a: End, b: End) = Edge(last(a.station, b.station), a.station, b.station, a.tip, b.tip)

    fun lip(a: End, b: End, inner: Circle, tolerance: Double): List<Edge>? = when {
        inner.radius + tolerance < inside -> listOf(last(a, b))
        rolled -> endsAt(a, b, inner)
        else -> null
    }

    private fun endsAt(a: End, b: End, inner: Circle): List<Edge>? {
        val level = depth(inner.frame.origin)
        val reachAt = inner.radius - reach
        val enters = depth(Ruling(0.0).hub) >= level && reachAt > 0.0
        val cosine = (radius * radius + orbit * orbit - reachAt * reachAt) / (2 * radius * orbit)
        if (!enters || cosine <= orbit / radius || cosine >= 1.0) return null
        val angle = acos(cosine)
        if (a.station >= -angle || b.station <= angle) return null
        fun rim(t: Double) = Ruling(t).run { start + span }
        val low = Vertex(rim(-angle))
        val high = Vertex(rim(angle))
        var secT = Double.NaN
        var secVal: Pair<Vec3, Vec3>? = null
        fun section(t: Double): Pair<Vec3, Vec3> {
            val cached = secVal
            if (t == secT && cached != null) return cached
            return Ruling(t).section(level).also {
                secT = t
                secVal = it
            }
        }
        val middle = hermiteThrough({ section(it).first }, { section(it).second }, -angle, angle, fit)
        return listOf(
            Edge(last(a.station, -angle), a.station, -angle, a.tip, low),
            Edge(middle, -angle, angle, low, high),
            Edge(last(angle, b.station), angle, b.station, high, b.tip),
        )
    }

    fun surface(): Surface {
        val range = -PI / 2..PI / 2
        val at = cachedRuling()
        if (rolled) {
            val spine = hermiteThrough({ at(it).hub }, { at(it).velocity }, range.start, range.endInclusive, fit)
            return Pipe(spine, ball, cone, -PI)
        }
        val first = hermiteThrough({ at(it).start }, { at(it).speed }, range.start, range.endInclusive, fit)
        return Ruled(first, last(range.start, range.endInclusive), range)
    }
}
