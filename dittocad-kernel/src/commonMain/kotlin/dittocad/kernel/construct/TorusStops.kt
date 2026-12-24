package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SplineCrossings
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.splitAt
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

internal class TorusStops(
    private val open: Set<FaceName>,
    private val caps: Set<Face>,
    private val thickness: Double,
    private val fit: Tolerance,
    private val incident: (Edge) -> List<Face>,
) {
    fun turn(face: Face, angle: Double): Double {
        val torus = face.surface as? Torus ?: return 0.0
        if (!face.forward || face.name in open || torus.minor <= thickness + fit.linear) return 0.0
        val loop = face.loops.singleOrNull()?.coedges ?: return 0.0
        val frame = torus.frame
        val radial = frame.x * cos(angle) + frame.y * sin(angle)
        return shifted(torus, loop, radial)?.let { after -> atan2((radial cross after) dot frame.z, radial dot after) } ?: 0.0
    }

    private fun shifted(torus: Torus, loop: List<Coedge>, radial: Vec3): Vec3? {
        val frame = torus.frame
        val point = loop.singleOrNull { use ->
            val p = use.startVertex.position - frame.origin
            ((p - frame.z * (p dot frame.z)) - radial * torus.major).length <= fit.linear
        }?.startVertex ?: return null
        val pair = loop.filter { it.startVertex === point || it.endVertex === point }
        val cap = capAt(pair, torus, point.position) ?: return null
        val cut = pair.singleOrNull { it.edge.curve is BSplineCurve }?.edge
        return cut?.let { projected(torus, it, cap) }
    }

    private fun capAt(pair: List<Coedge>, torus: Torus, at: Vec3): Face? {
        val rim = pair.singleOrNull { it.edge.curve is Circle }?.edge ?: return null
        val face = incident(rim).singleOrNull { it in caps } ?: return null
        val cap = face.normalAtMiddleOf(rim)
        val aligned = (cap cross torus.frame.z).length <= fit.angular
        val meets = abs(((at - torus.frame.origin) dot cap) - torus.minor) <= fit.linear
        return face.takeIf { aligned && meets }
    }

    private fun projected(torus: Torus, edge: Edge, face: Face): Vec3? {
        val wall = incident(edge).singleOrNull { it.surface is Plane && it.name !in open } ?: return null
        val bevel = bevel(wall) ?: return null
        if (bevel.cap !== face) return null
        bevel.join?.let { return it.radial.normalized() }
        val cap = normal(face)
        val stop = wall.normalAtMiddleOf(edge)
        val origin = torus.frame.origin + cap * (torus.minor - thickness) + stop * thickness
        val spline = (edge.curve as BSplineCurve).between(edge.start, edge.end)
        return crossing(spline) { (it - origin) dot cap }?.let { t ->
            val point = spline.point(t) - origin
            point.takeIf { it.length > fit.linear }?.normalized()
        }
    }

    private class Join(val radial: Vec3, val target: Vec3, val end: Double, val shoulder: Vec3)
    private class Corner(val target: Vec2, val end: Double, val shoulder: Vec2)
    private class Bevel(val cap: Face, val curved: Int, val join: Join?)

    private fun bevel(wall: Face): Bevel? {
        val sides = 4
        val uses = wall.loops.singleOrNull()?.coedges?.takeIf { it.size == sides } ?: return null
        val curved = uses.indices.singleOrNull { uses[it].edge.curve !is Line } ?: return null
        val edges = (uses.drop(curved) + uses.take(curved)).map { it.edge }
        return adjacent(wall, edges)?.let { (cap, round) ->
            Bevel(cap, curved, join(wall, uses[curved], cap, round))
        }
    }

    private fun adjacent(wall: Face, edges: List<Edge>): Pair<Face, Face>? {
        val edge = edges.first()
        if (edge.curve !is BSplineCurve || wall.name in open) return null
        val round = incident(edge).singleOrNull { it.surface is Torus && it.name !in open } ?: return null
        return listOf(edges[1], edges.last()).flatMap(incident).singleOrNull { it in caps }?.let { cap ->
            val dot = normal(cap) dot wall.normalAtMiddleOf(edge)
            val overhang = thickness * (1.0 - dot)
            (cap to round).takeIf { round.forward && dot > fit.angular && overhang < fit.linear }
        }
    }

    private fun join(wall: Face, use: Coedge, cap: Face, round: Face): Join? {
        val torus = round.surface as Torus
        val up = normal(cap)
        val stop = normal(wall)
        val centre = torus.frame.origin + up * (torus.minor - thickness) + stop * thickness
        val plane = cap.surface as Plane
        val aligned = (up cross torus.frame.z).length <= fit.angular
        val tangent = abs(((plane.frame.origin - torus.frame.origin) dot up) - torus.minor) <= fit.linear
        if (!aligned || !tangent || torus.minor <= thickness + fit.linear) return null
        val retained = below(localCurve(use, wall), centre, up) ?: return null
        val radial = onCircle(torus.major, up, stop, retained.at - centre)
        return radial?.let { Meridian(round, centre, up, stop, it).extend(retained, use.edge, cap) }
    }

    private fun localCurve(use: Coedge, wall: Face): BSplineCurve {
        val edge = use.edge
        val curve = (edge.curve as BSplineCurve).between(edge.start, edge.end)
        val plane = wall.surface as Plane
        val projected = curve.copy(points = curve.points.map { it - plane.frame.z * plane.signedDistance(it) })
        return if (use.forward) projected else projected.reversed()
    }

    private class Retained(val curve: BSplineCurve, val first: Boolean, val at: Vec3)

    private fun below(curve: BSplineCurve, centre: Vec3, up: Vec3): Retained? {
        fun height(p: Vec3) = (p - centre) dot up
        val t = crossing(curve, ::height) ?: return null
        val first = height(curve.point(curve.from)) < 0.0
        val (left, right) = curve.splitAt(t)
        return Retained(if (first) left else right, first, curve.point(t))
    }

    // The displaced plane cuts the tangent circle twice. Keep the point on this end of the chord.
    private fun onCircle(radius: Double, up: Vec3, stop: Vec3, point: Vec3): Vec3? {
        val direction = stop - up * (stop dot up)
        if (direction.length <= fit.angular) return null
        val along = direction.normalized()
        val across = up cross along
        val x = point dot along
        val y = point dot across
        if (abs(x) >= radius || abs(y) <= fit.linear) return null
        val radial = along * x + across * (sign(y) * sqrt((radius - x) * (radius + x)))
        return radial.takeIf { point.length > radius + fit.linear }
    }

    private inner class Meridian(
        private val round: Face,
        centre: Vec3,
        private val up: Vec3,
        private val stop: Vec3,
        private val radial: Vec3,
    ) {
        private val torus = round.surface as Torus
        private val radius = torus.minor - thickness
        private val target = centre + radial
        private val axis = radial.normalized()
        private val side = up cross axis

        private fun depth(p: Vec3) = (target - p) dot up
        private fun distance(p: Vec3) = (p - target) dot axis

        fun extend(retained: Retained, edge: Edge, cap: Face): Join? {
            val t = crossing(retained.curve) { (it - target) dot side } ?: return null
            val (a, b) = retained.curve.splitAt(t)
            val trimmed = if (retained.first) b else a
            if (trimmed.points.any { abs(depth(it)) > fit.linear }) return null
            val rim = round.edges.singleOrNull { along(it, edge, cap) } ?: return null
            return join(retained.curve, t, rim)
        }

        private fun along(rim: Edge, cut: Edge, cap: Face): Boolean {
            val circle = rim.curve as? Circle ?: return false
            val ends = listOf(cut.startVertex, cut.endVertex)
            if (start(rim, circle) !in ends || abs(circle.radius - torus.major) > fit.linear) return false
            return (circle.frame.z cross up).length <= fit.angular && cap in incident(rim)
        }

        private fun join(curve: BSplineCurve, at: Double, rim: Edge): Join? {
            val h = radius * (axis dot stop) / (up dot stop)
            val t = crossing(curve) { h - depth(it) } ?: return null
            if (h <= fit.linear || h >= radius) return null
            val shoulder = target + axis * radius - up * h
            val span = curve.between(minOf(t, at), maxOf(t, at))
            val from = distance(curve.point(at))
            val inside = ((curve.point(t) - target) dot side) * (side dot stop) > 0.0
            val deep = maxOf(h, span.points.maxOf(::depth))
            return Join(radial, target, t, shoulder).takeIf { inside && outside(span, from) && covered(rim, deep) }
        }

        // Any tangent of x² bounds the distance from the inner circle over every control span: one at some control point's x.
        private fun outside(span: BSplineCurve, from: Double): Boolean {
            val held = span.points.map { distance(it) to 2.0 * radius * depth(it) }
            if (from <= fit.linear || held.any { (x, _) -> x > radius }) return false
            return held.any { (touch, _) -> held.all { (x, drop) -> touch * (2.0 * x - touch) > drop } }
        }

        // Bound the span and shoulder swept along the plane normal up to the cap.
        private fun covered(rim: Edge, deep: Double): Boolean {
            val along = abs(side dot stop)
            if (along <= fit.angular || deep >= radius) return false
            val rise = deep / (up dot stop)
            val x = radius + rise * (axis dot stop)
            val y = deep * (up dot stop) / along + rise * along
            val width = hypot(torus.major + x, y) - torus.major
            if (hypot(width, radius) + fit.linear >= torus.minor) return false
            return around(rim, atan2(y, torus.major)) && reaches(width, radius - deep)
        }

        private fun start(rim: Edge, circle: Circle) =
            if ((side dot stop) * (circle.frame.z dot up) * (rim.end - rim.start) > 0.0) rim.startVertex else rim.endVertex

        private fun around(rim: Edge, angle: Double): Boolean {
            val circle = rim.curve as Circle
            val delta = start(rim, circle).position - circle.frame.origin
            val shift = abs(atan2(delta dot side, delta dot axis))
            return abs(rim.end - rim.start) > shift + angle + fit.angular
        }

        private fun reaches(width: Double, height: Double): Boolean = round.edges.any { edge ->
            val circle = edge.curve as? Circle ?: return@any false
            val rise = (circle.frame.origin - torus.frame.origin) dot up
            val run = circle.radius - torus.major
            (circle.frame.z cross up).length <= fit.angular && run > fit.linear && run * height > width * abs(rise)
        }
    }

    private fun normal(face: Face): Vec3 {
        val up = (face.surface as Plane).frame.z
        return if (face.forward) up else -up
    }

    fun tool(wall: Face, name: String): Body? {
        val bevel = bevel(wall) ?: return null
        val (frame, profile) = Prisms.outline(wall, fit).orNull() ?: return null
        val path = profile.outer as? ProfileLoop.Path ?: return null
        val ordered = path.segments.drop(bevel.curved) + path.segments.take(bevel.curved)
        return outline(frame, ordered, bevel)?.let { Prisms.of(frame, it, -thickness, name, fit).orNull() }
    }

    private fun outline(frame: Frame, segments: List<Segment>, bevel: Bevel): Profile? {
        val cap = bevel.cap
        val plane = cap.surface as Plane
        val up = normal(cap)
        val overhang = thickness * (1.0 - (up dot frame.z))
        val base = (frame.origin - plane.frame.origin) dot up
        val x = frame.x dot up
        val y = frame.y dot up
        fun height(p: Vec3) = base + overhang + x * p.x + y * p.y
        fun flat(p: Vec3) = frame.toLocal(p).let { Vec2(it.x, it.y) }
        val join = bevel.join?.let { Corner(flat(it.target), it.end, flat(it.shoulder)) }
        return clipped(segments, ::height, join)
    }

    // One sign change of the control heights proves a unique crossing by variation diminution.
    private fun crossing(curve: BSplineCurve, height: (Vec3) -> Double): Double? {
        val heights = curve.points.map(height)
        if (heights.first() * heights.last() >= 0.0) return null
        val signs = heights.filter { it != 0.0 }.map { it < 0.0 }
        if (signs.zipWithNext().count { it.first != it.second } != 1) return null
        return SplineCrossings.halved(curve.from, curve.to, signs.first()) { height(curve.point(it)) }
    }

    private fun clipped(segments: List<Segment>, height: (Vec3) -> Double, join: Corner?): Profile? {
        val curve = (segments.first() as? Segment.CurveTo)?.curve ?: return null
        val end = crossing(curve, height) ?: return null
        val fromInside = height(curve.point(curve.from)) < 0.0
        val c = segments[1].end
        val d = segments[2].end
        val hc = height(Vec3(c.x, c.y, 0.0))
        val hd = height(Vec3(d.x, d.y, 0.0))
        if (hc * hd >= 0.0 || (hd < 0.0) != fromInside) return null
        val across = c + (d - c) * (hc / (hc - hd))
        val t = join?.end ?: end
        val at = curve.point(t).let { Vec2(it.x, it.y) }
        val corner = join?.target ?: at
        val (first, last) = curve.splitAt(t)
        val kept = if (fromInside) {
            listOfNotNull(
                Segment.CurveTo(at, first),
                join?.let { Segment.LineTo(it.shoulder) },
                join?.let { Segment.LineTo(corner) },
                Segment.LineTo(across),
                segments[2],
                segments.last(),
            )
        } else {
            listOfNotNull(
                Segment.CurveTo(segments.first().end, last),
                segments[1],
                Segment.LineTo(across),
                Segment.LineTo(corner),
                join?.let { Segment.LineTo(it.shoulder) },
                join?.let { Segment.LineTo(at) },
            )
        }
        return Profile(ProfileLoop.Path(kept.last().end, kept))
    }
}
