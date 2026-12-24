package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.clamped
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.atan2
import kotlin.math.sqrt

// At the end of an extruded spline a straight continuation is a plane tangent along the whole end line.
internal class SplineFlanks(
    private val body: Body,
    private val tolerance: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit by lazy { tolerance.over(body) }

    fun raised(name: FaceName, distance: Double): Body? {
        if (distance <= tolerance.linear || !distance.isFinite()) return null
        val face = body.faceCalled(name)?.takeIf { it.forward } ?: return null
        val tip = face.surface as? Cylinder ?: return null
        val rim = rim(face) ?: return null
        val raised = tip.copy(radius = tip.radius + distance)
        val walls = rim.uses.associateWith { use -> neighbours(use.edge).singleOrNull { it !== face } ?: return null }
        val flanks = rim.sides.mapNotNull { use -> flank(use, walls.getValue(use), tip, raised) }
        val distinct = walls.values.toSet().size == walls.size
        return if (distinct && flanks.size == rim.sides.size) Build(raised, walls, flanks).joined(face, rim) else null
    }

    private class Rim(val uses: List<Coedge>, val sides: List<Coedge>, val ends: List<Coedge>)

    private fun rim(face: Face): Rim? {
        val uses = face.loops.singleOrNull()?.coedges ?: return null
        val sides = uses.filter { it.edge.curve is Line }
        val ends = uses.filter { it.edge.curve is Circle }
        return Rim(uses, sides, ends).takeIf { sides.size == 2 && ends.size == 2 && uses.size == sides.size + ends.size }
    }

    private inner class Build(val raised: Cylinder, val walls: Map<Coedge, Face>, val flanks: List<Flank>) {
        val rails = flanks.flatMap { it.rails }.associateBy { it.startVertex }

        fun joined(face: Face, rim: Rim): Body? {
            if (rails.size != rim.uses.size || rim.uses.any { it.startVertex !in rails }) return null
            val caps = rim.ends.associateWith { use -> end(use) ?: return null }
            val top = caps + flanks.associate { it.base to it.lift }
            val next = Face(raised, true, listOf(Loop(rim.uses.map(top::getValue))), face.name, face.origins)
            val changed = caps.map { (use, arc) ->
                val cap = walls.getValue(use)
                cap to listOf(continued(cap, use, arc, rails))
            }.toMap() + (face to listOf(next))
            val added = flanks.map { it.panel(face.name) }
            if (added.any { body.facesCalled(it.name).isNotEmpty() }) return null
            val result = carriedBody(body, changed, added)
            return result.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
        }

        private fun end(use: Coedge): Coedge? {
            val plane = walls.getValue(use).surface as? Plane ?: return null
            if ((plane.frame.z cross raised.frame.z).length > fit.angular) return null
            return arc(use, rails, raised.radius)
        }
    }

    private fun continued(cap: Face, original: Coedge, top: Coedge, rails: Map<Vertex, Coedge>): Face {
        val run = listOf(rails.getValue(original.endVertex), top.reversed(), rails.getValue(original.startVertex).reversed())
        val loops = cap.loops.map { loop ->
            Loop(loop.coedges.flatMap { if (it.edge === original.edge) run else listOf(it) })
        }
        return cap.withLoops(loops)
    }

    private fun arc(use: Coedge, rails: Map<Vertex, Coedge>, radius: Double): Coedge? {
        val edge = use.edge
        val curve = (edge.curve as Circle).copy(radius = radius)
        fun turn(vertex: Vertex): Double {
            val a = vertex.position - curve.frame.origin
            val b = rails.getValue(vertex).endVertex.position - curve.frame.origin
            return atan2((a cross b) dot curve.frame.z, a dot b)
        }
        val start = edge.start + turn(edge.startVertex)
        val end = edge.end + turn(edge.endVertex)
        if (end - start <= fit.angular || curve.period - (end - start) <= fit.angular) return null
        val a = rails.getValue(edge.startVertex).endVertex
        val b = rails.getValue(edge.endVertex).endVertex
        if (curve.point(start).distanceTo(a.position) > fit.linear || curve.point(end).distanceTo(b.position) > fit.linear) return null
        return Coedge(Edge(curve, start, end, a, b), use.forward)
    }

    private fun flank(base: Coedge, wall: Face, tip: Cylinder, raised: Cylinder): Flank? {
        val spline = wall.surface as? BSplineSurface ?: return null
        val axis = tip.frame.z
        val a = base.startVertex.position
        val b = base.endVertex.position
        val across = SplineEnd(fit).leaving(spline, a, b, axis) ?: return null
        val normal = (b - a).normalized() cross across
        val aligned = ((b - a).normalized() cross axis).length <= fit.angular
        val tangent = (normal - wall.normalAtMiddleOf(base.edge)).length <= fit.angular
        return distance(tip, raised, a, across)?.takeIf { aligned && tangent }?.let { reach ->
            Flank(base, wall, across * reach, Plane(Frame.fromZ(a, normal)))
        }
    }

    private fun distance(tip: Cylinder, raised: Cylinder, a: Vec3, across: Vec3): Double? {
        val radius = a - tip.frame.origin
        val projection = radius dot across
        if (projection <= fit.linear) return null
        // The positive root, written without subtracting nearly equal lengths.
        val rise = (raised.radius - tip.radius) * (raised.radius + tip.radius)
        return rise / (sqrt(projection * projection + rise) + projection)
    }

    private class Flank(val base: Coedge, val wall: Face, delta: Vec3, val plane: Plane) {
        val rails = listOf(base.startVertex, base.endVertex).map { v -> line(v, Vertex(v.position + delta)) }
        val lift = line(rails.first().endVertex, rails.last().endVertex)

        private fun line(a: Vertex, b: Vertex): Coedge {
            val delta = b.position - a.position
            return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
        }

        fun panel(name: FaceName): Face {
            val path = Loop(listOf(base, rails.last(), lift.reversed(), rails.first().reversed()))
            return Face(plane, true, listOf(path), FaceName("${wall.name.value}~to~${name.value}"), wall.origins)
        }
    }
}

internal class SplineEnd(private val fit: Tolerance) {
    fun leaving(raw: BSplineSurface, a: Vec3, b: Vec3, axis: Vec3): Vec3? {
        val sheet = when {
            raw.degreeV == 1 && raw.net.first().size == 2 -> raw
            raw.degreeU == 1 && raw.net.size == 2 -> raw.transposed()
            else -> return null
        }
        if (sheet.degreeU <= 1 || sheet.periodU != null || sheet.weights != null) return null
        return fromSeam(sheet.clamped().net, a, b, axis)?.let { tangent(it.first(), it[1], axis) }
    }

    private fun fromSeam(rows: List<List<Vec3>>, a: Vec3, b: Vec3, axis: Vec3): List<List<Vec3>>? {
        val ordered = if (rows.first().any { it.distanceTo(a) <= fit.linear }) rows else rows.asReversed()
        val end = ordered.first()
        if (listOf(a, b).any { p -> end.none { it.distanceTo(p) <= fit.linear } }) return null
        val along = end.last() - end.first()
        if (along.length <= fit.linear || (along.normalized() cross axis).length > fit.angular) return null
        return ordered.takeIf { rows.all { (it.last() - it.first() - along).length <= fit.linear } }
    }

    private fun tangent(end: List<Vec3>, next: List<Vec3>, axis: Vec3): Vec3? {
        // The first leg of each column of the clamped net fixes the tangent along that column.
        val legs = end.zip(next) { p, q ->
            val v = p - q
            v - axis * (v dot axis)
        }
        if (legs.any { it.length <= fit.linear }) return null
        val way = legs.first().normalized()
        return way.takeIf { legs.all { leg -> (leg.normalized() - way).length <= fit.angular } }
    }
}
