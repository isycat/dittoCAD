package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import kotlin.concurrent.Volatile
import kotlin.math.sqrt

/**
 * Whether this surface moved [distance] along its natural normal folds over itself: at some point it bends towards
 * that way more sharply than one over the distance, as a cylinder moved in by more than its radius does. A step along
 * the surface moves its offset by that step and the turn of the normal along it times the distance ([curved], by
 * Weingarten), so the offset folds where 1 + distance times a principal turn comes to nothing. Read at a spread of the
 * surface's points, [FOLD_SPREAD] to each span of its knots each way, and at the knots, and cached per surface by its
 * minimum and maximum principal turns so repeat thickness queries run in O(1).
 */
internal fun BSplineSurface.foldsOffset(distance: Double): Boolean {
    if (distance == 0.0) return false
    val extremes = turnExtremes()
    if (!extremes.hasTurns) return false
    val bound = if (distance > 0.0) extremes.minTurn else extremes.maxTurn
    return 1.0 + distance * bound <= 0.0
}

private class FoldSurfaceKey(val surface: BSplineSurface) {
    override fun equals(other: Any?): Boolean = other is FoldSurfaceKey && other.surface === surface

    override fun hashCode(): Int = surface.hashCode()
}

private class TurnExtremes(val minTurn: Double, val maxTurn: Double, val hasTurns: Boolean)

private val recentTurnExtremes = perThread { Recent<FoldSurfaceKey, TurnExtremes>(MEETINGS_KEPT) }

/** Counted grid scans performed by [BSplineSurface.foldsOffset]: work, counted and never timed. */
internal object OffsetFoldWork {
    @Volatile
    var scans: Long = 0L
        private set

    fun scanned() {
        scans++
    }
}

private class TurnRange {
    var minTurn = Double.POSITIVE_INFINITY
    var maxTurn = Double.NEGATIVE_INFINITY
    var any = false

    fun record(low: Double, high: Double) {
        if (low < minTurn) minTurn = low
        if (high > maxTurn) maxTurn = high
        any = true
    }

    fun toExtremes(): TurnExtremes = TurnExtremes(minTurn, maxTurn, any)
}

private fun BSplineSurface.turnExtremes(): TurnExtremes {
    val key = FoldSurfaceKey(this)
    val cache = recentTurnExtremes.get()
    cache[key]?.let { return it }
    OffsetFoldWork.scanned()
    val us = spread(knotsU.distinct())
    val vs = spread(knotsV.distinct())
    val range = TurnRange()
    for (u in us) {
        for (v in vs) recordTurnsAt(Vec2(u, v), range)
    }
    return range.toExtremes().also { cache[key] = it }
}

private fun BSplineSurface.recordTurnsAt(uv: Vec2, range: TurnRange) {
    val at = curved(uv)
    val duLen = at.du.length
    val dvLen = at.dv.length
    val shorter = minOf(duLen, dvLen)
    val longer = maxOf(duLen, dvLen)
    val cross = at.du cross at.dv
    val crossLen = cross.length
    // At a pole one derivative is gone: the net closes to a point there, whose turns are those of the points round it.
    if (shorter <= FLAT * longer || crossLen <= FLAT * duLen * dvLen) return
    val normal = cross / crossLen
    val e = at.du dot at.du
    val f = at.du dot at.dv
    val g = at.dv dot at.dv
    val l = at.duu dot normal
    val m = at.duv dot normal
    val n = at.dvv dot normal
    val det = e * g - f * f
    // The normal's turn, -(metric⁻¹ second form): its eigenvalues are the turns along the principal ways.
    val a = -(g * l - f * m) / det
    val b = -(g * m - f * n) / det
    val c = -(e * m - f * l) / det
    val d = -(e * n - f * m) / det
    val mean = (a + d) / 2.0
    val apart = sqrt(maxOf(0.0, mean * mean - (a * d - b * c)))
    range.record(mean - apart, mean + apart)
}

private fun spread(knots: List<Double>): List<Double> =
    knots.zipWithNext().flatMap { (from, to) -> (0 until FOLD_SPREAD).map { from + (to - from) * it / FOLD_SPREAD } } + knots.last()

/** Points to each span of a surface's knots each way at which a fold of its offset is looked for. */
private const val FOLD_SPREAD = 6

/** The share of the derivatives' lengths their cross comes to under which the net closes to a point there. */
private const val FLAT = 1e-9
