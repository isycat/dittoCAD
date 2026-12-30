package dittocad.kernel.construct

import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.boolean.disambiguated
import dittocad.kernel.boolean.pieceName
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.runsAlong
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.distanceTo
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.BoxLevels
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sign

/**
 * How the faces round a move meet anew where they no longer meet as they did (stage E of
 * design/face-move-architecture.md, as design/face-move-stage-e.md sets it out): every pair of the cluster's surfaces
 * met, each surface's curves cut into cells, and the cells chosen by propagation from the cluster's known boundary,
 * its rim, through the pieces two faces share. A piece is an edge only where the face across it takes a cell beside it
 * that it may take; otherwise the face runs on across it. Material sides come only from the rim and from the faces
 * that share pieces: nothing is judged by which side of a surface a point lies.
 *
 * [surfaces] holds the new surface of each face that changes; the rest stay. Null where the cluster's result is not
 * found this way, for the change volume (stage F) to work out: a surface or curve it does not cut yet, a cell chosen
 * ambiguously, a rim crossed, or a result that does not close.
 *
 * Planes, cylinders, cones, spheres and tori are cut; a cluster with any other surface, or a pair of them the kernel
 * cannot intersect yet, is null. Two faces that met smoothly, one of them changing, touch along the curve [smoothly]
 * gives for their edge, as a round made anew and the face it runs into do: surfaces that touch cross nowhere to find.
 * They are met afresh first, and along that curve only where they cannot be, unless [touchingFirst].
 */
internal class Reimprint(
    private val body: Body,
    private val surfaces: Map<Face, Surface>,
    private val tolerance: Tolerance,
    private val shuffled: Int = 0,
    private val smoothly: (Edge, Face, Face) -> Curve? = { _, _, _ -> null },
    private val touchingFirst: Boolean = false,
    private val scope: JunctionScope = JunctionScope(body),
) {
    private val mixer = kotlin.random.Random(shuffled)

    /** Whether two faces, one changing, were found touching along a curve [smoothly] gave: met so first, they may meet otherwise. */
    var touched = false
        private set

    private val tol = tolerance.linear
    private val facesOf = body.facesOf
    private val moved = surfaces.keys

    /** How far each moved face moved, measured once: every rim edge's run-out reads it. */
    private val movedFar = LinkedHashMap<Face, Double>()

    /** Whether an edge outside the cluster crosses the swept volume, cached across shared faces and cluster rounds. */
    private val edgeSwept = LinkedHashMap<Edge, Boolean>()

    init {
        ReimprintWork.runs++
    }

    fun result(): Body? {
        if (moved.isEmpty()) return null
        // The cluster grows by what the move sweeps over, lies flush beside it, or has a rim edge its curves end
        // part way along, until nothing more is: at most the body.
        var cluster = ring()
        while (true) {
            // A surface whose meetings with the rest are not cut yet is the change volume's to work out (stage F).
            if (cluster.any { !cuts(newSurface(it)) }) return null
            val box = cluster.map { it.bounds }.reduce(Aabb::union).grown(reach())
            val nearby = scope.crossing(box)
            val hit = crossedOutside(cluster, box, nearby) + flushBeside(cluster) + landedOn(cluster, box, nearby)
            if (hit.isNotEmpty()) {
                cluster = cluster + hit
                continue
            }
            val (made, reached) = arranged(cluster)
            if (reached.isEmpty()) return made
            cluster = cluster + reached
        }
    }

    private fun newSurface(face: Face): Surface = surfaces[face] ?: face.surface

    /**
     * The body [cluster]'s cells make, or the faces outside it that must join it. The old edges' own curves first;
     * where those leave the cells unchosen, the surfaces met afresh. Each with the old edges' ways held along their
     * curves first; where neither way chooses the cells, those ways held along the old edges alone.
     */
    private fun arranged(cluster: Set<Face>): Pair<Body?, Set<Face>> {
        // Each way of meeting the sheets is cut into cells once: holding the ways loosely only chooses among them again.
        val kept = Arranged(cluster, afresh = false)
        val afresh by lazy { Arranged(cluster, afresh = true) }
        for (loose in listOf(false, true)) {
            if (loose && !kept.holdsLoosely() && !afresh.holdsLoosely()) break
            val made = kept.result(loose)
            val remade = if (made == null && kept.reached.isEmpty()) afresh.result(loose) else null
            val reached = if (made == null && kept.reached.isEmpty()) afresh.reached else kept.reached
            if (reached.isNotEmpty() || made != null || remade != null) return (made ?: remade) to reached
        }
        return null to emptySet()
    }

    private fun cuts(surface: Surface): Boolean = surface is Plane || surface is Cylinder || surface is Cone || surface is Sphere ||
        surface is Torus

    /** Every face sharing a vertex with a moved face, the moved faces among them. */
    private fun ring(): Set<Face> {
        val corners = moved.flatMapTo(LinkedHashSet()) { face -> face.edges.flatMap { listOf(it.startVertex, it.endVertex) } }
        return (scope.touching(corners) + moved).sortedWith(body.inBodyOrder).toCollection(LinkedHashSet())
    }

    /** Whether [p] lies within the volume a moved face's surface sweeps, or on its ends. */
    private fun reached(p: Vec3): Boolean = moved.also { ReimprintWork.reachedAsked++ }.any { face ->
        val was = face.surface.signedDistance(p)
        val now = newSurface(face).signedDistance(p)
        val between = (was >= -tol && now <= tol) || (was <= tol && now >= -tol)
        between && over(face, p - face.surface.normal(face.surface.parameters(p)) * was)
    }

    /** Whether [p] lies strictly within the volume a moved face's surface sweeps between where it was and where it is. */
    private fun swept(p: Vec3): Boolean = moved.any { face ->
        val was = face.surface.signedDistance(p)
        val now = newSurface(face).signedDistance(p)
        val between = (was > tol && now < -tol) || (was < -tol && now > tol)
        between && over(face, p - face.surface.normal(face.surface.parameters(p)) * was)
    }

    /**
     * Whether [foot], on [face]'s old surface, lies on the face or within twice the move of its rim: as far as the
     * faces beside it, leaning, may carry its edges out on the way.
     */
    private fun over(face: Face, foot: Vec3): Boolean {
        if (face.locate(foot, tolerance) != Containment.OUTSIDE) return true
        return face.edges.any { edge ->
            val t = edge.curve.parameter(foot).coerceIn(minOf(edge.start, edge.end), maxOf(edge.start, edge.end))
            edge.curve.point(t).distanceTo(foot) <= runOut(face, edge)
        }
    }

    /**
     * How far [edge] of [face] may run out across the old surface as the face moves: the move over the sine of the angle
     * the face beside it meets it at, as a plane beside it leaning at that angle carries the edge.
     */
    private fun runOut(face: Face, edge: Edge): Double {
        val at = edge.curve.point((edge.start + edge.end) / 2)
        val n = face.surface.normal(face.surface.parameters(at))
        val sine = facesOf.getValue(edge).filter { it !== face }.minOfOrNull { other ->
            (n cross other.surface.normal(other.surface.parameters(at))).length
        } ?: 1.0
        return movedBy(face) / sine + tol
    }

    /** The faces outside [cluster] the move sweeps over: those of a rim edge or a corner the swept volume holds. */
    private fun crossedOutside(cluster: Set<Face>, box: Aabb, nearby: List<Face>): Set<Face> = nearby.filterTo(LinkedHashSet()) { face ->
        face !in cluster && face.bounds.overlaps(box) &&
            face.edges.any { edge -> edgeSwept.getOrPut(edge) { samplesOf(edge).any(::swept) } }
    }

    /**
     * Points of [edge] that show whether any of it lies in the swept volume: spread along it, and between each place
     * it crosses a moved face's old or new surface, where a stretch of it inside lies.
     */
    private fun samplesOf(edge: Edge): List<Vec3> {
        val crossings = moved.flatMap { face -> listOf(face.surface, newSurface(face)) }
            .flatMap { surface -> crossings(edge.curve, edge.start, edge.end, surface) }.map(edge.curve::parameter)
        val all = (listOf(edge.start, edge.end) + crossings).sorted()
        return (all + all.zipWithNext { a, b -> (a + b) / 2 }).map(edge.curve::point)
    }

    /**
     * The faces outside [cluster] lying on the same plane as a face of it, facing the same way, that touch that face or
     * touch the cluster where the move reaches: one surface for the cluster's curves, so a curve of it never runs along
     * the rim between them. A face on that plane far off, touching the cluster only where a long face of it runs by, as
     * the next tick mark's ceiling along a ring's wall, is no part of it.
     */
    private fun flushBeside(cluster: Set<Face>): Set<Face> {
        val cornersOf = { face: Face -> face.edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) } }
        val clusterByCorner = LinkedHashMap<Vertex, MutableList<Face>>()
        val distinctSurfaces = LinkedHashSet<Pair<Surface, Boolean>>()
        for (near in cluster) {
            distinctSurfaces += newSurface(near) to near.forward
            cornersOf(near).forEach { corner -> clusterByCorner.getOrPut(corner) { ArrayList() } += near }
        }
        val reachedAt = LinkedHashMap<Vertex, Boolean>()
        return scope.touching(clusterByCorner.keys).sortedWith(body.inBodyOrder).filterTo(LinkedHashSet()) { face ->
            // A face with no edges, as a bearing's ball, has no corner to touch the cluster by, nor an edge to judge it at.
            face !in cluster && face.edges.isNotEmpty() &&
                isFlushBeside(face, cornersOf(face), clusterByCorner, distinctSurfaces, reachedAt)
        }
    }

    private fun isFlushBeside(
        face: Face,
        faceCorners: Set<Vertex>,
        clusterByCorner: Map<Vertex, List<Face>>,
        distinctSurfaces: Set<Pair<Surface, Boolean>>,
        reachedAt: MutableMap<Vertex, Boolean>,
    ): Boolean {
        val at = face.edges.first().midpoint
        val touchesFlush = faceCorners.any { corner ->
            clusterByCorner[corner].orEmpty().any { near -> flush(newSurface(near), near.forward, face.surface, face.forward, at) }
        }
        if (touchesFlush) return true
        val matchesAny = distinctSurfaces.any { (surface, forward) -> flush(surface, forward, face.surface, face.forward, at) }
        return matchesAny && faceCorners.any { corner ->
            corner in clusterByCorner && reachedAt.getOrPut(corner) { reached(corner.position) }
        }
    }

    /**
     * The faces outside [cluster] on a moved face's new surface, facing either way, where their boxes meet the cluster's:
     * a pocket's floor moved down onto the bottom meets it there, and the two go where they cancel.
     */
    private fun landedOn(cluster: Set<Face>, box: Aabb, nearby: List<Face>): Set<Face> = nearby.filterTo(LinkedHashSet()) { face ->
        face !in cluster && face.bounds.overlaps(box) && moved.any { m ->
            face.edges.isNotEmpty() && newSurface(m).coincidesWith(face.surface, tolerance, face.edges.first().midpoint) &&
                face.edges.all { abs(newSurface(m).signedDistance(it.midpoint)) <= tol }
        }
    }

    /** Whether [a] facing [aForward] is [b] facing [bForward]: one surface, facing one way, judged at [at]. */
    private fun flush(a: Surface, aForward: Boolean, b: Surface, bForward: Boolean, at: Vec3): Boolean {
        if (!a.coincidesWith(b, tolerance, at)) return false
        val out = { s: Surface, forward: Boolean -> s.normal(s.parameters(at)) * if (forward) 1.0 else -1.0 }
        return (out(a, aForward) dot out(b, bForward)) > 0.0
    }

    private fun reach(): Double = 2 * moved.maxOf { face -> movedBy(face) } + 1.0

    /** How far [face]'s surface moved, judged at its corners and the middles of its edges: the most of those. */
    private fun movedBy(face: Face): Double = movedFar.getOrPut(face) {
        ReimprintWork.measured++
        face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }.maxOfOrNull { abs(newSurface(face).signedDistance(it)) } ?: 0.0
    }

    /** One cluster's surfaces met and cut into cells, the cells chosen, the faces made of them. */
    private inner class Arranged(private val cluster: Set<Face>, private val afresh: Boolean) {
        private val box = cluster.map { it.bounds }.reduce(Aabb::union).grown(reach())
        private val points by lazy {
            ReimprintPoints(rimEdges().flatMap { listOf(it.startVertex, it.endVertex) }.distinct(), tol)
        }
        private val sheets = ArrayList<Sheet>()
        private val sheetTree: BoxTree by lazy { BoxTree(sheets.map { it.box }) }
        private val pieces = ArrayList<Piece>()

        /** The faces outside the cluster its curves reach: it grows by them and is arranged again. */
        val reached = LinkedHashSet<Face>()

        /** Each piece's edge, made once: the cells are walked on it and the faces made of it. */
        private val edgeOf = LinkedHashMap<Piece, Edge>()

        /** Whether old edges' ways are held along their curves first ([admissible]); set by each [result]. */
        private var loose = false

        /** The cells, cut once however often they are chosen among. */
        private val cut: Boolean by lazy { cutIntoCells() }

        /** Whether holding the old edges' ways loosely can choose otherwise: some piece past an old edge's end holds ways. */
        fun holdsLoosely(): Boolean = cut && pieces.any { piece -> !piece.onOld && piece.ways.values.any { it.isNotEmpty() } }

        fun result(loose: Boolean): Body? {
            this.loose = loose
            chosen.clear()
            entries.clear()
            reached.clear()
            if (!cut || !choose()) return null
            // A rim edge the chosen cells bound only part of is no longer the face's beyond it as it was: that face joins.
            sheets.forEach { sheet ->
                sheet.rimPieces.groupBy { it.edge }.forEach { (edge, stretches) ->
                    val used = stretches.map { rim ->
                        sheet.cells.any { it in chosen && it.darts.any { d -> d.rim === rim && !d.outward } }
                    }
                    if (used.any { !it }) facesOf.getValue(edge).filterTo(reached) { it !in cluster }
                }
            }
            return if (reached.isEmpty()) assembled() else null
        }

        /** The sheets cut into cells by the curves they meet on and their rim; false where that is not done. */
        private fun cutIntoCells(): Boolean {
            gatherSheets()
            val curves = meetingCurves() ?: return false
            if (!curves.all { cut(it.curve, it.through, it.region) }) return false
            cutRim()
            if (shuffled != 0) {
                pieces.shuffle(mixer)
                sheets.forEach { it.rimPieces.shuffle(mixer) }
            }
            return sheets.all { it.walk() }
        }

        private fun rimEdges(): List<Edge> = cluster.flatMap { it.edges }.distinct().filter { edge ->
            facesOf.getValue(edge).any { it !in cluster }
        }

        private fun gatherSheets() {
            for (face in cluster) {
                val surface = newSurface(face)
                // Judged on the surface where the face now lies, not where it was.
                val at = face.edges.firstOrNull()?.midpoint?.let { surface.point(surface.parameters(it)) } ?: surface.point(Vec2(0.0, 0.0))
                val sheet = sheets.firstOrNull { flush(it.surface, it.forward, surface, face.forward, at) }
                    ?: Sheet(surface, face.forward).also { sheets += it }
                sheet.faces += face
            }
        }

        /**
         * The curves two sheets meet on within [region]. Two faces that stay meet on their old edges' curves where those
         * run on as far as wanted, lines and closed curves, or where the move does not reach their ends; a file's B-spline
         * edge ends where the edge did, so where the move reaches it the surfaces are met afresh, but where they touch
         * along it, as a round its side, the edge itself is kept. Null where the pair is not intersected yet.
         */
        private fun meeting(a: Sheet, b: Sheet, region: Aabb): List<Curve>? {
            val old = kept(a, b)
            // Faces that change and touched along an edge are met afresh, and touch along that edge's curve as the move
            // gives it only where their surfaces are too intricate to meet so, unless that curve is asked for first.
            val first = touchingFirst || (a.faces.none { it in moved } && b.faces.none { it in moved })
            val oldFirst = first && old.isNotEmpty()
            val keep = oldFirst && (!afresh || old.all { it is Line || it.period != null } || !reachedByMove(a, b))
            if (keep) return old
            return when (val met = intersect(a.surface, b.surface, tolerance, region)) {
                is SurfaceIntersection.Curves ->
                    if (oldFirst && (met.touching.isNotEmpty() || met.curves.isEmpty())) {
                        old
                    } else {
                        met.curves - met.touching.toSet()
                    }
                // One surface faced both ways meets itself nowhere: its cells lie over each other, and which stands the
                // solid either side of them tells.
                SurfaceIntersection.Coincident -> emptyList()
                else -> old.ifEmpty { null }
            }
        }

        /**
         * The curves the sheets meet on, each with every sheet through it: three that meet on one curve, as a flank moved
         * just onto the far flank's rim meets it and the top there, give one curve. Two sheets that stay and shared edges
         * meet on those edges' curves, so a seam two faces touch along is kept where it was. Null where a pair is not
         * intersected yet.
         */
        private fun meetingCurves(): List<SheetsMeeting<Sheet>>? {
            val curves = ArrayList<SheetsMeeting<Sheet>>()
            // Only sheets whose faces may reach one another meet: so the work grows with what lies near the move.
            val pairs = sheets.indices.flatMap { i ->
                sheetTree.overlapping(sheets[i].box, 0.0).filter { it > i }.sorted().map { j -> sheets[i] to sheets[j] }
            }
            ReimprintWork.sheetPairs += pairs.size
            for ((a, b) in pairs) {
                val region = a.box.intersection(b.box)
                val found = meeting(a, b, region) ?: return null
                for (curve in found) {
                    val same = curves.firstOrNull { it.curve.coincidesWith(curve, tolerance) }
                    if (same == null) {
                        curves += SheetsMeeting(curve, mutableListOf(a, b), region)
                    } else {
                        listOf(a, b).filterNot(same.through::contains).forEach(same.through::add)
                        same.region = same.region.union(region)
                    }
                }
            }
            return curves
        }

        /** Whether the move may carry an end of an old edge between [a] and [b]: one lies in the volume it sweeps or on a moved face's sheet. */
        private fun reachedByMove(a: Sheet, b: Sheet): Boolean = a.faces.flatMap { it.edges }.filter { edge ->
            facesOf.getValue(edge).any { it in b.faces }
        }.any { edge ->
            listOf(edge.startVertex, edge.endVertex).any { v ->
                swept(v.position) || moved.any { m -> v in m.edges.flatMap { listOf(it.startVertex, it.endVertex) } }
            }
        }

        /** The curves of the old edges between [a] and [b] where both stay: one each, however many edges lie on it. */
        private fun kept(a: Sheet, b: Sheet): List<Curve> {
            val changing = a.faces.any { it in moved } || b.faces.any { it in moved }
            val curves = ArrayList<Curve>()
            a.faces.flatMap { it.edges }.forEach { edge ->
                val other = facesOf.getValue(edge).firstOrNull { it in b.faces } ?: return@forEach
                val own = facesOf.getValue(edge).first { it in a.faces }
                val curve = if (changing) touchingAlong(edge, own, other) ?: return@forEach else edge.curve
                if (curves.none { it.coincidesWith(curve, tolerance) }) curves += curve
            }
            return curves
        }

        /** The curve [a] and [b], which met smoothly at [edge] and of which one changes, touch along: null where they part. */
        private fun touchingAlong(edge: Edge, a: Face, b: Face): Curve? =
            (if (smoothAlong(edge, a, b, tolerance)) smoothly(edge, a, b) else null)?.also { touched = true }

        /**
         * [curve], which the sheets [through] meet on, cut into pieces at every crossing within the cluster's box: where
         * another sheet crosses it, where a rim edge of one of them crosses another of them, and at every corner on it.
         * A closed curve runs on round from its last cut to its first; one cut nowhere is one piece from a corner made on
         * it. False where how far it runs is not known.
         */
        private fun cut(curve: Curve, through: List<Sheet>, region: Aabb): Boolean {
            // A line or a closed curve clear of where its sheets may reach cuts nothing there.
            val loop = loopBox(curve)
            if (loop != null && !loop.overlaps(region, tol)) return true
            val (span, closed) = spanOf(curve, region) ?: return curve is Line
            val bounds = if (closed && curve is IntersectionCurve) curve.boxOver(span) ?: loop else loop
            val stops = stopsOn(curve, span, through, region, bounds)
            if (closed && stops.size > 1 && stops.first().vertex === stops.last().vertex) stops.removeAt(stops.size - 1)
            CurvePieces(curve, through, region, closed).add(stops, span)
            return true
        }

        /** The box round a closed [curve]'s whole turn; null for an open one. */
        private fun loopBox(curve: Curve): Aabb? = curve.period?.let { period ->
            Aabb.of((curve.outermost(listOf(Vec3.X, Vec3.Y, Vec3.Z), 0.0, period) + 0.0).map(curve::point))
        }

        /** The pieces [curve], which [through] meet on, is cut into between its stops, as [cut] keeps them. */
        private inner class CurvePieces(val curve: Curve, val through: List<Sheet>, val region: Aabb, val closed: Boolean) {
            private val ways = through.associateWith { s -> through.filter { it !== s }.flatMap { o -> oldWays(s, o, curve) }.toSet() }

            fun add(stops: List<Stop>, span: ClosedFloatingPointRange<Double>) {
                stops.zipWithNext().forEach { (from, to) -> piece(from, to) }
                if (closed) {
                    val period = span.endInclusive - span.start
                    val first = stops.firstOrNull() ?: Stop(span.start, points.at(curve.point(span.start)))
                    val last = stops.lastOrNull() ?: first
                    piece(last, Stop(first.at + period, first.vertex))
                }
            }

            // A closed curve is cut at every corner on it, near or far; a piece of it wholly outside where both its sheets
            // may reach is no edge between them, as the circle a ring's wall meets one tick mark's ceiling on, round past
            // the other marks.
            private fun piece(from: Stop, to: Stop) {
                val within = listOf(from.at, (from.at + to.at) / 2, to.at).any { region.contains(curve.point(it), tol) }
                if ((!closed || within) && !alongRim(curve, from, to, through)) {
                    val middle = curve.point((from.at + to.at) / 2)
                    val onOld = through.any { s -> through.any { o -> o !== s && oldWays(s, o, curve, middle).isNotEmpty() } }
                    pieces += Piece(curve, from, to, through, ways, onOld)
                }
            }
        }

        /**
         * Whether the piece of [curve] from [from] to [to] runs along a rim edge of one of [through] whose face beyond lies
         * flush with another of them: that edge parts them already, as the next tick mark's ceiling along a ring's wall.
         */
        private fun alongRim(curve: Curve, from: Stop, to: Stop, through: List<Sheet>): Boolean {
            if (from.vertex === to.vertex) return false
            val middle = curve.point((from.at + to.at) / 2)
            val ends = setOf(from.vertex, to.vertex)
            return through.any { s ->
                s.rimByEnds[ends].orEmpty().any { edge ->
                    edge.midpoint.distanceTo(middle) <= tol &&
                        facesOf.getValue(edge).filter { it !in cluster }.any { beyond ->
                            through.any { o ->
                                o !== s && flush(o.surface, o.forward, beyond.surface, beyond.forward, beyond.edges.first().midpoint)
                            }
                        }
                }
            }
        }

        /** Where [curve] within [span] is cut, in order along it, one stop at each corner. */
        private fun stopsOn(
            curve: Curve,
            span: ClosedFloatingPointRange<Double>,
            through: List<Sheet>,
            region: Aabb,
            loop: Aabb?,
        ): MutableList<Stop> {
            val at = ArrayList<Double>()
            for (c in sheetTree.overlapping(region, 0.0).sorted().map(sheets::get).filter { it !in through }) {
                val contact = curveSurfaceContact(curve, span.start, span.endInclusive, c.surface, tolerance)
                if (!contact.liesOnSurface) at += contact.parameters
            }
            for (s in through) {
                through.filter { it !== s }.forEach { other ->
                    s.rim.forEach { edge -> at += rimCrossings(edge, other.surface).mapNotNull { on(curve, span, it) } }
                }
            }
            points.along(region, loop)
                .filter { v -> through.all { abs(it.surface.signedDistance(v.position)) <= tol } }
                .forEach { v -> on(curve, span, v.position)?.let(at::add) }
            val stops = ArrayList<Stop>()
            at.filter { it in span }.sorted().forEach { t ->
                val vertex = points.at(curve.point(t))
                if (stops.lastOrNull()?.vertex !== vertex) stops += Stop(t, vertex)
            }
            return stops
        }

        /** The span of [curve] within the cluster's box, and whether it closes on itself; null where that is not known. */
        private fun spanOf(curve: Curve, region: Aabb): Pair<ClosedFloatingPointRange<Double>, Boolean>? {
            curve.period?.let { return (0.0..it) to true }
            return when (curve) {
                is Line -> clipped(curve, region)?.let { it to false }
                is IntersectionCurve -> (0.0..curve.trace.lengths.last()) to false
                is TouchingBranch -> (0.0..curve.span) to false
                is BSplineCurve -> (curve.knots[curve.degree]..curve.knots[curve.knots.size - curve.degree - 1]) to false
                else -> null
            }
        }

        /** The parameter of [p] on [curve] within [span], where it lies on the curve there. */
        private fun on(curve: Curve, span: ClosedFloatingPointRange<Double>, p: Vec3): Double? {
            val t = curve.parameter(p)
            if (curve.point(t).distanceTo(p) > tol) return null
            val period = curve.period ?: return t.takeIf { it in span }
            return wrapped(t, span.start, period).takeIf { it <= span.endInclusive }
        }

        /**
         * The ways along [curve] the old edges between the faces of [a] and [b] ran as [a]'s faces used them, where both
         * stay as they were, those through [at] alone where it is given: +1 along the curve, -1 against it. Empty where
         * either moved or they shared no edge on it.
         */
        private fun oldWays(a: Sheet, b: Sheet, curve: Curve, at: Vec3? = null): Set<Int> {
            if (a.faces.any { it in moved } || b.faces.any { it in moved }) return emptySet()
            return a.faces.flatMap { face -> face.loops.flatMap { it.coedges } }
                .filter { use -> facesOf.getValue(use.edge).any { it in b.faces } && (at == null || liesOn(use.edge, at)) }
                .mapNotNullTo(LinkedHashSet()) { use ->
                    val middle = use.edge.midpoint
                    val t = curve.parameter(middle)
                    if (curve.point(t).distanceTo(middle) > tol) return@mapNotNullTo null
                    val mid = (use.edge.start + use.edge.end) / 2
                    val way = use.edge.curve.derivative(mid) * if (use.forward == (use.edge.end > use.edge.start)) 1.0 else -1.0
                    if ((way dot curve.derivative(t)) > 0.0) 1 else -1
                }
        }

        /** The rim edges split where the cluster's curves cross them: each piece used one way, the sheet's face on its left. */
        private fun cutRim() {
            for (sheet in sheets) {
                for (edge in sheet.rim) {
                    val use = sheet.faces.firstNotNullOf { face -> face.loops.flatMap { it.coedges }.firstOrNull { it.edge === edge } }
                    val (lo, hi) = minOf(edge.start, edge.end) to maxOf(edge.start, edge.end)
                    val box = edge.bounds
                    val nearPoints = points.atRim(box)
                    ReimprintWork.rimPointChecks += nearPoints.size
                    val inner = nearPoints.filter { v -> v !== edge.startVertex && v !== edge.endVertex }
                        .mapNotNull { v -> on(edge.curve, lo..hi, v.position)?.takeIf { it > lo + tol && it < hi - tol }?.let { v to it } }
                    val stops = (listOf(edge.startVertex to edge.start, edge.endVertex to edge.end) + inner).sortedBy { it.second }
                    stops.zipWithNext().forEach { (from, to) ->
                        sheet.rimPieces +=
                            RimPiece(
                                edge,
                                use.forward,
                                use.forward == (edge.end > edge.start),
                                Stop(from.second, from.first),
                                Stop(to.second, to.first),
                            )
                    }
                }
            }
        }

        /** Where [edge] crosses [surface] inside its span. */
        private fun rimCrossings(edge: Edge, surface: Surface): List<Vec3> {
            val (lo, hi) = minOf(edge.start, edge.end) to maxOf(edge.start, edge.end)
            val contact = curveSurfaceContact(edge.curve, lo, hi, surface, tolerance)
            if (contact.liesOnSurface) return emptyList()
            return contact.parameters.filter { it > lo + tol && it < hi - tol }.map(edge.curve::point)
        }

        private fun clipped(line: Line, box: Aabb): ClosedFloatingPointRange<Double>? {
            var lo = Double.NEGATIVE_INFINITY
            var hi = Double.POSITIVE_INFINITY
            val o = doubleArrayOf(line.origin.x, line.origin.y, line.origin.z)
            val d = doubleArrayOf(line.direction.x, line.direction.y, line.direction.z)
            val mn = doubleArrayOf(box.minX, box.minY, box.minZ)
            val mx = doubleArrayOf(box.maxX, box.maxY, box.maxZ)
            for (k in 0..2) {
                if (d[k] == 0.0) {
                    if (o[k] < mn[k] || o[k] > mx[k]) return null
                } else {
                    val (t0, t1) = ((mn[k] - o[k]) / d[k]) to ((mx[k] - o[k]) / d[k])
                    lo = maxOf(lo, minOf(t0, t1))
                    hi = minOf(hi, maxOf(t0, t1))
                }
            }
            return if (lo < hi) lo..hi else null
        }

        // ---- choosing cells ----

        private val chosen = LinkedHashSet<Cell>()

        /** The piece each cell taken past the seeds was reached across by its own face, or null where another face wanted it. */
        private val entries = LinkedHashMap<Cell, Piece?>()

        /** Each piece's uses by the cells [taken] holds: its sheet and the way it runs it, +1 along the piece, -1 against. */
        private fun usesOf(piece: Piece, taken: (Cell) -> Boolean = { it in chosen }): List<Pair<Sheet, Int>> =
            piece.sheets.flatMap { s -> listOf(1, -1).mapNotNull { way -> s.cellOf(piece, way)?.takeIf(taken)?.let { s to way } } }

        private fun fine(uses: List<Pair<Sheet, Int>>): Boolean = when (uses.size) {
            0, 1 -> true
            2 -> uses[0].first === uses[1].first || uses[0].second != uses[1].second
            else -> false
        }

        private fun bad(cell: Cell): Boolean = cell.unbounded || cell.darts.any { it.outward } || cell.belied

        /**
         * Whether the solid the move leaves is told surely to lie the wrong way across [cell]: not inside it under the
         * cell, or inside it over it. Outside the volume the move sweeps the solid is as it was; strictly within the
         * slab a moved face sweeps over itself, inside the faces beside it, it is as the move leaves it, filled where the
         * face went out and emptied where it went in. A shell of cells that closes on itself inside the solid, as a boss's wall run on down into
         * the block it stands on, is so no boundary.
         */
        private fun belied(cell: Cell): Boolean {
            if (cell.unbounded) return false
            val probe = Face(cell.sheet.surface, cell.sheet.forward, cell.loops.map { loop -> Loop(loop.map(cell.sheet::drawnUse)) }, PROBE)
            val p = probe.interior.firstOrNull() ?: return false
            val out = cell.sheet.surface.normal(cell.sheet.surface.parameters(p)) * (if (cell.sheet.forward) 1.0 else -1.0) * (2 * tol)
            return solidAt(p - out) == false || solidAt(p + out) == true
        }

        /** The faces sharing an edge with [face]. */
        private fun neighbours(face: Face): List<Face> = face.edges.flatMap { facesOf.getValue(it) }.distinct().filter { it !== face }

        /**
         * Whether [q] lies inside the solid the move leaves, where that is told surely; null where it is not. Within the
         * slab a moved face sweeps, only where [q] lies inside every face beside it too is it told: past one, as above
         * a groove's rim a flank leans over, the face beside it bounds what the move fills.
         */
        private fun solidAt(q: Vec3): Boolean? {
            for (face in moved) {
                val sign = if (face.forward) 1.0 else -1.0
                val (was, now) = face.surface.signedDistance(q) * sign to newSurface(face).signedDistance(q) * sign
                if ((was > tol) == (now > tol) || abs(was) <= tol || abs(now) <= tol) continue
                val foot = q - face.surface.normal(face.surface.parameters(q)) * (was * sign)
                val within = neighbours(face).all { other ->
                    newSurface(other).signedDistance(q) * (if (other.forward) 1.0 else -1.0) < -tol
                }
                if (within && face.locate(foot, tolerance) == Containment.INSIDE) return now < 0.0
            }
            if (swept(q)) return null
            return when (body.locate(q, tolerance)) {
                Containment.INSIDE -> true
                Containment.OUTSIDE -> false
                else -> null
            }
        }

        /** Whether [cell] may be taken beside [taken]: bounded, inside the rim, no piece used thrice or twice one way, old edges kept their ways. */
        private fun admissible(cell: Cell, taken: (Cell) -> Boolean, via: Piece? = null): Boolean {
            if (bad(cell)) return false
            return cell.darts.mapNotNull { it.piece }.all { piece ->
                val way = cell.darts.first { it.piece === piece }.way
                // The piece its own face ran on across to take it, its cells either side taken, is no edge of it; nor
                // is one the cell lies either side of, as a stretch of a curve run into it and ending there.
                val ways = cell.darts.filter { it.piece === piece }.map { it.way }
                val within = ways.size == 2 && ways.toSet().size == 2
                if (piece === via || within) return@all fine(usesOf(piece) { it === cell || taken(it) })
                // Held loosely, past an old edge's end the curve may run on inside a face, as a ring's wall above a
                // filled notch.
                val allowed = piece.ways[cell.sheet].let { it.isNullOrEmpty() || way in it } || (loose && !piece.onOld)
                allowed && fine(usesOf(piece) { it === cell || taken(it) }) && ways.size == 1
            }
        }

        /**
         * [start] with every cell it brings with it: each piece it bounds wants the cell across it on the other face, taken
         * where that may be, and otherwise [start]'s own face runs on across the piece. Null where that runs into a cell
         * that may not be taken: then [start] may not be taken either.
         */
        private fun closure(start: Cell, via: Piece? = null): Map<Cell, Piece?>? {
            val taken = LinkedHashMap<Cell, Piece?>()
            val within = { c: Cell -> c in chosen || c in taken }
            val queue = ArrayDeque(listOf(Wanted.Taken(start, via)))
            var sound = true
            while (sound && queue.isNotEmpty()) {
                val (cell, entered) = queue.removeFirst().let { it.cell to it.via }
                if (within(cell)) continue
                taken[cell] = entered
                val next = if (bad(cell)) null else cell.darts.map { dart -> wanted(cell, dart, within) }
                sound = next != null && next.none { it == Wanted.Lost }
                next.orEmpty().forEach { if (it is Wanted.Taken) queue += it }
            }
            return taken.takeIf { sound }
        }

        /** What [dart] of [cell] wants taken beside [within]: nothing, the cell across, its own face's cell beyond, or what is lost. */
        private fun wanted(cell: Cell, dart: Dart, within: (Cell) -> Boolean): Wanted<Cell, Piece> {
            val piece = dart.piece ?: return Wanted.Nothing
            val beyond = cell.sheet.cellOf(piece, -dart.way)
            val acrosses = piece.others(cell.sheet).mapNotNull { it.cellOf(piece, -dart.way) }
            val may = acrosses.filter { admissible(it, within) }
            return when {
                beyond == null || may.size > 1 -> Wanted.Lost
                within(beyond) || acrosses.any(within) -> Wanted.Nothing
                else -> may.singleOrNull()?.let { Wanted.Taken(it, null) } ?: Wanted.Taken(beyond, piece)
            }
        }

        /**
         * The cells either side of each piece that lies on an old edge between two faces that stay, outside the volume
         * the move sweeps: known boundary as the rim is, used the ways the old edge was.
         */
        private fun keptSeeds(): List<Cell> {
            val sheetOf = sheets.flatMap { sheet -> sheet.faces.map { it to sheet } }.toMap()
            val between = cluster.flatMap {
                it.edges
            }.distinct().groupBy { edge -> facesOf.getValue(edge).mapNotNull(sheetOf::get).toSet() }
            return pieces.filter { it.sheets.size == 2 }.flatMap { piece ->
                val (a, b) = piece.sheets
                val way = piece.ways[a]?.singleOrNull() ?: return@flatMap emptyList()
                val middle = piece.curve.point((piece.t0 + piece.t1) / 2)
                // Swept anywhere along it, as a notch's far flank meeting a chamfer where the near flank, moved past it,
                // fills the notch, it is no longer the edge it was.
                val along = listOf(1, 2, 3).map { piece.curve.point(piece.t0 + (piece.t1 - piece.t0) * it / 4) }
                val kept = along.none(::swept) && between[setOf(a, b)].orEmpty().any { liesOn(it, middle) }
                if (!kept) return@flatMap emptyList()
                listOfNotNull(a.cellOf(piece, way), b.cellOf(piece, -way))
            }
        }

        private fun liesOn(edge: Edge, p: Vec3): Boolean {
            if (!edge.bounds.contains(p, tol)) return false
            val (lo, hi) = minOf(edge.start, edge.end) to maxOf(edge.start, edge.end)
            return on(edge.curve, (lo - tol)..(hi + tol), p) != null
        }

        /**
         * The seeds, each with what it brings: a demand across a piece is met where the cell across may be taken with all
         * it brings, and otherwise the demanding face runs on across the piece.
         */
        private fun choose(): Boolean {
            val seeds = sheets.flatMap { s -> s.cells.filter { cell -> cell.darts.any { it.rim != null && !it.outward } } } + keptSeeds()
            if (seeds.isEmpty() || seeds.any(::bad)) return false
            chosen += if (shuffled != 0) seeds.shuffled(mixer) else seeds
            val crossed = ArrayList<List<Cell>>()
            // Each round takes more cells or ends, there being only so many; a demand no way meets ends it unmade.
            var round: Boolean? = true
            while (round ==
                true
            ) {
                round =
                    chosen.toList().flatMap { cell -> cell.darts.map { cell to it } }.map { (cell, dart) -> met(cell, dart, crossed) }
                        .let { met -> if (met.any { it == null }) null else met.any { it == true } }
            }
            return round == false && stable(seeds.toSet(), crossed)
        }

        /**
         * [dart] of chosen [cell] met: the cell across taken with all it brings where it may be, else its own face's cell
         * beyond with all that brings, the cells across noted in [crossed]. True where cells were taken, false where none
         * were wanted, null where none may be: two faces that each might meet it here, which is not this rule's to pick,
         * or neither way taken.
         */
        private fun met(cell: Cell, dart: Dart, crossed: MutableList<List<Cell>>): Boolean? {
            val piece = dart.piece ?: return false
            val beyond = cell.sheet.cellOf(piece, -dart.way) ?: return null
            val acrosses = piece.others(cell.sheet).mapNotNull { it.cellOf(piece, -dart.way) }
            if (beyond in chosen || acrosses.any { it in chosen }) return false
            val met = acrosses.filter { admissible(it, { c -> c in chosen }) }.mapNotNull { closure(it) }
            val brought = (if (met.size > 1) null else met.singleOrNull()) ?: closure(beyond, piece)?.also { crossed += acrosses }
            return brought?.let {
                chosen += it.keys
                entries += it
                true
            }
        }

        /**
         * Whether the choice holds as a whole, not only in the order it was made: every cell taken past the seeds may
         * still be taken beside all the rest, and no piece a face ran on across has had a cell across it taken since.
         */
        private fun stable(seeds: Set<Cell>, crossed: List<List<Cell>>): Boolean =
            chosen.all { cell -> cell in seeds || admissible(cell, { it in chosen && it !== cell }, entries[cell]) } &&
                crossed.none { acrosses -> acrosses.any { it in chosen } }

        // ---- making the faces ----

        private fun assembled(): Body? {
            // Every piece is no edge, or one used by two faces the opposite ways, or inside one face.
            if (pieces.any { piece -> usesOf(piece).let { it.size != 0 && (it.size != 2 || !fine(it)) } }) return null
            val faces = sheets.map { sheet -> facesMade(sheet) ?: return null }.flatten()
            return carriedBody(body, cluster.associateWith { emptyList() }, faces)
        }

        /** The faces [sheet]'s chosen cells make; null where they do not close or are not named. */
        private fun facesMade(sheet: Sheet): List<Face>? {
            val owned = ownedRegions(sheet) ?: return null
            // A face that stays, cut in pieces, names each as a Boolean names the pieces it cuts a face into: by the faces
            // cutting it. A moved face cut in pieces has each answer to its name, numbered.
            val shares = owned.groupingBy { it.third.first() }.eachCount()
            return disambiguated(
                owned.map { (region, loops, owners) ->
                    val face = owners.first()
                    // Every piece answers to what the face answered to, so what finds the face by name finds its pieces.
                    val origins = owners.drop(1).flatMapTo(LinkedHashSet()) { it.origins } + face.origins
                    val whole = shares.getValue(face) == 1
                    when {
                        whole || face in moved -> Face(sheet.surface, sheet.forward, loops, face.name, origins)
                        else -> Face(sheet.surface, sheet.forward, loops, pieceNamed(face, sheet, region), origins)
                    }
                },
            )
        }

        /** [sheet]'s chosen regions, each with its loops and the old faces it answers to; null where they do not close or answer to none. */
        private fun ownedRegions(sheet: Sheet): List<Triple<List<List<Dart>>, List<Loop>, List<Face>>>? {
            val bounding = chosen.filter { it.sheet === sheet }.flatMap { it.darts }.filter { dart ->
                dart.piece == null || sheet.cellOf(dart.piece, -dart.way) !in chosen
            }
            val (regions, open) = (if (bounding.isEmpty()) emptyList() else sheet.orbits(bounding))?.let(sheet::grouped) ?: return null
            val owned = regions.map { region ->
                val kernelLoops = region.map { loop -> Loop(coedgesOf(loop)) }
                val once = kernelLoops.none { loop -> loop.coedges.distinct().size != loop.coedges.size }
                Triple(region, kernelLoops, ownersOf(sheet, region, kernelLoops).takeIf { once }.orEmpty())
            }
            return owned.takeIf { open.isEmpty() && owned.none { it.third.isEmpty() } }
        }

        /** [face]'s piece [region] named by the faces that part it from the rest ([cuttersOf]); by its own name, numbered, where none new do. */
        private fun pieceNamed(face: Face, sheet: Sheet, region: List<List<Dart>>): FaceName =
            cuttersOf(face, sheet, region).takeIf { it.isNotEmpty() }?.let { pieceName(face.name, it) } ?: face.name

        /**
         * The faces across the pieces bounding [region] of [sheet] that part [face] from the rest of it: those on a
         * surface it did not meet before, as a Boolean names a piece by the other solid's faces that cut it.
         */
        private fun cuttersOf(face: Face, sheet: Sheet, region: List<List<Dart>>): List<FaceName> {
            val met = face.edges.flatMapTo(LinkedHashSet()) { facesOf.getValue(it) }
            return region.flatten().mapNotNull { it.piece }.flatMap { piece -> piece.others(sheet).filter { it.faces.none(met::contains) } }
                .flatMap { it.faces }.map { it.name }
        }

        /**
         * The old faces a region of [sheet], bounded by [loops], answers to: those whose rim it holds and the moved ones
         * that lie in it where they now lie, a moved one first, then in the body's order, so a face moved onto another's
         * surface keeps its name there, as the face it came flush with does; where it holds no rim, the moved faces of
         * the sheet. A sheet of one face answers to it.
         */
        private fun ownersOf(sheet: Sheet, region: List<List<Dart>>, loops: List<Loop>): List<Face> = if (sheet.faces.size == 1) {
            sheet.faces
        } else {
            val rims = region.flatten().mapNotNull { it.rim?.edge }.toSet()
            val probe = Face(sheet.surface, sheet.forward, loops, PROBE)
            val within = { face: Face ->
                face.interior.firstOrNull()?.let { p -> probe.locate(sheet.surface.point(sheet.surface.parameters(p)), tolerance) } ==
                    Containment.INSIDE
            }
            val local = sheet.faces.sortedWith(body.inBodyOrder)
            val rimmed = local.filterTo(mutableSetOf()) { it.edges.any(rims::contains) }
            val holding = if (rimmed.isEmpty()) {
                local.filter { it in moved }
            } else {
                local.filter { it in rimmed || (it in moved && within(it)) }
            }
            holding.sortedBy { if (it in moved) 0 else 1 }
        }

        /** [loop]'s darts as uses of edges: a rim edge whole where all of it bounds the face, a piece's edge made once and shared. */
        private fun coedgesOf(loop: List<Dart>): List<Coedge> {
            val uses = ArrayList<Coedge>()
            for (dart in loop) {
                val rim = dart.rim
                if (rim != null) {
                    val use = Coedge(rim.edge, rim.forward)
                    if (uses.lastOrNull() != use) uses += use
                } else {
                    uses += Coedge(edgeOf(dart.piece!!), dart.way > 0)
                }
            }
            // A rim edge's pieces round the loop's start are one use.
            if (uses.size > 1 && uses.first() == uses.last()) uses.removeAt(uses.size - 1)
            return uses
        }

        private fun edgeOf(piece: Piece): Edge = edgeOf.getOrPut(piece) { Edge(piece.curve, piece.t0, piece.t1, piece.v0, piece.v1) }

        /** The rim pieces' own edges, for walking cells on: each a stretch of its rim edge. */
        private val rimEdgeOf = LinkedHashMap<RimPiece, Edge>()

        private inner class Sheet(val surface: Surface, val forward: Boolean) {
            val faces = ArrayList<Face>()

            /** Where its faces may reach: as far as they lie, and as far as the move may carry or stretch them past that. */
            val box: Aabb by lazy { faces.map { it.bounds.grown(movedBy(it)) }.reduce(Aabb::union).grown(reach()) }
            val rim: List<Edge> by lazy {
                faces.flatMap { it.edges }.distinct().filter { edge -> facesOf.getValue(edge).any { it !in cluster } }
            }
            val rimByEnds: Map<Set<Vertex>, List<Edge>> by lazy { rim.groupBy { setOf(it.startVertex, it.endVertex) } }
            val rimPieces = ArrayList<RimPiece>()
            var cells: List<Cell> = emptyList()
            private val cellOfDart = LinkedHashMap<Pair<Piece, Int>, Cell>()
            private val tracer = RegionTracer(surface, forward, tolerance)

            fun cellOf(piece: Piece, way: Int): Cell? = cellOfDart[piece to way]

            /** Its cells: every loop of its pieces and rim walked, and grouped as faces are. False where that cannot be told. */
            fun walk(): Boolean {
                val darts = ArrayList<Dart>()
                pieces.filter { this in it.sheets }.forEach { piece ->
                    darts += Dart(piece, null, 1, false, piece.curve, piece.from to piece.to)
                    darts += Dart(piece, null, -1, false, piece.curve, piece.to to piece.from)
                }
                rimPieces.forEach { rim ->
                    val run = if (rim.along) rim.from to rim.to else rim.to to rim.from
                    darts += Dart(null, rim, 0, false, rim.edge.curve, run)
                    darts += Dart(null, rim, 0, true, rim.edge.curve, run.second to run.first)
                }
                val (regions, open) = orbits(darts)?.let(::grouped) ?: return false
                cells = regions.map { Cell(this, it, false) } + Cell(this, open, true)
                cells.forEach { cell -> cell.darts.forEach { d -> d.piece?.let { cellOfDart[it to d.way] = cell } } }
                return true
            }

            /**
             * Each dart's next: at its end, the dart leaving there that turns most to the right, so a cell lies on the
             * left. Null where two leave one corner the same way, which their tangents alone do not tell apart.
             */
            fun orbits(darts: List<Dart>): List<List<Dart>>? {
                val next = nextOf(darts) ?: return null
                val seen = LinkedHashSet<Dart>()
                val orbits = ArrayList<List<Dart>>()
                for (dart in darts) {
                    if (dart in seen) continue
                    val orbit = ArrayList<Dart>()
                    var d = dart
                    while (d !in seen) {
                        seen += d
                        orbit += d
                        d = next.getValue(d)
                    }
                    if (d !== dart) return null
                    orbits += orbit
                }
                return orbits
            }

            /** Each of [darts] with the one after it round its cell; null where two leave a corner alike. */
            private fun nextOf(darts: List<Dart>): Map<Dart, Dart>? {
                val leaving = darts.groupBy { it.from }
                val next = LinkedHashMap<Dart, Dart>()
                for (dart in darts) {
                    val frame = frameAt(dart.to.position)
                    val back = angle(frame, dart.arriving())
                    val out = leaving[dart.to].orEmpty()
                    val turns = out.map { normalised(back - angle(frame, it.leaving())) }.sorted()
                    // Curves that leave a corner touching, as a round's edge and a line along it, are told apart by
                    // where they go: the chord to each one's middle, as to the middle of the one arrived by.
                    val touching = turns.zipWithNext().any { (a, b) -> b - a <= tolerance.angular } ||
                        turns.any { it <= tolerance.angular }
                    val chordBack = angle(frame, dart.middle() - dart.to.position)
                    next[dart] = out.minByOrNull {
                        if (touching) {
                            normalised(chordBack - angle(frame, it.middle() - it.from.position))
                        } else {
                            normalised(back - angle(frame, it.leaving()))
                        }
                    } ?: return null
                }
                return next
            }

            /** The way out of the sheet at [p], and two ways along it square to that and each other, turning anticlockwise seen from outside. */
            private fun frameAt(p: Vec3): Triple<Vec3, Vec3, Vec3> {
                val out = surface.normal(surface.parameters(p)) * if (forward) 1.0 else -1.0
                val x = out.anyPerpendicular()
                return Triple(out, x, out cross x)
            }

            private fun angle(frame: Triple<Vec3, Vec3, Vec3>, way: Vec3): Double = atan2(way dot frame.third, way dot frame.second)

            private fun normalised(a: Double): Double {
                var x = a % (2 * PI)
                if (x <= 0.0) x += 2 * PI
                return x
            }

            /** [loops] grouped as faces are, and apart the loops round the open region; null where that cannot be told. */
            fun grouped(loops: List<List<Dart>>): Pair<List<List<List<Dart>>>, List<List<Dart>>>? {
                val drawn = loops.associateBy { loop -> Loop(loop.map(::drawnUse)) }
                val (regions, open) = tracer.grouped(drawn.keys.toList()) ?: return null
                return regions.map { region -> region.map(drawn::getValue) } to open.map(drawn::getValue)
            }

            /** [dart] as a use of an edge of its own: a piece's, or its stretch of a rim edge. */
            fun drawnUse(dart: Dart): Coedge {
                dart.piece?.let { return Coedge(edgeOf(it), dart.way > 0) }
                val rim = dart.rim!!
                val edge = rimEdgeOf.getOrPut(rim) { Edge(rim.edge.curve, rim.t0, rim.t1, rim.v0, rim.v1) }
                return Coedge(edge, dart.from === rim.v0 && dart.ta == rim.t0)
            }
        }

        private inner class Cell(val sheet: Sheet, val loops: List<List<Dart>>, val unbounded: Boolean) {
            val darts: List<Dart> = loops.flatten()

            /** Whether the solid lies surely the wrong way across it ([belied]), told once. */
            val belied: Boolean by lazy { belied(this) }
        }

        /**
         * A piece or rim piece used one way on a sheet, along [curve] from [ta] to [tb]: [way] +1 along the piece, -1
         * against; a rim's [outward] use faces away.
         */
        private inner class Dart(
            val piece: Piece?,
            val rim: RimPiece?,
            val way: Int,
            val outward: Boolean,
            val curve: Curve,
            val run: Pair<Stop, Stop>,
        ) {
            val from: Vertex get() = run.first.vertex
            val to: Vertex get() = run.second.vertex
            val ta: Double get() = run.first.at
            val tb: Double get() = run.second.at
            private val sign = if (tb > ta) 1.0 else -1.0

            /** The way it leaves [from]. */
            fun leaving(): Vec3 = curve.derivative(ta) * sign

            /** The point halfway along it. */
            fun middle(): Vec3 = curve.point((ta + tb) / 2)

            /** The way back along it from [to], where it arrives. */
            fun arriving(): Vec3 = curve.derivative(tb) * -sign
        }

        private inner class Piece(
            val curve: Curve,
            val from: Stop,
            val to: Stop,
            val sheets: List<Sheet>,
            /** For each sheet whose old edge with another of [sheets] ran along it, the ways it ran it. */
            val ways: Map<Sheet, Set<Int>>,
            /** Whether it lies on such an old edge, not on the curve run on past one. */
            val onOld: Boolean,
        ) {
            val t0: Double get() = from.at
            val t1: Double get() = to.at
            val v0: Vertex get() = from.vertex
            val v1: Vertex get() = to.vertex

            fun others(sheet: Sheet): List<Sheet> = sheets.filter { it !== sheet }
        }

        /**
         * A stretch of a rim edge from [t0] to [t1], parameters of its curve, [t0] the lesser, at [v0] and [v1]: [forward]
         * as the sheet's face uses the edge, [along] where the face runs it from [t0] to [t1].
         */
        private inner class RimPiece(val edge: Edge, val forward: Boolean, val along: Boolean, val from: Stop, val to: Stop) {
            val t0: Double get() = from.at
            val t1: Double get() = to.at
            val v0: Vertex get() = from.vertex
            val v1: Vertex get() = to.vertex
        }
    }
}

private val PROBE = FaceName("probe")

/** A curve the sheets [through] meet on, wanted within [region]. */
private class SheetsMeeting<S>(val curve: Curve, val through: MutableList<S>, var region: Aabb)

/** Where a curve is cut: at its parameter [at], at [vertex]. */
private class Stop(val at: Double, val vertex: Vertex)

/** What a piece bounding a cell wants taken with it: nothing, a [cell] reached [via] a piece its own face runs on across, or what may not be. */
private sealed interface Wanted<out C, out P> {
    data object Nothing : Wanted<kotlin.Nothing, kotlin.Nothing>

    data object Lost : Wanted<kotlin.Nothing, kotlin.Nothing>

    class Taken<C, P>(val cell: C, val via: P?) : Wanted<C, P>
}

/** The line two planes meet on, null where they are parallel. */
internal fun meetingLine(a: Plane, b: Plane, tolerance: Tolerance): Line? {
    val (n1, n2) = a.frame.z to b.frame.z
    val dir = n1 cross n2
    val len = dir.length
    if (len <= tolerance.angular) return null
    val d1 = n1 dot a.frame.origin
    val d2 = n2 dot b.frame.origin
    val point = ((n2 * d1 - n1 * d2) cross dir) / (len * len)
    return Line(point, dir / len)
}

/** Where [line] crosses [plane], by its parameter; null where it runs along it. */
internal fun crossing(line: Line, plane: Plane, tolerance: Tolerance): Double? {
    val rate = line.direction dot plane.frame.z
    if (abs(rate) <= tolerance.angular) return null
    return -plane.signedDistance(line.origin) / rate
}

/**
 * [face] of [body] carried [by], made by [Reimprint]: the faces round it meeting anew as they then do. Null where it is
 * not found so, where the face is not among the faces made on its moved surface, or where it is not sound.
 */
internal fun reimprinted(body: Body, face: Face, by: Vec3, tolerance: Tolerance): Body? {
    val worked = tolerance.over(body)
    // The faces that run smoothly into it go with it, as the moves of it alone carry them ([carriedWith]); a round that
    // would be made anew between it and a face it parts from is made so, as the move of it alone makes it ([ShiftMove]).
    val carried = carriedWith(body, face, by, worked)
    // A face in pieces on one surface, as a flank cut where two roots cross, moves whole: every piece touching it goes too.
    val anew = carried.anew.mapTo(LinkedHashSet()) { it.face }
    val pieces = LinkedHashSet(listOf(face) + carried.whole)
    val scope = JunctionScope(body)
    var added: Collection<Face> = pieces
    val seen = mutableSetOf<Vertex>()
    while (added.isNotEmpty()) {
        val corners = added.flatMap { it.edges }.flatMap { listOf(it.startVertex, it.endVertex) }.filter(seen::add)
        added = scope.touching(corners).filter { other ->
            other !in pieces && other.forward == face.forward &&
                other.edges.firstOrNull()?.let { face.surface.coincidesWith(other.surface, worked, it.midpoint) } == true
        }.sortedWith(body.inBodyOrder)
        pieces.addAll(added)
    }
    // A face that stays and runs smoothly into one carried, but not along the way it goes, would be parted from it.
    val along = by.normalized() * body.bounds.size.length
    val facesOf = body.facesOf
    val parted = pieces.any { piece ->
        piece.edges.any { edge ->
            facesOf.getValue(edge).any { other ->
                other !in pieces && other.name !in anew && smoothAlong(edge, piece, other, worked) &&
                    !other.surface.runsAlong(along, worked, edge.midpoint)
            }
        }
    }
    if (parted) return null
    val shift = ShiftMove(pieces.mapTo(LinkedHashSet()) { it.name }, by, worked, body.bounds.size.length, anew = carried.anew)
    val remade = body.facesCalledAny(anew)
    // A round that cannot be made anew leaves the move refused as it was; one that turns inside out is not a face this
    // arrangement can keep facing as it did.
    val surfaces = outcomeOf { (pieces + remade).associateWith(shift::surfaceOf) }.orNull()
        ?.takeIf { remade.all { shift.forwardOf(it) == it.forward } } ?: return null
    val smoothly = { edge: Edge, a: Face, b: Face ->
        outcomeOf { shift.smooth(edge, a, b, edge.startVertex.position, edge.endVertex.position) }.orNull()
    }
    // Where meeting the faces afresh finds no sound result, they are met along the curves they touched along first.
    // A flat face pushed in takes material and pulled out adds it: a result the other way has met the faces round
    // something else, as across the gap between two teeth, not the move asked for.
    val sound = { made: Body? ->
        made?.takeIf { goesTheWay(body, it, face, by, worked) && BodyCheck.soundSince(it, listOf(body), tolerance) }
    }
    val afresh = Reimprint(body, surfaces, worked, smoothly = smoothly)
    return sound(afresh.result())
        ?: if (afresh.touched) sound(Reimprint(body, surfaces, worked, smoothly = smoothly, touchingFirst = true).result()) else null
}

/**
 * Whether [made], [body] with flat [face] carried [by], holds less where the face went in and more where it went out, to
 * within a sheet of the resolution over the body. A curved face's move may take and add both, and is not asked.
 */
private fun goesTheWay(body: Body, made: Body, face: Face, by: Vec3, tolerance: Tolerance): Boolean {
    if (face.surface !is Plane) return true
    val way = by dot face.normalAt(face.edges.first().midpoint)
    val size = body.bounds.size.length
    return MassProperties.taken(made, body, face.bounds) * sign(way) >= -tolerance.linear * size * size
}

/** How many times a face carried anew had how far it moved measured, over the process's life: counted, never timed. */
internal object ReimprintWork {
    var closePoints = 0L
    var stopPoints = 0L

    /** The times faces were carried anew. */
    var runs: Long = 0L

    /** The times how far a face moved was measured: at most once a face each run. */
    var measured: Long = 0L

    /** The times a corner was asked whether the move reaches it. */
    var reachedAsked: Long = 0L

    /** The overlapping sheet pairs examined for meeting curves. */
    var sheetPairs: Long = 0L

    /** The candidate points checked against rim edges while splitting rims. */
    var rimPointChecks: Long = 0L
}

internal class ReimprintPoints(rim: List<Vertex>, private val tol: Double) {
    private val vertices = ArrayList(rim)
    private var levels = BoxLevels.of(vertices.indices.toList(), ::box)

    private fun box(i: Int): Aabb = vertices[i].position.let { Aabb(it, it) }

    fun at(p: Vec3): Vertex {
        val point = Aabb(p, p)
        val close = levels.where({ it.distanceTo(point) <= tol }) { true }
        ReimprintWork.closePoints += close.size
        // The rim can have distinct vertices within tolerance. The first one laid still wins.
        close.minOrNull()?.let { return vertices[it] }
        val vertex = Vertex(p)
        vertices += vertex
        levels = levels.carried(listOf(vertices.lastIndex), ::box) { true }
        return vertex
    }

    fun along(region: Aabb, loop: Aabb?): List<Vertex> {
        val hits = if (loop == null) {
            levels.meeting(region.grown(tol), 0.0) { true }
        } else {
            levels.where({ it.distanceTo(loop) <= tol }) { true }
        }
        ReimprintWork.stopPoints += hits.size
        return hits.sorted().map(vertices::get)
    }

    fun atRim(region: Aabb): List<Vertex> = levels.meeting(region, tol) { true }.sorted().map(vertices::get)
}

internal class JunctionScope(
    body: Body,
    private val at: (Vertex) -> List<Face> = { body.facesAt[it].orEmpty() },
    val crossing: (Aabb) -> List<Face> = { body.facesMeeting(it, 0.0) },
) {
    fun touching(corners: Collection<Vertex>): Set<Face> = corners.flatMapTo(mutableSetOf(), at)
}
