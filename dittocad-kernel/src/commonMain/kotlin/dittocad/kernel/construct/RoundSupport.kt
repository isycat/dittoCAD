package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Transform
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
import kotlin.math.abs
import kotlin.math.sqrt

internal class RoundSupport(private val body: Body, private val tolerance: Tolerance) {
    fun moved(name: FaceName, distance: Double): Body? {
        val face = body.faceCalled(name)?.takeIf { it.surface is Plane } ?: return null
        val normal = face.normalAtMiddleOf(face.edges.firstOrNull() ?: return null)
        val rounds = face.edges.mapNotNull { edge -> beside(face, edge, normal) }.toSet()
        if (rounds.isEmpty() || rounds.any { !supported(it, face, normal) }) return null
        val shift = Shift(normal, distance)
        val moving = (rounds + face).associateWith { it.surface.transformed(shift.translation) }
        return outcomeOf { Patch(moving, shift).made() }.orNull()?.takeIf {
            BodyCheck.soundSince(it, listOf(body), tolerance.over(body))
        }
    }

    private fun beside(face: Face, edge: Edge, normal: Vec3): Face? {
        val line = edge.curve as? Line ?: return null
        val other = body.facesOn(edge).singleOrNull { it !== face } ?: return null
        val cylinder = other.surface as? Cylinder ?: return null
        return other.takeIf {
            (line.direction cross cylinder.frame.z).length <= tolerance.angular &&
                it.normalAtMiddleOf(edge).distanceTo(normal) <= tolerance.angular
        }
    }

    private fun supported(round: Face, plane: Face, normal: Vec3): Boolean {
        val sides = round.edges.mapNotNull { edge ->
            val other = body.facesOn(edge).singleOrNull { it !== round } ?: return false
            val n = other.normalAtMiddleOf(edge)
            if (n.distanceTo(round.normalAtMiddleOf(edge)) > tolerance.angular) return@mapNotNull null
            if (edge.curve !is Line || other.surface !is Plane) return false
            other to n
        }
        return sides.any { it.first === plane } && sides.any { it.first !== plane } &&
            sides.all { (wall, n) -> wall === plane || abs(n dot normal) <= tolerance.angular }
    }

    private inner class Patch(val moving: Map<Face, Surface>, val shift: Shift) {
        private val rim = moving.keys.flatMapTo(LinkedHashSet()) { it.edges }
        private val borders = RoundBorders(tolerance)

        fun made(): Body? {
            val vertices = rim.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
            val moved = vertices.associateWith { Vertex(corner(it) ?: return null) }
            val edges = vertices.flatMapTo(LinkedHashSet(), body::edgesEnding)
            val uses = edges.associateWith { edge ->
                RoundWork.supportEdges++
                val a = moved[edge.startVertex] ?: edge.startVertex
                val b = moved[edge.endVertex] ?: edge.endVertex
                replacement(edge, a, b) ?: return null
            }
            val faces = edges.flatMapTo(LinkedHashSet(), body::facesOn)
            val changes = faces.associateWith { face ->
                val loops = face.loops.map { loop -> Loop(loop.coedges.map { it.replaced(uses) }) }
                listOf(Face(moving[face] ?: face.surface, face.forward, loops, face.name, face.origins))
            }
            return carriedBody(body, changes, emptyList())
        }

        private fun Coedge.replaced(uses: Map<Edge, Coedge>): Coedge = uses[edge]?.let { if (forward) it else it.reversed() } ?: this

        private fun corner(vertex: Vertex): Vec3? {
            val edges = body.edgesEnding(vertex)
            val staying = edges.filterNot { it in rim }
            val at = vertex.position
            if (staying.isNotEmpty()) return shift.on(staying.singleOrNull()?.curve, at)
            val wall = edges.flatMap(body::facesOn).distinct().singleOrNull { it !in moving } ?: return null
            return shift.railEnd(wall.surface, at)
        }

        private fun replacement(edge: Edge, a: Vertex, b: Vertex): Coedge? {
            if (edge !in rim) return borders.between(edge.curve, a, b, edge)
            val curve = when (val old = edge.curve) {
                is Line -> {
                    val chord = b.position - a.position
                    if ((chord dot old.direction) <= tolerance.linear) return null
                    Line(a.position, chord.normalized())
                }
                is Circle -> old.transformed(shift.translation)
                else -> crossing(edge, a, b) ?: return null
            }
            return borders.between(curve, a, b, edge.takeIf { edge.curve is Circle })
        }

        private fun crossing(edge: Edge, a: Vertex, b: Vertex): Curve? {
            val walls = body.facesOn(edge).map { moving[it] ?: it.surface }
            return if (walls.size == 2) borders.crossing(walls.first(), walls.last(), a, b) else null
        }
    }

    private inner class Shift(val normal: Vec3, val distance: Double) {
        val translation = Transform.translation(normal * distance)

        fun on(curve: Curve?, point: Vec3): Vec3? = when (curve) {
            is Line -> (curve.direction dot normal).takeIf { abs(it) > tolerance.angular }?.let {
                point + curve.direction * (distance / it)
            }
            is Circle -> radial(curve.frame.origin, curve.frame.z, curve.radius, point)
            else -> null
        }

        fun railEnd(surface: Surface, point: Vec3): Vec3? {
            val frame = when (surface) {
                is Plane -> return translation.point(point).takeIf { abs(surface.frame.z dot normal) <= tolerance.angular }
                is Cylinder -> surface.frame
                is Torus -> surface.frame
                else -> return null
            }
            val center = frame.origin + frame.z * ((point - frame.origin) dot frame.z)
            return radial(center, frame.z, point.distanceTo(center), point)
        }

        // The circle at this station keeps the root on the same side of the axis.
        private fun radial(center: Vec3, axis: Vec3, radius: Double, point: Vec3): Vec3? {
            if (abs(normal dot axis) > tolerance.angular) return null
            val height = (point - center) dot normal
            val across = point - center - normal * height
            val next = height + distance
            if (across.length <= tolerance.linear || abs(next) >= radius) return null
            return center + normal * next + across.normalized() * sqrt(radius * radius - next * next)
        }
    }
}
