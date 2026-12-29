package dittocad.kernel.blend

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.over

/** The fillets of [picked] cut away from [body] or filled in, one of which stands in place of one that failed or shows its cutter. */
internal class CutInstead(
    private val body: Body,
    private val picked: List<Edge>,
    private val section: Section.Round,
    private val name: String,
    private val tolerance: Tolerance,
) {
    private val fit = tolerance.over(body)

    /**
     * The fillet in place of the one [made]: beside one made, though with an end of its cutter showing, only a wall that trims
     * the end leaves a better one ([CarriedCut]). Where an end still stands, the ball rolled just from end to end of the
     * edge ([stoppedFlat]) stands instead if the faces round it close over its own ends. Null where neither is better.
     */
    fun of(made: Outcome<Body>): Body? {
        val trimmed = made is Outcome.Done && !made.value.foldsCutter(body, name)
        val carried = body.carriedCuts(picked, section.radius, name, fit, trimmed = trimmed)
            .firstNotNullOfOrNull { cut -> standing(cut, made) }
        val best = carried ?: (made as? Outcome.Done)?.value
        val edge = picked.singleOrNull()?.takeIf { best?.showsCutter(body, name) == true } ?: return carried
        return body.stoppedFlat(edge, section, name, tolerance, offRim = false)?.let { standing(it, made) } ?: carried
    }

    /** The body [cut] puts in place of the one [made], if it stands there. */
    private fun standing(cut: Body, made: Outcome<Body>): Body? = cut.insteadOf(made, body, name)
        ?.takeIf { staysInside(body, it, fit) && pastItsFaces(body, picked, section, it) == null }
        ?.takeIf { it.keepsOtherPieces(body, picked, tolerance) }
        ?.takeIf { leftSharp(body, picked, it, tolerance).isEmpty() && it.hasRoundOf(body, picked, name) }
}
