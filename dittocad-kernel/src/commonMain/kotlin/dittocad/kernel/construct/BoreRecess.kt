package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

internal class BoreRecess(private val wall: Double, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun cut(slot: Face, name: String, hollow: () -> Body?): Body? {
        val rim = slot.surface as? Torus ?: return null
        if (!slot.forward || rim.minor >= wall || rim.major <= rim.minor + fit.linear) return null
        val seat = seat(slot, rim) ?: return null
        val sides = seat.ends.map { centre(rim, it.surface as Torus, seat.axis) ?: return null }
        val bore = rim.major - rim.minor
        val profile = BoreStrip(bore, rim.major, wall, fit).profile(sides, seat.low, seat.high) ?: return null
        val tool = Solids.extrude(profile, seat.axis, wall, "$name.recess", fit).orFail()
        val stock = hollow() ?: return null
        val floor = seat.axis.origin + seat.axis.x * ((bore + rim.major) / 2)
        return cutCavity(stock, tool, fit)?.takeIf { made ->
            stock.locate(floor, fit) == Containment.INSIDE && made.locate(floor, fit) == Containment.BOUNDARY &&
                BodyCheck.soundSince(made, listOf(stock), fit)
        }
    }

    private class Seat(val axis: Frame, val ends: List<Face>, val low: Edge, val high: Edge)

    private fun seat(slot: Face, rim: Torus): Seat? {
        val rails = 2
        val ends = 2
        if (slot.loops.size != 1 || slot.edges.size != rails + ends) return null
        val adjacent = slot.edges.associateWith { edge -> incident(edge).singleOrNull { it !== slot } ?: return null }
        return seat(rim, adjacent, ends)
    }

    private fun seat(rim: Torus, adjacent: Map<Edge, Face>, ends: Int): Seat? {
        val cap = adjacent.entries.singleOrNull { it.value.surface is Plane } ?: return null
        val tube = adjacent.entries.singleOrNull { !it.value.forward && it.value.surface is Cylinder } ?: return null
        val others = adjacent.values.filter { it.forward && it.surface is Torus }
        val bore = tube.value.surface as Cylinder
        return if (others.size == ends && follows(rim, bore)) mounted(rim, cap, tube.key, others) else null
    }

    private fun mounted(rim: Torus, cap: Map.Entry<Edge, Face>, low: Edge, ends: List<Face>): Seat? {
        val out = cap.value.normalAt(cap.key.midpoint)
        val ray = cap.key.midpoint - rim.frame.origin - out * rim.minor
        val level = abs(ray.length - rim.major) <= fit.linear && abs(ray dot out) <= fit.linear
        if (!level) return null
        val across = (out cross ray).normalized()
        val axis = Frame(rim.frame.origin, (across cross out).normalized(), across)
        return Seat(axis, ends, low, cap.key)
    }

    private fun follows(rim: Torus, bore: Cylinder): Boolean = abs(bore.radius - (rim.major - rim.minor)) <= fit.linear &&
        (rim.frame.z cross bore.frame.z).length <= fit.angular && bore.frame.offAxis(rim.frame.origin) <= fit.linear

    private fun centre(rim: Torus, end: Torus, axis: Frame): Vec2? {
        val p = axis.toLocal(end.frame.origin)
        val same = abs(rim.minor - end.minor) <= fit.linear && abs(rim.major - end.major) <= fit.linear
        val parallel = (end.frame.z cross axis.z).length <= fit.angular && abs(p.z) <= fit.linear
        return if (same && parallel) Vec2(p.x, p.y) else null
    }
}

internal class BoreStrip(private val bore: Double, private val rim: Double, private val wall: Double, private val fit: Tolerance) {
    private val origin = Vec2(0.0, 0.0)

    fun profile(ends: List<Vec2>, low: Edge, high: Edge): Profile? {
        if (ends.size != 2) return null
        val distance = ends.first().length
        val joined = distance > fit.linear && distance < 2 * bore - fit.linear
        if (!joined) return null
        val tail = Vec2(-distance, 0.0)
        val terminal = ends.all { it.distanceTo(tail) <= fit.linear }
        val above = Vec2(0.0, distance)
        val across = ends.any { it.distanceTo(above) <= fit.linear } && ends.any { it.distanceTo(above * -1.0) <= fit.linear }
        val half = if (terminal) PI else PI / 2
        val matching = spans(low, bore, distance, half) && spans(high, rim, distance, half)
        val sides = if (terminal) tail to tail else above to above * -1.0
        return if ((terminal || across) && matching) outline(distance, half, sides) else null
    }

    private fun spans(edge: Edge, radius: Double, distance: Double, half: Double): Boolean {
        val circle = edge.curve as? Circle ?: return false
        val span = 2 * (half - acos(distance / (2 * radius)))
        return abs(circle.radius - radius) <= fit.linear && abs(span - (edge.end - edge.start)) * radius <= fit.linear
    }

    // The widened neighbours cut the two circles at different angles.
    private fun outline(distance: Double, half: Double, sides: Pair<Vec2, Vec2>): Profile? {
        val enlarged = bore + wall
        fun arc(radius: Double): Pair<Vec2, Vec2>? {
            val foot = (radius * radius + (distance - enlarged) * (distance + enlarged)) / (2 * distance)
            if (abs(foot) >= radius - fit.linear) return null
            val angle = half - acos(foot / radius)
            if (angle * radius <= fit.linear) return null
            val x = radius * cos(angle)
            val y = radius * sin(angle)
            return Vec2(x, -y) to Vec2(x, y)
        }
        val (a, b) = arc(rim) ?: return null
        val (c, d) = arc(bore) ?: return null
        val path = listOf(
            Segment.ArcTo(b, origin, true),
            Segment.ArcTo(d, sides.first, false),
            Segment.ArcTo(c, origin, false),
            Segment.ArcTo(a, sides.second, false),
        )
        return Profile(ProfileLoop.Path(a, path))
    }
}
