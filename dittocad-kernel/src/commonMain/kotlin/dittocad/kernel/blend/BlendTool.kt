package dittocad.kernel.blend

import dittocad.kernel.boolean.FacesNear
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/**
 * What a blend of convex edges takes off a body, as a solid of its own: bounded by the blend's faces, turned about, and by
 * what it takes of each face beside them, that face's surface run on past its border where the blend ends past it, as in a
 * hole through a wall thinner than the fillet round the hole's mouth. Cut off the body, the body's other faces end the blend.
 */
internal class BlendTool(
    private val body: Body,
    private val chosen: Set<Edge>,
    /** The edge the blend of an edge leaves on a face. */
    private val contacts: Map<Pair<Edge, Face>, Edge>,
    /** The edges ended elsewhere than where they did, as they end now. */
    private val reEnded: Map<Edge, Edge>,
    private val joints: Map<Vertex, Joint>,
) {
    /** The piece at each end of an edge ended short that the blend takes, by the corner it ran to. */
    private val taken: Map<Edge, Map<Vertex, Edge>> = reEnded.mapValues { (was, now) ->
        val from = now.takeIf { it.startVertex !== was.startVertex }
            ?.let { was.startVertex to Edge(was.curve, was.start, it.start, was.startVertex, it.startVertex) }
        val to = now.takeIf { it.endVertex !== was.endVertex }
            ?.let { was.endVertex to Edge(was.curve, it.end, was.end, it.endVertex, was.endVertex) }
        listOfNotNull(from, to).toMap()
    }

    /** The faces the blend ends on or touches. */
    private val beside = joints.keys.flatMap { body.facesAt[it].orEmpty() }.distinct().sortedWith(body.inBodyOrder)

    /**
     * Which faces of the body [tool] is cut along: of those beside the blend each only along the piece of itself taken,
     * whose edges the blend was made with, and any other face.
     */
    fun meeting(tool: Body): FacesNear {
        val names = beside.mapTo(LinkedHashSet()) { it.name }
        val cutting = tool.faces.mapTo(LinkedHashSet()) { it.name }
        return FacesNear(Double.POSITIVE_INFINITY, names.mapTo(LinkedHashSet()) { it to it }, names, cutting)
    }

    /** The solid between the blend's [faces] and those of the body it is made between. */
    fun solid(faces: List<Face>): Body =
        Body(beside.mapNotNull(::takenOf) + faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name) })

    /** What the blend takes of [face]; null where it takes nothing. */
    private fun takenOf(face: Face): Face? {
        val uses = face.loops.flatMap { loop -> loop.coedges.flatMap { usesFor(it, face) } }.distinct()
        if (uses.isEmpty()) return null
        return Face(face.surface, face.forward, chained(uses), face.name)
    }

    /** The uses round what is taken of [face] that [use] of it and the corner it ends at bring. */
    private fun usesFor(use: Coedge, face: Face): List<Coedge> {
        val links = joints[use.endVertex]?.links?.get(face).orEmpty()
        val contact = contacts[use.edge to face]
        val now = contact ?: reEnded[use.edge] ?: use.edge
        val from = joints[use.edge.startVertex]?.contacts?.get(use.edge to face)
        val ahead = contact == null || contact.startVertex === from
        val end = Coedge(now, use.forward == ahead).endVertex
        val linked = if (links.isEmpty()) emptyList() else walk(end, links).map(Coedge::reversed)
        val along = when {
            use.edge in chosen -> listOf(use, Coedge(now, use.forward != ahead))
            else -> taken[use.edge].orEmpty().values.map { Coedge(it, use.forward) }
        }
        return along + linked
    }

    /**
     * [uses] joined end to end into loops. Where a blend narrows to nothing its edge and its contact come to one point,
     * and the way on from the edge there is back along the contact.
     */
    private fun chained(uses: List<Coedge>): List<Loop> {
        val remaining = LinkedHashSet<Coedge>(uses)
        val chosenLeft = LinkedHashSet<Coedge>()
        val byStart = LinkedHashMap<Vertex, ArrayList<Coedge>>()
        for (use in uses) {
            if (use.edge in chosen) chosenLeft += use
            byStart.getOrPut(use.startVertex) { ArrayList() } += use
        }
        fun take(use: Coedge) {
            remaining.remove(use)
            if (use.edge in chosen) chosenLeft.remove(use)
            byStart[use.startVertex]?.remove(use)
        }
        val loops = ArrayList<Loop>()
        while (remaining.isNotEmpty()) {
            val seed = chosenLeft.firstOrNull() ?: remaining.first()
            take(seed)
            val loop = arrayListOf(seed)
            while (true) {
                val next = onFrom(loop.last(), byStart[loop.last().endVertex]) ?: break
                loop += next
                take(next)
            }
            val end = loop.last().endVertex
            if (end !== loop.first().startVertex) {
                fail(FailureKind.INVALID_RESULT, "a blend's boundary does not close", listOf(end.position))
            }
            loops += Loop(loop)
        }
        return loops
    }

    /** The one of [candidates] starting at [use]'s end, from an edge to a contact or back where either may; null where none does. */
    private fun onFrom(use: Coedge, candidates: List<Coedge>?): Coedge? {
        if (candidates.isNullOrEmpty()) return null
        val wantChosen = use.edge !in chosen
        return candidates.firstOrNull { (it.edge in chosen) == wantChosen } ?: candidates.first()
    }
}
