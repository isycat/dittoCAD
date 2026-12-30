package dittocad.kernel.blend

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.over
import kotlin.concurrent.Volatile

/** The fillets of [picked] cut away from [body] or filled in, one of which stands in place of one that failed or shows its cutter. */
internal class CutInstead(
    private val checks: CutterChecks,
    private val picked: List<Edge>,
    private val section: Section.Round,
    private val tolerance: Tolerance,
) {
    private val body = checks.body
    private val name = checks.name
    private val fit = tolerance.over(body)

    /**
     * The fillet in place of the one [made]: beside one made, though with an end of its cutter showing, only a wall that trims
     * the end leaves a better one ([CarriedCut]). Where an end still stands, the ball rolled just from end to end of the
     * edge ([stoppedFlat]) stands instead if the faces round it close over its own ends. Null where neither is better.
     */
    fun of(made: Outcome<Body>): Body? {
        if (made is Outcome.Failed && made.failure.message == BALL_DOES_NOT_FIT_CUT) return null
        CutInsteadWork.tried()
        val trimmed = made is Outcome.Done && !checks.folded(made.value)
        val carried = checks.carriedCuts(picked, section.radius, fit, trimmed = trimmed)
            .firstNotNullOfOrNull { cut -> standing(cut, made) }
        val best = carried ?: (made as? Outcome.Done)?.value
        val edge = picked.singleOrNull()?.takeIf { best != null && checks.shows(best) } ?: return carried
        return body.stoppedFlat(edge, section, name, tolerance, offRim = false)?.let { standing(it, made) } ?: carried
    }

    /** The body [cut] puts in place of the one [made], if it stands there. */
    private fun standing(cut: Body, made: Outcome<Body>): Body? = checks.insteadOf(cut, made)
        ?.takeIf { staysInside(body, it, fit) && pastItsFaces(body, picked, section, it) == null }
        ?.takeIf { it.keepsOtherPieces(body, picked, tolerance) }
        ?.takeIf { leftSharp(body, picked, it, tolerance).isEmpty() && it.hasRoundOf(body, picked, name) }
}

private const val BALL_DOES_NOT_FIT_CUT = "a blend's ball does not fit inside a curved face it rolls on"

/** Carried-cut fallbacks tried after a fillet sweep ([CutInstead.of]): counted, never timed. */
internal object CutInsteadWork {
    @Volatile
    var tries: Long = 0L
        private set

    fun tried() {
        tries++
    }
}
