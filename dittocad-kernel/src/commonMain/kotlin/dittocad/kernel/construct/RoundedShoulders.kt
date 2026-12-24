package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import kotlin.math.abs

internal class RoundedShoulders(private val open: Set<FaceName>, private val fit: Tolerance, private val incident: (Edge) -> List<Face>) {
    private class Shoulder(val round: Torus, val beyond: Face)

    fun keepsRim(plane: Face, loop: Loop): Boolean {
        val rim = loop.coedges.singleOrNull()?.edge ?: return false
        val shoulder = across(plane, rim) ?: return false
        val neck = shoulder.beyond.surface as? Cylinder ?: return false
        val radius = shoulder.round.major - shoulder.round.minor
        return plane.surface is Plane && shoulder.beyond.forward && abs(neck.radius - radius) <= fit.linear
    }

    fun endsBore(face: Face, edge: Edge): Boolean {
        val bore = face.surface as? Cylinder ?: return false
        val shoulder = across(face, edge) ?: return false
        val radius = shoulder.round.major + shoulder.round.minor
        val disk = shoulder.beyond.surface is Plane && shoulder.beyond.edges.size == 1
        return disk && !face.forward && abs(bore.radius - radius) <= fit.linear
    }

    fun stops(face: Face, cyl: Cylinder): List<Double> {
        val frame = cyl.frame
        return face.edges.mapNotNull { edge ->
            val rim = edge.curve as? Circle
            if (rim != null && endsBore(face, edge)) (rim.frame.origin - frame.origin) dot frame.z else null
        }
    }

    private fun across(face: Face, edge: Edge): Shoulder? {
        val fillet = tangent(face, edge)?.takeIf { !it.forward && it.name !in open } ?: return null
        val round = fillet.surface as? Torus ?: return null
        val other = fillet.edges.singleOrNull { it !== edge } ?: return null
        if (!parallel(edge, round) || !parallel(other, round)) return null
        return tangent(fillet, other)?.let { Shoulder(round, it) }
    }

    private fun tangent(face: Face, edge: Edge): Face? {
        if (!edge.isClosed || edge.curve !is Circle) return null
        val next = incident(edge).singleOrNull { it !== face } ?: return null
        return next.takeIf { face.normalAtMiddleOf(edge).distanceTo(it.normalAtMiddleOf(edge)) <= fit.angular }
    }

    private fun parallel(edge: Edge, round: Torus): Boolean {
        val rim = edge.curve as? Circle ?: return false
        return (round.frame.z cross rim.frame.z).length <= fit.angular && round.frame.offAxis(rim.frame.origin) <= fit.linear
    }
}
