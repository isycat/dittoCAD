package dittocad.kernel.construct

import dittocad.kernel.blend.along
import dittocad.kernel.blend.closedLoop
import dittocad.kernel.blend.segment
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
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
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The hollow under a ring of flat chamfers joined by straight sweeps of the uprights' arcs. */
internal class SweptWalls(private val body: Body, private val move: OffsetMove, private val fit: Tolerance) {
    private fun across(face: Face, edge: Edge) = body.facesOn(edge).singleOrNull { it !== face }

    fun hollow(candidates: List<Face>, name: String): Body? {
        val corner = candidates.firstOrNull { it.surface is BSplineSurface } ?: return null
        val planes = corner.edges.filter { it.curve is Circle }.mapNotNull { across(corner, it) }
        val top = planes.singleOrNull { it.surface is Plane } ?: return null
        val patches = top.edges.filter { it.curve is Circle }.map { across(top, it) ?: return null }
        val ring = patches.isNotEmpty() && top.edges.size == 2 * patches.size && top.loops.size == 1
        val inside = InnerRim(move, fit, name)
        val ready = ring && patches.all { face ->
            if (face.surface is Cylinder) {
                PlainUpright(body, face, fit).inset(top, inside)
            } else {
                read(face, top)?.addTo(inside) == true
            }
        }
        return if (ready) outcomeOf { inside.body(body) }.orNull() else null
    }

    private fun read(face: Face, top: Face): InsetSweep? {
        val skin = face.surface as? BSplineSurface ?: return null
        val (arcs, rails) = face.edges.partition { it.curve is Circle }
        if (arcs.size != 2 || !rails.isRailPair()) return null
        val low = arcs.singleOrNull { across(face, it)?.surface is Cylinder }
        val high = arcs.singleOrNull { across(face, it) === top }
        return if (low == null || high == null) null else inset(face, top, skin, low to high, rails)
    }

    private fun inset(face: Face, top: Face, skin: BSplineSurface, arcs: Pair<Edge, Edge>, rails: List<Edge>): InsetSweep? {
        val (low, high) = arcs
        val upright = across(face, low) ?: return null
        val base = upright.edges.singleOrNull { it !== low && it.curve is Circle }
        val floor = base?.let { across(upright, it) }
        if (base == null || floor == null) return null
        val thickness = -move.distanceOf(face)
        val ends = SweepEnds(face, upright, top, floor)
        val shape = SweepShape(low, high.curve as Circle, top, fit)
        return if (!ends.suitable(move, thickness) || !shape.fits(skin, ends, base.curve as Circle)) {
            null
        } else {
            val sides = rails.mapNotNull { side(it, low, ends, shape) }
            InsetSweep(shape, ends, sides, thickness, fit).takeIf { sides.size == rails.size && sides.first().sign != sides.last().sign }
        }
    }

    private fun List<Edge>.isRailPair() = size == 2 && all { it.curve is Line }

    private fun side(rail: Edge, low: Edge, ends: SweepEnds, shape: SweepShape): SweepSide? {
        val start = listOf(rail.startVertex, rail.endVertex).singleOrNull {
            it === low.startVertex || it === low.endVertex
        } ?: return null
        val down = ends.upright.edges.singleOrNull { it.curve is Line && (start === it.startVertex || start === it.endVertex) }
            ?: return null
        val chamfer = across(ends.face, rail) ?: return null
        val wall = across(ends.upright, down) ?: return null
        return if (beside(wall, chamfer, ends.face)) shape.side(start.position, chamfer, wall) else null
    }

    private fun beside(wall: Face, chamfer: Face, corner: Face): Boolean {
        val planes = listOf(wall, chamfer).all {
            it.surface is Plane && it.loops.size == 1 && move.distanceOf(it) == move.distanceOf(corner)
        }
        val paired = chamfer.boundedByFour() && wall.boundedByFour() && chamfer.edges.any { it in wall.edges }
        return planes && (chamfer === wall || paired)
    }
}

private fun Face.boundedByFour(): Boolean {
    val edgesBetweenEnds = 4
    return loops.size == 1 && edges.size == edgesBetweenEnds
}

internal class SweepEnds(val face: Face, val upright: Face, val top: Face, val floor: Face) {
    fun suitable(move: OffsetMove, t: Double): Boolean {
        val ends = floor.surface is Plane && floor.loops.size == 1 && move.distanceOf(top) in listOf(0.0, -t)
        val together = t > 0.0 && move.distanceOf(upright) == -t && move.distanceOf(floor) in listOf(0.0, -t)
        val sides = upright.forward && upright.boundedByFour() && face.boundedByFour()
        return together && ends && sides
    }
}

internal class SweepSide(val chamfer: Face, val wall: Face, val sign: Double)

internal class SweepShape(low: Edge, end: Circle, top: Face, private val fit: Tolerance) {
    val circle = low.curve as Circle
    val radius = circle.radius
    val angle = (low.end - low.start) / 2
    private val centre = circle.frame.origin
    val axis = top.normalAt(end.frame.origin)
    private val out = (low.midpoint - centre) / radius
    private val across = axis cross out
    val rise = end.frame.origin - centre
    val height = rise dot axis
    val slope = -(rise dot out) / height
    private val matches = abs(end.radius - radius) <= fit.linear && (end.frame.z cross axis).length <= fit.angular

    fun at(x: Double, y: Double, z: Double) = centre + direction(x, y, z)

    fun direction(x: Double, y: Double, z: Double) = out * x + across * y + axis * z

    fun level(face: Face) = ((face.surface as Plane).frame.origin - centre) dot axis

    fun bisected() = abs(rise dot across) <= fit.linear

    fun side(start: Vec3, chamfer: Face, wall: Face): SweepSide? {
        val sign = if (((start - centre) dot across) > 0.0) 1.0 else -1.0
        val radial = out * cos(angle) + across * (sign * sin(angle))
        val normal = (radial - axis * ((rise dot radial) / height)).normalized()
        val on = radial.distanceTo(wall.normalAt(start)) <= fit.angular && normal.distanceTo(chamfer.normalAt(start)) <= fit.angular
        return SweepSide(chamfer, wall, sign).takeIf { on }
    }

    fun fits(skin: BSplineSurface, ends: SweepEnds, base: Circle): Boolean {
        val cylinder = ends.upright.surface as Cylinder
        val aligned = listOf(circle.frame, cylinder.frame, base.frame).all { (it.z cross axis).length <= fit.angular }
        val upright = abs(cylinder.radius - radius) <= fit.linear && abs(base.radius - radius) <= fit.linear &&
            ((cylinder.frame.origin - centre) cross axis).length <= fit.linear
        val flat = (ends.floor.normalAt(base.frame.origin) + axis).length <= fit.angular
        val swept = matches && height > fit.linear && slope > fit.angular
        val round = aligned && upright && cos(angle) > fit.angular
        return round && flat && swept && circular(skin)
    }

    /** The two columns of the quadratic net project along the sweep to the same circular arc. */
    private fun circular(skin: BSplineSurface): Boolean {
        val weights = skin.weights ?: return false
        val expected = listOf(1.0, cos(angle), 1.0)
        val degrees = skin.degreeU == 2 && skin.degreeV == 1
        val net = skin.net.size == expected.size && skin.net.all { it.size == 2 }
        val weighted = weights.zip(expected).all { (pair, w) -> pair.all { abs(it - w) <= fit.angular } }
        if (!degrees || !net || !weighted) return false
        val controls = skin.net.map { row ->
            val (one, other) = row.map { p -> p - rise * (((p - centre) dot axis) / height) }
            if (one.distanceTo(other) > fit.linear) return false
            one
        }
        val row = row(angle)
        return listOf(row, row.reversed()).any { order -> controls.zip(order).all { (p, q) -> p.distanceTo(q) <= fit.linear } }
    }

    private fun row(turn: Double) = listOf(
        at(radius * cos(turn), -radius * sin(turn), 0.0),
        at(radius / cos(turn), 0.0, 0.0),
        at(radius * cos(turn), radius * sin(turn), 0.0),
    )

    fun offset(turn: Double, t: Double): Surface {
        val net = row(turn).map { point -> listOf(point - rise, point + rise * 2.0) }
        val weights = listOf(1.0, cos(turn), 1.0).map { listOf(it, it) }
        val arc = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val line = listOf(0.0, 0.0, 1.0, 1.0)
        return OffsetSurface(BSplineSurface(2, 1, arc, line, net, weights), -t)
    }
}

private class InsetSweep(
    private val shape: SweepShape,
    private val ends: SweepEnds,
    private val sides: List<SweepSide>,
    private val t: Double,
    private val fit: Tolerance,
) {
    private val radius = shape.radius
    private val inner = radius - t
    private val turn = shape.angle
    private val slope = shape.slope
    private val along = 1.0 + slope * slope
    private val foot = -t * slope * cos(turn) / (1 + length(turn))
    private fun base(rim: InnerRim) = shape.level(ends.floor) - rim.move.distanceOf(ends.floor)

    private fun length(a: Double) = sqrt(1.0 + slope * slope * cos(a) * cos(a))

    /** Coordinates of the parallel curve in a level section, before the sweep's horizontal travel. */
    private fun x(a: Double) = (radius - t * along / length(a)) * cos(a)

    private fun y(a: Double) = (radius - t / length(a)) * sin(a)

    private fun speed(a: Double) = length(a).let { radius - t * along / (it * it * it) }

    /** Signed distance to the inset chamfer divided by the double zero at the tangent rail. */
    private fun past(a: Double): Double {
        val dot = cos(turn - a) + slope * slope * cos(turn) * cos(a)
        return t * along * (1 + cos(turn - a)) / (length(a) * (length(a) * length(turn) + dot)) - radius
    }

    fun addTo(rim: InnerRim): Boolean {
        val single = sides.singleOrNull { it.chamfer === it.wall }
        return when {
            single != null -> EndSweep(shape, ends, single, sides.single { it !== single }, t, fit).addTo(rim)
            !shape.bisected() -> false
            else -> betweenTwo(rim)
        }
    }

    private fun betweenTwo(rim: InnerRim): Boolean {
        val high = shape.height + rim.move.distanceOf(ends.top)
        if (foot <= base(rim) + fit.linear || high <= foot + fit.linear) return false
        if (past(0.0) >= 0.0) return sharp(rim, high)
        val stop = if (past(turn) <= 0.0) turn else monotoneRoot(::past, 0.0, turn)
        return y(stop) > maxOf(inner, 0.0) * sin(turn) + fit.linear && inset(rim, high, stop)
    }

    private fun inset(rim: InnerRim, high: Double, stop: Double): Boolean {
        val join = if (inner > fit.linear) monotoneRoot({ y(it) - inner * sin(turn) }, 0.0, stop) else 0.0
        return Run(rim, high, stop, join).make()
    }

    private fun sharp(rim: InnerRim, high: Double): Boolean {
        val (left, right) = sides
        val at = inner / cos(turn)
        val bottom = Vertex(shape.at(at, 0.0, base(rim)))
        val change = Vertex(shape.at(at, 0.0, foot))
        val top = Vertex(shape.at(at - slope * (high - foot), 0.0, high))
        rim.edge(left.wall, right.wall, segment(bottom, change))
        rim.edge(left.chamfer, right.chamfer, segment(change, top))
        sides.forEach { rim.ends(ends, it, bottom, change, top) }
        rim.closed += listOf(ends.face, ends.upright)
        return true
    }

    private inner class Run(private val rim: InnerRim, private val high: Double, private val stop: Double, private val join: Double) {
        private val base = this@InsetSweep.base(rim)

        private fun top(a: Double) = shape.at(x(a) - slope * high, y(a), high)

        private fun bottom(a: Double) = shape.at(inner * cos(turn), y(a), base)

        private fun lower(a: Double, sign: Double): Vec3 {
            val side = if (sign == 0.0) sqrt(inner * inner - y(a) * y(a)) else (inner - sign * y(a) * sin(turn)) / cos(turn)
            return shape.at(side, y(a), (x(a) - side) / slope)
        }

        private fun topRate(a: Double) = shape.direction(-sin(a), cos(a), 0.0) * speed(a)

        private fun lowerRate(a: Double, sign: Double): Vec3 {
            val ratio = if (sign == 0.0) y(a) / sqrt(inner * inner - y(a) * y(a)) else sign * sin(turn) / cos(turn)
            val dx = -ratio * cos(a)
            return shape.direction(dx, cos(a), (-sin(a) - dx) / slope) * speed(a)
        }

        private val upper = listOf(Vertex(top(-stop)), Vertex(top(stop)))
        private val lower = listOf(Vertex(lower(-stop, -1.0)), Vertex(lower(stop, 1.0)))
        private val joins = if (join == 0.0) {
            Vertex(lower(0.0, 1.0)).let { listOf(it, it) }
        } else {
            listOf(Vertex(lower(-join, 0.0)), Vertex(lower(join, 0.0)))
        }
        private val feet = if (join == 0.0) {
            Vertex(shape.at(inner / cos(turn), 0.0, base)).let { listOf(it, it) }
        } else {
            listOf(Vertex(bottom(-join)), Vertex(bottom(join)))
        }

        fun make(): Boolean {
            if ((x(0.0) - inner) / slope <= base + fit.linear) return false
            rim.skins[ends.face] = shape.offset(stop, t)
            rim.edge(ends.face, ends.top, arc(-stop, stop, upper, ::top, ::topRate))
            sides.forEach(::side)
            if (join == 0.0) {
                rim.closed += ends.upright
                rim.edge(sides.first().wall, sides.last().wall, segment(feet.first(), joins.first()))
            } else {
                val circle = Circle(shape.circle.frame.copy(origin = shape.at(0.0, 0.0, base)), inner)
                rim.edge(ends.upright, ends.floor, along(circle, feet.first(), feet.last(), shape.at(inner, 0.0, base)))
                rim.edge(ends.upright, ends.face, arc(-join, join, joins, { lower(it, 0.0) }, { lowerRate(it, 0.0) }))
            }
            return true
        }

        private fun side(side: SweepSide) {
            val sign = side.sign
            val index = if (sign < 0.0) 0 else 1
            val from = if (sign < 0.0) -stop else join
            val to = if (sign < 0.0) -join else stop
            val endsOfArc = if (sign < 0.0) listOf(lower[index], joins[index]) else listOf(joins[index], lower[index])
            val edge = arc(from, to, endsOfArc, { lower(it, sign) }, { lowerRate(it, sign) })
            rim.edge(ends.face, side.wall, edge)
            rim.edge(ends.face, side.chamfer, segment(lower[index], upper[index]))
            if (join > 0.0) rim.edge(ends.upright, side.wall, segment(feet[index], joins[index]))
            rim.ends(ends, side, feet[index], lower[index], upper[index])
        }

        private fun arc(from: Double, to: Double, ends: List<Vertex>, point: (Double) -> Vec3, rate: (Double) -> Vec3): Edge {
            val curve = hermiteThrough(point, rate, from, to, fit.linear * AS_CUBIC)
            return Edge(curve, from, to, ends.first(), ends.last())
        }
    }
}

internal class InnerRim(val move: OffsetMove, private val fit: Tolerance, private val name: String) {
    val skins = mutableMapOf<Face, Surface>()
    val closed = mutableSetOf<Face>()
    private val bounds = mutableMapOf<Face, MutableList<Edge>>()
    private val lines = mutableMapOf<Pair<Face, Face>, MutableList<Vertex>>()

    fun edge(one: Face, other: Face, edge: Edge) {
        bounds.getOrPut(one) { mutableListOf() } += edge
        bounds.getOrPut(other) { mutableListOf() } += edge
    }

    fun ends(ends: SweepEnds, side: SweepSide, bottom: Vertex, foot: Vertex, top: Vertex) {
        lineEnd(ends.floor, side.wall, bottom)
        lineEnd(side.wall, side.chamfer, foot)
        lineEnd(side.chamfer, ends.top, top)
    }

    fun lineEnd(one: Face, other: Face, end: Vertex) {
        lines.getOrPut(one to other) { mutableListOf() } += end
    }

    fun body(before: Body): Body? {
        for ((pair, ends) in lines) {
            if (ends.size != 2 || ends.first().position.distanceTo(ends.last().position) <= fit.linear) return null
            edge(pair.first, pair.second, segment(ends.first(), ends.last()))
        }
        if (bounds.size + closed.size != before.faces.size) return null
        val faces = bounds.map { (face, edges) ->
            val surface = skins[face] ?: move.surfaceOf(face)
            val forward = face in skins || face.forward
            val loop = closedLoop(edges, surface, forward)
            Face(surface, forward, listOf(loop), FaceName("$name.${face.name.value}"))
        }
        return Body(faces).takeIf { BodyCheck.findings(it, fit).isEmpty() && WallCrossings(fit).of(it) == null }
    }
}
