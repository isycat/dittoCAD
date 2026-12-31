package dittocad.kernel.boolean

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Closing
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.ends
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.LoopOutline
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.cached
import dittocad.kernel.topology.crossings
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.outlineWithin
import dittocad.kernel.topology.parameterPolyline
import dittocad.kernel.topology.windings
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.sin

/**
 * Splits a region of [surface] into the faces its edges bound. [boundary] are the region's own boundary uses, each with
 * the region on its left; [interior] edges cut through it and are used from both sides. Returns each face's loops.
 * [whole] are the loops of the faces the region was. One of them that no cut and no other loop touches stands as it is:
 * it is not walked again, and where it is a hole it is a hole of the region still, given to the one face that may hold
 * it without being looked for there. So a plate's face with a hundred holes, cut by one more, is traced along that one.
 */
internal class RegionTracer(private val surface: Surface, private val forward: Boolean, private val tolerance: Tolerance) {
    fun trace(boundary: List<Coedge>, interior: Collection<Edge>, whole: Collection<Loop> = emptyList()): List<List<Loop>> {
        val boundaryEdges = boundary.map(Coedge::edge).toCollection(LinkedHashSet())
        val cuts = withoutDanglingEdges(boundary, interior.filterNot { it in boundaryEdges }.distinct())
        val uses = boundary + cuts.flatMap { listOf(Coedge(it, true), Coedge(it, false)) }
        val place = uses.withIndex().associate { (index, use) -> use to index }
        val standing = standing(whole, uses, place)
        val stood = standing.flatMapTo(LinkedHashSet()) { it.coedges }
        val walked = walk(if (stood.isEmpty()) uses else uses.filterNot { it in stood })
        BooleanWork.walked(walked.size)
        // In the order a walk of every use would close them: by the first use of each.
        val loops = standing.map { traced(it, stands = true) } + walked.map { traced(it, stands = false) }
        return group(loops.sortedBy { place.getValue(it.loop.coedges.first()) })
    }

    /**
     * The loops of [whole] that stand among [uses] as they are: every use of one is there, from its first on, and at
     * each of its corners no other use starts, so a walk from its first use goes round it and round nothing else.
     */
    private fun standing(whole: Collection<Loop>, uses: List<Coedge>, place: Map<Coedge, Int>): List<Loop> {
        if (whole.isEmpty()) return emptyList()
        val leaving = uses.groupingBy(Coedge::startVertex).eachCount()
        return whole.filter { loop ->
            val first = place[loop.coedges.first()] ?: return@filter false
            loop.coedges.all { use -> (place[use] ?: -1) >= first && leaving[use.startVertex] == 1 }
        }
    }

    fun groupedUses(uses: List<Coedge>): Pair<List<List<Loop>>, List<Loop>>? =
        outcomeOf { walk(uses) }.orNull()?.let(::grouped)

    /**
     * [loops], each round a cell of an arrangement of curves on the surface, grouped into regions as [trace] groups the
     * loops it walks, and apart from them those that bound no region of their own: a hole in none, the lowest ring where
     * it bounds a band below it and the highest where it bounds one above, with no closing there. Those go round the
     * arrangement's open region. Null where the rings left do not pair into bands.
     */
    fun grouped(loops: List<Loop>): Pair<List<List<Loop>>, List<Loop>>? {
        val traced = loops.map { traced(it, stands = false) }
        val (rings, contractible) = traced.partition { it.windings != 0 }
        val (outers, holes) = contractible.partition { it.area > 0.0 }
        val open = ArrayList<Traced>()
        val worked = heights()
        val closings = ringEnds.map { if (surface.splineBase != null) it.level else surface.scan(0.0).height(it.point) }
        val sorted = rings.sortedWith(compareBy(worked, { it.windings })).toMutableList()
        while (sorted.isNotEmpty() && sorted.first().windings < 0 && closings.none { it < worked(sorted.first()) }) {
            open += sorted.removeAt(0)
        }
        while (sorted.isNotEmpty() && sorted.last().windings > 0 && closings.none { it > worked(sorted.last()) }) {
            open += sorted.removeAt(sorted.size - 1)
        }
        val bands = when (val paired = outcomeOf { pairRings(sorted) }) {
            is Outcome.Done -> paired.value
            is Outcome.Failed -> return null
        }
        val regions = bands + outers.map { listOf(it) }
        val (homes, orphan) = assignHoles(regions, bands.size, outers, holes, failOnMissing = false)
        open += orphan
        return regions.mapIndexed { index, region -> (region + homes[index].orEmpty()).map(Traced::loop) } to open.map(Traced::loop)
    }

    /** [loop] as it lies in the surface's parameters ([LoopOutline]), drawn once for the loop and kept with its first edge. */
    private fun traced(loop: Loop, stands: Boolean): Traced {
        val sign = if (forward) 1 else -1
        val outline = loop.coedges.first().edge.outlineWithin(surface, forward, loop.coedges) {
            val polyline = loop.parameterPolyline(surface, forward)
            val low = Vec2(polyline.minOf { it.x }, polyline.minOf { it.y })
            val high = Vec2(polyline.maxOf { it.x }, polyline.maxOf { it.y })
            val area = (surface as? Plane)?.let { loop.areaOn(it) } ?: parameterArea(polyline)
            LoopOutline(polyline.windings(surface.periodU), area, low, high)
        }
        return Traced(loop, outline.windings * sign, outline.area * sign, outline.low, outline.high, stands)
    }

    /** The loops the uses close into, each use in exactly one, found from the uses in order. */
    private fun walk(uses: List<Coedge>): List<Loop> {
        val inUse = uses.toCollection(LinkedHashSet())
        val fans = uses.flatMap { listOf(it, it.reversed()) }
            .distinct()
            .groupBy(Coedge::startVertex)
            .mapValues { (_, leaving) -> sortedCounterclockwise(leaving) }
        val next = uses.associateWith { nextUse(it, fans.getValue(it.endVertex), inUse) }
        // Taken from in place: a face a pattern of holes splits closes thousands of loops.
        val unvisited = LinkedHashSet(uses)
        val loops = ArrayList<Loop>()
        while (unvisited.isNotEmpty()) {
            val loop = loopFrom(unvisited.first(), next, unvisited)
            for (use in loop.coedges) unvisited.remove(use)
            loops.add(loop)
        }
        return loops
    }

    /** The loop [next] closes from [start]; every use on it must be one no other loop took. */
    private fun loopFrom(start: Coedge, next: Map<Coedge, Coedge>, unvisited: Set<Coedge>): Loop {
        val coedges = ArrayList<Coedge>()
        val limit = unvisited.size
        var current = start
        var steps = 0
        while (steps < limit) {
            if (current !in unvisited) {
                fail(FailureKind.OPEN_BOUNDARY, "a split face's boundary does not close", at = listOf(current.endVertex.position))
            }
            coedges.add(current)
            current = next.getValue(current)
            steps++
            if (current == start) return Loop(coedges)
        }
        val stray = coedges.last()
        fail(FailureKind.OPEN_BOUNDARY, "a split face's boundary does not close", at = listOf(stray.endVertex.position))
    }

    /** The use leaving where [arriving] ends that keeps the region on the left: the first clockwise from coming back. */
    private fun nextUse(arriving: Coedge, fan: List<Coedge>, inUse: Set<Coedge>): Coedge {
        val back = fan.indexOf(arriving.reversed())
        val size = fan.size
        for (step in 1..size) {
            val candidate = fan[(back - step).mod(size)]
            if (candidate in inUse) return candidate
        }
        fail(FailureKind.OPEN_BOUNDARY, "no edge continues a split face's boundary", at = listOf(arriving.endVertex.position))
    }

    /**
     * Uses leaving one vertex, sorted counterclockwise about the outward normal by the direction to a point a short
     * distance along each. No other vertex lies that close, so no two uses cross within it and the order there is the
     * order at the vertex itself, tangent uses included; a fixed distance keeps vertex placement error out of the order.
     */
    private fun sortedCounterclockwise(leaving: List<Coedge>): List<Coedge> {
        // A file's vertex may stand off where its edges' curves end, as far as the file's accuracy: the points the uses are
        // told apart by lie well past that, so they are told apart where their curves part, not where their ends scatter.
        val loose = leaving.maxOf { use ->
            use.startVertex.position.distanceTo(use.edge.curve.point(if (use.forward) use.edge.start else use.edge.end))
        }
        val reach = maxOf(
            leaving.minOf { it.edge.bounds.size.length } * REACH,
            tolerance.linear * MIN_REACH_IN_TOLERANCES,
            loose * LOOSE_REACH,
        )
        return toldApart(leaving.sortedBy { use -> wrapped(chordAngle(use, reach), 0.0, TWO_PI) }, reach, loose)
    }

    /**
     * Uses [sorted] counterclockwise as seen [reach] along them, those that leave the vertex together told apart where
     * they part. Two curves that leave a vertex tangent to each other, as the curves a flank meets two cones on that
     * touch along a line, lie within the tolerance of each other a long way, their points so near at the reach that
     * the angle between them is rounding: each run of such neighbours is ordered again twice as far along, as far as the
     * shortest of them reaches, the fan read round from a pair that is told apart. They never cross, each edge split
     * where another meets it, so wherever they lie apart they lie in the order they leave in.
     */
    private fun toldApart(sorted: List<Coedge>, reach: Double, loose: Double): List<Coedge> {
        if (sorted.size < 2) return sorted
        val apart = maxOf(2 * tolerance.linear, loose)
        val gap = sorted.indices.firstOrNull { partedBy(sorted[it], sorted[(it + 1) % sorted.size], reach) > apart } ?: return sorted
        val turned = sorted.indices.map { sorted[(gap + 1 + it) % sorted.size] }
        return runs(turned, reach, apart).flatMap { run -> if (run.size == 1) run else further(run, reach, apart) }
    }

    /**
     * [uses] in order, in runs of neighbours whose points [reach] along lie within [apart] of each other, each further
     * than that from where its curve leaves. A use whose point lies nearer than that, a piece no longer than the
     * tolerance either side, says nothing of its way out beyond its angle, and keeps the place that gives it: the
     * pieces either side of where an edge crossed a wall within the tolerance, two thousandths of a millimetre long,
     * were taken as leaving together though they left opposite ways, and a wheel's wall was walked round the wrong turn.
     */
    private fun runs(uses: List<Coedge>, reach: Double, apart: Double): List<List<Coedge>> {
        val ends = uses.map { chordEnd(it, reach) }
        val leaving = uses.map { use -> use.edge.curve.point(if (use.forward) use.edge.start else use.edge.end) }
        val told = uses.indices.map { i -> ends[i].distanceTo(leaving[i]) > apart }
        val made = mutableListOf(mutableListOf(uses.first()))
        for (i in 1 until uses.size) {
            val together = told[i] && told[i - 1] && partedBy(uses[i - 1], uses[i], reach) <= apart
            if (together) made.last() += uses[i] else made += mutableListOf(uses[i])
        }
        return made
    }

    /**
     * How far apart the points [reach] along [a] and [b] lie; where one is too short to reach so far, how far its point lies
     * off the other where that is less. A cut along a hole's rim that touches it at a corner of a short piece of the rim lies
     * beside that piece all along, though the two points as far as each reaches lie far apart, one past the other. Only the
     * half of the other next to the vertex is asked: a closed edge comes back to it, and lies on its own way out from there.
     */
    private fun partedBy(a: Coedge, b: Coedge, reach: Double): Double {
        val (runA, runB) = halfRun(a) to halfRun(b)
        val (short, long) = if (runA <= runB) a to b else b to a
        val p = chordEnd(short, reach)
        val apart = p.distanceTo(chordEnd(long, reach))
        val along = minOf(runA, runB)
        // Pieces that leave at a wide angle lie apart as far along each as the shorter runs: neither is searched for the other.
        if (along >= reach || p.distanceTo(chordEnd(long, along)) > along * HALF) return apart
        val edge = long.edge
        val middle = (edge.start + edge.end) * HALF
        val beside = edge.parameterOf(p).let { if (long.forward) minOf(it, middle) else maxOf(it, middle) }
        return minOf(apart, p.distanceTo(edge.curve.point(beside)))
    }

    /** Half [use]'s run at the speed it leaves its vertex at: as far as [chordEnd] goes along it. */
    private fun halfRun(use: Coedge): Double = use.edge.let { edge ->
        edge.curve.derivative(if (use.forward) edge.start else edge.end).length * (edge.end - edge.start) * HALF
    }

    /**
     * [uses], leaving together at [reach], ordered by the side of each other they lie twice as far along and further,
     * while each of them reaches. A file's vertex may stand off its edge's curve as far as the file's accuracy, and two
     * tangent curves may lie no further apart than that: the directions from where each curve starts then tell nothing,
     * so each use is placed by which side of the other's own curve it lies on, which no vertex moves.
     */
    private fun further(uses: List<Coedge>, reach: Double, apart: Double): List<Coedge> {
        val farther = reach * 2
        if (uses.any { it.edge.bounds.size.length * HALF < farther }) return bySides(uses, reach)
        val sorted = bySides(uses, farther)
        return runs(sorted, farther, apart).flatMap { run -> if (run.size == 1) run else further(run, farther, apart) }
    }

    /** [uses] that leave together, clockwise first: one before another whose point [reach] along lies left of its curve. */
    private fun bySides(uses: List<Coedge>, reach: Double): List<Coedge> =
        uses.sortedWith { a, b -> (side(b, a, reach) - side(a, b, reach)).compareTo(0.0) }

    // Where a shifted tangent point still lies on the curve within rounding, the unshifted offset orders the parallel curves.
    private fun departure(use: Coedge, other: Coedge, reach: Double): Vec3 {
        val point = chordEnd(other, reach)
        val a = use.edge.curve
        val b = other.edge.curve
        val from = if (use.forward) use.edge.start else use.edge.end
        val to = if (other.forward) other.edge.start else other.edge.end
        val start = b.point(to)
        val shift = a.point(from) - start
        val floor = ROUNDED * (1.0 + maxOf(start.largestComponent, point.largestComponent))
        if (shift.length > tolerance.linear || shift.length <= floor) return point
        val first = a.derivative(from).let { if (use.forward) it else -it }
        val second = b.derivative(to).let { if (other.forward) it else -it }
        val tangent = (first dot second) > 0.0 && (first cross second).length <= tolerance.angular * first.length * second.length
        if (!tangent) return point
        val shifted = point + shift
        return if (shifted.distanceTo(a.point(use.edge.parameterOf(shifted))) > floor) shifted else point
    }

    /** The angle, counterclockwise from [use]'s own way along its curve, at which [other]'s point [reach] along lies off it. */
    private fun side(use: Coedge, other: Coedge, reach: Double): Double {
        val p = departure(use, other, reach)
        val at = use.edge.parameterOf(p)
        val q = use.edge.curve.point(at)
        val along = use.edge.curve.derivative(at).let { if (use.forward) it else -it }
        val ahead = q + along * (maxOf(p.distanceTo(q), tolerance.linear) / along.length)
        return wrapped(planeAngle(use.startVertex, q, p) - planeAngle(use.startVertex, q, ahead), -PI, TWO_PI)
    }

    /**
     * The angle about the outward normal at [vertex] of the direction from [from], where a use's own curve leaves it, to
     * [near], a point of the curve beside it. Taken from the curve's own end, not the vertex, the direction is the
     * curve's own however far the vertex stands off it: a cut nearly along a file's edge, the edge laid off the face by
     * the file's accuracy, otherwise leaves the vertex on the wrong side of it (a plane across a threaded hole's face).
     * On a crease of a B-spline surface there are two tangent planes and no one normal: the direction is taken between
     * the two points' parameters, which run through a crease in the same order as the surface does.
     */
    private fun planeAngle(vertex: Vertex, from: Vec3, near: Vec3): Double {
        val at = surface.parameters(vertex.position)
        val closing = closings.firstOrNull { it.point.distanceTo(vertex.position) <= tolerance.linear }
        val angle = if (closing != null) {
            // Where the surface closes to the point, a cone's apex or a sphere's pole, it has no tangent plane: the ways
            // out of it are told apart by their angle round the axis, counterclockwise about the outward side, which
            // looks down the axis from the end the point is (report 405: a drill point halved and cut through its apex).
            surface.parameters(near).x.let { if (closing.highest == true) it else -it }
        } else if (surface.splineBase?.mayTurnAt(at) == true) {
            val step = surface.parameters(near) - surface.parameters(from)
            val period = surface.periodU
            atan2(step.y, if (period == null) step.x else wrapped(step.x, -period / 2, period))
        } else {
            val (u, v) = surface.derivatives(at)
            val direction = near - from
            atan2(direction dot v, direction dot u)
        }
        return if (forward) angle else -angle
    }

    /** Where the surface closes to a point. */
    private val closings = surface.ends()

    private fun chordAngle(use: Coedge, reach: Double): Double {
        val edge = use.edge
        return planeAngle(use.startVertex, edge.curve.point(if (use.forward) edge.start else edge.end), chordEnd(use, reach))
    }

    /** The point [reach] along [use]'s curve from where it leaves its vertex, or halfway along a shorter one. */
    private fun chordEnd(use: Coedge, reach: Double): Vec3 {
        val edge = use.edge
        val from = if (use.forward) edge.start else edge.end
        val step = minOf(reach / edge.curve.derivative(from).length, (edge.end - edge.start) * HALF)
        return edge.curve.point(if (use.forward) edge.start + step else edge.end - step)
    }

    /**
     * A loop with its windings round a periodic u, its signed parameter area, the corners of its parameter box, and
     * whether it [stands] as a loop the region had.
     */
    private class Traced(val loop: Loop, val windings: Int, val area: Double, val low: Vec2, val high: Vec2, val stands: Boolean)

    /** Loops grouped into faces: each band of rings or outer loop, with the holes whose innermost region it is. */
    private fun group(traced: List<Traced>): List<List<Loop>> {
        val (rings, contractible) = traced.partition { it.windings != 0 }
        val (outers, holes) = contractible.partition { it.area > 0.0 }
        val bands = pairRings(rings)
        val regions = bands + outers.map { listOf(it) }
        val (homes, _) = assignHoles(regions, bands.size, outers, holes, failOnMissing = true)
        return regions.mapIndexed { index, region -> (region + homes[index].orEmpty()).map(Traced::loop) }
    }

    /**
     * Assigns each hole in [holes] to its smallest containing region using a [BoxTree] over the single-loop [outers]'
     * widened parameter boxes so matching scales as O((H + R) log R) rather than O(H * R).
     */
    private fun assignHoles(
        regions: List<List<Traced>>,
        bandCount: Int,
        outers: List<Traced>,
        holes: List<Traced>,
        failOnMissing: Boolean,
    ): Pair<Map<Int, MutableList<Traced>>, List<Traced>> {
        if (holes.isEmpty()) return emptyMap<Int, MutableList<Traced>>() to emptyList()
        val probes = regions.map { region -> cached { Face(surface, forward, region.map(Traced::loop), PROBE_NAME) } }
        val probeEdges = Array(regions.size) { i -> cached { probes[i].value.edges.toCollection(LinkedHashSet()) } }
        val areas = DoubleArray(regions.size) { i -> regions[i].sumOf(Traced::area) }
        val periodic = surface.periodU != null
        val outerTree = outerBoxTree(outers, periodic)
        val homes = LinkedHashMap<Int, MutableList<Traced>>()
        val orphans = ArrayList<Traced>()
        val candidates = ArrayList<Int>()
        for (hole in holes) {
            fillHoleCandidates(hole, bandCount, outers, outerTree, candidates)
            val home = pickHome(hole, candidates, probes, probeEdges, areas)
            if (home != null) {
                homes.getOrPut(home) { ArrayList() }.add(hole)
            } else if (failOnMissing) {
                fail(
                    FailureKind.OPEN_BOUNDARY,
                    "a hole of a split face lies in no region",
                    at = listOf(hole.loop.coedges.first().startVertex.position),
                )
            } else {
                orphans.add(hole)
            }
        }
        return homes to orphans
    }

    private fun outerBoxTree(outers: List<Traced>, periodic: Boolean): BoxTree? {
        if (outers.size <= 1) return null
        return BoxTree(
            outers.map { outer ->
                val margin = maxOf(outer.high.x - outer.low.x, outer.high.y - outer.low.y) * HALF + tolerance.linear
                val minX = if (periodic) 0.0 else outer.low.x - margin
                val maxX = if (periodic) 0.0 else outer.high.x + margin
                Aabb(minX, outer.low.y - margin, 0.0, maxX, outer.high.y + margin, 0.0)
            },
        )
    }

    private fun fillHoleCandidates(hole: Traced, bandCount: Int, outers: List<Traced>, outerTree: BoxTree?, candidates: MutableList<Int>) {
        candidates.clear()
        for (b in 0 until bandCount) candidates.add(b)
        if (outerTree == null) {
            for (i in outers.indices) if (mayHold(outers[i], hole)) candidates.add(bandCount + i)
            return
        }
        val query = Vec3(if (surface.periodU != null) 0.0 else hole.low.x, hole.low.y, 0.0)
        for (i in outerTree.holding(query, 0.0)) if (mayHold(outers[i], hole)) candidates.add(bandCount + i)
    }

    private fun pickHome(
        hole: Traced,
        candidates: List<Int>,
        probes: List<Lazy<Face>>,
        probeEdges: Array<out Lazy<Set<Edge>>>,
        areas: DoubleArray,
    ): Int? {
        if (candidates.size == 1 && hole.stands) return candidates[0]
        var bestIndex = -1
        var bestArea = Double.POSITIVE_INFINITY
        for (idx in candidates) {
            if (holeLiesIn(hole.loop, probes[idx].value, probeEdges[idx].value) && areas[idx] < bestArea) {
                bestArea = areas[idx]
                bestIndex = idx
            }
        }
        return bestIndex.takeIf { it >= 0 }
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
        // Each ring's height is worked from its own way round, which may differ in the last place from the other's: rings
        // of the same edges take one height, the least, so the two sort by their windings alone.
        val worked = heights()
        val sameEdges = rings.groupBy { ring -> ring.loop.coedges.map { it.edge }.toSet() }
        val groupHeight = sameEdges.mapValues { (_, group) -> group.minOf(worked) }
        val heightOf = rings.associateWith { ring -> groupHeight.getValue(ring.loop.coedges.map { it.edge }.toSet()) }
        val height = { ring: Traced -> heightOf.getValue(ring) }
        val sorted = rings.sortedWith(compareBy(height, { it.windings }))
        val closings = ringEnds.map { if (surface.splineBase != null) it.level else surface.scan(0.0).height(it.point) }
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
            val levels = ringEnds.map { it.level }
            val low = Vec2(ring.low.x, minOf(ring.low.y, levels.min()))
            val high = Vec2(ring.high.x, maxOf(ring.high.y, levels.max()))
            listOf(Traced(ring.loop, ring.windings, ring.area, low, high, ring.stands))
        }
    }

    /**
     * Where a band of the surface may end with no ring: the points it closes to, a B-spline's among them, a side of its
     * parameters whose points are all one, as the patch a file writes a dome on closes to its pole. A pocket cut in such
     * a dome left its rim "an unpaired ring" (149 of 220 pockets tried over one).
     */
    private val ringEnds: List<Closing> by lazy {
        surface.ends().ifEmpty {
            val patch = (surface as? BSplineSurface)?.takeIf { it.periodU != null } ?: return@ifEmpty emptyList()
            listOf(false to patch.spanV.start, true to patch.spanV.endInclusive).mapNotNull { (top, level) ->
                val row = patch.net.map { if (top) it.last() else it.first() }
                Closing(level, row.first(), top).takeIf { row.all { it.distanceTo(row.first()) <= tolerance.linear } }
            }
        }
    }

    /**
     * How high a ring lies where it first crosses one path across the surface. A B-spline surface has no plane to cut
     * such a path: there the path is the line of its parameters where u starts, and the height the ring's v on it.
     */
    private fun heights(): (Traced) -> Double {
        surface.splineBase?.let { spline ->
            val start = spline.spanU.start
            return { ring ->
                Face(surface, forward, listOf(ring.loop), PROBE_NAME).rim.crossings(start).minOrNull() ?: alongAClosing(ring, start) ?: 0.0
            }
        }
        val scan = surface.scan(0.0)
        return { ring -> ring.loop.coedges.flatMap { it.edge.crossings(scan) }.minOrNull() ?: 0.0 }
    }

    /**
     * The v at which [ring] crosses the line of parameters where u is [start], as it is drawn with its way along the side
     * its surface closes to a point at; null where it does not. A ring through such a point winds round the patch along
     * that side alone, where its edges cross no line of u: it was taken to lie at the bottom, beside the rim it bounds a
     * band with, and the two were left "an unpaired ring" (a pocket with a corner at the tip of a file's dome).
     */
    private fun alongAClosing(ring: Traced, start: Double): Double? {
        val period = surface.periodU ?: return null
        val turn = { u: Double -> floor((u - start) / period) }
        val across = ring.loop.parameterPolyline(surface, forward).zipWithNext().filter { (a, b) -> turn(a.x) != turn(b.x) }
        return across.minOfOrNull { (a, b) ->
            val line = start + period * maxOf(turn(a.x), turn(b.x))
            a.y + (b.y - a.y) * ((line - a.x) / (b.x - a.x))
        }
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

    /**
     * Whether [hole] lies in the face [probe], a region's, judged at the first point of its edges not on that face's
     * boundary: each edge's middle first, then points between, each step halving the last, until they lie within the
     * tolerance of each other. None of the face's own edges is asked: a hole that is the region's own outline run the
     * other way lies outside it, though a file's loose fit leaves a side's middle a micron inside the outline drawn
     * through its corners. A hole may touch the region's outline where no edge ends, as a ball's rim cut on a plane
     * touches the rim of the channel the ball lies in: its middle may be such a point.
     */
    private fun holeLiesIn(hole: Loop, probe: Face, own: Set<Edge>): Boolean {
        BooleanWork.sought()
        val edges = hole.coedges.asSequence().map(Coedge::edge).filterNot { it in own }
        return (edges.map(Edge::midpoint) + edges.flatMap(::between))
            .map { probe.locate(it, tolerance) }
            .firstOrNull { it != Containment.BOUNDARY } == Containment.INSIDE
    }

    /** Points of [edge] spread across its interior, as many halvings as span the tolerance. */
    private fun between(edge: Edge): Sequence<Vec3> {
        val span = edge.end - edge.start
        val first = edge.curve.point(edge.start)
        val halvings = generateSequence(HALF * HALF) { it * HALF }
            .takeWhile { step ->
                val at = edge.start + span * step
                at != edge.start && first.distanceTo(edge.curve.point(at)) > tolerance.linear
            }
            .count()
        return (2 until 2 + 2 * halvings).asSequence().map { n -> edge.curve.point(edge.start + span * vanDerCorput(n)) }
    }

    private fun vanDerCorput(n: Int): Double {
        var v = n
        var b = HALF
        var sum = 0.0
        while (v > 0) {
            if (v and 1 != 0) sum += b
            v = v ushr 1
            b *= HALF
        }
        return sum
    }

    private companion object {
        const val REACH = 0.01
        const val MIN_REACH_IN_TOLERANCES = 100.0

        /** How many times as far as a vertex stands off its uses' curves they are told apart at. */
        const val LOOSE_REACH = 8.0
        const val HALF = 0.5

        /** What rounding moves a point by, against how far out it lies. */
        const val ROUNDED = 1e-12
        val PROBE_NAME = FaceName("probe")
    }
}

// Different subdivisions of two arcs can reverse a crescent. Add each arc's signed segment to the chord polygon.
private fun Loop.areaOn(plane: Plane): Double? {
    val origin = coedges.first().startVertex.position
    val normal = plane.frame.z
    return coedges.sumOf { use ->
        val chord = ((use.startVertex.position - origin) cross (use.endVertex.position - origin)) dot normal
        val span = use.endParameter - use.startParameter
        val scale = when (val curve = use.edge.curve) {
            is Line -> 0.0
            is Circle -> (curve.frame.z dot normal) * curve.radius * curve.radius
            is Ellipse -> (curve.frame.z dot normal) * curve.major * curve.minor
            else -> return null
        }
        chord + scale * (span - sin(span))
    } / 2
}

/** `-∮ v du`, the region's area in parameter space for contractible loops and a pair of rings alike. */
private fun parameterArea(polyline: List<Vec2>): Double {
    var sum = 0.0
    for (i in 0 until polyline.size - 1) {
        val a = polyline[i]
        val b = polyline[i + 1]
        sum += (a.y + b.y) * (b.x - a.x) / 2
    }
    return -sum
}

/** Interior edges with a free end separate nothing: peel vertices of degree one in linear time. */
private fun withoutDanglingEdges(boundary: List<Coedge>, cuts: List<Edge>): List<Edge> {
    if (cuts.isEmpty()) return cuts
    val degree = LinkedHashMap<Vertex, Int>(boundary.size + cuts.size)
    for (use in boundary) {
        val edge = use.edge
        degree[edge.startVertex] = (degree[edge.startVertex] ?: 0) + 1
        degree[edge.endVertex] = (degree[edge.endVertex] ?: 0) + 1
    }
    val incident = LinkedHashMap<Vertex, MutableList<Int>>(cuts.size * 2)
    for (i in cuts.indices) {
        val edge = cuts[i]
        degree[edge.startVertex] = (degree[edge.startVertex] ?: 0) + 1
        degree[edge.endVertex] = (degree[edge.endVertex] ?: 0) + 1
        incident.getOrPut(edge.startVertex) { ArrayList(2) }.add(i)
        incident.getOrPut(edge.endVertex) { ArrayList(2) }.add(i)
    }
    val dropped = BooleanArray(cuts.size)
    val queue = ArrayDeque<Int>()
    for (i in cuts.indices) {
        val edge = cuts[i]
        if (degree.getValue(edge.startVertex) <= 1 || degree.getValue(edge.endVertex) <= 1) {
            dropped[i] = true
            queue.addLast(i)
        }
    }
    if (queue.isEmpty()) return cuts
    while (queue.isNotEmpty()) {
        val edge = cuts[queue.removeFirst()]
        peelEnd(edge.startVertex, degree, incident, dropped, queue)
        peelEnd(edge.endVertex, degree, incident, dropped, queue)
    }
    return cuts.indices.mapNotNull { i -> if (dropped[i]) null else cuts[i] }
}

private fun peelEnd(
    vertex: Vertex,
    degree: MutableMap<Vertex, Int>,
    incident: Map<Vertex, List<Int>>,
    dropped: BooleanArray,
    queue: ArrayDeque<Int>,
) {
    val left = (degree[vertex] ?: 0) - 1
    degree[vertex] = left
    if (left == 1) {
        for (k in incident[vertex].orEmpty()) {
            if (!dropped[k]) {
                dropped[k] = true
                queue.addLast(k)
            }
        }
    }
}
