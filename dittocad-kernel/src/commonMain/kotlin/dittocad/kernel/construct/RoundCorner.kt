package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

internal class RoundCorner(private val body: Body, asked: Tolerance, private val adjacent: (Edge) -> List<Face> = body::facesOn) {
    private val fit = asked.over(body)

    // The three cylinder axes determine one point beyond the spherical patch.
    private val sides = 3

    fun joined(face: Face, distance: Double): Body? {
        val ball = face.surface as? Sphere ?: return null
        val reach = if (face.forward) -distance else distance
        if (reach < ball.radius || face.edges.size != sides || face.loops.size != 1) return null
        val walls = face.edges.associateWith { edge ->
            adjacent(edge).singleOrNull { it !== face && it.forward == face.forward && it.surface is Cylinder } ?: return null
        }
        val points = face.loops.single().coedges.map { it.startVertex }
        val distinct = walls.values.distinct().size == sides && points.distinct().size == sides
        return if (distinct) Junction(ball).meet(face, walls, points) else null
    }

    private inner class Junction(ball: Sphere) {
        private val radius = ball.radius
        private val origin = ball.frame.origin

        fun meet(face: Face, walls: Map<Edge, Face>, points: List<Vertex>): Body? {
            val axes = walls.mapValues { (edge, wall) ->
                val opposite = points.single { it !== edge.startVertex && it !== edge.endVertex }
                direction(wall.surface as Cylinder, edge, opposite) ?: return null
            }
            val apex = vertex(axes.values.toList()) ?: return null
            val spokes = points.associateWith { point ->
                val (left, right) = axes.filterKeys { it.startVertex === point || it.endVertex === point }.values.toList()
                section(point, apex, left, right) ?: return null
            }
            return body.withCorner(face, walls, spokes, fit)
        }

        private fun direction(wall: Cylinder, edge: Edge, opposite: Vertex): Vec3? {
            val rim = edge.curve as? Circle ?: return null
            val axis = wall.frame.z
            val aligned = rim.frame.origin.distanceTo(origin) <= fit.linear && (rim.frame.z cross axis).length <= fit.angular
            if (!aligned || abs(wall.radius - radius) > fit.linear || wall.frame.offAxis(origin) > fit.linear) return null
            val sign = (opposite.position - origin) dot axis
            return axis.takeIf { abs(sign) > fit.linear && edge.end - edge.start < PI }?.let { if (sign > 0) it else -it }
        }

        // The signed distances along all three axes agree on the forward branch.
        private fun vertex(axes: List<Vec3>): Vertex? {
            val (a, b, c) = axes
            val line = (b - a) cross (c - a)
            if (line.length <= fit.angular) return null
            val radial = (line cross a).length
            if (radial <= fit.angular || abs(line dot a) <= fit.angular) return null
            val scale = if ((line dot a) > 0) radius else -radius
            return Vertex(origin + line * (scale / radial))
        }

        // Equal-radius cylinders meet on the bisector in an ellipse, from the common tangent to the triple point.
        private fun section(point: Vertex, apex: Vertex, a: Vec3, b: Vec3): Edge? {
            val common = a cross b
            if (common.length <= fit.angular) return null
            val mid = (a + b).normalized()
            val normal = common.normalized()
            val minor = if (((point.position - origin) dot normal) > 0) normal else -normal
            val ellipse = Ellipse(Frame(origin, mid, minor), radius / (a cross mid).length, radius)
            val delta = apex.position - origin
            val at = atan2((delta dot minor) / radius, (delta dot mid) / ellipse.major)
            val end = PI / 2
            val matches = ellipse.point(end).distanceTo(point.position) <= fit.linear &&
                ellipse.point(at).distanceTo(apex.position) <= fit.linear
            return if (matches && at > 0 && at < end) Edge(ellipse, at, end, apex, point) else null
        }
    }
}

internal fun Body.withCorner(removed: Face, walls: Map<Edge, Face>, spokes: Map<Vertex, Edge>, fit: Tolerance): Body? {
    fun inward(at: Vertex) = spokes.getValue(at).let { Coedge(it, it.startVertex === at) }
    fun extended(wall: Face, edge: Edge): Face {
        fun path(use: Coedge) = if (use.edge !== edge) {
            listOf(use)
        } else {
            listOf(inward(use.startVertex), inward(use.endVertex).reversed())
        }
        return wall.withLoops(wall.loops.map { Loop(it.coedges.flatMap(::path)) })
    }
    val changes = walls.entries.associate { (edge, wall) -> wall to listOf(extended(wall, edge)) }
    val result = carriedBody(this, changes + (removed to emptyList()), emptyList())
    return result.takeIf { BodyCheck.soundSince(it, listOf(this), fit) }
}
