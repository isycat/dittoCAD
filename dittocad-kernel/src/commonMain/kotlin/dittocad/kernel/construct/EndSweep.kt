package dittocad.kernel.construct

import dittocad.kernel.blend.along
import dittocad.kernel.blend.segment
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** An upright that goes straight to the top between two sides with no chamfer. */
internal class PlainUpright(private val body: Body, private val face: Face, private val fit: Tolerance) {
    private fun across(edge: Edge) = body.facesOn(edge).singleOrNull { it !== face }

    fun inset(top: Face, rim: InnerRim): Boolean {
        val upright = face.surface as Cylinder
        val (arcs, rails) = face.edges.partition { it.curve is Circle }
        val high = arcs.singleOrNull { across(it) === top }
        val low = arcs.singleOrNull { across(it) !== top }
        val sides = rails.mapNotNull(::across)
        val floor = low?.let(::across)
        val paired = rails.size == 2 && sides.size == rails.size
        if (floor == null || high == null || !paired) return false
        val axis = top.normalAt(high.midpoint)
        val ends = StraightEnds(top, floor, axis, low, high)
        val flat = ends.flat(rim.move)
        val smooth = sides.zip(rails).all { (wall, rail) -> tangent(wall, rail, rim.move) }
        val direct = face.forward && (upright.frame.z cross axis).length <= fit.angular
        return flat && smooth && direct && ends.joined(rim, upright, sides)
    }

    private fun tangent(wall: Face, rail: Edge, move: OffsetMove): Boolean {
        val faces = wall.surface is Plane && wall.loops.size == 1 && move.distanceOf(wall) == move.distanceOf(face)
        return faces && rail.curve is Line && wall.normalAt(rail.midpoint).distanceTo(face.normalAt(rail.midpoint)) <= fit.angular
    }

    private inner class StraightEnds(val top: Face, val floor: Face, val axis: Vec3, val low: Edge, val high: Edge) {
        fun flat(move: OffsetMove): Boolean {
            val distance = move.distanceOf(face)
            val flat = floor.surface is Plane && (floor.normalAt(low.midpoint) + axis).length <= fit.angular
            val together = listOf(floor, top).all { move.distanceOf(it) in listOf(0.0, distance) }
            return flat && distance < 0.0 && together
        }

        fun joined(rim: InnerRim, upright: Cylinder, sides: List<Face>): Boolean {
            val foot = (low.curve as Circle).frame.origin - axis * rim.move.distanceOf(floor)
            val end = (high.curve as Circle).frame.origin + axis * rim.move.distanceOf(top)
            val normals = sides.map { it.normalAt(high.midpoint) }
            val dot = normals.first() dot normals.last()
            if (1.0 + dot <= fit.angular || ((end - foot) dot axis) <= fit.linear) return false
            val inside = upright.radius + rim.move.distanceOf(face)
            val sharp = inside <= fit.linear
            val turns = if (sharp) listOf((normals.first() + normals.last()) / (1.0 + dot)) else normals
            val bottom = turns.map { Vertex(foot + it * inside) }
            val cap = turns.map { Vertex(end + it * inside) }
            if (sharp) {
                rim.closed += face
                rim.edge(sides.first(), sides.last(), segment(bottom.first(), cap.first()))
            } else {
                rim.edge(face, floor, arc(upright, foot, inside, bottom, normals))
                rim.edge(face, top, arc(upright, end, inside, cap, normals))
            }
            sides.forEachIndexed { at, wall ->
                val i = if (sharp) 0 else at
                if (!sharp) rim.edge(face, wall, segment(bottom[i], cap[i]))
                rim.lineEnd(floor, wall, bottom[i])
                rim.lineEnd(wall, top, cap[i])
            }
            return true
        }
    }

    private fun arc(round: Cylinder, centre: Vec3, radius: Double, ends: List<Vertex>, normals: List<Vec3>): Edge {
        val curve = Circle(round.frame.copy(origin = centre), radius)
        val near = centre + (normals.first() + normals.last()).normalized() * radius
        return along(curve, ends.first(), ends.last(), near)
    }
}

/** Where one chamfer ends on the neighbouring wall, its corner sweeps along that wall. */
internal class EndSweep(
    private val shape: SweepShape,
    private val ends: SweepEnds,
    private val side: SweepSide,
    private val front: SweepSide,
    private val t: Double,
    private val fit: Tolerance,
) {
    private val centre = shape.circle.frame.origin
    private val axis = shape.axis
    private val out = front.wall.normalAt(centre)
    private val across = side.wall.normalAt(centre)
    private val radius = shape.radius
    private val inner = radius - t
    private val slope = -(shape.rise dot out) / shape.height
    private val section = EndSection(radius, t, slope)

    private fun at(x: Double, y: Double, z: Double) = centre + direction(x, y, z)

    private fun direction(x: Double, y: Double, z: Double) = out * x + across * y + axis * z

    fun addTo(rim: InnerRim): Boolean {
        val base = shape.level(ends.floor) - rim.move.distanceOf(ends.floor)
        val high = shape.height + rim.move.distanceOf(ends.top)
        val square = abs(out dot across) <= fit.angular && abs(shape.rise dot across) <= fit.linear
        val fits = section.foot > base + fit.linear && high > section.foot + fit.linear
        if (!square || slope <= fit.angular || !fits) return false
        if (inner <= fit.linear) {
            sharp(rim, base, high)
        } else {
            Round(rim, base, high).make()
        }
        return true
    }

    private fun sharp(rim: InnerRim, base: Double, high: Double) {
        val bottom = Vertex(at(inner, inner, base))
        val foot = Vertex(at(inner, inner, section.foot))
        val top = Vertex(at(inner - slope * (high - section.foot), inner, high))
        rim.edge(front.wall, side.wall, segment(bottom, foot))
        rim.edge(front.chamfer, side.wall, segment(foot, top))
        join(rim, listOf(bottom, bottom), foot, listOf(top, top))
        rim.closed += listOf(ends.face, ends.upright)
    }

    private fun join(rim: InnerRim, bottom: List<Vertex>, foot: Vertex, top: List<Vertex>) {
        rim.ends(ends, front, bottom.first(), foot, top.first())
        rim.lineEnd(ends.floor, side.wall, bottom.last())
        rim.lineEnd(side.wall, ends.top, top.last())
    }

    private fun offset(stop: Double): OffsetSurface {
        val middle = at(radius, radius * tan(stop / 2), 0.0)
        val row = listOf(at(radius, 0.0, 0.0), middle, at(radius * cos(stop), radius * sin(stop), 0.0))
        val ordered = if (((out cross across) dot axis) > 0.0) row else row.reversed()
        val net = ordered.map { point -> listOf(point - shape.rise, point + shape.rise * 2.0) }
        val weights = listOf(1.0, cos(stop / 2), 1.0).map { listOf(it, it) }
        val arc = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val line = listOf(0.0, 0.0, 1.0, 1.0)
        return OffsetSurface(BSplineSurface(2, 1, arc, line, net, weights), -t)
    }

    private inner class Round(private val rim: InnerRim, private val base: Double, private val high: Double) {
        private fun top(a: Double) = at(section.x(a) - slope * high, section.y(a), high)

        private fun topRate(a: Double) = direction(-sin(a), cos(a), 0.0) * section.speed(a)

        private val stationary = section.speed(section.stop) * section.stop <= fit.linear * AS_CUBIC

        private fun topEdge(stop: Double, ends: List<Vertex>): Edge {
            if (!stationary) return arc(stop, ends, ::top, ::topRate)
            val curve = EndProfile(fit.linear * AS_CUBIC) { a ->
                val along = section.y(a) - section.x(a)
                val rate = direction(-sin(a), cos(a), 0.0) / (sin(a) + cos(a))
                SectionPoint(along, top(a), rate)
            }.through(stop)
            return Edge(curve, curve.from, curve.to, ends.first(), ends.last())
        }

        private fun foot(b: Double): Vec3 {
            val x = inner * cos(b)
            return at(x, inner * sin(b), (section.x(section.turn(b)) - x) / slope)
        }

        private fun footRate(b: Double): Vec3 {
            val dx = -inner * sin(b)
            val dy = inner * cos(b)
            val rate = if (b == PI / 2) section.lastRate else -tan(section.turn(b)) * dy
            return direction(dx, dy, (rate - dx) / slope)
        }

        private fun footEdge(ends: List<Vertex>): Edge {
            if (!stationary) return arc(PI / 2, ends, ::foot, ::footRate)
            val curve = EndProfile(fit.linear * AS_CUBIC) { b ->
                val rate = footRate(b)
                val along = inner * (sin(b) - cos(b))
                SectionPoint(along, foot(b), rate / (inner * (sin(b) + cos(b))))
            }.through(PI / 2)
            return Edge(curve, curve.from, curve.to, ends.first(), ends.last())
        }

        fun make() {
            val stop = section.stop
            val upper = listOf(Vertex(top(0.0)), Vertex(top(stop)))
            val lower = listOf(Vertex(foot(0.0)), Vertex(foot(PI / 2)))
            val bottom = listOf(Vertex(at(inner, 0.0, base)), Vertex(at(0.0, inner, base)))
            val circle = Circle(shape.circle.frame.copy(origin = centre + axis * base), inner)
            val middle = centre + axis * base + (out + across).normalized() * inner
            val end = topEdge(stop, upper)
            rim.skins[ends.face] = skin(end.curve as BSplineCurve)
            rim.edge(ends.face, ends.top, end)
            rim.edge(ends.face, ends.upright, footEdge(lower))
            rim.edge(ends.upright, ends.floor, along(circle, bottom.first(), bottom.last(), middle))
            listOf(front, side).forEachIndexed { i, wall ->
                rim.edge(ends.face, wall.chamfer, segment(lower[i], upper[i]))
                rim.edge(ends.upright, wall.wall, segment(bottom[i], lower[i]))
            }
            join(rim, bottom, lower.first(), upper)
        }

        private fun skin(curve: BSplineCurve): Surface {
            val stop = section.stop
            if (!stationary) return offset(stop)
            // At a stationary rail the angular offset is singular. Its section already fits the edge along every ruling.
            val rise = shape.rise * ((high - section.foot) / shape.height)
            val forward = ((out cross across) dot axis) > 0.0
            val net = curve.points.map { p ->
                if (forward) listOf(p - rise * 2.0, p + rise) else listOf(p + rise, p - rise * 2.0)
            }
            return BSplineSurface(curve.degree, 1, curve.knots, listOf(0.0, 0.0, 1.0, 1.0), net)
        }

        private fun arc(stop: Double, ends: List<Vertex>, point: (Double) -> Vec3, rate: (Double) -> Vec3): Edge {
            val curve = hermiteThrough(point, rate, 0.0, stop, fit.linear * AS_CUBIC)
            return Edge(curve, 0.0, stop, ends.first(), ends.last())
        }
    }
}

private class EndSection(private val radius: Double, private val t: Double, private val slope: Double) {
    private val inner = radius - t
    private val along = 1.0 + slope * slope
    private val last = radius - t * along
    val foot = -t * slope / (1.0 + sqrt(along))
    val lastRate = -sqrt(maxOf(0.0, inner * last))
    val stop = if (last >= 0.0 || inner <= 0.0) PI / 2 else monotoneRoot(::gap, 0.0, PI / 2)

    private fun length(a: Double) = sqrt(1.0 + slope * slope * cos(a) * cos(a))

    fun x(a: Double) = (radius - t * along / length(a)) * cos(a)

    fun y(a: Double) = (radius - t / length(a)) * sin(a)

    fun speed(a: Double) = length(a).let { radius - t * along / (it * it * it) }

    /** The gap to the adjacent wall divided by cos²(a), including the limiting value at the tangent rail. */
    private fun gap(a: Double): Double {
        val s = sin(a)
        val span = length(a)
        return (last + t * along * slope * slope * cos(a) * cos(a) * (1.0 + s / (span + 1.0)) / (span * (span + s))) / (1.0 + s)
    }

    /** The sweep and upright meet at equal distance from the side wall. */
    fun turn(b: Double): Double = when (b) {
        0.0 -> 0.0
        PI / 2 -> stop
        else -> {
            val gapAt = inner * cos(b) * cos(b) / (1.0 + sin(b))
            monotoneRoot({ a -> gap(a) * cos(a) * cos(a) - gapAt }, 0.0, stop)
        }
    }
}

private class SectionPoint(val along: Double, val point: Vec3, val rate: Vec3)

/** The angle stops being a regular parameter at a stationary rail. Distance along the chord stays regular. */
private class EndProfile(private val fit: Double, private val at: (Double) -> SectionPoint) {
    private val cubicDegree = 3
    private val controls = mutableListOf<Vec3>()
    private val knots = mutableListOf<Double>()

    fun through(stop: Double): BSplineCurve {
        val first = at(0.0)
        val last = at(stop)
        controls += first.point
        knots += List(cubicDegree + 1) { first.along }
        span(0.0, stop, first, last)
        knots += last.along
        return BSplineCurve(cubicDegree, knots, controls)
    }

    private fun span(lo: Double, hi: Double, first: SectionPoint, last: SectionPoint) {
        val length = last.along - first.along
        if (length <= 0.0) fail(FailureKind.UNSUPPORTED_GEOMETRY, "the inset arc has no distinct end along its chord")
        val one = first.point + first.rate * (length / cubicDegree)
        val two = last.point - last.rate * (length / cubicDegree)
        val mid = (lo + hi) / 2
        val middle = at(mid)
        val within = listOf(at((lo + mid) / 2), middle, at((mid + hi) / 2)).all { point ->
            val t = (point.along - first.along) / length
            val s = 1.0 - t
            val made = first.point * (s * s * s) + (one * s + two * t) * (cubicDegree * s * t) + last.point * (t * t * t)
            made.distanceTo(point.point) <= fit
        }
        if (within) {
            controls += listOf(one, two, last.point)
            knots += List(cubicDegree) { last.along }
        } else {
            span(lo, mid, first, middle)
            span(mid, hi, middle, last)
        }
    }
}
