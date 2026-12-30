package dittocad.kernel.blend

import dittocad.kernel.topology.Body

// One edge, in the order its wedges were tried. A retry gets fresh tools and a fresh full-cut failure state.
internal class ChamferAttempts(val first: ChamferCurveSweep) {
    private val ctx = first.ctx
    private val later = ArrayList<(ChamferCurveSweep) -> Body?>()

    fun cut(ways: (ChamferAttempts) -> Body?): Body? = ctx.turnedBackLast {
        if (ctx.turnBack == TurnBack.LAST) ways(this) else retry()
    }

    fun independent(cut: (ChamferCurveSweep) -> Body?): Body? {
        val before = ctx.heldWedges
        val made = cut(first)
        if (made == null && ctx.heldWedges != before) later += cut
        return made
    }

    fun swept(cut: (ChamferCurveSweep) -> Body?): Body? {
        val before = ctx.heldWedges
        val blocked = first.fullCuts.blocked
        val made = cut(first)
        if (made != null || !ctx.convex) return made
        // A full cut can block later ones, or become possible when an earlier wedge changes.
        if (ctx.heldWedges != before || first.fullCuts.blocked != blocked) {
            later += cut
        } else if (later.isNotEmpty()) {
            later += { sweep -> if (sweep.fullCuts.blocked != blocked) cut(sweep) else null }
        }
        return null
    }

    private fun retry(): Body? {
        val sweep = ChamferCurveSweep(ctx)
        return later.firstNotNullOfOrNull { it(sweep) }
    }
}
