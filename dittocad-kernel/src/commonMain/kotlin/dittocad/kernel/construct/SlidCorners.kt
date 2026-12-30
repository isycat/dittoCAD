package dittocad.kernel.construct

import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.hypot

internal class SlidCorners(
    private val body: Body,
    private val face: Face,
    asked: Tolerance,
    private val incident: (Vertex) -> List<Edge> = { v -> body.incidentEdges(v) },
) {
    private val tolerance = asked.over(body)

    fun moved(distance: Double): Body? {
        val cone = face.surface as? Cone ?: return null
        if (!face.forward || distance >= -tolerance.linear || cone.slope == 0.0) return null
        return face.loops.singleOrNull()?.let { slide(it.coedges, cone, distance) }
    }

    private fun slide(rim: List<Coedge>, cone: Cone, distance: Double): Body? {
        val axis = cone.frame.z
        val base = rim.singleOrNull { across(it.edge, cone) } ?: return null
        val walls = walls(rim, base, axis) ?: return null
        // A cone offset along its normal is the same cone translated along its axis.
        val by = axis * (-distance * hypot(1.0, cone.slope) / cone.slope)
        val circle = base.edge.curve as Circle
        val cylinder = Cylinder(circle.frame, circle.radius)
        return rails(rim, axis, by)?.let { rails ->
            floors(rails.values, walls, cylinder)?.let { floors -> patch(base, walls, floors, rails, by) }
        }
    }

    private fun walls(rim: List<Coedge>, base: Coedge, axis: Vec3): List<Face>? {
        val walls = rim.filterNot { it === base }.map { beside(it.edge) ?: return null }
        return walls.takeIf { walls.isNotEmpty() && walls.all { along(it, axis) } }
    }

    private fun rails(rim: List<Coedge>, axis: Vec3, by: Vec3): Map<Vertex, Rail>? = rim.associate { use ->
        val start = use.startVertex
        val rail = incident(start).singleOrNull { edge ->
            val line = edge.curve as? Line
            line != null && (line.direction cross axis).length <= tolerance.angular
        } ?: return null
        start to Rail(start, rail, by)
    }

    private fun beside(edge: Edge) = body.facesOn(edge).singleOrNull { it !== face }

    private fun across(edge: Edge, cone: Cone): Boolean {
        val circle = edge.curve as? Circle ?: return false
        if (cone.frame.offAxis(circle.frame.origin) > tolerance.linear) return false
        val plane = beside(edge)?.surface as? Plane ?: return false
        return (plane.frame.z cross cone.frame.z).length <= tolerance.angular
    }

    private fun along(wall: Face, axis: Vec3): Boolean {
        val plane = wall.surface as? Plane ?: return false
        return abs(plane.frame.z dot axis) <= tolerance.angular
    }

    private fun floors(rails: Collection<Rail>, walls: List<Face>, cylinder: Cylinder): List<Face>? {
        val floors = rails.flatMap { body.facesOn(it.old) }.distinct().filterNot { it in walls }
        return floors.takeIf { list ->
            list.isNotEmpty() && list.all { floor ->
                floor.forward && cylinder.coincidesWith(floor.surface, tolerance, floor.edges.first().midpoint)
            }
        }
    }

    private fun patch(base: Coedge, walls: List<Face>, floors: List<Face>, rails: Map<Vertex, Rail>, by: Vec3): Body? {
        val rim = face.loops.single().coedges
        val shift = Transform.translation(by)
        val moved = rim.associate { use ->
            val edge = use.edge
            val a = rails.getValue(edge.startVertex).tip
            val b = rails.getValue(edge.endVertex).tip
            edge to Edge(edge.curve.transformed(shift), edge.start, edge.end, a, b)
        }
        val shortened = rails.values.associate { it.old to (it.shortened(tolerance) ?: return null) }
        val replacements = moved + shortened
        fun replaced(use: Coedge) = replacements[use.edge]?.let { Coedge(it, use.forward) } ?: use
        val cap = Face(face.surface.transformed(shift), face.forward, listOf(Loop(rim.map(::replaced))), face.name, face.origins)
        val kept = walls.associateWith { wall -> listOf(wall.withLoops(wall.loops.map { Loop(it.coedges.map(::replaced)) })) }
        // The old arc and the moved arc close the two gaps between the shortened floors.
        val ends = floors.flatMap { floor -> floor.loops.flatMap { it.coedges.map(::replaced) } }
        val first = floors.first()
        val traced = RegionTracer(first.surface, first.forward, tolerance).trace(ends + base + replaced(base).reversed(), emptyList())
        val loops = traced.singleOrNull() ?: return null
        val floor = Face(first.surface, first.forward, loops, first.name, floors.flatMap { it.origins }.toSet())
        val changed = kept + floors.associateWith { emptyList<Face>() } + (first to listOf(floor)) + (face to listOf(cap))
        val result = carriedBody(body, changed, emptyList())
        return result.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private class Rail(private val start: Vertex, val old: Edge, by: Vec3) {
        val tip = Vertex(start.position + by)

        fun shortened(tolerance: Tolerance): Edge? {
            val line = old.curve as? Line ?: return null
            val t = line.parameter(tip.position)
            if (t <= old.start + tolerance.linear || t >= old.end - tolerance.linear) return null
            if (line.point(t).distanceTo(tip.position) > tolerance.linear) return null
            return if (old.startVertex === start) {
                Edge(line, t, old.end, tip, old.endVertex)
            } else {
                Edge(line, old.start, t, old.startVertex, tip)
            }
        }
    }
}

private fun Body.incidentEdges(v: Vertex): List<Edge> = facesAt[v].orEmpty()
    .flatMapTo(LinkedHashSet()) { it.edges }
    .filter { it.startVertex === v || it.endVertex === v }
