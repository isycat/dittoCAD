package dittocad.kernel.boolean

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.joinedEnds
import dittocad.kernel.geometry.runsOn
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.chained
import dittocad.kernel.topology.closesWhole
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.goesRoundTheTube
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.parameterPolyline
import dittocad.kernel.topology.poledClear
import dittocad.kernel.topology.withFaces
import kotlin.math.abs

/**
 * Removes boundary that separates nothing: an edge between two faces on one surface facing one way merges the faces,
 * and a vertex where two edges of one curve meet joins the edges. Merged faces keep every name they answered to.
 *
 * Two faces both [untouched], carried over uncut from an operand, stay apart where they meet: a file may write a
 * hole's wall in two halves, each under its own name, and a Boolean that does not cut them leaves them so. Faces that
 * answer to different names of [anchors], names the caller asks to keep, stay apart, and so does all that joins each: a file may write a hole's wall in two halves, each under its own name,
 * and a Boolean keeps them so, though a face carried on through them runs along both (report 410). Pieces of one face
 * still join again, and a face that answers to none of them joins the face it lies on.
 *
 * Faces lie on one surface where their edges measure so. [bySurface], those whose surface is the very same do too,
 * run on past its borders or not, however loosely a file drew their edges on it: for a face carried on along a wall, given that wall's surface.
 * [runningOn] joins two B-splines too, one running on smoothly from where the other ends, as a file draws a border it
 * parted at a seam between two halves.
 */
internal class Simplifier(
    private val tolerance: Tolerance,
    private val anchors: Set<FaceName> = emptySet(),
    private val untouched: Set<Face> = emptySet(),
    private val across: (Face, Face) -> Boolean = { _, _ -> true },
    private val bySurface: Boolean = false,
    private val runningOn: Boolean = false,
) {
    fun run(faces: List<Face>): List<Face> = joinEdges(mergeFaces(faces))

    fun run(faces: List<Face>, changes: BoundaryChanges): List<Face> = joinEdges(mergeFaces(faces, changes), { true }, changes)

    fun mergeFaces(faces: List<Face>): List<Face> = mergeFaces(faces, null)

    /**
     * [mergeFaces], each face or faces made told with the place among [faces] of the first face they were made of: the
     * place they take in the faces' order, so faces merged apart from others that stay as they are are put back among them.
     */
    fun mergeFacesPlaced(faces: List<Face>): List<Pair<Int, List<Face>>> = mergedByPlace(faces, null)

    private fun mergeFaces(faces: List<Face>, changes: BoundaryChanges?): List<Face> = mergedByPlace(faces, changes).flatMap { it.second }

    private fun mergedByPlace(faces: List<Face>, changes: BoundaryChanges?): List<Pair<Int, List<Face>>> {
        fun kept(face: Face) = changes?.kept(face) ?: (face in untouched)
        val groups = UnionFind(faces.size)
        val index = faces.withIndex().associate { (i, face) -> face to i }
        // The anchors each group answers to: two groups that answer to different ones stay apart.
        val from = faces.map { face -> face.origins.filterTo(LinkedHashSet()) { it in anchors } }.toMutableList()
        usesOf(faces).filterValues { it.size == 2 }.forEach { (edge, users) ->
            val (a, b) = users.map { it.first }
            val (first, second) = groups.find(index.getValue(a)) to groups.find(index.getValue(b))
            val joins = first != second && !(kept(a) && kept(b)) && !apart(from[first], from[second]) && across(a, b)
            if (joins && sameSide(a, b, edge)) {
                groups.union(first, second)
                from[groups.find(first)] = (from[first] + from[second]).toCollection(LinkedHashSet())
            }
        }
        return faces.indices.groupBy(groups::find).values.map { members ->
            members.first() to merged(members.map(faces::get)).also { made -> changes?.record(made) }
        }
    }

    /** Whether two groups answer to anchors and to none in common. */
    private fun apart(one: Set<FaceName>, other: Set<FaceName>): Boolean =
        one.isNotEmpty() && other.isNotEmpty() && one.none { it in other }

    private fun onOneSurface(a: Face, b: Face): Boolean = (bySurface && oneSurface(a.surface, b.surface)) || coincident(a, b, tolerance)

    private fun sameSide(a: Face, b: Face, edge: Edge): Boolean =
        onOneSurface(a, b) && (a.normalAtMiddleOf(edge) dot b.normalAtMiddleOf(edge)) > 0.0

    private fun merged(group: List<Face>): List<Face> {
        val first = group.minBy { it.name }
        val (surface, regions) = traced(group, first) ?: return group
        val origins = group.flatMap(Face::origins).toSet()
        return regions.mapIndexed { i, loops ->
            val name = if (regions.size == 1) first.name else FaceName("${first.name}#$i")
            Face(surface, first.forward, loops, name, origins + name)
        }
    }

    /** The one face [group] is together, under [name] and answering to [origins] too; null where it is not one face. */
    fun mergedAs(group: List<Face>, name: FaceName, origins: Set<FaceName>): Face? {
        val first = group.minBy { it.name }
        val traced = traced(group, first)
        val lone = group.singleOrNull()?.takeIf { traced == null }
        return when {
            lone != null && lone.name == name && lone.origins == origins -> lone
            lone != null -> Face(lone.surface, lone.forward, lone.loops, name, origins)
            else -> traced?.let { (surface, regions) -> regions.singleOrNull()?.let { Face(surface, first.forward, it, name, origins) } }
        }
    }

    /** The surface the faces of [group] lie on together, as [first] of them does, with the loops of each face they make; null where they stay as they are. */
    private fun traced(group: List<Face>, first: Face): Pair<Surface, List<List<Loop>>>? {
        val uses = group.flatMap { face -> face.loops.flatMap(Loop::coedges) }
        val count = uses.groupingBy(Coedge::edge).eachCount()
        if (group.size == 1 && count.values.all { it == 1 }) return null
        val boundary = uses.filter { count.getValue(it.edge) == 1 }
        // Faces that bound one another on every side are the whole of their surface, where it closes every way round.
        return when {
            boundary.isEmpty() && closesWhole(first.surface) -> first.surface to listOf(emptyList())
            else -> surfaceFor(group, first.surface, boundary)?.let { surface ->
                surface to RegionTracer(surface, first.forward, tolerance).trace(boundary, emptyList(), group.flatMap(Face::loops))
            } ?: roundTheTube(first, boundary)
        }
    }

    /**
     * The surface a face merged from [group] lies on: [own], or for a torus the same torus wrapping its tube in the
     * widest room the faces leave round it, since a face does not cross where its torus wraps. Null where the faces
     * together go all the way round the tube: the face they make is worked out of its tiles ([Face.tiled]). For a sphere, the sphere as
     * one of the faces turns it, with both its poles off every face; where each face's sphere has a pole on another of
     * them, as the pieces a Boolean cuts a ball in do, the sphere framed with its poles clear of the faces' [boundary]
     * ([poledClear]): the face they make holds a pole, as a dome does.
     */
    private fun surfaceFor(group: List<Face>, own: Surface, boundary: List<Coedge>): Surface? = when {
        group.size == 1 -> own
        own is Torus -> tubeFor(group, own)
        own is Sphere -> group.sortedBy { it.name }.map { it.surface }.filterIsInstance<Sphere>().firstOrNull { sphere ->
            listOf(sphere.frame.z, -sphere.frame.z).map { sphere.frame.origin + it * sphere.radius }
                .all { pole -> group.all { it.locate(pole, tolerance) == Containment.OUTSIDE } }
        } ?: poledClear(own, chained(boundary), kept = false)
        own is BSplineSurface -> widestFor(group, own, boundary)
        else -> own
    }

    /**
     * The surface a face merged from [group] lies on where [own] is a B-spline as a file drew it: that surface run on past
     * its borders, as another of the faces lies on it, where the [boundary] goes on past them with it; else [own].
     */
    private fun widestFor(group: List<Face>, own: BSplineSurface, boundary: List<Coedge>): Surface {
        val runOn = group.map { it.surface }.filterIsInstance<BSplineSurface>().firstOrNull { it != own && it.runsOn(own) } ?: return own
        val leaves = boundary.map { it.edge }.distinct().any { edge ->
            listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).any {
                abs(own.signedDistance(it)) > abs(runOn.signedDistance(it)) + Tolerance.DEFAULT.linear
            }
        }
        return if (leaves) runOn else own
    }

    /**
     * Faces of a torus that together go round its tube lie in no one span of its parameters: they make one face as their
     * [boundary] bounds it, worked out of its tiles ([goesRoundTheTube]). Where the boundary meets itself at a corner,
     * which way on it runs there is not told, and they stay as they are.
     */
    private fun roundTheTube(first: Face, boundary: List<Coedge>): Pair<Surface, List<List<Loop>>>? {
        val torus = first.surface as? Torus ?: return null
        if (boundary.groupingBy(Coedge::startVertex).eachCount().values.any { it > 1 }) return null
        val loops = chained(boundary)
        return (torus to listOf(loops)).takeIf { goesRoundTheTube(Face(torus, first.forward, loops, first.name)) }
    }

    private fun tubeFor(group: List<Face>, own: Torus): Surface? {
        val spans = group.map { face ->
            val round = face.loops.flatMap { it.parameterPolyline(face.surface, face.forward) }.map { it.y }
            round.min() to round.max()
        }
        // The room past each face's far side, up to the nearest face's near side; none where another face covers it.
        val rooms = spans.map { (_, far) ->
            val covered = spans.any { (from, to) -> wrapped(far - from, 0.0, TWO_PI) < to - from }
            far to if (covered) 0.0 else spans.minOf { (from, _) -> wrapped(from - far, 0.0, TWO_PI) }
        }
        val (far, room) = rooms.maxBy { it.second }
        return if (room <= tolerance.angular) null else own.copy(seam = wrapped(far + room / 2, -TWO_PI, TWO_PI))
    }

    /**
     * Joins edges until no vertex joins two of one curve. Each pass finds every such vertex at once and joins those whose
     * edges no join of the same pass has replaced; the rest wait for the next pass, which sees the edges as they are now.
     * A chamfer's Boolean that leaves a few hundred such vertices joins them in a few passes, not one pass each (report
     * 404). Each join takes one use of an edge away, so it stops within as many. Only vertices [at] allows are joined.
     */
    internal fun joinEdges(faces: List<Face>, at: (Vertex) -> Boolean = { true }): List<Face> = joinEdges(faces, at, null)

    /**
     * [joinEdges] of [faces], some of a solid's, at the vertices [touched] and at the ends of the edges joined on the
     * way: the faces hold every face at each vertex touched, so what meets there is all told, and an edge joined lies
     * between two of them, so what meets at its ends is told where they are the two faces of the edge beside it. No
     * other vertex is asked: the faces not given may meet at it.
     */
    internal fun joinEdgesFrom(faces: List<Face>, touched: Set<Vertex>): List<Face> {
        val reached = LinkedHashSet(touched)
        return joinEdges(faces, reached::contains, null) { made -> made.forEach { reached += listOf(it.startVertex, it.endVertex) } }
    }

    internal fun joinEdgesAt(faces: List<Face>, at: (Vertex) -> Boolean, made: (Collection<Edge>) -> Unit): List<Face> =
        joinEdges(faces, at, null, made)

    /** Whether no vertex of [faces], a whole solid's, joins two edges of one curve: [joinEdges] leaves them as they are. */
    internal fun joinsNone(faces: List<Face>): Boolean = joinPass(faces, { true }, null).second == 0

    private fun joinEdges(
        faces: List<Face>,
        at: (Vertex) -> Boolean,
        changes: BoundaryChanges?,
        made: (Collection<Edge>) -> Unit = {},
    ): List<Face> {
        val uses = faces.sumOf { face -> face.loops.sumOf { it.coedges.size } }
        var current = faces
        repeat(uses + 1) {
            SimplifierWork.count()
            val (next, joined) = joinPass(current, at, changes, made)
            if (joined == 0) return next
            current = next
        }
        fail(FailureKind.LIMIT_EXCEEDED, "merging edges did not finish within the faces' $uses edge uses")
    }

    private class EdgePair(val first: Edge) {
        var second: Edge? = null
        var more = false

        val hasPair: Boolean get() = second != null && !more

        fun record(edge: Edge) {
            if (more || edge === first || edge === second) return
            if (second == null) second = edge else more = true
        }
    }

    private class CandidateContext(candidates: List<Pair<Vertex, EdgePair>>) {
        private val vertices = LinkedHashSet<Vertex>(candidates.size)
        private val edges = LinkedHashSet<Edge>(candidates.size * 2)
        val uses = LinkedHashMap<Edge, MutableList<Pair<Face, Coedge>>>(candidates.size * 2)
        val arriving = LinkedHashMap<Vertex, Pair<Coedge, Coedge>>(candidates.size)

        init {
            for ((vertex, pair) in candidates) {
                vertices += vertex
                edges += pair.first
                pair.second?.let { edges += it }
            }
        }

        fun collect(faces: List<Face>): CandidateContext {
            for (face in faces) {
                for (loop in face.loops) collectLoop(face, loop.coedges)
            }
            return this
        }

        private fun collectLoop(face: Face, coedges: List<Coedge>) {
            for (index in coedges.indices) {
                val coedge = coedges[index]
                if (coedge.edge in edges) uses.getOrPut(coedge.edge) { ArrayList(2) } += face to coedge
                if (coedge.endVertex in vertices && coedge.endVertex !in arriving) {
                    arriving[coedge.endVertex] = coedge to coedges[(index + 1) % coedges.size]
                }
            }
        }
    }

    private fun candidateEdgePairs(faces: List<Face>, at: (Vertex) -> Boolean): List<Pair<Vertex, EdgePair>> {
        val incident = LinkedHashMap<Vertex, EdgePair>()
        fun record(vertex: Vertex, edge: Edge) {
            val slot = incident[vertex]
            if (slot != null) {
                slot.record(edge)
            } else if (at(vertex)) {
                incident[vertex] = EdgePair(edge)
            }
        }
        for (face in faces) {
            for (loop in face.loops) {
                for (coedge in loop.coedges) {
                    record(coedge.edge.startVertex, coedge.edge)
                    record(coedge.edge.endVertex, coedge.edge)
                }
            }
        }
        return incident.entries.mapNotNull { (vertex, pair) -> (vertex to pair).takeIf { pair.hasPair } }
    }

    /**
     * One pass of [joinEdges]: the faces with every vertex joined whose edges no join of this pass has replaced, and how
     * many. The joins are found first and each face is rebuilt once with all of its own: rebuilt a join at a time, the
     * faces along a long edge in many pieces were looked over once for each piece, each pass.
     */
    private fun joinPass(
        faces: List<Face>,
        at: (Vertex) -> Boolean,
        changes: BoundaryChanges?,
        made: (Collection<Edge>) -> Unit = {},
    ): Pair<List<Face>, Int> {
        val candidates = candidateEdgePairs(faces, at)
        if (candidates.isEmpty()) return faces to 0
        val context = CandidateContext(candidates).collect(faces)
        val replaced = LinkedHashSet<Edge>()
        val joins = LinkedHashMap<Vertex, Edge>()
        candidates.forEach { (vertex, pair) ->
            val other = pair.second
            if (other != null && pair.first !in replaced && other !in replaced) {
                val edges = linkedSetOf(pair.first, other)
                val (first, second) = context.arriving.getValue(vertex)
                val joined = if (joinable(edges, context.uses, vertex)) {
                    joinedEdge(first, second)
                } else {
                    acrossSeam(edges, context.uses, vertex)
                }
                joined?.let {
                    joins[vertex] = it
                    replaced += edges
                }
            }
        }
        if (joins.isEmpty()) return faces to 0
        changes?.joined(replaced, joins.values)
        made(joins.values)
        val rebuilt = faces.map { face ->
            val loops = face.loops.map { rejoined(it, joins) }
            if (loops.indices.all { loops[it] === face.loops[it] }) {
                face
            } else {
                Face(face.surface, face.forward, loops, face.name, face.origins)
            }
        }
        return rebuilt to joins.size
    }

    // A cut may leave a piece of the old rim up to its seam when the two surfaces meet short of it.
    private fun acrossSeam(edges: Set<Edge>, uses: Map<Edge, List<Pair<Face, Coedge>>>, vertex: Vertex): Edge? {
        val arc = edges.firstOrNull { it.curve is Circle } ?: return null
        val curve = edges.first { it !== arc }.curve as? IntersectionCurve ?: return null
        val traced = edges.first { it !== arc }
        val open = !arc.isClosed && !traced.isClosed && arc.end - arc.start < TWO_PI / 2
        val faces = uses.getValue(traced).map { it.first }.toSet()
        val alike = faces.size == 2 && uses.getValue(arc).map { it.first }.toSet() == faces &&
            faces.map { it.surface }.toSet() == setOf(curve.first, curve.second)
        if (!open || !alike) return null
        val point = arc.curve.point(if (vertex === arc.startVertex) arc.start else arc.end)
        val off = faces.maxOf { abs(it.surface.signedDistance(point)) }
        val end = if (vertex === arc.startVertex) arc.endVertex else arc.startVertex
        return if (off > Tolerance.DEFAULT.linear && off <= tolerance.linear) continued(traced, curve, vertex, end) else null
    }

    private fun continued(edge: Edge, curve: IntersectionCurve, seam: Vertex, end: Vertex): Edge? {
        val from = edge.startVertex === seam
        val stop = if (from) edge.start else edge.end
        val t = curve.parameter(end.position)
        val beyond = if (from) t < stop else t > stop
        val held = t in curve.knots.first()..curve.knots.last() && curve.point(stop).distanceTo(seam.position) <= tolerance.linear &&
            curve.point(t).distanceTo(end.position) <= Tolerance.DEFAULT.linear
        if (!beyond || !held) return null
        val chord = end.position - seam.position
        // A minor circular arc is at most a semicircle on the same chord. Keep only a local continuation.
        val semicircle = (TWO_PI / 2) * (chord.length / 2)
        if (abs(t - stop) > semicircle || curve.derivative(stop) * (t - stop) dot chord <= 0.0) return null
        return if (from) {
            Edge(curve, t, edge.end, end, edge.endVertex)
        } else {
            Edge(curve, edge.start, t, edge.startVertex, end)
        }
    }

    private fun joinable(edges: Set<Edge>, uses: Map<Edge, List<Pair<Face, Coedge>>>, vertex: Vertex): Boolean {
        if (edges.size != 2) return false
        val (a, b) = edges.toList()
        if (runsOn(a, b) != null && uses.getValue(a).map { it.first }.toSet() == uses.getValue(b).map { it.first }.toSet()) return true
        if (endsAt(a.curve, vertex)) return false
        val faces = uses.getValue(a).map { it.first }.toSet()
        return !a.isClosed &&
            !b.isClosed &&
            faces == uses.getValue(b).map { it.first }.toSet() &&
            (a.curve.coincidesWith(b.curve, tolerance) || onePlanesLine(a, b, faces)) &&
            closesRound(a, b, vertex)
    }

    /**
     * Whether [a] and [b], lines between the same two flat [faces] that cross, lie on the one line those planes meet in:
     * two planes meet along no other, so a vertex between such edges with no third face is no corner, however loosely a
     * file drew each edge's line (a wall's foot 0.3 microns off the wall, report 632, split in two where nothing meets it).
     */
    private fun onePlanesLine(a: Edge, b: Edge, faces: Set<Face>): Boolean {
        if (a.curve !is Line || b.curve !is Line || faces.size != 2) return false
        val planes = faces.map { it.surface as? Plane ?: return false }
        return (planes[0].frame.z cross planes[1].frame.z).length > tolerance.angular
    }

    /**
     * Whether [a] and [b], meeting at [vertex], join into one edge where they close their curve between them: only where
     * the curve repeats, as a circle does. A B-spline that ends where it starts stays in its two edges, each up to one
     * of its ends: an edge has no span across the point where the curve's parameters start over.
     */
    private fun closesRound(a: Edge, b: Edge, vertex: Vertex): Boolean {
        val other = if (a.startVertex === vertex) a.endVertex else a.startVertex
        return a.curve.period != null || (other !== b.startVertex && other !== b.endVertex)
    }

    /**
     * Whether [curve] ends at [vertex]. A B-spline curve has no period: where its two ends meet, as an outline's do, its
     * parameters start over, and no one edge runs through.
     */
    private fun endsAt(curve: Curve, vertex: Vertex): Boolean =
        curve is BSplineCurve && listOf(curve.from, curve.to).any { curve.point(it).distanceTo(vertex.position) <= tolerance.linear }

    /**
     * [loop] with each two uses meeting at a vertex of [joins] replaced by one use of its joined edge, the first such
     * use first. The two uses of one join are the two edges no other join of the pass shares.
     */
    private fun rejoined(loop: Loop, joins: Map<Vertex, Edge>): Loop {
        val coedges = loop.coedges
        SimplifierWork.looked(coedges.size)
        if (coedges.none { it.endVertex in joins }) return loop
        val size = coedges.size
        // Only the first use in the loop to end at a vertex goes through it, as one join at a time found it.
        val starts = LinkedHashMap<Vertex, Int>()
        coedges.forEachIndexed { index, coedge -> if (coedge.endVertex in joins) starts.getOrPut(coedge.endVertex) { index } }
        if (starts.isEmpty()) return loop
        val pairs = starts.values.toCollection(LinkedHashSet())
        val begin = pairs.min()
        val kept = ArrayList<Coedge>(size)
        var step = 0
        while (step < size) {
            val index = (begin + step) % size
            if (index in pairs) {
                kept += joinedUse(coedges[index], joins.getValue(coedges[index].endVertex))
                step += 2
            } else {
                kept += coedges[index]
                step++
            }
        }
        return Loop(kept)
    }

    /** A use of [edge], joined through where [first] ends, that runs the way [first] does. */
    private fun joinedUse(first: Coedge, edge: Edge): Coedge {
        // A short split can double back. Only a ring needs its tangent to tell the two directions apart.
        if (!edge.isClosed) return Coedge(edge, first.startVertex === edge.startVertex)
        // Read at the middle of the first use: its start may be a point the curve passes twice, where a branch two
        // surfaces touch along crosses itself, and the joined edge's direction there is either passage's.
        val middle = (first.edge.start + first.edge.end) / 2
        val along = first.edge.curve.derivative(middle) * (if (first.forward) 1.0 else -1.0)
        return Coedge(edge, along dot edge.curve.derivative(edge.parameterOf(first.edge.curve.point(middle))) > 0.0)
    }

    /**
     * One edge running from where [first] starts to where [second] ends, along [first]'s curve; none where that curve
     * does not run so: a curve that coincides with [second]'s but ends short of it, as one B-spline beside a longer one
     * does, reads both far ends at its own end, and an edge between them would run backwards (the RC buggy's damper and
     * its spring seat, intersected, so stopped the collision search of the whole assembly).
     */
    private fun joinedEdge(first: Coedge, second: Coedge): Edge? {
        val start = first.startVertex
        val end = second.endVertex
        val curve = first.edge.curve
        if (curve is Line) return joinedLine(start, end)
        runsOn(first.edge, second.edge)?.let { return it }
        // Where the two meet and where [first] starts are on its own edge.
        val a = if (first.forward) first.edge.start else first.edge.end
        val m = if (first.forward) first.edge.end else first.edge.start
        val b = farEnd(first, second, m)
        val closed = start === end
        val period = curve.period
        val turn = { angle: Double -> period?.let { positiveTurn(angle, it) } ?: angle }
        val (from, span) = if (first.forward) {
            a to if (closed) checkNotNull(period) else turn(m - a) + turn(b - m)
        } else {
            b to if (closed) checkNotNull(period) else turn(m - b) + turn(a - m)
        }
        val (fromVertex, toVertex) = if (first.forward) start to (if (closed) start else end) else (if (closed) start else end) to start
        return if (span > 0.0) Edge(curve, from, from + span, fromVertex, toVertex) else null
    }

    /** One edge along [a] and [b], B-splines one of which runs on smoothly from where the other ends; null where they don't, or none are asked. */
    private fun runsOn(a: Edge, b: Edge): Edge? {
        val (before, after) = if (a.endVertex === b.startVertex) a to b else b to a
        val (one, other) = wholeSpline(before) to wholeSpline(after)
        if (!runningOn || one == null || other == null) return null
        val meet = before.endVertex === after.startVertex && before.startVertex !== after.endVertex
        if (!meet || !goesOn(one, other)) return null
        return joinedEnds(one, other, null)?.let { Edge(it, it.from, it.to, before.startVertex, after.endVertex) }
    }

    /** The B-spline [edge] runs along from end to end; null where it runs along none, or a part of one. */
    private fun wholeSpline(edge: Edge): BSplineCurve? =
        (edge.curve as? BSplineCurve)?.takeIf { !edge.isClosed && edge.start == it.from && edge.end == it.to }

    /** Whether [next] sets out the way [curve] ends. */
    private fun goesOn(curve: BSplineCurve, next: BSplineCurve): Boolean {
        val (out, on) = curve.derivative(curve.to).normalized() to next.derivative(next.from).normalized()
        return out dot on > 0.0 && (out cross on).length <= tolerance.angular
    }

    private fun joinedLine(start: Vertex, end: Vertex): Edge? {
        val span = end.position - start.position
        return if (start === end || span.length <= tolerance.linear) {
            null
        } else {
            Edge(Line(start.position, span.normalized()), 0.0, span.length, start, end)
        }
    }

    /**
     * Where on [first]'s curve [second] ends: as the curve reads that place, or at [second]'s own end where that reads
     * behind where the two meet, [meet]: a curve that comes back to where it left, as a branch between two places two
     * surfaces touch, reads both its ends as one.
     */
    private fun farEnd(first: Coedge, second: Coedge, meet: Double): Double {
        val curve = first.edge.curve
        val end = second.endVertex.position
        val own = if (second.forward) second.edge.end else second.edge.start
        val t = curve.parameter(end)
        val behind = if (first.forward) t <= meet else t >= meet
        return if (curve.period == null && behind && curve.point(own).distanceTo(end) <= tolerance.linear) own else t
    }

    private fun positiveTurn(angle: Double, period: Double): Double {
        val turn = wrapped(angle, 0.0, period)
        return if (turn == 0.0) period else turn
    }
}

/**
 * This solid with each vertex where two edges of one curve meet, and no other edge, between the same faces, taken out
 * and the two edges joined into one: a file that writes a hole's rim as two arcs of one circle is read as the circle
 * (report 500). The faces stay as they are, under their names; a solid with no such vertex is this very solid.
 */
fun Body.withSplitEdgesJoined(tolerance: Tolerance): Body =
    Simplifier(tolerance).joinEdges(faces).let { joined -> if (joined === faces) this else Body(joined) }

/** [withSplitEdgesJoined] at the corners of the faces that differ from [before]'s and of [also]: two edges elsewhere meet as they did there. */
internal fun Body.withSplitEdgesJoined(tolerance: Tolerance, before: Body, also: Collection<Face> = emptyList()): Body {
    val corners = (facesSince(before) + before.facesSince(this) + also).flatMap { it.edges }
        .flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
    corners.retainAll(facesAt::containsKey)
    val beside = corners.flatMap(facesAt::getValue).distinct().sortedWith(inBodyOrder)
    val joined = beside.zip(Simplifier(tolerance).joinEdgesFrom(beside, corners)).filterNot { (was, now) -> was === now }
    return withFaces(joined.associate { (was, now) -> was to listOf(now) })
}

/**
 * This solid with each face a file wrote in pieces round a closed surface, as a cylinder's wall in two halves, one face
 * again, answering to every piece's name, and the arcs its rims were written in joined into whole circles: the seams
 * between the pieces separate nothing, and no one picks, sees or follows them. B-spline pieces of one wall that closes
 * on itself are laid on the one surface they make together first ([splineWalls]), and join so too. A solid whose pieces
 * bound no whole face together is this very solid: a file that draws them badly still opens.
 */
fun Body.withSeamsMerged(tolerance: Tolerance): Body {
    val laid = splineWalls(faces, tolerance)
    val closed = { face: Face -> face.surface.let { it is Cylinder || it is Cone || it is Sphere || it is Torus || it in laid.walls } }
    val merged = outcomeOf { Simplifier(tolerance, across = { a, b -> closed(a) && closed(b) }).run(laid.faces) }.orNull()
    return if (merged == null || merged.size == faces.size) this else Body(merged)
}

/**
 * This solid with each of [touched], faces round a closed surface, one face with those beside it on the very same surface:
 * a file may write a wall in halves whose rims it drew too loosely to join them on opening ([withSeamsMerged]). Every
 * other face stays as it is; a solid with no such halves is this very solid.
 */
internal fun Body.withHalvesJoined(touched: Collection<Face>, tolerance: Tolerance): Body {
    val seeds = touched.filter { it.surface is Cylinder || it.surface is Cone || it.surface is Sphere || it.surface is Torus }
    val walls = seeds.map { it.surface }
    val whole = { face: Face -> walls.any { oneSurface(it, face.surface) } }
    val candidates = if (seeds.isEmpty()) emptyList() else collectWholeComponents(this, seeds, whole)
    if (candidates.isEmpty()) return this
    val simplifier = Simplifier(tolerance, across = { a, b -> whole(a) && whole(b) }, bySurface = true, runningOn = true)
    val placed = simplifier.mergeFacesPlaced(candidates)
    if (placed.sumOf { it.second.size } >= candidates.size) return this
    val replaced = LinkedHashMap<Face, List<Face>>(candidates.size)
    candidates.forEach { replaced[it] = emptyList() }
    for ((place, made) in placed) {
        val first = candidates[place]
        if (made.size == 1 && made[0] === first) replaced.remove(first) else replaced[first] = made
    }
    val mergedBody = carriedBody(this, replaced, emptyList())
    val corners = (placed.flatMap { it.second } + seeds.filter { it !in replaced }).flatMap(Face::edges)
        .flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
    return joinLocalSplitEdges(mergedBody, corners, simplifier)
}

private fun collectWholeComponents(body: Body, seeds: List<Face>, whole: (Face) -> Boolean): List<Face> {
    val seen = LinkedHashSet<Face>()
    val merged = ArrayList<Face>()
    for (seed in seeds) {
        if (!seen.add(seed)) continue
        val comp = expandWholeComponent(body, seed, whole, seen)
        if (comp.size > 1) merged.addAll(comp)
    }
    return if (merged.isEmpty()) emptyList() else merged.sortedWith(body.inBodyOrder)
}

private fun expandWholeComponent(body: Body, seed: Face, whole: (Face) -> Boolean, seen: MutableSet<Face>): List<Face> {
    val comp = ArrayList<Face>().apply { add(seed) }
    var at = 0
    while (at < comp.size) {
        val next = comp[at++].edges.asSequence().flatMap { body.facesOn(it).asSequence() }
        for (other in next) if (whole(other) && seen.add(other)) comp += other
    }
    return comp
}

private fun joinLocalSplitEdges(start: Body, corners: Set<Vertex>, simplifier: Simplifier): Body {
    var current = start
    var frontier = corners.filterTo(LinkedHashSet()) { it in current.facesAt }
    while (frontier.isNotEmpty()) {
        val beside = frontier.flatMap { current.facesAt[it].orEmpty() }.distinct().sortedWith(current.inBodyOrder)
        val next = LinkedHashSet<Vertex>()
        val joined = simplifier.joinEdgesAt(beside, frontier::contains) { made ->
            made.forEach {
                next += it.startVertex
                next += it.endVertex
            }
        }
        val changed = beside.zip(joined).filterNot { (was, now) -> was === now }
        if (changed.isEmpty()) break
        current = current.withFaces(changed.associate { (was, now) -> was to listOf(now) })
        frontier = next.filterTo(LinkedHashSet()) { it in current.facesAt }
    }
    return current
}

internal fun usesOf(faces: List<Face>): Map<Edge, List<Pair<Face, Coedge>>> =
    faces.flatMap { face -> face.loops.flatMap { loop -> loop.coedges.map { face to it } } }.groupBy { it.second.edge }

internal class BoundaryChanges(private val before: Body) {
    private val fresh = linkedSetOf<Edge>()
    val edges: Set<Edge> get() = fresh

    fun kept(face: Face) = before.holds(face)

    fun record(faces: List<Face>) {
        faces.forEach { face ->
            if (!kept(face)) face.edges.filterNotTo(fresh) { before.holds(it) }
        }
    }

    fun joined(replaced: Set<Edge>, made: Collection<Edge>) {
        fresh.removeAll(replaced)
        fresh.addAll(made)
    }
}

internal class UnionFind(size: Int) {
    private val parent = IntArray(size) { it }

    fun find(i: Int): Int {
        var root = i
        while (parent[root] != root) root = parent[root]
        var node = i
        while (parent[node] != root) {
            val next = parent[node]
            parent[node] = root
            node = next
        }
        return root
    }

    fun union(a: Int, b: Int) {
        parent[find(a)] = find(b)
    }
}

/** The passes [Simplifier] makes over a Boolean's faces joining edges of one curve: work, counted and never timed. */
internal object SimplifierWork {
    @kotlin.concurrent.Volatile
    var passes = 0L
        private set

    /** The edge uses the passes looked over, rebuilding the faces with their joins. */
    @kotlin.concurrent.Volatile
    var uses = 0L
        private set

    fun count() {
        passes++
    }

    fun looked(count: Int) {
        uses += count
    }
}
