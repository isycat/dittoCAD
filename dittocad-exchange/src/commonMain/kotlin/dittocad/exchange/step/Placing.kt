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
 * A face of [sphere] bounded by [loops] in pieces none of which holds a pole: itself, or where it holds one whatever its
 * frame, as a dome of a hemisphere or more does, the face less a cap round each pole it holds, and the caps, each
 * framed with its poles off it ([poled]). The kernel's faces never hold a pole: a cut straight through the pole of a
 * dome that held it was refused, the curve it left on the dome passing through the one point of it that has no
 * parameters. A cap reaches half way from its pole to the face's boundary.
 */
internal fun capped(sphere: Sphere, loops: List<Loop>, forward: Boolean): List<Pair<Surface, List<Loop>>> {
    val whole = Face(sphere, forward, loops, FaceName("capped"))
    val levels = loops.flatMap { it.coedges }.flatMap { coedge ->
        val edge = coedge.edge
        (0 until POLE_SAMPLES).map { k -> sphere.parameters(edge.curve.point(edge.start + (edge.end - edge.start) * k / POLE_SAMPLES)).y }
    }
    val caps = listOf(1.0, -1.0).mapNotNull { side ->
        val pole = side * PI / 2
        val held = (0 until POLE_SIDES).any { k ->
            whole.locate(sphere.point(Vec2(2 * PI * k / POLE_SIDES, pole - side * BESIDE_POLE)), Tolerance.DEFAULT) == Containment.INSIDE
        }
        val level = (pole + levels.maxOf { it * side } * side) / 2
        if (!held || abs(pole - level) < LEAST_CAP) return@mapNotNull null
        val frame = sphere.frame
        val circle = Circle(frame.copy(origin = frame.origin + frame.z * (sphere.radius * sin(level))), sphere.radius * cos(level))
        val rim = Vertex(circle.point(0.0)).let { at -> Edge(circle, 0.0, 2 * PI, at, at) }
        // Seen from outside, a circle run the way u rises has the north pole on its left.
        Loop(listOf(Coedge(rim, forward == (side > 0.0)))) to Loop(listOf(Coedge(rim, forward != (side > 0.0))))
    }
    return listOf(sphere to loops + caps.map { it.second }) + caps.map { (cap, _) -> poled(sphere, listOf(cap), forward) to listOf(cap) }
}

/** How many places round a pole a face is looked at beside it, how far off it in radians, and the least cap cut off round it. */
private const val POLE_SIDES = 4
private const val BESIDE_POLE = 1e-4
private const val LEAST_CAP = 1e-2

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
 * The pieces of a whole sphere or torus, a face that only seams bound, as a file writes a ball or a ring of an
 * assembly's parts, each with the surface it is held on: the kernel's faces hold no seam and need some edge, so the face
 * is held in pieces joined along whole circles. A sphere is held as the kernel's own turned balls are: a band round its
 * equator and a cap over each pole, each cap framed with its poles off it ([poled]), since the kernel's faces never hold
 * a pole. Parted in two along the great circle through both poles, each half's boundary ran through them, and one cut
 * in nine of such a ball was refused; in two domes that each held one, a cut through a pole was. A torus is held as
 * the kernel's own turned rings are too: its top and its bottom, parted along the circles round its axis where it is
 * widest and narrowest, each with its seam off it ([seamed]). Parted along two of its tube's circles, each half ran
 * the whole way round the tube, and one pocket in eight was refused ("a hole of a split face lies in no region"). Each
 * circle bounds one piece one way and the next the other way; a face turned against its surface runs each the other
 * way. Null for any other surface.
 */
internal fun halves(surface: Surface, forward: Boolean): List<Pair<Surface, List<Loop>>>? {
    val ring = { circle: Circle -> Vertex(circle.point(0.0)).let { at -> Edge(circle, 0.0, 2 * PI, at, at) } }
    val loop = { edge: Edge, along: Boolean -> Loop(listOf(Coedge(edge, along))) }
    return when (surface) {
        is Sphere -> {
            val frame = surface.frame
            val (south, north) = listOf(-1.0, 1.0).map { side ->
                ring(Circle(frame.copy(origin = frame.origin + frame.z * (side * surface.radius * sin(CAP))), surface.radius * cos(CAP)))
            }
            // Seen from outside, a circle run the way u rises has the pole it runs round on its left.
            val caps = listOf(listOf(loop(north, forward)), listOf(loop(south, !forward)))
            listOf(surface to listOf(loop(north, !forward), loop(south, forward))) + caps.map { poled(surface, it, forward) to it }
        }
        is Torus -> {
            val (outer, inner) = listOf(surface.minor, -surface.minor).map { ring(Circle(surface.frame, surface.major + it)) }
            // Seen from outside, the outer circle run the way u rises has the top on its left, and the inner one the bottom.
            listOf(listOf(loop(outer, forward), loop(inner, !forward)), listOf(loop(inner, forward), loop(outer, !forward)))
                .map { seamed(surface, it, forward) to it }
        }
        else -> null
    }
}

/** The latitude a whole sphere's caps end at: half a right angle. */
private const val CAP = PI / 4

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
