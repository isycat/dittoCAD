package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.over

/**
 * Fillets taken off where they end on fillets that stay: those fillets come off with them, so that nothing asks a
 * fillet and the two faces it rounds to meet at one point, and are laid back at their own radii on what is left.
 */
internal class Junctions(private val all: List<Round>, private val tolerance: Tolerance) {
    /**
     * [body] with [rounds] off, the fillets that stay but touch their corners taken off with them and laid back, both by
     * [again] (all that come off, the chains laid back). Null [nested] in a take-off of its own, where no fillet that
     * stays touches them, or where that is not sound.
     */
    fun laidBack(
        body: Body,
        rounds: List<Round>,
        closing: Set<FaceName>,
        nested: Boolean,
        again: (List<Round>, List<List<Round>>) -> Body,
    ): Body? {
        if (nested) return null
        val corners = body.facesCalledAny(closing).flatMap { it.edges }.flatMap { listOf(it.startVertex, it.endVertex) }.toSet()
        val touches = { edge: Edge -> edge.startVertex in corners || edge.endVertex in corners }
        val touching = all.filter { round -> round.face !in closing && body.faceCalled(round.face)?.edges.orEmpty().any(touches) }
        val back = chainsOf(all, touching.mapTo(LinkedHashSet()) { it.face }).filter { chain -> chain.none { it.face in closing } }
        if (back.isEmpty()) return null
        return outcomeOf { again(rounds + back.flatten(), back) }.orNull()
            ?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance.over(body)) }
    }
}
