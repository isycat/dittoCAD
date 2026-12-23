package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.interiorPoints
import kotlin.math.PI
import kotlin.math.abs

internal class CoveredSector(
    private val body: Body,
    private val fit: Tolerance,
    private val incident: (Edge) -> List<Face> = body::facesOn,
) {
    fun cut(pick: Face, wall: Double, name: String): Body? {
        val cylinder = pick.surface as? Cylinder ?: return null
        if (cylinder.radius <= fit.linear || cylinder.radius >= wall) return null
        if (!CoveredRound(wall, fit, incident).covers(pick)) return null
        val ends = pick.edges.filter { it.curve is Circle }
        val centres = ends.map { centre(it, pick) ?: return null }
        if (centres.size != 2 || centres.first().position.distanceTo(centres.last().position) <= fit.linear) return null
        val section = Section(ends.zip(centres).toMap(), straightEdge(centres.first(), centres.last()))
        val sides = pick.loops.single().coedges.mapIndexed { index, use ->
            section.side(use, FaceName("$name.${pick.name.value}.opening$index"))
        }
        return replace(pick, cylinder, sides)
    }

    private fun centre(edge: Edge, pick: Face): Vertex? {
        val arc = edge.curve as Circle
        val mate = incident(edge).singleOrNull { it !== pick } ?: return null
        val end = mate.surface as? Torus ?: return null
        val radius = arc.frame.origin - end.frame.origin
        val aligned = abs(radius dot end.frame.z) <= fit.linear && abs(arc.frame.z dot end.frame.z) <= fit.angular
        val meridian = abs(radius.length - end.major) <= fit.linear && abs(radius dot arc.frame.z) <= fit.linear
        val tube = end.major > end.minor && abs(end.minor - arc.radius) <= fit.linear
        val convex = mate.forward && abs(edge.end - edge.start) < PI
        return Vertex(arc.frame.origin).takeIf { convex && aligned && meridian && tube }
    }

    private fun replace(pick: Face, cylinder: Cylinder, sides: List<Face>): Body? {
        if (sides.any { body.facesCalled(it.name).isNotEmpty() }) return null
        val bounds = sides.fold(pick.bounds) { box, side -> box.union(side.bounds) }
        // A separate shell wholly inside the sector need not cross any of its four new planes.
        val enclosed = body.facesMeeting(bounds, fit.linear).any { other ->
            val p = other.edges.firstOrNull()?.startVertex?.position ?: other.interiorPoints().firstOrNull() ?: return@any true
            cylinder.signedDistance(p) < -fit.linear && sides.all { it.surface.signedDistance(p) > fit.linear }
        }
        if (enclosed) return null
        val made = carriedBody(body, mapOf(pick to sides), emptyList())
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }

    // Every inward normal of the picked arc stops at its centre, shared by both radial walls.
    private class Section(ends: Map<Edge, Vertex>, private val axis: Edge) {
        private val spokes = ends.flatMap { (edge, centre) ->
            listOf(edge.startVertex, edge.endVertex).map { vertex -> vertex to straightEdge(vertex, centre) }
        }.toMap()

        fun side(use: Coedge, name: FaceName): Face {
            val a = spokes.getValue(use.startVertex)
            val b = spokes.getValue(use.endVertex)
            val arc = use.edge.curve as? Circle
            val rim = listOf(use, Coedge(b, true))
            val path = if (arc == null) rim + Coedge(axis, axis.startVertex === b.endVertex) else rim
            val along = use.endVertex.position - use.startVertex.position
            val normal = when {
                arc == null -> along cross (a.endVertex.position - a.startVertex.position)
                use.forward -> arc.frame.z
                else -> -arc.frame.z
            }
            val plane = Plane(Frame.fromZ(a.endVertex.position, normal))
            return Face(plane, true, listOf(Loop(path + Coedge(a, false))), name)
        }
    }
}
