package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import kotlin.math.sqrt

/**
 * Whether this surface moved [distance] along its natural normal folds over itself: at some point it bends towards
 * that way more sharply than one over the distance, as a cylinder moved in by more than its radius does. A step along
 * the surface moves its offset by that step and the turn of the normal along it times the distance ([curved], by
 * Weingarten), so the offset folds where 1 + distance times a principal turn comes to nothing. Read at a spread of the
 * surface's points, [FOLD_SPREAD] to each span of its knots each way, and at the knots.
 */
internal fun BSplineSurface.foldsOffset(distance: Double): Boolean {
    if (distance == 0.0) return false
    val us = spread(knotsU.distinct())
    val vs = spread(knotsV.distinct())
    return us.any { u ->
        vs.any { v ->
            val turns = turnsAt(Vec2(u, v))
            turns != null && turns.any { 1.0 + distance * it <= 0.0 }
        }
    }
}

/** The two principal turns of the unit normal at [uv], each the share of a step it turns by along it; null where the derivatives cross to nothing. */
private fun BSplineSurface.turnsAt(uv: Vec2): List<Double>? {
    val at = curved(uv)
    val cross = at.du cross at.dv
    // At a pole one derivative is gone: the net closes to a point there, whose turns are those of the points round it.
    val (shorter, longer) = listOf(at.du.length, at.dv.length).sorted()
    if (shorter <= FLAT * longer || cross.length <= FLAT * at.du.length * at.dv.length) return null
    val normal = cross.normalized()
    val (e, f, g) = Triple(at.du dot at.du, at.du dot at.dv, at.dv dot at.dv)
    val (l, m, n) = Triple(at.duu dot normal, at.duv dot normal, at.dvv dot normal)
    val det = e * g - f * f
    // The normal's turn, -(metric⁻¹ second form): its eigenvalues are the turns along the principal ways.
    val (a, b, c, d) = listOf(-(g * l - f * m) / det, -(g * m - f * n) / det, -(e * m - f * l) / det, -(e * n - f * m) / det)
    val mean = (a + d) / 2.0
    val apart = sqrt(maxOf(0.0, mean * mean - (a * d - b * c)))
    return listOf(mean - apart, mean + apart)
}

private fun spread(knots: List<Double>): List<Double> =
    knots.zipWithNext().flatMap { (from, to) -> (0 until FOLD_SPREAD).map { from + (to - from) * it / FOLD_SPREAD } } + knots.last()

/** Points to each span of a surface's knots each way at which a fold of its offset is looked for. */
private const val FOLD_SPREAD = 6

/** The share of the derivatives' lengths their cross comes to under which the net closes to a point there. */
private const val FLAT = 1e-9
