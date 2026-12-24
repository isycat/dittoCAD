package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.spanAlong
import kotlin.math.abs
import kotlin.math.hypot

internal class CrossingCones(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun clear(wall: Body, faces: List<Face>, thickness: Double): Body? {
        val cuts = faces.asSequence().filter { it.forward && it.name !in open && it.loops.size > 1 }.flatMap { face ->
            val main = face.surface as? Cone ?: return@flatMap emptySequence()
            face.loops.asSequence().mapNotNull { loop ->
                val branch = branch(face, loop) ?: return@mapNotNull null
                val at = loop.coedges.first().edge.midpoint
                Passage(main, branch, thickness, fit).tool(at, wall.bounds)
            }
        }
        val opened = cuts.fold(wall) { solid, cut -> cutCavity(solid, cut, fit) ?: return null }
        return Trimming(faces, thickness).clear(opened)
    }

    private fun sides(face: Face): List<Side> {
        val main = face.surface as? Cone ?: return emptyList()
        return face.loops.filterNot { face.loops.size > 1 && branch(face, it) != null }.flatMap { loop ->
            loop.coedges.flatMap { use ->
                val other = incident(use.edge).singleOrNull { it !== face && it.name !in open }
                when {
                    other == null || !insideCorner(face, use, other) -> emptyList()
                    other.surface is Plane -> tangentSides(main, other)
                    crosses(main, other) -> listOf(Side(other, false))
                    else -> emptyList()
                }
            }
        }
    }

    private fun crosses(main: Cone, other: Face): Boolean {
        val cone = other.surface as? Cone ?: return false
        return other.forward && (cone.frame.z cross main.frame.z).length > fit.angular
    }

    private fun tangentSides(main: Cone, plane: Face): List<Side> = plane.edges.mapNotNull { edge ->
        if (edge.curve !is Line) return@mapNotNull null
        val face = incident(edge).singleOrNull { it !== plane && it.name !in open } ?: return@mapNotNull null
        if (!crosses(main, face)) return@mapNotNull null
        val normal = face.normalAt(edge.midpoint)
        val across = plane.normalAt(edge.midpoint)
        Side(face, true).takeIf { (normal dot across) > 0.0 && (normal cross across).length <= fit.angular }
    }

    private class Side(val face: Face, val tangent: Boolean)

    private inner class Trimming(private val faces: List<Face>, private val thickness: Double) {
        private val main = (faces.firstOrNull()?.surface as? Cone)?.takeIf { cone ->
            faces.all { face -> (face.surface as? Cone)?.let { sameBranch(cone, it) } == true }
        }

        fun clear(wall: Body): Body? {
            val branches = faces.filter { it.forward && it.name !in open }.flatMap(::sides).groupBy { it.face }
            return branches.entries.fold(wall) { solid, (face, contacts) ->
                val inset = if (contacts.any { it.tangent }) thickness else 0.0
                val tool = tool(face, inset) ?: return@fold solid
                if (!tool.bounds.overlaps(solid.bounds, fit.linear)) return@fold solid
                val cut = cutCavity(solid, tool, fit) ?: return null
                attached(cut)
            }
        }

        private fun tool(face: Face, inset: Double): Body? {
            val cone = face.surface as Cone
            val axis = cone.frame.z
            val span = face.spanAlong(axis) ?: return null
            val origin = cone.frame.origin dot axis
            val low = span.start - origin + inset
            val high = span.endInclusive - origin - inset
            val radius = cone.radius - thickness * hypot(1.0, cone.slope)
            val a = radius + low * cone.slope
            val b = radius + high * cone.slope
            if (high - low <= fit.linear || minOf(a, b) <= fit.linear) return null
            val start = Vec2(a, low)
            val end = Vec2(b, high)
            val passage = main?.takeIf { inset > 0.0 }?.let { TangentPassage(it, cone, thickness) }
            return passage?.tool(face, start, end) ?: frustum(cone, start, end, fit)
        }

        // A cut can leave a piece of the revolved wall beyond every trim of its source.
        private fun attached(cut: Body): Body {
            if (cut.shells.size < 2) return cut
            val parts = cut.shells.map { Body(it) }
            if (parts.any { it.properties.volume <= 0.0 }) return cut
            return parts.singleOrNull { part -> faces.any { reaches(it, part.bounds) } } ?: cut
        }

        private fun reaches(face: Face, box: Aabb): Boolean {
            val centre = box.center
            val range = box.size.length / 2.0 + thickness + fit.linear
            val ball = Aabb(centre, centre).grown(range)
            if (face.edges.any { it.bounds.overlaps(ball) }) return true
            val surface = face.surface
            val foot = surface.point(surface.parameters(centre))
            return face.locate(foot, fit) != Containment.OUTSIDE
        }
    }

    private fun branch(main: Face, loop: Loop): Cone? {
        val neighbours = loop.coedges.mapNotNull { use ->
            val other = incident(use.edge).singleOrNull { it !== main && it.name !in open && it.forward }
            other?.takeIf { insideCorner(main, use, it) }?.surface as? Cone
        }
        if (neighbours.size != loop.coedges.size) return null
        val first = neighbours.firstOrNull() ?: return null
        return first.takeIf { neighbours.all { other -> sameBranch(first, other) } }
    }

    private fun insideCorner(main: Face, use: Coedge, other: Face): Boolean {
        val e = use.edge
        val at = e.midpoint
        val tangent = e.curve.derivative((e.start + e.end) / 2.0)
        val inward = main.normalAt(at) cross (if (use.forward) tangent else -tangent)
        return (inward dot other.normalAt(at)) > fit.angular * tangent.length
    }

    private fun sameBranch(first: Cone, other: Cone): Boolean {
        val axis = first.frame.z
        val second = other.frame.z
        if ((axis cross second).length > fit.angular || first.frame.offAxis(other.frame.origin) > fit.linear) return false
        val height = (other.frame.origin - first.frame.origin) dot axis
        val radius = first.radius + first.slope * height
        return abs(first.slope - other.slope * (axis dot second)) <= fit.angular && abs(radius - other.radius) <= fit.linear
    }

    private inner class TangentPassage(private val main: Cone, private val side: Cone, private val thickness: Double) {
        private val along = main.frame.z
        private val axis = side.frame.z
        private val origin = side.frame.origin
        private val cross = along cross axis
        private val distance = (main.frame.origin - origin) dot cross
        private val into = if (distance > 0) cross else -cross

        fun tool(face: Face, low: Vec2, high: Vec2): Body? {
            if (abs(along dot axis) > fit.angular || abs(distance) <= fit.linear) return null
            val planes = face.loops.singleOrNull()?.coedges?.mapNotNull { tangent(face, it) } ?: return null
            if (planes.size != 2) return null
            val (a, b) = planes.sortedBy { it dot along }
            if ((a dot along) >= -fit.angular || (b dot along) <= fit.angular) return null
            val bottom = end(low, a, b)
            val top = end(high, a, b)
            if (!clear(bottom + top)) return null
            val panels = listOf(a, into, b, -into).mapIndexed { i, normal ->
                val j = (i + 1) % bottom.size
                listOf(bottom[i], bottom[j], top[j], top[i]) to normal
            }
            return buildPolyhedronBody(panels + listOf(bottom to -axis, top to axis), fit)
                ?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
        }

        private fun tangent(face: Face, use: Coedge): Vec3? {
            val edge = use.edge
            val line = edge.curve as? Line ?: return null
            val plane = incident(edge).singleOrNull { it !== face && it.name !in open && it.surface is Plane } ?: return null
            val normal = plane.normalAt(edge.midpoint)
            val radial = face.normalAt(edge.midpoint)
            val aligned = (normal dot radial) > 0.0 && (normal cross radial).length <= fit.angular
            val away = normal cross (if (use.forward) -line.direction else line.direction)
            return normal.takeIf { aligned && (away dot into) > fit.angular * away.length && (normal dot into) <= fit.angular }
        }

        private fun end(section: Vec2, a: Vec3, b: Vec3): List<Vec3> {
            val centre = origin + axis * section.y
            val offset = section.x / hypot(1.0, side.slope)
            fun on(n: Vec3, x: Double): Vec3 {
                val height = (offset - x * (n dot into)) / (n dot along)
                return centre + into * x + along * height
            }
            return listOf(on(a, 0.0), on(a, abs(distance)), on(b, abs(distance)), on(b, 0.0))
        }

        // The end by the branch axis stays outside the wall and the opposite end stays inside its bore.
        private fun clear(points: List<Vec3>): Boolean {
            val offsets = points.map { it - main.frame.origin }
            val radii = offsets.map { main.radius + main.slope * (it dot along) }
            val margin = thickness * hypot(1.0, main.slope) + fit.linear
            return radii.max() + margin < abs(distance) && radii.min() - margin > offsets.maxOf { abs(it dot axis) }
        }
    }

    private class Passage(private val main: Cone, private val side: Cone, private val thickness: Double, private val fit: Tolerance) {
        private val axis = side.frame.z
        private val offset = side.frame.origin - main.frame.origin
        private val centre = -(offset dot axis)
        private val along = offset dot main.frame.z

        fun tool(at: Vec3, wall: Aabb): Body? {
            val foot = side.frame.origin + axis * centre
            val parallel = abs(main.frame.z dot axis)
            if (parallel > fit.angular || foot.distanceTo(main.frame.origin + main.frame.z * along) > fit.linear) return null
            val direction = if (((at - foot) dot axis) > 0.0) axis else -axis
            val reach = (wall.center - foot) dot direction
            val half = (wall.size dot Vec3(abs(axis.x), abs(axis.y), abs(axis.z))) / 2.0
            val length = reach + half + fit.linear
            if (length <= fit.linear || length * parallel > fit.linear) return null
            val limit = centre + length * (axis dot direction)
            return section(minOf(centre, limit), maxOf(centre, limit))
        }

        // If the whole inset branch fits inside the main cone at the axes' crossing, this half cannot cut the far wall.
        private fun section(low: Double, high: Double): Body? {
            val radius = side.radius - thickness * hypot(1.0, side.slope)
            val a = radius + side.slope * low
            val b = radius + side.slope * high
            val reach = maxOf(a, b) + fit.linear
            val inner = main.radius + main.slope * along - thickness * hypot(1.0, main.slope)
            if (minOf(a, b) <= fit.linear || reach >= inner - abs(main.slope) * reach) return null
            return frustum(side, Vec2(a, low), Vec2(b, high), fit)
        }
    }
}

internal fun frustum(side: Cone, low: Vec2, high: Vec2, fit: Tolerance): Body? {
    val section = Profile.polygon(listOf(Vec2(0.0, low.y), low, high, Vec2(0.0, high.y)))
    val frame = Frame(side.frame.origin, side.frame.x, side.frame.z)
    val turn = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    return Solids.revolve(section, frame, turn, TWO_PI, "shell.branch", fit).orNull()
}
