package dittocad.kernel.topology

import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.endsDrawn
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec2
import kotlin.math.round

/**
 * Whether this face's loops together run round a searched surface that closes on itself and to no point: a ring with no
 * second ring, which bounds no band. Round a pipe a ring may run along its spine or round its tube, unless the pipe's
 * radius varies: it may run out to a point.
 */
internal fun Face.hasRingAlone(): Boolean {
    if (surface.splineBase != null) {
        return rim.held == null && surface.splineBase?.endsDrawn().isNullOrEmpty() && rim.closes.sumOf { (_, turns) -> turns } != 0
    }
    val drawn = loops.map { it.parameterPolyline(surface, forward) }
    val round = (surface as? Pipe)?.takeUnless { it.varies }?.periodV
    return drawn.sumOf { it.windings(surface.periodU) } != 0 || (round != null && drawn.sumOf { it.turnsAcross(round) } != 0)
}

/** The number of turns this loop makes along v, which repeats every [period]. */
private fun List<Vec2>.turnsAcross(period: Double): Int =
    round(zipWithNext { a, b -> wrapped(b.y - a.y, -period / 2, period) }.sum() / period).toInt()
