package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.edgesMeeting
import kotlin.math.abs

internal class SplineCorners(private val thickness: Double, private val precision: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun joins(local: List<Face>, open: Set<FaceName>, hollow: Body, slabs: FaceSlabs): List<Body>? {
        val uses = local.asSequence().filter { it.surface is BSplineSurface && it.name !in open }.flatMap { face ->
            face.loops.asSequence().flatMap { it.coedges.asSequence() }.map { face to it }
        }
        val seams = uses.filter { (face, use) ->
            val edge = use.edge
            !edge.isClosed && (edge.curve is BSplineCurve || onExtrusion(face, edge))
        }.distinctBy { it.second.edge }
        return buildList {
            for ((a, use) in seams) {
                val edge = use.edge
                val b = incident(edge).singleOrNull { it !== a && it.name !in open } ?: continue
                val line = edge.curve as? Line
                val supported = if (line != null) onBore(b, line) else b.surface is BSplineSurface
                if (supported && separated(a, b, use) && hollow.reaches(edge)) {
                    add(slabs.splineJoin(edge, a, b) ?: return null)
                }
            }
        }
    }

    private fun onExtrusion(face: Face, edge: Edge): Boolean {
        val line = edge.curve as? Line ?: return false
        val spline = face.surface as BSplineSurface
        val axis = line.direction.normalized()
        val end = SplineEnd(precision)
        val across = end.leaving(spline, edge.startVertex.position, edge.endVertex.position, axis) ?: return false
        val normal = face.normalAt(edge.midpoint)
        return abs(normal dot across) <= precision.angular && abs(normal dot axis) <= precision.angular
    }

    private fun onBore(face: Face, line: Line): Boolean {
        val tube = face.surface as? Cylinder ?: return false
        return !face.forward && (tube.frame.z cross line.direction.normalized()).length <= precision.angular
    }

    private fun separated(a: Face, b: Face, use: Coedge): Boolean {
        val edge = use.edge
        val tangent = edge.curve.derivative((edge.start + edge.end) / 2.0)
        val first = a.normalAt(edge.midpoint)
        val second = b.normalAt(edge.midpoint)
        val along = if (use.forward) -tangent else tangent
        return (first dot (second cross along)) > precision.angular * along.length &&
            thickness * (first - second).length > precision.linear
    }

    // The two ruled ends of the wall slabs still share an edge on the outside of the part.
    private fun Body.reaches(edge: Edge): Boolean = edgesMeeting(edge.bounds, precision.linear).any { rim ->
        val line = edge.curve is Line
        val matches = if (line) rim.curve is Line else rim.curve is BSplineCurve
        matches && !rim.isClosed &&
            edge.distanceTo(rim.startVertex.position) <= precision.linear &&
            edge.distanceTo(rim.endVertex.position) <= precision.linear &&
            edge.distanceTo(rim.midpoint) <= precision.linear &&
            facesOn(rim).all { if (line) it.surface is Plane else it.surface is BSplineSurface }
    }
}
