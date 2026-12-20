package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs

// From the picked flank, follow the bevelled teeth only to the first rising wall cut by the new plane.
internal class CrossedTeeth(body: Body, asked: Tolerance, adjacent: (Edge) -> List<Face> = body::facesOn) {
    private val fit by lazy { asked.over(body) }
    private val edges by lazy { SectorEdges(body, fit, adjacent) }

    fun moved(face: Face, distance: Double): Body? {
        val surface = face.surface as? Plane ?: return null
        if (!distance.isFinite() || distance <= fit.linear) return null
        val base = edges.around(face)?.singleOrNull { it.face.surface is Cylinder && it.edge.curve is Line } ?: return null
        val shaft = base.face.surface as Cylinder
        val outward = face.normalAt(surface.frame.origin)
        val plane = Plane(surface.frame.copy(origin = surface.frame.origin + outward * distance))
        return outcomeOf { Walk(shaft, plane, outward).moved(face, base.edge) }.orNull()
    }

    private class Flank(val face: Face, val foot: Edge, val ridge: Edge, val seams: Set<Edge>)

    private class End(val face: Face, val cap: SectorSide, val first: Edge, val last: Edge)

    private class Tooth(val rise: Flank, val fall: Flank, val ends: List<End>)

    private class Gap(val face: Face, val next: Edge, val arcs: Map<Face, Edge>)

    private class Row(val teeth: List<Tooth>, val gaps: List<Gap>) {
        val first = teeth.first()
        val last = teeth.last()
    }

    private class Trim(val wall: Edge, val a: Edge, val b: Edge, val start: Vertex, val stop: Vertex, val changes: Map<Face, List<Face>>)

    private fun post(a: Vertex, b: Vertex): Edge {
        val delta = b.position - a.position
        return Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
    }

    private inner class Walk(val shaft: Cylinder, val plane: Plane, val outward: Vec3) {
        private val axis = shaft.frame.z

        private fun height(p: Vec3) = (p - plane.frame.origin) dot outward

        private fun radial(p: Vec3): Vec3 {
            val offset = p - shaft.frame.origin
            return offset - axis * (offset dot axis)
        }

        private fun axial(edge: Edge) = (edge.curve as? Line)?.let { (it.direction cross axis).length <= fit.angular } == true

        private fun flank(face: Face, enter: Edge, rising: Boolean): Flank? {
            val surface = face.surface as? Plane ?: return null
            if (abs(surface.frame.z dot axis) > fit.angular || !axial(enter)) return null
            val rim = face.loops.singleOrNull()?.coedges ?: return null
            val far = rim.singleOrNull { it.edge !== enter && axial(it.edge) }?.edge ?: return null
            val seams = rim.map { it.edge }.toSet() - enter - far
            val side = if (rising) Flank(face, enter, far, seams) else Flank(face, far, enter, seams)
            val root = radial(side.foot.midpoint)
            val step = radial(side.ridge.midpoint) - root
            return side.takeIf { seams.size == 2 && (step dot root.normalized()) > fit.linear }
        }

        private fun tooth(rise: Flank, fall: Flank): Tooth? {
            val ends = rise.seams.map { arc -> end(rise, fall, arc) ?: return null }
            return Tooth(rise, fall, ends).takeIf { ends.first().cap.face !== ends.last().cap.face }
        }

        private fun end(rise: Flank, fall: Flank, arc: Edge): End? {
            val face = edges.beside(rise.face, arc) ?: return null
            val cone = face.surface as? Cone ?: return null
            if (!face.forward || (axis cross cone.frame.z).length > fit.angular) return null
            return edges.around(face)?.let { triangle(face, arc, fall, it) }
        }

        private fun triangle(face: Face, arc: Edge, fall: Flank, around: List<SectorSide>): End? {
            val cap = around.singleOrNull { edges.cap(it, face.surface as Cone) } ?: return null
            val other = around.singleOrNull { it.face === fall.face && it.edge in fall.seams } ?: return null
            val triangle = around.singleOrNull { it !== cap && it !== other }?.edge === arc
            val circle = cap.edge.curve as Circle
            val aligned = shaft.frame.offAxis(circle.frame.origin) <= fit.linear && abs(circle.radius - shaft.radius) <= fit.linear
            return if (triangle && aligned) End(face, cap, arc, other.edge) else null
        }

        private fun gap(fall: Flank): Gap? {
            val face = edges.beside(fall.face, fall.foot) ?: return null
            if (!face.forward || !face.surface.coincidesWith(shaft, fit, fall.foot.midpoint)) return null
            return edges.around(face)?.let { valley(face, fall, it) }
        }

        private fun valley(face: Face, fall: Flank, around: List<SectorSide>): Gap? {
            val next = around.singleOrNull { it.edge !== fall.foot && axial(it.edge) } ?: return null
            val caps = around.filter { it.face.surface is Plane && behind(it.edge) }
            val arcs = caps.associate { it.face to it.edge }
            return if (arcs.size == 2 && around.size == arcs.size + 2) Gap(face, next.edge, arcs) else null
        }

        // A circular valley is behind the plane if both ends and any included maximum are behind.
        private fun behind(edge: Edge): Boolean {
            val circle = edge.curve as? Circle ?: return false
            if (edge.end - edge.start >= PI) return false
            val high = circle.frame.origin + outward * circle.radius
            val atEnd = maxOf(height(edge.startVertex.position), height(edge.endVertex.position))
            return atEnd < -fit.linear && (height(high) < -fit.linear || edge.distanceTo(high) > fit.linear)
        }

        private fun first(face: Face, foot: Edge): Tooth? {
            val inside = flank(face, foot, true) ?: return null
            val other = edges.beside(face, inside.ridge) ?: return null
            return flank(other, inside.ridge, false)?.let { tooth(it, inside) }
        }

        private fun following(gap: Gap): Tooth? {
            val face = edges.beside(gap.face, gap.next) ?: return null
            val rise = flank(face, gap.next, true) ?: return null
            val other = edges.beside(face, rise.ridge)
            val fall = other?.let { flank(it, rise.ridge, false) }
            return fall?.let { tooth(rise, it) }
        }

        private fun row(first: Tooth): Row? {
            val teeth = mutableListOf(first)
            val gaps = mutableListOf<Gap>()
            val seen = mutableSetOf(first.rise.face, first.fall.face)
            fun advance(): Boolean {
                val gap = gap(teeth.last().fall) ?: return false
                val next = following(gap) ?: return false
                val fresh = seen.add(next.rise.face) && seen.add(next.fall.face)
                if (fresh) {
                    gaps += gap
                    teeth += next
                }
                return fresh
            }
            while (advance()) {
                val next = teeth.last()
                val high = height(next.rise.ridge.midpoint)
                if (high > fit.linear) return Row(teeth, gaps)
                if (high >= -fit.linear || height(next.fall.foot.midpoint) >= -fit.linear) return null
            }
            return null
        }

        private fun stop(flank: Flank, extend: Boolean): Vec3? {
            val a = flank.foot.midpoint
            val b = flank.ridge.midpoint
            val change = height(b) - height(a)
            if (change <= fit.linear) return null
            val t = -height(a) / change
            if (t <= 0.0 || (t > 1.0) != extend) return null
            return radial(a + (b - a) * t)
        }

        fun moved(face: Face, foot: Edge): Body? {
            val path = first(face, foot)?.let(::row) ?: return null
            val a = stop(path.first.rise, true) ?: return null
            val b = stop(path.last.rise, false)
            return b?.let { Joined(path, a, it).body() }
        }

        private inner class Joined(val row: Row, val a: Vec3, val b: Vec3) {
            private val first = row.first.rise
            private val selected = row.first.fall
            private val last = row.last.rise

            private fun trim(surface: Plane, cone: Cone, p: Vertex, q: Vertex): Edge? {
                val curve = edges.borders.crossing(surface, cone, p, q) ?: return null
                return edges.borders.between(curve, p, q)?.edge
            }

            private fun ordered(): Boolean {
                val start = radial(first.foot.midpoint)
                val end = radial(row.last.fall.foot.midpoint)
                val sense = (start cross end) dot axis
                fun follows(p: Vec3, q: Vec3) = ((p cross q) dot axis) * sense > 0.0
                val path = row.teeth.flatMap {
                    listOf(radial(it.rise.foot.midpoint), radial(it.rise.ridge.midpoint), radial(it.fall.foot.midpoint))
                }
                val sequence = path.drop(1).all { follows(start, it) } && path.zipWithNext(::follows).all { it }
                val moved = listOf(start, a, b, radial(last.ridge.midpoint), end)
                return sequence && moved.drop(1).all { follows(start, it) } && moved.zipWithNext(::follows).all { it }
            }

            // The new wall drops to the last tooth without entering the shaft or reversing in angle.
            private fun outside() = b.length > shaft.radius + fit.linear && ((a - b) dot b.normalized()) > fit.linear && ordered()

            private fun end(end: End): Trim? {
                val cap = end.cap.face
                val parts = row.teeth.map { it.ends.singleOrNull { it.cap.face === cap } ?: return null }
                val arcs = row.gaps.map { it.arcs[cap] ?: return null } + parts.map { it.cap.edge }
                return Bevel(parts, arcs).joined()
            }

            private inner class Bevel(val parts: List<End>, val arcs: List<Edge>) {
                private val owner = parts.first().face
                private val cone = owner.surface as Cone
                private val origin = (parts.first().cap.edge.curve as Circle).frame.origin

                private fun lifted(r: Vec3) = Vertex(origin + r + cone.frame.z * ((r.length - shaft.radius) / cone.slope))

                private fun left(x: Vertex): Edge? {
                    val foot = edges.shared(first.foot, parts.first().first) ?: return null
                    return trim(first.face.surface as Plane, cone, foot, x)
                }

                private fun right(y: Vertex): Edge? {
                    val peak = edges.shared(last.ridge, parts.last().first) ?: return null
                    return trim(last.face.surface as Plane, cone, y, peak)
                }

                fun joined(): Trim? {
                    if (abs(cone.slope) <= fit.angular) return null
                    if (!parts.all { cone.coincidesWith(it.face.surface, fit, it.cap.edge.midpoint) }) return null
                    val x = lifted(a)
                    val y = lifted(b)
                    val left = left(x) ?: return null
                    val right = right(y) ?: return null
                    return trim(plane, cone, x, y)?.let { Trim(it, left, right, x, y, changes(left, it, right)) }
                }

                private fun changes(left: Edge, wall: Edge, right: Edge): Map<Face, List<Face>> {
                    val border = arcs + listOf(left, wall, right, parts.last().last)
                    val loop = closedLoop(border, cone, true)
                    val names = parts.flatMapTo(mutableSetOf()) { it.face.origins }
                    val joined = Face(cone, true, listOf(loop), owner.name, names)
                    return parts.drop(1).associate { it.face to emptyList<Face>() } + (owner to listOf(joined))
                }
            }

            fun body(): Body? {
                if (!outside()) return null
                val ends = row.first.ends.map { end(it) ?: return null }
                val left = post(ends.first().start, ends.last().start)
                val right = post(ends.first().stop, ends.last().stop)
                val cap = row.first.ends.first().cap
                val outward = cap.face.normalAtMiddleOf(cap.edge)
                val forward = (left.curve.derivative(0.0) dot outward) < 0 && (right.curve.derivative(0.0) dot outward) < 0
                return if (forward) close(ends, left, right) else null
            }

            private fun close(ends: List<Trim>, left: Edge, right: Edge): Body? {
                val rise = edges.change(first.face, first.seams + first.ridge, ends.map { it.a } + left) ?: return null
                val fall = edges.change(last.face, last.seams + last.foot, ends.map { it.b } + right) ?: return null
                val border = ends.map { it.wall } + left + right
                val loop = closedLoop(border, plane, selected.face.forward)
                val strip = Face(plane, selected.face.forward, listOf(loop), selected.face.name, selected.face.origins)
                val altered = mapOf(selected.face to listOf(strip), first.face to listOf(rise), last.face to listOf(fall))
                val gone = row.gaps.map { it.face } + row.teeth.drop(1).dropLast(1).flatMap { listOf(it.rise.face, it.fall.face) }
                val changes = gone.associateWith { emptyList<Face>() } + ends.first().changes + ends.last().changes
                return edges.built(changes + altered, emptyList())
            }
        }
    }
}
