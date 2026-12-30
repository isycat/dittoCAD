package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs

/**
 * The flat faces that two fillets used up between them, as the shoulder of a shaft whose root and rim are rounded by half
 * its width each: the fillets run on into each other along a circle, and the face both rounded is gone. Taken off
 * together, each needs it to end on. It lies in the plane both touch along that circle, so it is put back there with no
 * width, and widens as the fillets come off.
 */
internal class LandsBetween(private val body: Body, private val tolerance: Tolerance, private val nameOf: (Face, Face) -> FaceName) {
    /** The body with a land between each two of the faces called [rounds] that meet so, or null where none do. */
    fun putBack(rounds: Set<FaceName>): Body? {
        val candidates = rounds.asSequence().flatMap { body.facesCalled(it).asSequence() }
            .flatMap { it.edges.asSequence() }
            .filter { it.curve is Circle && it.isClosed }
            .distinct()
            .sortedWith(body.inEdgeOrder)
        val used = candidates.mapNotNull { edge ->
            val beside = body.facesOn(edge).takeIf { faces -> faces.size == 2 && faces.all { it.name in rounds } } ?: return@mapNotNull null
            landAt(edge, beside[0], beside[1])
        }.toList()
        if (used.isEmpty()) return null
        val replaced = used.groupBy { it.second }.mapValues { (face, lands) ->
            val swapped = lands.associate { it.edge to it.other }
            val now = { use: Coedge -> swapped[use.edge]?.let { Coedge(it, use.forward) } ?: use }
            val loops = face.loops.map { loop -> Loop(loop.coedges.map(now)) }
            listOf(Face(face.surface, face.forward, loops, face.name, face.origins))
        }
        return carriedBody(body, replaced, used.map { it.face })
    }

    /** The land [face] between the circle [edge] of one fillet and [other], the same circle as an edge of the fillet [second]. */
    private class Land(val face: Face, val edge: Edge, val other: Edge, val second: Face)

    private fun landAt(edge: Edge, first: Face, second: Face): Land? {
        val circle = edge.curve as Circle
        val out = first.normalAt(edge.midpoint)
        val smooth = out.distanceTo(second.normalAt(edge.midpoint)) <= tolerance.angular
        if (!smooth || 1.0 - abs(out dot circle.frame.z) > tolerance.angular) return null
        val corner = Vertex(edge.startVertex.position)
        val other = Edge(edge.curve, edge.start, edge.end, corner, corner)
        val forward = first.loops.flatMap { it.coedges }.single { it.edge === edge }.forward
        val loops = listOf(Loop(listOf(Coedge(edge, !forward))), Loop(listOf(Coedge(other, forward))))
        return Land(Face(Plane(Frame.fromZ(circle.frame.origin, out)), true, loops, nameOf(first, second)), edge, other, second)
    }
}
