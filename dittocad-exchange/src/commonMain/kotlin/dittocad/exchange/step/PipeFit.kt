package dittocad.exchange.step

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import kotlin.math.sqrt

// On an open planar path each line of constant angle reaches the rim, so the rim bounds the height of every section.
internal fun fitPipe(face: Face, tolerance: Double): BSplineSurface? {
    val pipe = face.surface as? Pipe ?: return null
    val spine = pipe.spine as? IntersectionCurve ?: return null
    if (pipe.varies || spine.period != null || face.loops.size != 1) return null
    val plane = listOf(spine.first, spine.second).filterIsInstance<Plane>().singleOrNull() ?: return null
    val heights = face.bounds.corners.map(plane::signedDistance)
    val toward = if (heights.min() > 0.0) plane.frame.z else -plane.frame.z
    val height = if (heights.min() > 0.0) heights.min() else -heights.max()
    val cosine = (height - tolerance) / pipe.radius
    if (cosine <= 0.0 || cosine >= 1.0) return null
    return CircularSections(spine, toward, pipe.radius, cosine).fit(tolerance)
}

private class CircularSections(private val spine: IntersectionCurve, private val up: Vec3, radius: Double, private val cosine: Double) {
    private val length = spine.knots.last()
    private val height = up * (radius * cosine)
    private val halfChord = radius * sqrt((1.0 - cosine) * (1.0 + cosine))
    private val rise = up * (radius / cosine - radius * cosine)

    // Every point across the arc uses the chord's midpoint plus a fixed height and a fraction of its half chord.
    private fun ends(x: Double): List<Vec3> {
        val u = x * length
        val middle = spine.point(u) + height
        val side = (up cross spine.derivative(u)).normalized() * halfChord
        return listOf(middle - side, middle + side)
    }

    fun fit(tolerance: Double): BSplineSurface? {
        val fitted = fitSections(tolerance, spine.knots.map { it / length }, ::ends) ?: return null
        if (!regular(fitted)) return null
        val net = fitted.net.map { (a, b) -> listOf(a, a + (b - a) / 2.0 + rise, b) }
        val weights = listOf(1.0, cosine, 1.0)
        return BSplineSurface(
            fitted.degree,
            2,
            fitted.knots,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            net,
            List(net.size) { weights },
        )
    }

    // The along derivative blends successive differences on both sides. Each crosses every local chord outwards.
    private fun regular(fit: FittedSections): Boolean = fit.net.windowed(fit.degree + 1).all { rows ->
        val chords = rows.map { (a, b) -> b - a }
        rows.zipWithNext().all { (first, next) ->
            first.indices.all { j ->
                val along = next[j] - first[j]
                chords.all { ((along cross it) dot up) > 0.0 }
            }
        }
    }
}
