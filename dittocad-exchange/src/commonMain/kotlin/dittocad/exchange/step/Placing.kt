package dittocad.exchange.step

import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Loop

/**
 * [loops] without their seams: an edge a loop runs along twice, once each way, is where another system cut a face round
 * a period open to bound it with one loop. It belongs to the parameters, not the shape, and the kernel holds such a face
 * as rings of its own, one per stretch the seam's two uses part. A loop whose stretches do not each close stays as it was.
 */
internal fun withoutSeams(loops: List<Loop>): List<Loop> = loops.flatMap { loop ->
    val seams = loop.coedges.groupBy { it.edge }.filterValues { uses -> uses.size == 2 && uses[0].forward != uses[1].forward }.keys
    if (seams.isEmpty()) return@flatMap listOf(loop)
    val first = loop.coedges.indexOfFirst { it.edge in seams }
    val turned = loop.coedges.drop(first) + loop.coedges.take(first)
    val stretches = turned.fold(listOf(emptyList<Coedge>())) { runs, coedge ->
        if (coedge.edge in seams) runs + listOf(emptyList()) else runs.dropLast(1) + listOf(runs.last() + coedge)
    }.filter { it.isNotEmpty() }
    val closes = stretches.all { run ->
        run.first().let { if (it.forward) it.edge.startVertex else it.edge.endVertex } ===
            run.last().let { if (it.forward) it.edge.endVertex else it.edge.startVertex }
    }
    if (closes) stretches.map(::Loop) else listOf(loop)
}

/**
 * [sphere] with its poles off a face bounded by [loops], where that face is a cap within a hemisphere: its poles square to
 * the cap's middle, and the cap's middle half a turn from the seam, as the kernel's own turned caps are. The kernel's
 * faces never hold a pole; a cap of a hemisphere or more cannot keep both off, and keeps the frame it was given.
 */
internal fun poled(sphere: Sphere, loops: List<Loop>, forward: Boolean): Sphere {
    val centre = sphere.frame.origin
    val boundary = loops.flatMap { it.coedges }.flatMap { coedge ->
        val edge = coedge.edge
        // Each edge from its start, not to its end: the next edge starts there, and a closed one would count it twice.
        (0 until POLE_SAMPLES).map { k ->
            (edge.curve.point(edge.start + (edge.end - edge.start) * k / POLE_SAMPLES) - centre).normalized()
        }
    }
    val mean = boundary.fold(Vec3.ZERO) { sum, direction -> sum + direction }
    if (mean.length < EVEN) return sphere
    // Which side of its boundary the face lies: a step in from the boundary, to the left of its loop seen from outside.
    val coedge = loops.first().coedges.first()
    val t = (coedge.edge.start + coedge.edge.end) / 2
    val at = coedge.edge.curve.point(t)
    val along = coedge.edge.curve.derivative(t).let { if (coedge.forward) it else -it }.normalized()
    val outward = (at - centre).normalized().let { if (forward) it else -it }
    val inside = ((at - centre).normalized() + (outward cross along) * INWARD).normalized()
    val rim = boundary.minOf { it dot mean.normalized() }
    val middle = if ((inside dot mean.normalized()) > rim) mean.normalized() else -mean.normalized()
    if (boundary.any { (it dot middle) <= HEMISPHERE }) return sphere
    return Sphere(Frame.fromZ(centre, middle.anyPerpendicular(), -middle), sphere.radius)
}

private const val POLE_SAMPLES = 16

/** A boundary this even all round bounds a hemisphere or more, which no frame keeps both poles off. */
private const val EVEN = 1e-9

/** How far in from the boundary, in radians, the face is looked for. */
private const val INWARD = 1e-3

/** How far short of a hemisphere a cap must stop for its poles to stand clear, as a cosine. */
private const val HEMISPHERE = 1e-6
