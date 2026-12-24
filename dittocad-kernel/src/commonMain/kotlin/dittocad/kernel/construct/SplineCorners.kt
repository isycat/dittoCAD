package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.edgesMeeting

internal class SplineCorners(private val thickness: Double, private val precision: Tolerance, private val incident: (Edge) -> List<Face>) {
    fun joins(local: List<Face>, open: Set<FaceName>, hollow: Body, slabs: FaceSlabs): List<Body>? {
        val uses = local.asSequence().filter { it.surface is BSplineSurface && it.name !in open }.flatMap { face ->
            face.loops.asSequence().flatMap { it.coedges.asSequence() }.map { face to it }
        }
        val seams = uses.filter { (_, use) -> use.edge.curve is BSplineCurve && !use.edge.isClosed }.distinctBy { it.second.edge }
        return buildList {
            for ((a, use) in seams) {
                val b = incident(use.edge).singleOrNull { it !== a && it.surface is BSplineSurface && it.name !in open } ?: continue
                if (separated(a, b, use) && hollow.reaches(use.edge)) {
                    add(slabs.splineJoin(use.edge, a, b) ?: return null)
                }
            }
        }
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
        rim.curve is BSplineCurve && !rim.isClosed &&
            edge.distanceTo(rim.startVertex.position) <= precision.linear &&
            edge.distanceTo(rim.endVertex.position) <= precision.linear &&
            edge.distanceTo(rim.midpoint) <= precision.linear && facesOn(rim).all { it.surface is BSplineSurface }
    }
}
