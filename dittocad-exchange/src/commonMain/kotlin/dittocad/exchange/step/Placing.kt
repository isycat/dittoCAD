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
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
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
 * the cap's middle, and the cap's middle half a turn from the seam, as the kernel's own turned caps are. The kernel's
 * faces never hold a pole. A face of a hemisphere or more keeps them off through a hole in it, where it has one ([holed]),
 * and otherwise keeps the frame it was given.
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
    if (mean.length < EVEN) return betweenHoles(sphere, loops) ?: holed(sphere, loops, forward) ?: sphere
    // Which side of its boundary the face lies: a step in from the boundary, to the left of its loop seen from outside.
    val coedge = loops.first().coedges.first()
    val t = (coedge.edge.start + coedge.edge.end) / 2
    val at = coedge.edge.curve.point(t)
    val along = coedge.edge.curve.derivative(t).let { if (coedge.forward) it else -it }.normalized()
    val outward = (at - centre).normalized().let { if (forward) it else -it }
    val inside = ((at - centre).normalized() + (outward cross along) * INWARD).normalized()
    val rim = boundary.minOf { it dot mean.normalized() }
    val middle = if ((inside dot mean.normalized()) > rim) mean.normalized() else -mean.normalized()
    if (boundary.any { (it dot middle) <= HEMISPHERE }) return betweenHoles(sphere, loops) ?: holed(sphere, loops, forward) ?: sphere
    return Sphere(Frame.fromZ(centre, middle.anyPerpendicular(), -middle), sphere.radius)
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
private fun winding(directions: List<Vec3>, axis: Vec3): Double {
    val x = axis.anyPerpendicular()
    val y = axis cross x
    val angles = directions.map { atan2(it dot y, it dot x) }
    return (angles + angles.first()).zipWithNext { a, b -> (b - a + PI).mod(2 * PI) - PI }.sum()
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

/**
 * The loops of the two halves of a whole sphere or torus, a face that only seams bound, as a file writes a ball or a
 * ring of an assembly's parts: the kernel's faces hold no seam and need some edge, so the face is held as two halves
 * joined along whole circles. A sphere is parted along the great circle through its poles and its frame's x, a torus
 * along its tube's circles at u = 0 and half a turn on. Each circle bounds one half one way and the other the other
 * way; a face turned against its surface runs each the other way. Null for any other surface.
 */
internal fun halves(surface: Surface, forward: Boolean): List<List<Loop>>? {
    val ring = { circle: Circle -> Vertex(circle.point(0.0)).let { at -> Edge(circle, 0.0, 2 * PI, at, at) } }
    return when (surface) {
        is Sphere -> {
            val meridian = ring(Circle(Frame(surface.frame.origin, surface.frame.x, surface.frame.z), surface.radius))
            listOf(forward, !forward).map { along -> listOf(Loop(listOf(Coedge(meridian, along)))) }
        }
        is Torus -> {
            val frame = surface.frame
            val (start, opposite) = listOf(0.0, PI).map { u ->
                val out = frame.x * cos(u) + frame.y * sin(u)
                ring(Circle(Frame(frame.origin + out * surface.major, out, frame.z), surface.minor))
            }
            // Round the axis from one circle to the other: the face leaves the first behind and runs on to the second.
            listOf(start to opposite, opposite to start).map { (from, to) ->
                listOf(Loop(listOf(Coedge(from, !forward))), Loop(listOf(Coedge(to, forward))))
            }
        }
        else -> null
    }
}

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

/**
 * A whole B-spline surface closed both ways round, as a ring of elliptic section turned a whole turn is, held as two
 * bands, each on its half of the surface parted along v, between the rings where v starts and ends on it; null where
 * the surface is not closed both ways. The kernel's B-spline surface goes on round its u alone: on one closed in v as
 * well, the two sides of its seam along u were one place, and a face of all of it bounded nothing (report 405).
 */
internal fun closedBothWays(surface: BSplineSurface, forward: Boolean): List<Pair<BSplineSurface, List<Loop>>>? {
    val closes = { points: List<Vec3> -> points.first().distanceTo(points.last()) <= Tolerance.DEFAULT.linear }
    val aroundU = surface.net.first().indices.all { j -> closes(surface.net.map { it[j] }) }
    if (!aroundU || !surface.net.all(closes)) return null
    val span = surface.spanV
    val middle = (span.start + span.endInclusive) / 2
    val at = surface.knotsV.distinct().filter { it > span.start && it < span.endInclusive }.minByOrNull { abs(it - middle) } ?: middle
    val (first, second) = surface.partedAlongV(at)
    val ring = { curve: BSplineCurve -> Vertex(curve.point(curve.from)).let { Edge(curve, curve.from, curve.to, it, it) } }
    val (seam, between) = ring(first.sideAlongU(atStart = true)) to ring(first.sideAlongU(atStart = false))
    // Round the band with it on the left seen from outside: along u where v is least, back where it is most.
    val band = { low: Edge, high: Edge -> listOf(Loop(listOf(Coedge(low, forward))), Loop(listOf(Coedge(high, !forward)))) }
    return listOf(first to band(seam, between), second to band(between, seam))
}
