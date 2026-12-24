package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

internal class RoundIntersections(private val thickness: Double, private val fit: Tolerance, private val body: Body) {
    private class End(val at: Vertex, val wall: Face, val flat: Face, val up: Vec3)

    fun joins(local: List<Face>, open: Set<FaceName>, exposed: (Vertex) -> Boolean): List<Body>? {
        val walls = local.asSequence().filter { it.forward && it.surface is Cylinder && it.name !in open }
        val candidates = walls.flatMap { wall ->
            wall.loops.asSequence().flatMap { it.coedges }.flatMap { ends(wall, it, open) }
        }
        val crossings = candidates.filter { exposed(it.at) }.mapNotNull { crossing(it, open) }
        return crossings.toList().map { it.fill() ?: return null }
    }

    private fun ends(wall: Face, use: Coedge, open: Set<FaceName>): List<End> {
        val edge = use.edge
        val line = edge.curve as? Line ?: return emptyList()
        val flat = body.facesOn(edge).singleOrNull { it.surface is Plane && it.name !in open } ?: return emptyList()
        val along = line.direction.normalized()
        val inward = if (use.forward) -along else along
        val cross = wall.normalAt(edge.midpoint) cross flat.normalAt(edge.midpoint)
        return if ((cross dot inward) > fit.angular) {
            listOf(End(edge.startVertex, wall, flat, -along), End(edge.endVertex, wall, flat, along))
        } else {
            emptyList()
        }
    }

    private fun across(at: Vertex, a: Face, b: Face, open: Set<FaceName>): Face? =
        body.edgesEnding(at).flatMap { body.facesOn(it) }.distinct().singleOrNull {
            it !== a && it !== b && it.forward && it.name !in open
        }

    private fun crossing(end: End, open: Set<FaceName>): Crossing? {
        val first = across(end.at, end.wall, end.flat, open) ?: return null
        return when (first.surface) {
            is Torus -> follow(end, first, end.flat, open)?.let { seam(end, first, it) }
            is Cylinder -> follow(end, first, end.wall, open)?.let { seam(end, it, first) }
            else -> null
        }
    }

    // One wall turns before the other, leaving a short edge between their tangent points.
    private fun follow(end: End, first: Face, beside: Face, open: Set<FaceName>): Face? {
        val link = body.edgesEnding(end.at).singleOrNull { first in body.facesOn(it) && beside in body.facesOn(it) } ?: return null
        val next = if (link.startVertex === end.at) link.endVertex else link.startVertex
        val before = if (beside === end.flat) end.wall else end.flat
        val other = across(next, first, beside, open) ?: return null
        val smooth = (first.normalAt(end.at.position) - before.normalAt(end.at.position)).length <= fit.angular
        return other.takeIf { smooth && (it.normalAt(next.position) - beside.normalAt(next.position)).length <= fit.angular }
    }

    private fun seam(end: End, cap: Face, roll: Face): Crossing? {
        val turn = cap.surface as? Torus ?: return null
        val round = roll.surface as? Cylinder ?: return null
        val x = end.flat.normalAt(end.at.position)
        val axis = round.frame.z
        val y = end.up - axis * (end.up dot axis)
        val name = "join.${cap.name}.${roll.name}"
        return if (y.length > fit.angular && abs(x dot axis) <= fit.angular) {
            Crossing(turn, round, end, y.normalized(), name).takeIf { it.reaches() }
        } else {
            null
        }
    }

    private inner class Crossing(val turn: Torus, val round: Cylinder, val end: End, val y: Vec3, val name: String) {
        private val at = end.at.position
        private val x = end.flat.normalAt(at)
        private val up = end.up
        private val d = (at - turn.frame.origin) dot x
        private val across = x cross up
        private val run = x cross y
        private val side = (at - turn.frame.origin) dot across
        private val skew = (round.radius + thickness) * abs(y dot across)

        fun reaches() = minOf(turn.minor, round.radius) > thickness + fit.linear &&
            (turn.frame.z cross up).length <= fit.angular && d > round.radius + thickness &&
            (turn.major - d) * (turn.major + d) > (skew + fit.linear) * (skew + fit.linear)

        // The swept strip stays on this side of the turning axis even where its generator slopes.
        fun fill(): Body? = outcomeOf {
            val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
            val path = roundedStrip(thickness, turn.minor, turn.major)
            val circle = Frame(turn.frame.origin, x, up)
            val rolled = Solids.revolve(path, circle, axis, TWO_PI, "$name.turn", fit).orFail()
            val extent = turn.major + turn.minor + thickness + skew
            val start = if (side > 0) 0.0 else -extent
            val shift = (round.frame.origin - turn.frame.origin) dot across
            val station = round.frame.origin + run * ((start - shift) / (run dot across))
            val length = extent / (run dot across)
            val swept = Solids.extrude(roundedStrip(thickness, round.radius, 0.0), Frame(station, x, y), length, name, fit).orFail()
            Booleans.intersect(swept, rolled, fit).orFail()
        }.orNull()
    }
}

internal fun roundedStrip(thickness: Double, radius: Double, centre: Double): Profile {
    val inset = radius - thickness
    val origin = Vec2(centre, 0.0)
    val start = Vec2(centre + inset, -thickness)
    val sides = listOf(
        Segment.LineTo(Vec2(centre + radius, -thickness)),
        Segment.LineTo(Vec2(centre + radius, 0.0)),
        Segment.ArcTo(Vec2(centre, radius), origin, true),
        Segment.LineTo(Vec2(centre, inset)),
        Segment.ArcTo(Vec2(centre + inset, 0.0), origin, false),
        Segment.LineTo(start),
    )
    return Profile(ProfileLoop.Path(start, sides))
}
