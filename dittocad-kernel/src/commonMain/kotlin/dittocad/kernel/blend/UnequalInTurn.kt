package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex

/**
 * Fillets of [radii] where balls of different sizes meet at an outside or inside corner of three or more: made in turn, the largest first,
 * each smaller one carried on round the larger where its outline now runs over it. Each face there is then where a ball
 * of its fillet's own radius rolled, so an outside corner only loses material and bends one way all over. Where three
 * edges of three sizes meet, the middle one runs straight on to where it meets the largest, and the smallest ball rolls
 * round the largest and on along the line where those two meet, out to a point. Three sizes at a corner of more edges are refused.
 * Where one of a corner's three edges turns the other way than its two others, that odd one is made first, whatever its
 * size, and the balls of the pair then roll round it from outside, the larger of the two first.
 */
internal class UnequalInTurn(
    private val body: Body,
    private val radii: Map<Edge, Double>,
    private val tolerance: Tolerance,
    private val fillet: (Body, List<Edge>, Double) -> Body,
) {
    /** The corners where three or more of the edges end, their radii not all one. */
    private val unequal: Map<Vertex, List<Edge>> = radii.keys
        .flatMap { edge -> listOf(edge.startVertex to edge, edge.endVertex to edge) }
        .groupBy({ it.first }, { it.second })
        .filterValues { edges -> edges.size > 2 && sizesOf(edges).size > 1 }

    /** Those of them whose edges all turn out or all in. */
    private val corners: Map<Vertex, List<Edge>> = unequal.filterValues { edges -> edges.map(body::turnsOut).distinct().size == 1 }

    /** Those of three edges of which one turns the other way, with that odd one. */
    private val mixed: List<Pair<Edge, List<Edge>>> = unequal.values.filter { it.size == CORNER_FACES }.mapNotNull { edges ->
        val ways = edges.groupBy(body::turnsOut).takeIf { null !in it && it.size == 2 }
        ways?.values?.single { it.size == 1 }?.single()?.let { odd -> odd to edges - odd }
    }

    private fun sizesOf(edges: List<Edge>) = edges.map(radii::getValue).distinct()

    /** The body with the fillets made; null where no such corner is among theirs, or the odd fillets' order makes none. */
    fun result(): Body? {
        if (corners.isEmpty() && mixed.isEmpty()) return null
        val steps = steps() ?: return null
        val three = corners.entries.firstOrNull { (_, edges) -> sizesOf(edges).size > 2 }
        if (three == null && mixed.isEmpty()) return inTurn(steps)
        val refuse = three?.let { { unequal(it.key, it.value.flatMap(body::facesOn).map(Face::name).distinct()) } }
        if (corners.values.any { it.size > CORNER_FACES && sizesOf(it).size > 2 }) refuse?.invoke()
        return outcomeOf { inTurn(steps) }.orNull() ?: refuse?.invoke()
    }

    /** The edges in the steps they are made in, the largest first but for one that has to wait for another; null where each waits for the next. */
    private fun steps(): List<List<Edge>>? {
        val pairs = mixed.map { it.second } + corners.values
        val first = mixed.flatMap { (odd, pair) -> pair.map { it to odd } } +
            pairs.flatMap { edges -> edges.flatMap { one -> edges.filter { radii.getValue(it) > radii.getValue(one) }.map { one to it } } }
        val waitsFor = first.groupBy({ it.first }, { it.second })
        val waiting = LinkedHashSet(radii.keys)
        val steps = ArrayList<List<Edge>>()
        while (waiting.isNotEmpty()) {
            val ready = waiting.filter { edge -> waitsFor[edge].orEmpty().none { it in waiting } }
            val size = ready.maxOfOrNull(radii::getValue) ?: return null
            steps += ready.filter { radii.getValue(it) == size }.also(waiting::removeAll)
        }
        return steps
    }

    private fun inTurn(steps: List<List<Edge>>): Body {
        val own = body.faces.mapTo(LinkedHashSet(), Face::name)
        return steps.fold(body) { made, edges ->
            val stopping = edges.flatMapTo(LinkedHashSet()) { stops(made, it) }
            fillet(made, edges.flatMap { left(made, it) }.carriedRound(made, own, stopping), radii.getValue(edges.first()))
        }
    }

    /** What the fillets made so far leave of [edge] in [made]. */
    private fun left(made: Body, edge: Edge): List<Edge> {
        val (one, other) = body.facesOn(edge).map(Face::name)
        return Blends.edgesBetween(made, one, other).filter { edge.distanceTo(it.midpoint) <= tolerance.linear }
    }

    /** Where what is left of [edge] in [made] ends at a corner of three sizes, its own the middle one. */
    private fun stops(made: Body, edge: Edge): List<Vertex> = listOf(edge.startVertex, edge.endVertex)
        .filter { at -> corners[at]?.let(::sizesOf)?.let { it.size > 2 && radii.getValue(edge) == it.sorted()[1] } == true }
        .mapNotNull { at ->
            left(made, edge).flatMap { listOf(it.startVertex, it.endVertex) }.minByOrNull { (it.position - at.position).length }
        }

    /**
     * These edges of [made] and those they run on into round its fillets, whose faces are not among the body's [own];
     * not on past the ends in [stopping].
     */
    private fun List<Edge>.carriedRound(made: Body, own: Set<FaceName>, stopping: Set<Vertex>): List<Edge> =
        tangentChains(made, this) { edge ->
            made.facesOn(edge).any { it.name !in own } && edge.startVertex !in stopping && edge.endVertex !in stopping
        }
}

/** What a corner where fillets of different radii meet that no order makes is refused with. */
internal const val UNEQUAL_CORNER = "fillets of different radii meeting at a corner are not built yet"

/** Refuses the corner at [vertex], between [faces]: fillets of different radii meet there that no order makes. */
internal fun unequal(vertex: Vertex, faces: List<FaceName>): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    UNEQUAL_CORNER,
    listOf(vertex.position),
    faces,
)
