package dittocad.kernel.construct

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.withLoops
import kotlin.concurrent.Volatile

internal object OpenedTouchesWork {
    @Volatile
    var verticesChecked = 0L
        internal set
}

/**
 * A body with the corners parted where one face's border touches itself in a point, so that a move can draw the two
 * stretches of border apart. A slot's rim fillet that just reaches the end of the shaft it is cut in touches the fillet
 * along that end in one point, and the shaft's wall goes through the point twice. Each stretch gets a corner of its own
 * there and the wall runs on along each: one loop of it parts in two, or two become one.
 */
internal class OpenedTouches private constructor(val body: Body, private val touches: List<Touch>) {
    /** Where the wall touched itself: at [at], between its borders with [first] and [second], [apart] the way from the second's to the first's. */
    private class Touch(val at: Vec3, val first: Face, val second: Face, val apart: Vec3)

    /** Whether the borders that touched lie clear of each other in [made], neither gone past the other. */
    fun clearIn(made: Body, tolerance: Tolerance): Boolean = touches.all { touch ->
        val (first, second) = listOf(touch.first, touch.second).map { side ->
            made.faceCalled(side.name)?.edges?.map { it.nearest(touch.at) }?.minByOrNull { it.distanceTo(touch.at) }
        }
        first != null && second != null && (first - second) dot touch.apart > tolerance.linear
    }

    companion object {
        /**
         * [body] with the corners parted where a face of it touches itself between two others, one of them alone a face of
         * [moving] or beside one, or null where none does: a corner neither side of which moves stays one.
         */
        fun of(body: Body, moving: Set<FaceName>): OpenedTouches? {
            val near = LinkedHashSet<FaceName>()
            body.facesCalledAny(moving).forEach { face ->
                face.edges.forEach { edge -> body.facesOn(edge).forEach { near += it.name } }
            }
            if (near.isEmpty()) return null
            val candidates = LinkedHashSet<Vertex>()
            body.facesCalledAny(near).forEach { face ->
                face.loops.forEach { loop -> loop.coedges.forEach { candidates += it.endVertex } }
            }
            val found = candidates.mapNotNull { vertex ->
                OpenedTouchesWork.verticesChecked += 1L
                touchAt(turnsAt(body.facesAt[vertex].orEmpty(), vertex), body)
            }.filter { (touch, _) -> (touch.first.name in near) != (touch.second.name in near) }
            return if (found.isEmpty()) null else parted(body, found)
        }

        private fun parted(body: Body, found: List<Pair<Touch, List<Turn>>>): OpenedTouches {
            val onward = found.flatMap { (_, turns) -> listOf(turns[0].into to turns[1].out, turns[1].into to turns[0].out) }.toMap()
            val renamed = found.flatMap { (_, turns) ->
                val (vertex, own) = turns[0].into.endVertex.let { it to Vertex(it.position) }
                listOf(turns[0].into.edge, turns[1].out.edge).map { (it to vertex) to own }
            }.toMap()
            val changedEdges = LinkedHashMap<Edge, Edge>()
            renamed.keys.mapTo(LinkedHashSet()) { it.first }.forEach { edge ->
                val start = renamed[edge to edge.startVertex]
                val end = renamed[edge to edge.endVertex]
                if (start != null || end != null) {
                    changedEdges[edge] = Edge(edge.curve, edge.start, edge.end, start ?: edge.startVertex, end ?: edge.endVertex)
                }
            }
            val affected = LinkedHashSet<Face>()
            changedEdges.keys.forEach { edge -> affected += body.facesOn(edge) }
            found.forEach { (_, turns) -> affected += turns.first().face }
            val replaced = LinkedHashMap<Face, List<Face>>(affected.size)
            affected.forEach { face ->
                val through = face.loops.any { loop -> loop.coedges.any { it in onward } }
                val loops = if (through) {
                    val next = turnsOf(face).associate { it.into to (onward[it.into] ?: it.out) }
                    rounds(face, next)
                } else {
                    face.loops
                }
                replaced[face] = listOf(
                    face.withLoops(loops.map { loop -> Loop(loop.coedges.map { Coedge(changedEdges[it.edge] ?: it.edge, it.forward) }) }),
                )
            }
            return OpenedTouches(carriedBody(body, replaced, emptyList()), found.map { it.first })
        }

        /**
         * The touch at a corner with these [turns] round it, and the touching face's two turns there: four edges, two of
         * them between it and one face, two between it and another, each of the face's turns running from one to the other.
         */
        private fun touchAt(turns: List<Turn>, body: Body): Pair<Touch, List<Turn>>? {
            val (face, twice) = turns.groupBy { it.face }.entries.singleOrNull { it.value.size == 2 } ?: return null
            val beside = { edge: Edge -> body.facesOn(edge).singleOrNull { it !== face } }
            val (one, other) = twice
            val two = setOfNotNull(beside(one.into.edge), beside(one.out.edge)).toList()
            val (first, second) = two.takeIf { it.size == 2 } ?: return null
            val crossed = beside(other.into.edge) === second && beside(other.out.edge) === first
            // More faces there are no touch of two borders, and a closed edge back at the corner has no ends to part.
            val parts = turns.size == 2 * twice.size && one.into.edge !== other.out.edge && one.out.edge !== other.into.edge
            if (!crossed || !parts) return null
            val at = one.into.endVertex.position
            val out = one.out.edge
            val along = if (one.out.forward) out.curve.derivative(out.start) else out.curve.derivative(out.end) * -1.0
            return Touch(at, first, second, (face.normalAt(at) cross along).normalized()) to twice
        }

        private fun turnsAt(faces: List<Face>, vertex: Vertex): List<Turn> {
            val found = ArrayList<Turn>()
            faces.forEach { face -> face.loops.forEach { loop -> collectTurns(face, loop.coedges, vertex, found) } }
            return found
        }

        private fun collectTurns(face: Face, uses: List<Coedge>, vertex: Vertex, into: MutableList<Turn>) {
            for (i in uses.indices) {
                if (uses[i].endVertex === vertex) into += Turn(face, uses[i], uses[(i + 1) % uses.size])
            }
        }

        private fun turnsOf(face: Face): List<Turn> = face.loops.map { it.coedges }.flatMap { uses ->
            uses.indices.map { Turn(face, uses[it], uses[(it + 1) % uses.size]) }
        }

        /** [face]'s loops, each coedge followed by the [next]. */
        private fun rounds(face: Face, next: Map<Coedge, Coedge>): List<Loop> {
            val left = face.loops.flatMapTo(LinkedHashSet()) { it.coedges }
            return generateSequence { left.firstOrNull() }.map { head ->
                Loop(generateSequence(head) { at -> next.getValue(at).takeIf { it != head } }.toList().also(left::removeAll))
            }.toList()
        }
    }

    /** One face's border going through a corner: [into] it and [out] of it. */
    private class Turn(val face: Face, val into: Coedge, val out: Coedge)

    private fun Edge.nearest(to: Vec3): Vec3 {
        val period = curve.period
        val near = curve.parameter(to).let { t -> if (period == null) t else start + (t - start).mod(period) }
        return curve.point(near.coerceIn(start, end))
    }
}
