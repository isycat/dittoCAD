package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.reachable
import kotlin.concurrent.Volatile

/**
 * How the faces of [body] stand beside one another, for finding what a face is part of: two faces share an edge, and the
 * edge may be on the rim of an opening in one of them, the mouth of a hole or the foot of a boss, which that face is
 * whole without. A hole's wall is part of the hole and not of the face it opens in.
 */
internal class Neighbours(body: Body) {
    private class Beside(val joined: List<Face>, val growth: List<Face>)

    private val rims = LinkedHashMap<Face, Set<Edge>>()
    private val byFace = LinkedHashMap<Face, Beside>()
    private val users by lazy { body.facesOf }
    private var regions = emptyMap<Face, List<Face>>()

    private fun openings(face: Face): Set<Edge> = if (face.loops.size <= 1) {
        emptySet()
    } else {
        rims.getOrPut(face) {
            face.loops.filter { BodyCheck.hole(face, it) }.flatMapTo(LinkedHashSet()) { loop -> loop.coedges.map { it.edge } }
        }
    }

    // Growth goes from an opening to its wall. The two faces belong together only where neither side opens.
    private fun beside(face: Face): Beside = byFace.getOrPut(face) {
        NeighbourWork.read++
        val sides = face.edges.map { edge -> users.getValue(edge).filterNot { edge in openings(it) } }
        val growth = sides.flatten()
        val holes = openings(face)
        val joined = if (holes.isEmpty()) growth else sides.filterIndexed { i, _ -> face.edges[i] !in holes }.flatten()
        Beside(joined, growth)
    }

    private fun joined(face: Face): List<Face> {
        NeighbourWork.visits++
        return beside(face).joined
    }

    fun grown(taken: Set<Face>): Set<Face> = taken + taken.flatMap { beside(it).growth }

    // A component is undirected. Its first seed fixes its order, including when a later ring keeps that seed.
    private fun stoodWith(taken: Set<Face>): Set<Face> {
        val next = LinkedHashMap<Face, List<Face>>()
        val stood = LinkedHashSet<Face>()
        taken.forEach { seed ->
            if (seed !in stood) {
                val region = regions[seed] ?: reachable(seed, ::joined)
                next[seed] = region
                stood.addAll(region)
            }
        }
        regions = next
        return stood
    }

    /**
     * [taken] and what taking them cuts off: of the faces that stood together with them, no opening's rim between, each
     * group left joined to no larger one. A boss's cap goes with its wall, and the far end of a slot with its middle.
     */
    fun withCutOff(taken: Set<Face>): Set<Face> {
        val grouped = LinkedHashSet(taken)
        val groups = stoodWith(taken).mapNotNull { seed ->
            if (seed in grouped) {
                null
            } else {
                reachable(seed) { face -> joined(face).filterNot(taken::contains) }.also { grouped.addAll(it) }
            }
        }
        val largest = groups.maxOfOrNull { it.size } ?: return taken
        return taken + groups.filter { it.size < largest }.flatten()
    }
}

internal object NeighbourWork {
    @Volatile
    var visits = 0L

    @Volatile
    var read = 0L
}
