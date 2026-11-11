package dittocad.exchange.step

import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.topology.Loop
import kotlin.math.PI

/**
 * [torus] with its seam where a face bounded by [loops] leaves the tube: a kernel face keeps its angles round the tube
 * within one turn from its surface's seam, and STEP has no seam to say where. The boundary is sampled; at each sample the
 * face lies to the left of its loop, seen from outside, so the side of the angle it lies on is known there. Between two
 * neighbouring sampled angles the face covers the tube or leaves it; the seam goes in the middle of the widest stretch no
 * sample shows the face entering. An edge's ends are corners, where the face's side is that of the next edge as much as
 * this one: they mark angles, never sides. A face round the whole tube leaves no such stretch and is not read.
 */
internal fun seamed(torus: Torus, loops: List<Loop>, forward: Boolean, face: String): Torus {
    val samples = loops.flatMap { it.coedges }.flatMap { coedge ->
        val edge = coedge.edge
        (0..SEAM_SAMPLES).map { k ->
            val t = edge.start + (edge.end - edge.start) * k / SEAM_SAMPLES
            val point = edge.curve.point(t)
            val uv = torus.parameters(point)
            val tangent = edge.curve.derivative(t).let { if (coedge.forward) it else -it }
            val outward = torus.normal(uv).let { if (forward) it else -it }
            val alongTube = torus.derivatives(uv).second.normalized()
            val side = (outward cross tangent).normalized() dot alongTube
            val corner = k == 0 || k == SEAM_SAMPLES
            Sample(wrapped(uv.y, -PI, TWO_PI), if (corner) 0 else sideOf(side))
        }
    }.sortedBy { it.angle }
    val angles = samples.fold(emptyList<Stop>()) { stops, sample ->
        val last = stops.lastOrNull()
        if (last != null && sample.angle - last.angle <= SAME_ANGLE) {
            stops.dropLast(1) + last.copy(up = last.up || sample.side > 0, down = last.down || sample.side < 0)
        } else {
            stops + Stop(sample.angle, sample.side > 0, sample.side < 0)
        }
    }
    val gaps = angles.indices.map { i ->
        val (from, to) = angles[i] to angles[(i + 1) % angles.size]
        val end = if (i + 1 < angles.size) to.angle else to.angle + TWO_PI
        Gap(from.angle, end, entered = from.up || to.down)
    }
    val open = gaps.filter { !it.entered }.maxByOrNull { it.to - it.from }
        ?: throw StepException("$face runs round the whole tube of its torus, which is not read yet")
    return torus.copy(seam = wrapped((open.from + open.to) / 2, -PI, TWO_PI))
}

/** Which side of the tube's angle the face lies on, where it clearly does: 1 above, -1 below, 0 neither. */
private fun sideOf(side: Double): Int = when {
    side > SIDE_CLEAR -> 1
    side < -SIDE_CLEAR -> -1
    else -> 0
}

private data class Sample(val angle: Double, val side: Int)

private data class Stop(val angle: Double, val up: Boolean, val down: Boolean)

private class Gap(val from: Double, val to: Double, val entered: Boolean)

private const val SEAM_SAMPLES = 16

/** How square to the tube's angle the face's inward direction must be to say which side of the angle the face is on. */
private const val SIDE_CLEAR = 0.1

/** Sampled angles this close are one: the angle of one circle round the axis, sampled along it. */
private const val SAME_ANGLE = 1e-9
