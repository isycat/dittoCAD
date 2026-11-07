package dittocad.kernel.boolean

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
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
internal class RegionTracer(
    private val surface: Surface,
    private val forward: Boolean,
    private val tolerance: Tolerance,
) {
    fun trace(boundary: List<Coedge>, interior: Collection<Edge>): List<List<Loop>> {
        val boundaryEdges = boundary.map(Coedge::edge).toHashSet()
        val cuts = withoutDanglingEdges(boundary, interior.filterNot { it in boundaryEdges }.distinct())
        val uses = boundary + cuts.flatMap { listOf(Coedge(it, true), Coedge(it, false)) }
        return group(walk(uses))
    }

    /** Interior edges with a free end separate nothing: repeatedly drop those meeting no other edge at an end. */
    private fun withoutDanglingEdges(boundary: List<Coedge>, interior: List<Edge>): List<Edge> {
        var cuts = interior
        while (true) {
            val degree = HashMap<Vertex, Int>()
            for (edge in boundary.map(Coedge::edge) + cuts) {
                degree[edge.startVertex] = (degree[edge.startVertex] ?: 0) + 1
                degree[edge.endVertex] = (degree[edge.endVertex] ?: 0) + 1
            }
            val kept = cuts.filter { degree.getValue(it.startVertex) > 1 && degree.getValue(it.endVertex) > 1 }
            if (kept.size == cuts.size) return cuts
            cuts = kept
        }
    }

    private fun walk(uses: List<Coedge>): List<Loop> {
        val inUse = uses.toHashSet()
        val fan = HashMap<Vertex, List<Coedge>>()
        val allDirections = uses.flatMap { listOf(it, it.reversed()) }.distinct()
        for ((vertex, leaving) in allDirections.groupBy(Coedge::startVertex)) {
            fan[vertex] =
                sortedCounterclockwise(leaving)
        }
        val visited = HashSet<Coedge>()
        val loops = ArrayList<Loop>()
        for (start in uses) {
            if (start in visited) continue
            val coedges = ArrayList<Coedge>()
            var current = start
            do {
                if (!visited.add(current) || coedges.size > uses.size) {
                    fail(
                        FailureKind.OPEN_BOUNDARY,
                        "a split face's boundary does not close",
                        at = listOf(current.endVertex.position),
                    )
                }
                coedges += current
                current = nextUse(current, fan.getValue(current.endVertex), inUse)
            } while (current != start)
            loops += Loop(coedges)
        }
        return loops
    }

    /** The use leaving where [arriving] ends that keeps the region on the left: the first clockwise from coming back. */
    private fun nextUse(arriving: Coedge, fan: List<Coedge>, inUse: Set<Coedge>): Coedge {
        val back = fan.indexOf(arriving.reversed())
        for (step in 1..fan.size) {
            val candidate = fan[(back - step + fan.size * 2) % fan.size]
            if (candidate in inUse) return candidate
        }
        fail(
            FailureKind.OPEN_BOUNDARY,
            "no edge continues a split face's boundary",
            at = listOf(arriving.endVertex.position),
        )
    }

    /**
     * Uses leaving one vertex, sorted counterclockwise about the outward normal by the direction to a point a short
     * distance along each. No other vertex lies that close, so no two uses cross within it and the order there is the
     * order at the vertex itself, tangent uses included; a fixed distance keeps vertex placement error out of the order.
     */
    private fun sortedCounterclockwise(leaving: List<Coedge>): List<Coedge> {
        val reach = maxOf(
            leaving.minOf { it.edge.bounds.size.length } * REACH,
            tolerance.linear * MIN_REACH_IN_TOLERANCES,
        )
        return leaving.sortedBy { use -> wrapped(chordAngle(use, reach), 0.0, TWO_PI) }
    }

    private fun planeAngle(vertex: Vertex, direction: Vec3): Double {
        val (u, v) = surface.derivatives(surface.parameters(vertex.position))
        val angle = atan2(direction dot v, direction dot u)
        return if (forward) angle else -angle
    }

    private fun chordAngle(use: Coedge, reach: Double): Double {
        val edge = use.edge
        val from = if (use.forward) edge.start else edge.end
        val step = minOf(reach / edge.curve.derivative(from).length, (edge.end - edge.start) * HALF)
        val near = edge.curve.point(if (use.forward) edge.start + step else edge.end - step)
        return planeAngle(use.startVertex, near - use.startVertex.position)
    }

    private class Traced(val loop: Loop, val windings: Int, val area: Double)

    private fun group(loops: List<Loop>): List<List<Loop>> {
        val sign = if (forward) 1 else -1
        val traced = loops.map { loop ->
            val polyline = loop.parameterPolyline(surface)
            Traced(loop, polyline.windings(surface.periodU) * sign, parameterArea(polyline) * sign)
        }
        val rings = traced.filter { it.windings != 0 }
        val outers = traced.filter { it.windings == 0 && it.area > 0.0 }
        val holes = traced.filter { it.windings == 0 && it.area <= 0.0 }
        val regions = (pairRings(rings) + outers.map { listOf(it) }).map { it.toMutableList() }
        for (hole in holes) {
            val home = regions
                .filter { region -> holeLiesIn(hole.loop, region.map(Traced::loop)) }
                .minByOrNull { region -> region.sumOf(Traced::area) }
                ?: fail(
                    FailureKind.OPEN_BOUNDARY,
                    "a hole of a split face lies in no region",
                    at = listOf(hole.loop.coedges.first().startVertex.position),
                )
            home += hole
        }
        return regions.map { region -> region.map(Traced::loop) }
    }

    /** Rings around a periodic surface, paired from the bottom: each lower boundary with the upper one above it. */
    private fun pairRings(rings: List<Traced>): List<List<Traced>> {
        if (rings.isEmpty()) return emptyList()
        val scan = surface.scan(0.0)
        // One edge used from both sides gives two rings at one height: the band below ends before the band above starts.
        val ordered = rings.sortedWith(
            compareBy<Traced>({ ring ->
                ring.loop.coedges.flatMap { it.edge.crossings(scan) }.minOrNull() ?: 0.0
            }, { it.windings }),
        )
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
        }
    }

    private fun holeLiesIn(hole: Loop, region: List<Loop>): Boolean {
        val probe = Face(surface, forward, region, PROBE_NAME)
        for (coedge in hole.coedges) {
            when (probe.locate(coedge.edge.midpoint, tolerance)) {
                Containment.INSIDE -> return true
                Containment.OUTSIDE -> return false
                Containment.BOUNDARY -> continue
            }
        }
        return false
    }

    private companion object {
        const val REACH = 0.01
        const val MIN_REACH_IN_TOLERANCES = 100.0
        const val HALF = 0.5
        val PROBE_NAME = FaceName("probe")
    }
}

/** `-∮ v du`, the region's area in parameter space for contractible loops and a pair of rings alike. */
private fun parameterArea(polyline: List<Vec2>): Double {
    var area = 0.0
    for (index in 0 until polyline.size - 1) {
        val a = polyline[index]
        val b = polyline[index + 1]
        area -= (a.y + b.y) * (b.x - a.x) / 2
    }
    return area
}
