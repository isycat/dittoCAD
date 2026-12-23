package dittocad.kernel.construct

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin

internal class CylinderSides(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun on(face: Face): Sector? {
        val surface = face.surface as? Cylinder ?: return null
        if (face.loops.size != 1) return null
        val sides = face.edges.mapNotNull { edge -> side(face, surface, edge) }
        return if (sides.isEmpty()) null else Sector(surface, sides, fit)
    }

    private fun side(face: Face, cylinder: Cylinder, edge: Edge): Side? {
        val line = edge.curve as? Line ?: return null
        val axis = cylinder.frame.z
        if ((line.direction cross axis).length > fit.angular) return null
        return incident(edge).singleOrNull { it !== face }?.let { mate ->
            val other = mate.surface as? Cylinder ?: return@let null
            val offset = other.frame.origin - cylinder.frame.origin
            val d = (offset cross axis).length
            val parallel = (axis cross other.frame.z).length <= fit.angular
            val different = d > fit.linear || abs(cylinder.radius - other.radius) > fit.linear
            val turn = sign((offset cross (edge.midpoint - cylinder.frame.origin)) dot axis)
            val kept = face.forward && mate.forward
            val centre = Vec2(offset dot cylinder.frame.x, offset dot cylinder.frame.y)
            val at = cylinder.parameters(edge.midpoint).x
            if (parallel && different) Side(at, centre, other.radius, if (kept) turn else 0.0, mate.name in open) else null
        }
    }

    internal class Side(val at: Double, val centre: Vec2, private val radius: Double, val turn: Double, val opened: Boolean) {
        private val distance = centre.length

        fun intersection(r: Double, fit: Tolerance): Double? {
            if (distance <= abs(r - radius) + fit.linear || distance >= r + radius - fit.linear) return null
            return atan2(centre.y, centre.x) + turn * angle(r, radius)
        }

        // The common generator turns by the change of angle of the triangle between the axes and their intersection.
        fun rotation(r: Double, wall: Double, fit: Tolerance): Double {
            val separate = distance > abs(r - radius) + fit.linear && distance < r + radius - 2 * wall - fit.linear
            if (opened || turn == 0.0) return 0.0
            if (!separate || minOf(r, radius) <= wall) return 0.0
            return turn * (angle(r - wall, radius - wall) - angle(r, radius))
        }

        private fun angle(a: Double, b: Double): Double {
            val projection = (distance * distance + (a - b) * (a + b)) / (2 * distance * a)
            return acos(projection.coerceIn(-1.0, 1.0))
        }
    }

    internal class Sector(val cylinder: Cylinder, private val sides: List<Side>, private val fit: Tolerance) {
        fun span(start: Double, sweep: Double, wall: Double): Pair<Double, Double> {
            val end = start + sweep
            val from = start + minOf(0.0, change(start, wall))
            val to = end + maxOf(0.0, change(end, wall))
            return if (to - from < TWO_PI) from to (to - from) else start to sweep
        }

        private fun change(at: Double, wall: Double): Double = side(at)?.rotation(cylinder.radius, wall, fit) ?: 0.0

        private fun side(at: Double) = sides.singleOrNull { side ->
            val delta = side.at - at
            abs(atan2(sin(delta), cos(delta))) * cylinder.radius <= fit.linear
        }

        // An open side keeps its radius. Continue its arc across the wall to the smaller cylinder.
        fun opening(start: Double, sweep: Double, wall: Double, back: Double): Profile? {
            val end = start + sweep
            val left = side(start)?.takeIf { it.opened && it.turn > 0.0 }
            val right = side(end)?.takeIf { it.opened && it.turn < 0.0 }
            val inner = cylinder.radius - wall
            val outer = cylinder.radius + back
            if ((left == null && right == null) || inner <= fit.linear) return null
            fun arc(radius: Double): Pair<Vec2, Vec2>? {
                val a = angle(left, start, radius) ?: return null
                val b = angle(right, end, radius) ?: return null
                return (point(a, radius) to point(b, radius)).takeIf { b - a in fit.angular..TWO_PI }
            }
            val (from, to) = arc(inner) ?: return null
            return arc(outer)?.let { (first, last) ->
                val origin = Vec2(0.0, 0.0)
                val edges = listOf(
                    Segment.ArcTo(last, origin, true),
                    join(right, to),
                    Segment.ArcTo(from, origin, false),
                    join(left, first),
                )
                Profile(ProfileLoop.Path(first, edges))
            }
        }

        private fun angle(side: Side?, at: Double, radius: Double): Double? {
            if (side == null) return at
            val delta = (side.intersection(radius, fit) ?: return null) - at
            return at + atan2(sin(delta), cos(delta))
        }

        private fun point(at: Double, radius: Double) = Vec2(cos(at) * radius, sin(at) * radius)

        private fun join(side: Side?, to: Vec2) = if (side == null) Segment.LineTo(to) else Segment.ArcTo(to, side.centre, false)
    }
}
