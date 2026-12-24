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
import dittocad.kernel.topology.withLoops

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
            val uses = body.faces.flatMap { face -> turnsOf(face) }
            val sides = uses.groupBy { it.into.edge }.mapValues { (_, at) -> at.map { it.face } }
            val beside = sides.values.map { pair -> pair.map { it.name } }
            val near = beside.filter { pair -> pair.any(moving::contains) }.flatten().toSet()
            val found = uses.groupBy { it.into.endVertex }.values.mapNotNull { touchAt(it, sides) }
                .filter { (touch, _) -> (touch.first.name in near) != (touch.second.name in near) }
            if (found.isEmpty()) return null
            val onward = found.flatMap { (_, turns) -> listOf(turns[0].into to turns[1].out, turns[1].into to turns[0].out) }.toMap()
            val renamed = found.flatMap { (_, turns) ->
                val (vertex, own) = turns[0].into.endVertex.let { it to Vertex(it.position) }
                listOf(turns[0].into.edge, turns[1].out.edge).map { (it to vertex) to own }
            }.toMap()
            val made = body.edges.associateWith { edge ->
                val (start, end) = renamed[edge to edge.startVertex] to renamed[edge to edge.endVertex]
                val same = start == null && end == null
                if (same) edge else Edge(edge.curve, edge.start, edge.end, start ?: edge.startVertex, end ?: edge.endVertex)
            }
            val next = uses.associate { it.into to (onward[it.into] ?: it.out) }
            val faces = body.faces.map { face ->
                if (face.edges.all { made.getValue(it) === it }) return@map face
                val through = face.loops.any { loop -> loop.coedges.any { it in onward } }
                val loops = if (through) rounds(face, next) else face.loops
                face.withLoops(loops.map { loop -> Loop(loop.coedges.map { Coedge(made.getValue(it.edge), it.forward) }) })
            }
            return OpenedTouches(Body(faces), found.map { it.first })
        }

        /**
         * The touch at a corner with these [turns] round it, and the touching face's two turns there: four edges, two of
         * them between it and one face, two between it and another, each of the face's turns running from one to the other.
         */
        private fun touchAt(turns: List<Turn>, sides: Map<Edge, List<Face>>): Pair<Touch, List<Turn>>? {
            val (face, twice) = turns.groupBy { it.face }.entries.singleOrNull { it.value.size == 2 } ?: return null
            val beside = { edge: Edge -> sides.getValue(edge).singleOrNull { it !== face } }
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
