package dittocad.exchange.step

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.partedAlongV
import dittocad.kernel.geometry.sideAlongU
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.poledClear
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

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
 * the cap's middle, and the cap's middle half a turn from the seam. A face of a hemisphere or more keeps them off
 * through a hole in it, where it has one ([throughHoles]), and otherwise keeps the frame it was given: it then holds a
 * pole, as a dome does, which the kernel's faces may.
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
    // A band even about the centre, as one round the equator of its own circles, may hold the frame's poles: one is
    // moved into a hole, where there is one.
    if (mean.length < EVEN) return throughHoles(sphere, loops, forward)
    // Which side of its boundary the face lies: a step in from the boundary, to the left of its loop seen from outside.
    val coedge = loops.first().coedges.first()
    val t = (coedge.edge.start + coedge.edge.end) / 2
    val at = coedge.edge.curve.point(t)
    val along = coedge.edge.curve.derivative(t).let { if (coedge.forward) it else -it }.normalized()
    val outward = (at - centre).normalized().let { if (forward) it else -it }
    val inside = ((at - centre).normalized() + (outward cross along) * INWARD).normalized()
    val rim = boundary.minOf { it dot mean.normalized() }
    val middle = if ((inside dot mean.normalized()) > rim) mean.normalized() else -mean.normalized()
    if (boundary.any { (it dot middle) <= HEMISPHERE }) return throughHoles(sphere, loops, forward)
    return Sphere(Frame.fromZ(centre, middle.anyPerpendicular(), -middle), sphere.radius)
}

/**
 * [sphere] as it is framed where its poles stand off the face already, as a band split by a slot is written: turned, the
 * band would run aslant round the new axis and lap over itself. Else with its poles in the face's holes, where it has any.
 */
private fun throughHoles(sphere: Sphere, loops: List<Loop>, forward: Boolean): Sphere =
    sphere.takeIf { polesOff(it, loops, forward) } ?: betweenHoles(sphere, loops) ?: holed(sphere, loops, forward) ?: sphere

/**
 * Whether the face [loops] bound on [sphere] holds neither pole, and no edge of it runs by one: its loops turn round the
 * axis by none in all, and the area they bound over the parameters is the face's, not that less the whole sphere's, as it
 * is where the face holds both.
 */
private fun polesOff(sphere: Sphere, loops: List<Loop>, forward: Boolean): Boolean {
    if (poledClear(sphere, loops) != sphere) return false
    val axis = sphere.frame.z
    val runs = runsOf(loops, sphere.frame.origin)
    val bounded = runs.sumOf { run ->
        (run + run.first()).zipWithNext().zip(turns(run, axis)) { (a, b), turn -> -((a + b) dot axis) / 2 * turn }.sum()
    }
    return abs(runs.sumOf { winding(it, axis) }) < HALF_TURN && (bounded > 0) == forward
}

/**
 * [sphere] with one pole in a hole a small circle of [loops] leaves in a face of a hemisphere or more, and the other
 * outside the face too, or null where no hole lets it: half a sphere less a cap, as another system bounds a turned
 * ball's halves, keeps its poles off so. The pole axis leans from the hole's middle towards the face, by half the hole,
 * so the other pole falls on the far side of the face's edge; the seam stands half a turn from the face's middle. An
 * axis is kept only where the face's boundary winds round it not at all: then neither pole is in the face.
 */
private fun holed(sphere: Sphere, loops: List<Loop>, forward: Boolean): Sphere? {
    val centre = sphere.frame.origin
    val runs = runsOf(loops, centre)
    val mean = runs.flatten().fold(Vec3.ZERO) { sum, direction -> sum + direction }
    return loops.flatMap { it.coedges }.firstNotNullOfOrNull { coedge ->
        val circle = coedge.edge.curve as? Circle ?: return@firstNotNullOfOrNull null
        val offset = circle.frame.origin - centre
        if (offset.length <= sphere.radius * SMALL || circle.radius >= sphere.radius * (1 - SMALL)) return@firstNotNullOfOrNull null
        val hole = offset.normalized()
        val rim = offset.length / sphere.radius
        // The face lies outside the circle's cap: a step into the face from the circle is farther from the hole's middle.
        if ((inward(coedge, centre, forward) dot hole) >= rim) return@firstNotNullOfOrNull null
        val across = (mean - hole * (mean dot hole)).takeIf { it.length > SMALL }?.normalized() ?: hole.anyPerpendicular()
        val lean = acos(rim.coerceIn(-1.0, 1.0)) / 2
        val axis = (hole * cos(lean) + across * sin(lean)).normalized()
        val seam = -(across - axis * (across dot axis)).normalized()
        Sphere(Frame.fromZ(centre, axis, seam), sphere.radius).takeIf { abs(runs.sumOf { winding(it, axis) }) < HALF_TURN }
    }
}

/**
 * [sphere] with a pole in each of two holes of [loops] that lie either side of its centre, as a ball with a window cut
 * either side of it has, whatever curves bound them: the axis runs from the middle of one to the middle of the other,
 * and the face is the band between, which winds round it. Kept only where those two loops each wind round the axis
 * once and no other does: then each pole is in a hole. Null where no two holes face each other so.
 */
private fun betweenHoles(sphere: Sphere, loops: List<Loop>): Sphere? {
    val centre = sphere.frame.origin
    val runs = runsOf(loops, centre)
    val middles = runs.map { run -> run.fold(Vec3.ZERO) { sum, direction -> sum + direction } / run.size.toDouble() }
    return runs.indices.flatMap { i -> (i + 1 until runs.size).map { i to it } }.firstNotNullOfOrNull { (i, j) ->
        val (a, b) = middles[i] to middles[j]
        if (a.length <= SMALL || b.length <= SMALL || (a.normalized() dot b.normalized()) > -FACING) return@firstNotNullOfOrNull null
        val axis = (a.normalized() - b.normalized()).normalized()
        val winds = runs.map { abs(winding(it, axis)) > HALF_TURN }
        Sphere(Frame.fromZ(centre, axis, axis.anyPerpendicular()), sphere.radius).takeIf {
            winds.withIndex().all { (k, round) -> round == (k == i || k == j) }
        }
    }
}

/** Each loop's directions from [centre] along its run, each edge from its start, so the next edge's start is not counted twice. */
private fun runsOf(loops: List<Loop>, centre: Vec3): List<List<Vec3>> = loops.map { loop ->
    loop.coedges.flatMap { coedge ->
        val edge = coedge.edge
        val (from, to) = if (coedge.forward) edge.start to edge.end else edge.end to edge.start
        (0 until WINDING_SAMPLES).map { k -> (edge.curve.point(from + (to - from) * k / WINDING_SAMPLES) - centre).normalized() }
    }
}

/** A step into the face from the middle of [coedge], to the left of its run seen from the side the face faces. */
private fun inward(coedge: Coedge, centre: Vec3, forward: Boolean): Vec3 {
    val t = (coedge.edge.start + coedge.edge.end) / 2
    val at = coedge.edge.curve.point(t)
    val along = coedge.edge.curve.derivative(t).let { if (coedge.forward) it else -it }.normalized()
    val outward = (at - centre).normalized().let { if (forward) it else -it }
    return ((at - centre).normalized() + (outward cross along) * INWARD).normalized()
}

/** How far, in radians, the closed run of [directions] turns about [axis]. */
private fun winding(directions: List<Vec3>, axis: Vec3): Double = turns(directions, axis).sum()

/** How far, in radians, each step of the closed run of [directions] turns about [axis]. */
private fun turns(directions: List<Vec3>, axis: Vec3): List<Double> {
    val x = axis.anyPerpendicular()
    val y = axis cross x
    val angles = directions.map { atan2(it dot y, it dot x) }
    return (angles + angles.first()).zipWithNext { a, b -> (b - a + PI).mod(2 * PI) - PI }
}

private const val WINDING_SAMPLES = 64

/** Sizes this small, as a share of the sphere's, are taken as none. */
private const val SMALL = 1e-9

/** A run winding round an axis turns by a whole turn; one that does not, by none. */
private const val HALF_TURN = PI

private const val POLE_SAMPLES = 16

/** Two holes face each other across a sphere where their middles lie at least this far apart, as a cosine below none. */
private const val FACING = 0.5

/** A boundary this even all round bounds a hemisphere or more, which no frame keeps both poles off. */
private const val EVEN = 1e-9

/** How far in from the boundary, in radians, the face is looked for. */
private const val INWARD = 1e-3

/** How far short of a hemisphere a cap must stop for its poles to stand clear, as a cosine. */
private const val HEMISPHERE = 1e-6

/** Whether every row of [surface]'s net ends where it starts, and not every column: closed along v, open along u. */
internal fun closedAlongVAlone(surface: BSplineSurface): Boolean {
    val closes = { points: List<Vec3> -> points.first().distanceTo(points.last()) <= Tolerance.DEFAULT.linear }
    return surface.net.all(closes) && !surface.net.first().indices.all { j -> closes(surface.net.map { it[j] }) }
}

/** Whether every edge of [loops] is used twice in them, once each way: they bound nothing but the surface's seams. */
internal fun onlySeams(loops: List<Loop>): Boolean {
    val uses = loops.flatMap { it.coedges }.groupBy { it.edge }
    return uses.isNotEmpty() && uses.values.all { use -> use.size == 2 && use[0].forward != use[1].forward }
}
