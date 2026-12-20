package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.chainedLoops
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.spanAlong
import dittocad.kernel.topology.withLoops
import kotlin.math.hypot

// A straight bevel across a step consumes the short wall and stops on the plane beyond it.
internal class StepBevel(
    private val body: Body,
    asked: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val tolerance = asked.over(body)
    private val fit = tolerance.linear

    fun made(edge: Edge, distance: Double, name: String): Body? {
        if (edge.curve !is Line || distance <= fit) return null
        val faces = body.facesOn(edge)
        if (faces.size != 2 || faces.any { it.surface !is Plane }) return null
        val label = FaceName(faces.map { it.name.value }.sorted().joinToString("|", "$name[", "]"))
        if (body.facesCalled(label).isNotEmpty()) return null
        return faces.firstNotNullOfOrNull { wall ->
            val flat = faces.single { it !== wall }
            val made = outcomeOf { Cut(edge, distance, wall, flat).made(label) }.orNull()
            made?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
        }
    }

    private fun line(a: Vertex, b: Vertex): Edge {
        val span = b.position - a.position
        return Edge(Line(a.position, span.normalized()), 0.0, span.length, a, b)
    }

    private fun Edge.other(v: Vertex) = if (startVertex === v) endVertex else startVertex

    private class Tail(val old: Edge, val tip: Vertex, val kept: Edge)

    private inner class Corner(val a: Vertex, val up: Edge, val cap: Face) {
        val b = up.other(a)
    }

    private inner class End(val corner: Corner, val p: Tail, val q: Tail) {
        val cap = corner.cap
        val corners = listOf(corner.a, corner.b, q.tip, p.tip).map { it.position }
        val removed = setOf(corner.up, p.old, q.old)
        val cut = line(p.tip, q.tip)
        val kept = listOf(p.kept, q.kept, cut)
    }

    private inner class Cut(val edge: Edge, val d: Double, val wall: Face, val flat: Face) {
        private val axis = (edge.curve as Line).direction
        private val transverse = wall.normalAt(edge.midpoint)
        private val vertical = flat.normalAt(edge.midpoint)
        private val direction = transverse + vertical
        private val normal by lazy { direction.normalized() }

        fun made(label: FaceName): Body? {
            if (direction.length <= tolerance.angular || wall.loops.size != 1) return null
            val pair = listOf(edge.startVertex, edge.endVertex).map { across(it) ?: return null }
            val (first, last) = pair
            val opposite = body.edgesEnding(first.b).singleOrNull {
                it.other(first.b) === last.b && wall in body.facesOn(it) && it.parallel()
            } ?: return null
            val landing = body.facesOn(opposite).singleOrNull { it !== wall && it.surface is Plane }
            return landing?.let { Strip(opposite, it).made(pair, label) }
        }

        private fun across(at: Vertex): Corner? {
            val up = body.edgesEnding(at).singleOrNull { it !== edge && it.curve is Line && wall in body.facesOn(it) } ?: return null
            val cap = body.facesOn(up).singleOrNull { it !== wall && it.surface is Plane } ?: return null
            val span = up.other(at).position - at.position
            val short = (span dot vertical) < -fit && (axis cross span).length < d - fit
            return if (short) Corner(at, up, cap) else null
        }

        private fun Edge.parallel() = (curve as? Line)?.let { (it.direction cross axis).length <= tolerance.angular } == true

        private fun shared(vertex: Vertex, lhs: Face, rhs: Face) = body.edgesEnding(vertex).singleOrNull { line ->
            line.curve is Line && body.facesOn(line).let { lhs in it && rhs in it }
        }

        private fun clipped(edge: Edge, from: Vertex, distance: Double): Tail? {
            val end = edge.other(from)
            val span = end.position - from.position
            if (distance <= fit || distance >= span.length - fit) return null
            val tip = Vertex(from.position + span.normalized() * distance)
            val trimmed = if (edge.startVertex === from) line(tip, end) else line(end, tip)
            return Tail(edge, tip, trimmed)
        }

        private fun adjusted(face: Face, removed: Set<Edge>, fresh: List<Edge>): List<Face>? {
            val old = face.loops.singleOrNull { loop -> loop.coedges.any { it.edge in removed } } ?: return null
            val kept = old.coedges.filter { it.edge !in removed }
            val loop = chainedLoops(kept, fresh)?.singleOrNull() ?: return null
            return listOf(face.withLoops(face.loops.map { if (it === old) loop else it }))
        }

        private inner class Strip(val opposite: Edge, val landing: Face) {
            fun made(corners: List<Corner>, label: FaceName): Body? {
                val pair = corners.map { end(it) ?: return null }
                val affected = pair.map { it.cap } + listOf(wall, flat, landing)
                val distinct = affected.toSet()
                if (distinct.size != affected.size || !clear(pair, distinct)) return null
                return bevel(pair, label)
            }

            private fun bevel(pair: List<End>, label: FaceName): Body? {
                val (first, last) = pair
                val p = line(first.p.tip, last.p.tip)
                val q = line(first.q.tip, last.q.tip)
                if (listOf(p, q).any { ((it.endVertex.position - it.startVertex.position) dot axis) <= fit }) return null
                val area = Plane(Frame.fromZ(p.startVertex.position, normal))
                val loop = closedLoop(listOf(first.cut, last.cut, p, q), area, true)
                val bevel = Face(area, true, listOf(loop), label)
                return join(pair, bevel, p, q)
            }

            private fun join(pair: List<End>, bevel: Face, p: Edge, q: Edge): Body? {
                val top = adjusted(flat, pair.map { it.p.old }.toSet() + edge, pair.map { it.p.kept } + p) ?: return null
                val base = adjusted(landing, pair.map { it.q.old }.toSet() + opposite, pair.map { it.q.kept } + q) ?: return null
                val caps = pair.associate { it.cap to adjusted(it.cap, it.removed, it.kept).orEmpty() }
                val changed = caps + mapOf(wall to emptyList(), flat to top, landing to base)
                return if (caps.values.any { it.isEmpty() }) null else carriedBody(body, changed, listOf(bevel))
            }

            private fun end(corner: Corner): End? {
                val p = lead(corner) ?: return null
                val q = stop(corner, p.tip) ?: return null
                return End(corner, p, q)
            }

            // The setback is measured across the edge, including where the end plane is oblique.
            private fun lead(corner: Corner): Tail? {
                val a = corner.a
                val lead = shared(a, corner.cap, flat) ?: return null
                val span = (lead.other(a).position - a.position).normalized()
                val sine = (axis cross span).length
                if (sine <= tolerance.angular || (span dot transverse) >= -tolerance.angular) return null
                return clipped(lead, a, d / sine)
            }

            private fun stop(corner: Corner, tip: Vertex): Tail? {
                val b = corner.b
                val stop = shared(b, corner.cap, landing) ?: return null
                val slope = (stop.other(b).position - b.position).normalized() dot normal
                if (slope >= -tolerance.angular) return null
                return clipped(stop, b, ((tip.position - b.position) dot normal) / slope)
            }

            // The greatest radius and both axial extremes of the prism occur at its corners.
            private fun inBore(face: Face, hull: List<Vec3>) = when (val surface = face.surface) {
                is Cylinder -> hull.all { surface.frame.offAxis(it) < surface.radius - fit }
                is Torus -> {
                    val heights = hull.map { (it - surface.frame.origin) dot surface.frame.z }
                    val depth = maxOf(0.0, heights.min(), -heights.max())
                    val inner = maxOf(0.0, surface.major - hull.maxOf { surface.frame.offAxis(it) })
                    hypot(depth, inner) > surface.minor + fit
                }
                else -> false
            }

            // A positive-weight spline stays in the convex hull of its control points.
            private fun separate(face: Face, hull: List<Vec3>, direction: Vec3): Boolean {
                val spline = face.surface as? BSplineSurface
                val range = face.spanAlong(direction) ?: spline?.let {
                    val low = it.net.minOf { row -> row.minOf { point -> point dot direction } }
                    val high = it.net.maxOf { row -> row.maxOf { point -> point dot direction } }
                    (low - face.reach)..(high + face.reach)
                } ?: return false
                return hull.all { (it dot direction) > range.endInclusive + fit } || hull.all { (it dot direction) < range.start - fit }
            }

            private fun clear(pair: List<End>, affected: Set<Face>): Boolean {
                val hull = pair.flatMap { it.corners }
                val directions = listOf(axis, normal, vertical, transverse, landing.normalAt(opposite.midpoint)) +
                    pair.map { it.cap.normalAt(it.corner.a.position) }
                return meeting(Aabb.of(hull), fit).all { face ->
                    val normal = (face.surface as? Plane)?.frame?.z
                    face in affected || inBore(face, hull) || directions.any { separate(face, hull, it) } ||
                        (normal != null && separate(face, hull, normal))
                }
            }
        }
    }
}
