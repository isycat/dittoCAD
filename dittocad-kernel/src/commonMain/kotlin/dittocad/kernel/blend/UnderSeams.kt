package dittocad.kernel.blend

import dittocad.kernel.construct.Rounds
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over

/**
 * Fillets of [picked] that were made with a flat face of their own left standing, where their edges run on
 * smoothly into the seams two earlier fillets meet along, as an upright's edge does into the corner of a rim filleted
 * before it. [roll] fillets edges of a body as they are, [alone] one as it is made when asked for by itself.
 */
internal class UnderSeams(
    private val body: Body,
    private val picked: List<Edge>,
    private val name: String,
    private val tolerance: Tolerance,
    private val roll: (List<Edge>) -> Outcome<Body>,
    private val alone: (Body, Edge) -> Outcome<Body>,
) {
    private val rounds = LinkedHashMap<FaceName, Boolean>()

    private fun isRound(face: Face): Boolean = rounds.getOrPut(face.name) { Rounds.roundOf(body, face.name, tolerance) != null }

    // Asked for only where a fillet shows its cutter.
    private val seams: List<Edge> by lazy { tangentChains(body, picked) { edge -> body.facesOn(edge).all(::isRound) } - picked.toSet() }

    /** [cut], the fillets as they were made, or these where it shows a face of its cutter. */
    fun insteadOf(cut: Body): Body = if (cut.showsCutter(body, name)) made() ?: cut else cut

    /**
     * The fillets with no such face: one alone with the ball rolled on along its seams, one face narrowing to a point
     * where the earlier fillets' far sides meet, and several each made by itself. Null where such
     * a face stays all the same.
     */
    private fun made(): Body? {
        if (seams.isEmpty()) return null
        val rolled = outcomeOf { rolled().orFail() }.orNull() ?: return null
        return rolled.takeIf { !it.showsCutter(body, name) && staysInside(body, it, tolerance.over(body)) }
    }

    private fun rolled(): Outcome<Body> {
        if (picked.size == 1) return roll(picked + seams)
        return outcomeOf { picked.fold(body) { on, edge -> alone(on, sameEdge(on, edge)).orFail() } }
    }

    /** [edge] as it is on [on], between the same two faces. */
    private fun sameEdge(on: Body, edge: Edge): Edge {
        val (one, other) = body.facesOn(edge).map(Face::name)
        return Blends.edgesBetween(on, one, other).minBy { it.distanceTo(edge.midpoint) }
    }
}
