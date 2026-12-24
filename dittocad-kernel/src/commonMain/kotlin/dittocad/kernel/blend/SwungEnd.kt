package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.curvature
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A ball rolled over a rim swings on round the rim's end, on the floor, up to the walls past the corner; null where it meets none. */
internal fun Corners.swungEnd(vertex: Vertex, roll: OverRoll): Joint? = tried {
    val (floor, wall) = roll.floor to roll.wall
    val turns = turnsAt(vertex)
    val next = turns.map(Turn::face).distinct().singleOrNull { it !== floor && it !== wall } ?: return@tried null
    val up = between(turns, wall, next)
    val top = up.otherVertex(vertex)?.takeIf { it === roll.rim.startVertex || it === roll.rim.endVertex } ?: return@tried null
    val swing = Swing(roll, top, this)
    val steps = RunOut(this, swing.ending, floor, swing::cutBy).steps(vertex, next, between(turns, floor, next), top) ?: return@tried null
    val out = steps.last().to
    val arc = roll.arcThrough(swing.centre, swing.onFloor, top, vertex.position)
    // The contact starts square to the rim, so the middle of its way round lies on the side the edge runs out to.
    val onward = outward(roll.edge, vertex).normalized()
    val foot = along(swing.contact, swing.onFloor, out, vertex.position + onward * roll.size)
    val fan = swing.fan(out.position, onward) ?: return@tried null
    val forward = (fan.normal(fan.parameters(foot.midpoint)) dot floor.normalAt(foot.midpoint)) > 0.0
    val loop = closedLoop(listOf(arc, foot) + steps.map { it.cut }, fan, forward)
    Joint(
        ends = if (steps.size == 1) mapOf(steps.single().border to out) else emptyMap(),
        contacts = mapOf((roll.edge to floor) to swing.onFloor, (roll.edge to wall) to top),
        links = mapOf(next to listOf(steps.first().cut), floor to listOf(foot)),
        blendEnds = mapOf(roll.edge to listOf(arc)),
        corners = listOf(Face(fan, forward, listOf(loop), cornerName(listOf(floor, wall, next)))),
        past = passed(steps, mapOf(floor to listOf(foot))),
        gone = setOf(up),
        loose = steps.associate { it.to to stray(it.crossed ?: it.border) }.filterValues { it > 0.0 },
    )
}

/** The ball of [roll] swinging round [top], an end of its rim, all its circles passing through that point. */
private class Swing(private val roll: OverRoll, private val top: Vertex, private val corners: Corners) {
    val centre: Vec3 = roll.centreAt(top.position)
    private val path = roll.swingRound(top.position, centre)
    val contact: Curve = footOf(path, roll.floor.surface, corners.tolerance)
    val onFloor = Vertex(contact.point(contact.parameter(centre)))
    private val surface: Pipe = Pipe(path, roll.size, roll.floor.surface, -PI).let { pipe ->
        pipe.copy(seam = seamBetween(pipe.parameters(onFloor.position).y, pipe.parameters(top.position).y))
    }
    val ending = Ending(roll.edge, roll.floor, roll.wall, { contact }, surface, roll.size, centre = centre)

    fun cutBy(face: Face, from: Vertex, to: Vertex, near: Vec3): Edge =
        if (from === top) cutFromTop(face, to) else corners.cutBy(face, ending, from, to, near)

    /** The balls' arcs from [top] to the floor, the way [onward] to halfway round from [out] to the start; null on an open path. */
    fun fan(out: Vec3, onward: Vec3): BSplineSurface? {
        val turn = path.period ?: return null
        val start = path.parameter(centre)
        val way = if ((path.derivative(start) dot onward) > 0.0) 1.0 else -1.0
        val swung = wrapped((path.parameter(out) - start) * way, 0.0, turn)
        val ends = listOf(start, start + way * (swung + turn) / 2)
        val rails = listOf<(Arc) -> Pair<Vec3, Vec3>>(Arc::foot, Arc::middle, Arc::weight)
            .map { rail -> { u: Double -> rail(Arc(u)).first } to { u: Double -> rail(Arc(u)).second } }
        val (foot, middle, weight) = hermitesThrough(rails, ends.min(), ends.max(), corners.tolerance.linear)
        return BSplineSurface(
            foot.degree,
            2,
            foot.knots,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            foot.points.indices.map { listOf(top.position, middle.points[it] / weight.points[it].x, foot.points[it]) },
            weight.points.map { listOf(1.0, it.x, 1.0) },
        )
    }

    /** The rational quadratic arc from [top] to the floor of the ball centred at [u]: its controls and weight, each with its rate. */
    private inner class Arc(u: Double) {
        private val c = path.point(u)
        private val dc = path.derivative(u)
        private val a = (top.position - c) / roll.size
        private val f = (contact.point(u) - c) / roll.size
        private val da = -dc / roll.size
        private val df = (contact.derivative(u) - dc) / roll.size
        private val w = sqrt((1.0 + (a dot f)) / 2)
        private val dw = ((da dot f) + (a dot df)) / (4 * w)

        val foot = contact.point(u) to contact.derivative(u)
        val weight = Vec3(w, 0.0, 0.0) to Vec3(dw, 0.0, 0.0)
        val middle = (c * w + (a + f) * (roll.size / (2 * w))) to
            (c * dw + dc * w + ((da + df) - (a + f) * (dw / w)) * (roll.size / (2 * w)))
    }

    /** The way from [top] to the point of the ball centred at [at] on the path that lies [length] off it, towards the floor. */
    private fun way(at: Double, length: Double): Vec3 {
        val c = path.point(at)
        val out = (top.position - c) / roll.size
        val foot = roll.floor.surface.point(roll.floor.surface.parameters(c)) - c
        val down = (foot - out * (foot dot out)).normalized()
        val half = asin(length / (2 * roll.size))
        return down * cos(half) - out * sin(half)
    }

    /** [face]'s cut of the swing from [top], where the surface comes to a point, to [to], by its distance from [top]. */
    private fun cutFromTop(face: Face, to: Vertex): Edge {
        val end = path.parameter(to.position)
        val reach = to.position.distanceTo(top.position)
        val start = centreOver(face, 0.0, end)
        val at = { length: Double -> centreOver(face, length, start + (end - start) * length / reach) }
        val point = { length: Double -> top.position + way(at(length), length) * length }
        val slope = { length: Double ->
            val u = at(length)
            val p = top.position + way(u, length) * length
            val along = (p - path.point(u)) cross face.surface.gradient(p)
            along / (along dot way(u, length))
        }
        return Edge(hermiteThrough(point, slope, 0.0, reach, corners.tolerance.linear), 0.0, reach, top, to)
    }

    /** Where on the path near [seed] the ball meets [face] [length] off [top]; at no length, where it leaves [top] along the face. */
    private fun centreOver(face: Face, length: Double, seed: Double): Double {
        val off = { u: Double ->
            val way = way(u, length)
            when (length) {
                0.0 -> face.surface.gradient(top.position) dot way
                else -> face.surface.signedDistance(top.position + way * length) / length
            }
        }
        // The circles turn about the top: a point of one moves square to it, as fast as the path bends.
        val slope = { u: Double ->
            val way = way(u, length)
            val velocity = path.derivative(u)
            -(face.surface.gradient(top.position + way * length) dot velocity) * (way dot path.curvature(u))
        }
        return newton(seed, off, slope, corners.tolerance) ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the ball swinging round a rim's end does not meet the next wall",
            listOf(top.position),
            listOf(face.name),
        )
    }
}
