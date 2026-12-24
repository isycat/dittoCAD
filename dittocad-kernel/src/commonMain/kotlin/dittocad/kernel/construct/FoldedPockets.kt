package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.locate
import kotlin.math.abs

internal class FoldedPockets(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun wall(body: Body, seed: Face, thickness: Double): Pair<List<Face>, Body>? {
        val a = half(seed) ?: return null
        val b = half(a.across) ?: return null
        if (b.across !== seed || a.mouth !== b.mouth) return null
        if (a.left !== b.right || a.right !== b.left) return null
        val pocket = listOf(seed, a.across, a.left, a.right, a.end, b.end, a.mouth)
        val cut = pocket.takeIf { it.distinct().size == it.size }?.let { Pocket(it, thickness, fit).solid() }
        return cut?.takeIf { clear(body, it, pocket, thickness) }?.let { listOf(seed, a.across) to it }
    }

    private fun clear(body: Body, cut: Body, pocket: List<Face>, thickness: Double): Boolean {
        val others = body.facesMeeting(cut.bounds, fit.linear).filterNot { it in pocket || boreBeside(it, cut, pocket, thickness) }.toSet()
        if (others.isEmpty()) return true
        if (others.any { face -> face.surface !is Plane || cut.edges.any { hits(face, it) } }) return false
        return body.edgesMeeting(cut.bounds, fit.linear).all { edge ->
            incident(edge).none { it in others } || misses(cut, edge)
        }
    }

    // The expanded pocket reaches only the near half of a bore wholly beyond an original side.
    private fun boreBeside(face: Face, cut: Body, pocket: List<Face>, thickness: Double): Boolean {
        val bore = face.surface as? Cylinder ?: return false
        if (face.forward || face.name in open) return false
        val origin = bore.frame.origin
        val axis = bore.frame.z
        val projections = cut.vertices.map { vertex -> origin + axis * ((vertex.position - origin) dot axis) }
        return pocket.drop(2).dropLast(1).any { side ->
            val plane = side.surface as Plane
            val normal = if (side.forward) plane.frame.z else -plane.frame.z
            val radius = bore.radius * (normal cross axis).length
            val distance = projections.minOf { centre -> (plane.frame.origin - centre) dot normal }
            distance > maxOf(radius, thickness) + fit.linear
        }
    }

    private fun misses(cut: Body, edge: Edge): Boolean =
        edge.curve is Line && cut.faces.none { hits(it, edge) } && cut.locate(edge.midpoint, fit) == Containment.OUTSIDE

    private fun hits(face: Face, edge: Edge): Boolean {
        val frame = (face.surface as Plane).frame
        val p = edge.startVertex.position
        val q = edge.endVertex.position
        val a = (p - frame.origin) dot frame.z
        val b = (q - frame.origin) dot frame.z
        return when {
            abs(a) <= fit.linear && face.locate(p, fit) != Containment.OUTSIDE -> true
            abs(b) <= fit.linear && face.locate(q, fit) != Containment.OUTSIDE -> true
            a * b < 0.0 -> face.locate(p + (q - p) * (a / (a - b)), fit) != Containment.OUTSIDE
            else -> false
        }
    }

    private class Half(val across: Face, val left: Face, val right: Face, val end: Face, val mouth: Face)

    private fun half(face: Face): Half? {
        val loop = quad(face) ?: return null
        val mates = neighbours(face, loop) ?: return null
        val ridge = convexEdge(face, loop, mates) ?: return null
        val around = mates.drop(ridge) + mates.take(ridge)
        val (across, left, end, right) = around
        return mouth(face, left, end, right)?.let { Half(across, left, right, end, it) }
    }

    private fun convexEdge(face: Face, loop: List<Coedge>, mates: List<Face>): Int? {
        val corners = loop.indices.map { i ->
            val use = loop[i]
            val tangent = (use.edge.curve as Line).direction
            val along = if (use.forward) tangent else -tangent
            val into = face.normalAtMiddleOf(use.edge) cross along
            into dot mates[i].normalAtMiddleOf(use.edge)
        }
        if (corners.any { abs(it) <= fit.angular }) return null
        return corners.indices.singleOrNull { corners[it] < -fit.angular }
    }

    private fun mouth(face: Face, left: Face, end: Face, right: Face): Face? {
        val loop = quad(end) ?: return null
        val mates = neighbours(end, loop) ?: return null
        val i = mates.indices.singleOrNull { mates[it] === face } ?: return null
        val around = mates.drop(i) + mates.take(i)
        val (_, first, mouth, last) = around
        return mouth.takeIf { first === left && last === right }
    }

    private fun quad(face: Face): List<Coedge>? {
        if (face.surface !is Plane || face.name in open) return null
        val loop = face.loops.singleOrNull()?.coedges ?: return null
        val sides = 4
        return loop.takeIf { it.size == sides && it.all { use -> use.edge.curve is Line } }
    }

    private fun neighbours(face: Face, loop: List<Coedge>): List<Face>? {
        val mates = loop.mapNotNull { use ->
            incident(use.edge).singleOrNull { it !== face && it.surface is Plane && it.name !in open }
        }
        return mates.takeIf { it.size == loop.size }
    }
}

private class Pocket(faces: List<Face>, thickness: Double, private val fit: Tolerance) {
    private class Side(face: Face, offset: Double) {
        private val plane = face.surface as Plane
        val normal = if (face.forward) plane.frame.z else -plane.frame.z
        val point = plane.frame.origin - normal * offset
        fun height(p: Vec3) = (p - point) dot normal
        fun polygon(vararg points: Vec3) = points.toList() to -normal
    }

    private val walls = faces.dropLast(1).map { Side(it, thickness) }
    private val mouth = Side(faces.last(), thickness)

    fun solid(): Body? {
        val (a, b, left, right) = walls
        val (front, back) = walls.takeLast(2)
        val l = section(left, a, b, front, back) ?: return null
        val r = section(right, a, b, front, back) ?: return null
        val panels = listOf(
            a.polygon(l.crest, l.front, r.front, r.crest),
            b.polygon(l.crest, l.back, r.back, r.crest),
            left.polygon(l.crest, l.front, l.near, l.far, l.back),
            right.polygon(r.crest, r.front, r.near, r.far, r.back),
            front.polygon(l.front, r.front, r.near, l.near),
            back.polygon(l.back, r.back, r.far, l.far),
            listOf(l.near, r.near, r.far, l.far) to mouth.normal,
        )
        return buildPolyhedronBody(panels, fit)?.takeIf { BodyCheck.findings(it, fit).isEmpty() }
    }

    private class Section(val crest: Vec3, val front: Vec3, val back: Vec3, val near: Vec3, val far: Vec3)

    private fun section(side: Side, a: Side, b: Side, front: Side, back: Side): Section? {
        val ridge = meet(side, a, b) ?: return null
        val start = meet(side, a, front) ?: return null
        val end = meet(side, b, back) ?: return null
        val near = meet(side, mouth, front) ?: return null
        val far = meet(side, mouth, back) ?: return null
        val points = listOf(ridge, start, end, near, far)
        val inside = withinEnds(points)
        val below = listOf(ridge, start, end).all { mouth.height(it) < -fit.linear }
        val folded = a.height(end) < -fit.linear && b.height(start) < -fit.linear
        val deep = below && listOf(near, far).all { belowRoof(it, a, b) }
        return if (inside && folded && deep) Section(ridge, start, end, near, far) else null
    }

    private fun withinEnds(points: List<Vec3>) = walls.drop(2).all { bound -> points.all { bound.height(it) >= -fit.linear } }

    private fun belowRoof(p: Vec3, a: Side, b: Side) = a.height(p) > fit.linear && b.height(p) > fit.linear

    private fun meet(a: Side, b: Side, c: Side): Vec3? {
        val det = a.normal dot (b.normal cross c.normal)
        if (abs(det) <= fit.angular) return null
        val p = a.point
        val shift = (c.normal cross a.normal) * b.height(p) + (a.normal cross b.normal) * c.height(p)
        return p - shift * (1.0 / det)
    }
}
