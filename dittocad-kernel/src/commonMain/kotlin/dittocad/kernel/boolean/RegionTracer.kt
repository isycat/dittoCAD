package dittocad.kernel.boolean

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.ends
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.crossings
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.parameterPolyline
import dittocad.kernel.topology.windings
import kotlin.math.atan2

/**
 * Splits a region of [surface] into the faces its edges bound. [boundary] are the region's own boundary uses, each with
 * the region on its left; [interior] edges cut through it and are used from both sides. Returns each face's loops.
 */
internal class RegionTracer(private val surface: Surface, private val forward: Boolean, private val tolerance: Tolerance) {
    fun trace(boundary: List<Coedge>, interior: Collection<Edge>): List<List<Loop>> {
        val boundaryEdges = boundary.map(Coedge::edge).toHashSet()
        val cuts = withoutDanglingEdges(boundary, interior.filterNot { it in boundaryEdges }.distinct())
        val uses = boundary + cuts.flatMap { listOf(Coedge(it, true), Coedge(it, false)) }
        return group(walk(uses))
    }

    /** Interior edges with a free end separate nothing: repeatedly drop those meeting no other edge at an end. */
    private tailrec fun withoutDanglingEdges(boundary: List<Coedge>, cuts: List<Edge>): List<Edge> {
        val degree = (boundary.map(Coedge::edge) + cuts).flatMap { listOf(it.startVertex, it.endVertex) }.groupingBy { it }.eachCount()
        val kept = cuts.filter { degree.getValue(it.startVertex) > 1 && degree.getValue(it.endVertex) > 1 }
        return if (kept.size == cuts.size) cuts else withoutDanglingEdges(boundary, kept)
    }

    /** The loops the uses close into, each use in exactly one, found from the uses in order. */
    private fun walk(uses: List<Coedge>): List<Loop> {
        val inUse = uses.toHashSet()
        val fans = uses.flatMap { listOf(it, it.reversed()) }
            .distinct()
            .groupBy(Coedge::startVertex)
            .mapValues { (_, leaving) -> sortedCounterclockwise(leaving) }
        val next = uses.associateWith { nextUse(it, fans.getValue(it.endVertex), inUse) }
        // Taken from in place: a face a pattern of holes splits closes thousands of loops.
        val unvisited = LinkedHashSet(uses)
        return generateSequence { unvisited.firstOrNull() }
            .map { start -> loopFrom(start, next, unvisited).also { unvisited.removeAll(it.coedges.toSet()) } }
            .toList()
    }

    /** The loop [next] closes from [start]; every use on it must be one no other loop took. */
    private fun loopFrom(start: Coedge, next: Map<Coedge, Coedge>, unvisited: Set<Coedge>): Loop {
        val following = generateSequence(next.getValue(start)) { next.getValue(it) }.take(unvisited.size).takeWhile { it != start }
        val coedges = listOf(start) + following
        val stray = coedges.firstOrNull { it !in unvisited } ?: coedges.last().takeIf { next.getValue(it) != start }
        if (stray != null) fail(FailureKind.OPEN_BOUNDARY, "a split face's boundary does not close", at = listOf(stray.endVertex.position))
        return Loop(coedges)
    }

    /** The use leaving where [arriving] ends that keeps the region on the left: the first clockwise from coming back. */
    private fun nextUse(arriving: Coedge, fan: List<Coedge>, inUse: Set<Coedge>): Coedge {
        val back = fan.indexOf(arriving.reversed())
        return (1..fan.size).asSequence().map { fan[(back - it).mod(fan.size)] }.firstOrNull { it in inUse }
            ?: fail(FailureKind.OPEN_BOUNDARY, "no edge continues a split face's boundary", at = listOf(arriving.endVertex.position))
    }

    /**
     * Uses leaving one vertex, sorted counterclockwise about the outward normal by the direction to a point a short
     * distance along each. No other vertex lies that close, so no two uses cross within it and the order there is the
     * order at the vertex itself, tangent uses included; a fixed distance keeps vertex placement error out of the order.
     */
    private fun sortedCounterclockwise(leaving: List<Coedge>): List<Coedge> {
        val reach = maxOf(leaving.minOf { it.edge.bounds.size.length } * REACH, tolerance.linear * MIN_REACH_IN_TOLERANCES)
        return leaving.sortedBy { use -> wrapped(chordAngle(use, reach), 0.0, TWO_PI) }
    }

    /**
     * The angle about the outward normal of the direction from [vertex] to [near], a point of the surface beside it. On
     * a crease of a B-spline surface there are two tangent planes and no one normal: the direction is taken between the
     * two points' parameters, which run through a crease in the same order as the surface does.
     */
    private fun planeAngle(vertex: Vertex, near: Vec3): Double {
        val at = surface.parameters(vertex.position)
        val closing = closings.firstOrNull { it.point.distanceTo(vertex.position) <= tolerance.linear }
        val angle = if (closing != null) {
            // Where the surface closes to the point, a cone's apex or a sphere's pole, it has no tangent plane: the ways
            // out of it are told apart by their angle round the axis, counterclockwise about the outward side, which
            // looks down the axis from the end the point is (report 405: a drill point halved and cut through its apex).
            surface.parameters(near).x.let { if (closing.highest == true) it else -it }
        } else if (surface is BSplineSurface && surface.mayTurnAt(at)) {
            val step = surface.parameters(near) - at
            val period = surface.periodU
            atan2(step.y, if (period == null) step.x else wrapped(step.x, -period / 2, period))
        } else {
            val (u, v) = surface.derivatives(at)
            val direction = near - vertex.position
            atan2(direction dot v, direction dot u)
        }
        return if (forward) angle else -angle
    }

    /** Where the surface closes to a point. */
    private val closings = surface.ends()

    private fun chordAngle(use: Coedge, reach: Double): Double {
        val edge = use.edge
        val from = if (use.forward) edge.start else edge.end
        val step = minOf(reach / edge.curve.derivative(from).length, (edge.end - edge.start) * HALF)
        val near = edge.curve.point(if (use.forward) edge.start + step else edge.end - step)
        return planeAngle(use.startVertex, near)
    }

    /** A loop with its windings round a periodic u, its signed parameter area, and the corners of its parameter box. */
    private class Traced(val loop: Loop, val windings: Int, val area: Double, val low: Vec2, val high: Vec2)

    /** Loops grouped into faces: each band of rings or outer loop, with the holes whose innermost region it is. */
    private fun group(loops: List<Loop>): List<List<Loop>> {
        val sign = if (forward) 1 else -1
        val traced = loops.map { loop ->
            val polyline = loop.parameterPolyline(surface, forward)
            val low = Vec2(polyline.minOf { it.x }, polyline.minOf { it.y })
            val high = Vec2(polyline.maxOf { it.x }, polyline.maxOf { it.y })
            Traced(loop, polyline.windings(surface.periodU) * sign, parameterArea(polyline) * sign, low, high)
        }
        val (rings, contractible) = traced.partition { it.windings != 0 }
        val (outers, holes) = contractible.partition { it.area > 0.0 }
        val regions = pairRings(rings) + outers.map { listOf(it) }
        val homes = holes.groupBy { hole ->
            regions.indices
                .filter { regions[it].singleOrNull()?.let { outer -> mayHold(outer, hole) } ?: true }
                .filter { holeLiesIn(hole.loop, regions[it].map(Traced::loop)) }
                .minByOrNull { regions[it].sumOf(Traced::area) }
                ?: fail(
                    FailureKind.OPEN_BOUNDARY,
                    "a hole of a split face lies in no region",
                    at = listOf(hole.loop.coedges.first().startVertex.position),
                )
        }
        return regions.mapIndexed { index, region -> (region + homes[index].orEmpty()).map(Traced::loop) }
    }

    /**
     * Rings around a periodic surface, paired from the bottom: each lower boundary with the upper one above it. Where
     * the surface closes to a point, as a cone at its apex, a band may run to that point and have no ring there: the
     * lowest ring, if it is an upper one, has its band end at a closing below it, and the highest, if a lower one, at a
     * closing above it.
     */
    private fun pairRings(rings: List<Traced>): List<List<Traced>> {
        if (rings.isEmpty()) return emptyList()
        // One edge used from both sides gives two rings at one height: the band below ends before the band above starts.
        val height = heights()
        val sorted = rings.sortedWith(compareBy(height, { it.windings }))
        val closings = surface.ends().map { surface.scan(0.0).height(it.point) }
        val openBelow = sorted.first().windings < 0 && closings.any { it < height(sorted.first()) }
        val openAbove = sorted.last().windings > 0 && closings.any { it > height(sorted.last()) }
        val single = listOfNotNull(sorted.first().takeIf { openBelow }, sorted.last().takeIf { openAbove }).distinct()
        val ordered = sorted - single.toSet()
        if (ordered.size % 2 != 0) {
            fail(
                FailureKind.OPEN_BOUNDARY,
                "a split face has an unpaired ring",
                at = listOf(rings.first().loop.coedges.first().startVertex.position),
            )
        }
        return ordered.chunked(2).map { (lower, upper) ->
            if (lower.windings <= 0 || upper.windings >= 0) {
                fail(
                    FailureKind.OPEN_BOUNDARY,
                    "rings of a split face do not bound a band",
                    at = listOf(lower.loop.coedges.first().startVertex.position),
                )
            }
            listOf(lower, upper)
        } + single.map { ring ->
            // Its band runs on to the closing: its parameter box does too, so the holes in the band are looked for there.
            val levels = surface.ends().map { it.level }
            val low = Vec2(ring.low.x, minOf(ring.low.y, levels.min()))
            val high = Vec2(ring.high.x, maxOf(ring.high.y, levels.max()))
            listOf(Traced(ring.loop, ring.windings, ring.area, low, high))
        }
    }

    /**
     * How high a ring lies where it first crosses one path across the surface. A B-spline surface has no plane to cut
     * such a path: there the path is the line of its parameters where u starts, and the height the ring's v on it.
     */
    private fun heights(): (Traced) -> Double {
        if (surface is BSplineSurface) {
            val start = surface.spanU.start
            return { ring -> Face(surface, forward, listOf(ring.loop), PROBE_NAME).rim.crossings(start).minOrNull() ?: 0.0 }
        }
        val scan = surface.scan(0.0)
        return { ring -> ring.loop.coedges.flatMap { it.edge.crossings(scan) }.minOrNull() ?: 0.0 }
    }

    /**
     * Whether [hole]'s parameter box lies within [outer]'s, widened by half its size for the chords both are drawn with:
     * a hole outside it cannot lie in the region, so a face cut by many holes is not located against every one of its
     * pieces. Across a periodic u, where a loop's box depends on where it was unwrapped, any may.
     */
    private fun mayHold(outer: Traced, hole: Traced): Boolean {
        val margin = maxOf(outer.high.x - outer.low.x, outer.high.y - outer.low.y) * HALF + tolerance.linear
        val alongU = surface.periodU != null || (hole.low.x >= outer.low.x - margin && hole.high.x <= outer.high.x + margin)
        return alongU && hole.low.y >= outer.low.y - margin && hole.high.y <= outer.high.y + margin
    }

    /** Whether [hole] lies in the face [region] bounds, judged at the first of its edges not on that face's boundary. */
    private fun holeLiesIn(hole: Loop, region: List<Loop>): Boolean {
        val probe = Face(surface, forward, region, PROBE_NAME)
        return hole.coedges.asSequence()
            .map { probe.locate(it.edge.midpoint, tolerance) }
            .firstOrNull { it != Containment.BOUNDARY } == Containment.INSIDE
    }

    private companion object {
        const val REACH = 0.01
        const val MIN_REACH_IN_TOLERANCES = 100.0
        const val HALF = 0.5
        val PROBE_NAME = FaceName("probe")
    }
}

/** `-∮ v du`, the region's area in parameter space for contractible loops and a pair of rings alike. */
private fun parameterArea(polyline: List<Vec2>): Double = -polyline.zipWithNext { a, b -> (a.y + b.y) * (b.x - a.x) / 2 }.sum()
