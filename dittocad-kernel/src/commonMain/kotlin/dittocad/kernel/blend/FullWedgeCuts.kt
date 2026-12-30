package dittocad.kernel.blend

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Vec3

/**
 * The cuts of one edge's whole-size wedges, [beside] telling whether a point lies between the edge's ends. All of those
 * wedges have the same sections there and differ only past the ends, so where two surfaces could not be met beside the
 * edge itself for one, no other is cut.
 */
internal class FullWedgeCuts(private val beside: (Vec3) -> Boolean) {
    private var stuck: Failure? = null
    val blocked: Boolean get() = stuck != null

    /** What [cut] makes; the failure of the first cut that failed beside the edge, once one has. */
    fun <T> cut(cut: () -> T): T {
        stuck?.let { return Outcome.Failed(it).orFail() }
        val outcome = outcomeOf(cut)
        stuck = (outcome as? Outcome.Failed)?.failure?.takeIf { it.kind == FailureKind.UNSUPPORTED_GEOMETRY && it.at.any(beside) }
        return outcome.orFail()
    }
}
