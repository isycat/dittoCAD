package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops

/** Edges and faces of a body no longer or wider than the tolerance, as another program's rounding leaves between two walls. */
internal object Hairs {
    /**
     * [body] with the edges of its face [face] no longer than [tolerance] closed to points, and each sliver of a wall that
     * rose from one, left between two edges, shut along them. [body] itself where there are none or it is not sound so.
     */
    fun shutBeside(body: Body, face: Face, tolerance: Tolerance): Body {
        val hairs = face.edges.filter { isHair(it, tolerance.linear) }.takeIf { apart(it) }.orEmpty()
        if (hairs.isEmpty()) return body
        val slivers = hairs.flatMap(body::facesOn).filter { it !== face }.map { it.name }.distinct()
        val collapsed = EdgeCollapses(body, hairs).result()
        val shut = slivers.fold(collapsed) { made, name -> zipped(made, name) ?: made }
        return shut.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) } ?: body
    }

    /** Whether [edge] is open and no longer than [hair] between its corners. */
    fun isHair(edge: Edge, hair: Double): Boolean = !edge.isClosed && edge.startVertex.position.distanceTo(edge.endVertex.position) <= hair

    /** Whether no two of [edges] share a corner. */
    fun apart(edges: List<Edge>): Boolean = edges.flatMap { listOf(it.startVertex, it.endVertex) }.let { it.toSet().size == it.size }

    /** [body] less its face [name] of two edges between the same two corners, the faces beside it sharing the first; null where it is no such face. */
    fun zipped(body: Body, name: FaceName): Body? {
        val sliver = body.faceCalled(name) ?: return null
        val uses = sliver.loops.singleOrNull()?.coedges?.takeIf { it.size == 2 } ?: return null
        val (kept, gone) = uses[0].edge to uses[1].edge
        if (kept.isClosed || setOf(kept.startVertex, kept.endVertex) != setOf(gone.startVertex, gone.endVertex)) return null
        val onto = { use: Coedge ->
            if (use.edge !== gone) use else Coedge(kept, (use.startVertex === kept.startVertex))
        }
        val replaced = LinkedHashMap<Face, List<Face>>()
        replaced[sliver] = emptyList()
        for (face in body.facesOn(gone)) {
            if (face !== sliver && face.name != name) {
                replaced[face] = listOf(face.withLoops(face.loops.map { Loop(it.coedges.map(onto)) }))
            }
        }
        return carriedBody(body, replaced, emptyList())
    }
}
