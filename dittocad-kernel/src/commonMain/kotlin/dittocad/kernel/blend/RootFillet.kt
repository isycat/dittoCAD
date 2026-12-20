package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.sweepWay
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.sqrt

internal class RootFillet(private val body: Body, private val edge: Edge, private val radius: Double, private val tolerance: Tolerance) {
    private val ends = listOf(edge.startVertex, edge.endVertex)
    private val origin = ends.first().position
    private val width = origin.distanceTo(ends.last().position)
    private val axis = (ends.last().position - origin) / width
    private val epsilon = tolerance.linear

    private class End(val rise: Edge, val high: Vertex, val wall: Face)

    private class Strip(val side: Face, val base: Face, val height: Double, val ends: List<End>)

    private fun end(side: Face, v: Vertex): End? {
        val post = side.edges.singleOrNull { it !== edge && (it.startVertex === v || it.endVertex === v) } ?: return null
        val wall = body.facesOn(post).singleOrNull { it !== side } ?: return null
        val high = if (post.startVertex === v) post.endVertex else post.startVertex
        return End(post, high, wall)
    }

    private fun strip(side: Face, base: Face): Strip? {
        if (side.loops.size != 1 || side.edges.size != ends.size * 2 || side.edges.any { it.curve !is Line }) return null
        val sides = ends.mapNotNull { end(side, it) }
        val high = side.edges.singleOrNull { it !== edge && sides.none { end -> end.rise === it } } ?: return null
        val top = body.facesOn(high).singleOrNull { it !== side }
        val up = base.normalAt(origin)
        val height = (sides.first().high.position - origin) dot up
        val right = sides.zip(ends).all { (end, p) -> (p.position + up * height).distanceTo(end.high.position) <= epsilon }
        val step = top?.surface is Plane && top.normalAt(origin).distanceTo(up) <= tolerance.angular
        return Strip(side, base, height, sides).takeIf { right && step && height > epsilon && height < radius - epsilon }
    }

    private fun strip(): Strip? {
        val faces = body.facesOn(edge)
        if (faces.size != 2 || faces.any { it.surface !is Plane }) return null
        val (a, b) = faces
        if (abs(a.normalAt(origin) dot b.normalAt(origin)) > tolerance.angular) return null
        return strip(a, b) ?: strip(b, a)
    }

    private inner class Fill(private val strip: Strip, private val label: String) {
        private val away = strip.side.normalAt(origin)
        private val up = strip.base.normalAt(origin)
        private val height = strip.height
        private val reach = sqrt(height * (2 * radius - height))
        private val centre = origin + away * reach + up * radius
        private val cylinder = Cylinder(Frame.fromZ(centre, axis, -up), radius)

        private fun rate(end: End): Double? {
            val normal = end.wall.normalAt(end.high.position)
            val along = normal dot axis
            if (abs(along) <= tolerance.angular || abs(normal dot up) > tolerance.angular) return null
            val surface = end.wall.surface
            val inside = if (end === strip.ends.first()) along > 0 else along < 0
            val sweep = (surface as? BSplineSurface)?.sweepWay(tolerance)
            val parallel = sweep != null && (sweep cross up).length <= tolerance.angular
            return if (surface is Plane || (inside && parallel)) -(normal dot away) / along else null
        }

        private fun bounded(shape: Surface, forward: Boolean, edges: List<Edge>, suffix: String): Face =
            Face(shape, forward, listOf(closedLoop(edges, shape, forward)), FaceName(label + suffix))

        private fun boundedFill(left: Double, right: Double): Body? {
            // Where the two ends meet first, they share a post and no tangent rail remains.
            val to = if (left > right) minOf(reach, width / (left - right)) else reach
            val stops = to < reach
            val heightAtEnd = if (stops) radius - sqrt(radius * radius - (reach - to) * (reach - to)) else 0.0
            if (to <= epsilon || (stops && heightAtEnd <= epsilon)) return null
            val bottom = ends.map { Vertex(it.position) }
            val top = strip.ends.map { Vertex(it.high.position) }
            val contact = Vertex(origin + away * to + axis * (left * to))
            val foot = if (stops) {
                listOf(contact, contact)
            } else {
                listOf(contact, Vertex(ends.last().position + away * to + axis * (right * to)))
            }
            if (!stops && foot[0].position.distanceTo(foot[1].position) <= epsilon) return null
            val post = bottom.zip(top, ::segment)
            val legs = bottom.zip(foot, ::segment)
            val lower = segment(bottom.first(), bottom.last())
            val outer = segment(top.first(), top.last())
            val at = if (stops) Vertex(contact.position + up * heightAtEnd) else null
            val rise = at?.let { segment(contact, it) }
            val rail = if (stops) null else segment(foot.first(), foot.last())
            val walls = listOf(away * left - axis, axis - away * right).mapIndexed { i, n ->
                Plane(Frame.fromZ(bottom[i].position, n))
            }
            val arcs = top.mapIndexed { i, p ->
                val far = at ?: foot[i]
                val section = sectionNear(cylinder, walls[i], p.position, radius, tolerance, listOf(p.position, far.position))
                along(section, p, far, (p.position + far.position) / 2.0)
            }
            val base = bounded(Plane(Frame.fromZ(origin, -up)), true, listOfNotNull(lower, rail) + legs, ".below")
            val back = bounded(Plane(Frame.fromZ(origin, -away)), true, listOf(lower, outer) + post, ".wall")
            val round = bounded(cylinder, false, listOfNotNull(outer, rail) + arcs, "")
            val caps = walls.mapIndexed { i, plane ->
                bounded(plane, true, listOfNotNull(post[i], legs[i], rise, arcs[i]), ".end$i")
            }
            return Body(listOf(base, back, round) + caps)
        }

        fun solid(): Body? {
            val left = rate(strip.ends.first()) ?: return null
            val right = rate(strip.ends.last()) ?: return null
            return boundedFill(left, right)
        }
    }

    fun made(name: String): Body? {
        val strip = strip() ?: return null
        val label = listOf(strip.side, strip.base).map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        return RootPocket(body, edge, radius, tolerance).made(strip.base, strip.side, strip.height, label) ?: added(strip, label)
    }

    private fun added(strip: Strip, label: String): Body? = outcomeOf {
        val tool = Fill(strip, label).solid() ?: return@outcomeOf null
        val made = Booleans.union(body, tool, tolerance).orFail()
        val sound = BodyCheck.soundSince(made, listOf(body), tolerance)
        // A cap at a curved wall is a bound only and must be buried by the wall in the union.
        val hidden = strip.ends.indices.all { i ->
            strip.ends[i].wall.surface is Plane || made.facesAnswering(FaceName("$label.end$i")).isEmpty()
        }
        val count = made.facesAnswering(FaceName(label)).size
        made.takeIf { sound && hidden && count == 1 }
    }.orNull()
}
