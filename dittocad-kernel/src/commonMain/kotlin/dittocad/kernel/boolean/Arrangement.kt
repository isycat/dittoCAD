package dittocad.kernel.boolean

import dittocad.kernel.Tasks
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.about
import dittocad.kernel.diagnostics.ambientGoing
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.wanting
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.FacePair
import dittocad.kernel.geometry.FaceSide
import dittocad.kernel.geometry.Follow
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meet
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.Wanted
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.closings
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.intersectAside
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.geometry.onto
import dittocad.kernel.geometry.remember
import dittocad.kernel.geometry.remembered
import dittocad.kernel.geometry.runsOn
import dittocad.kernel.geometry.runsOnPast
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.geometry.unshared
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.rollingContact
import dittocad.numbers.Message
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sin

/**
 * Imprints two solids on each other: every edge split where the other solid's boundary crosses it, and every face given
 * the curves along which the other solid's faces cross it. Intersections are found in order of dimension (vertex on
 * vertex, vertex on edge, edge through face, face through face), and every point found is unified within tolerance with
 * those found before, so one crossing found from several faces is one vertex. A solid's own vertices and edges are one
 * only as nearly as [own] allows, the tolerance the work was asked at: where the solids are worked on more coarsely,
 * for the accuracy of a file, that joins what one solid meets of the other, and not a solid's own short edge to a point.
 */
internal class Arrangement(
    private val target: Body,
    tool: Body,
    private val tolerance: Tolerance,
    private val own: Tolerance = tolerance,
    private val going: () -> Boolean = ambientGoing() ?: { true },
    private val split: Tasks = Tasks.ONE_BY_ONE,
    near: FacesNear? = null,
) {
    private val fit = maxOf(target.fit, tool.fit)
    private val vertices = VertexTable(tolerance)
    private val registry by lazy { EdgeRegistry(tolerance, own, strays) }
    private val canonical: Map<Vertex, Vertex> = run {
        val (ofTarget, ofTool, toolReach) = unifiedOwn(target, tool, vertices, own)
        val corners = corners(ofTool, edgesAt(target, ofTarget), edgesAt(tool, ofTool), tolerance)
        // Each of the tool's is looked for among the target's before any is added: none is taken for another of the tool's.
        val met = ofTool.values.distinct().associateWith { vertices.find(it.position) ?: corners[it] ?: it }
        met.values.forEach { vertices.unify(it, toolReach) }
        ofTarget + ofTool.mapValues { (_, stood) -> met.getValue(stood) }
    }
    private val ownVertices = OwnVertices(target, tool, canonical, own)

    /** Both solids' corners, each with the edges leaving it, looked up as far as a point may lie off one and stand at it. */
    private val cornerTable = VertexTable(tolerance.copy(linear = tolerance.linear * CORNER_REACH)).also { table ->
        canonical.values.distinct().forEach { table.unify(it, 0.0) }
    }
    private val leavingCorners: Map<Vertex, List<Way>> = (edgesAt(target, canonical).entries + edgesAt(tool, canonical).entries)
        .groupBy({ it.key }, { it.value }).mapValues { (_, edges) -> edges.flatten() }

    /** The corner of either solid [p] cannot be told from ([atCorner]), where it lies further off it than the tolerance. */
    private fun cornerAt(p: Vec3): Vertex? = cornerTable.find(p)?.takeIf { atCorner(p, it, leavingCorners[it].orEmpty(), tolerance) }

    private val meetingReach = Booleans.reachOf(target, tool, tolerance)
    private val met = overlapping(target.faces, tool.faces, tolerance.linear, Face::extent, Face::extent) { face, other ->
        near?.mayMeet(face, other) != false && !supportsApart(face, other, meetingReach)
    }

    /** The faces either side of each edge of either solid. */
    private val edgeFaces: Map<Edge, List<Face>> = target.facesOf + tool.facesOf

    /** Where a face of one solid and one of the other meet, where their surfaces touch along a curve ([touchingMeeting]). */
    private val touchingMeetings = LinkedHashMap<Pair<Face, Face>, SurfaceIntersection.Curves?>()

    /** Where a blend face touches a face of the other solid along a shared tangent edge. */
    private val tangentContacts = TangentContacts(edgeFaces, tolerance, fit)

    /** Names of planar faces matched to a flat B-spline face within the operands' file fit ([flatOnPlane]). */
    val flatPlaneNames: Set<FaceName> by lazy { flatPlaneNamesOf(met, tolerance, fit) }

    /**
     * Each face of the tool that is a face of the target too, on one surface with one boundary over one region, with the
     * target's: its twin, however far a file's edges lie off it. Where one solid holds the other's face, the pairs it makes with the other's faces are pairs of
     * one solid's own faces, which meet only on their boundaries, so nothing is traced for them: a solid Booleaned with
     * itself, or with a copy holding faces of its own, met as a solid of B-spline faces meets its tangent neighbours,
     * along their shared edges, takes minutes for nothing.
     */
    private val twins: Map<Face, Face> = met.filter { (face, other) ->
        whileWanted(going)
        twinned(face, other)
    }.associate { (face, other) -> other to face }
    private val twinOfTarget: Map<Face, Face> = twins.entries.associate { (tool, target) -> target to tool }

    /** How far each of a file's loose edges strays off its faces ([Body.looseness]). */
    private val strays = target.looseness + tool.looseness
    private val splineRims = SplineRims(own, tolerance, edgeFaces, strays)

    /** How far each face reaches past its surface's border ([reachPast]), found once each. */
    private val reachesPast = LinkedHashMap<Face, Double>()

    /**
     * The vertices where an edge crosses a face shallowly, with how far along the edge where it lies off its own faces
     * may move the crossing: as far as it lies off (the tolerance, or a file's loose edge's stray) over the sine of the
     * angle it crosses at. A gear's tooth edge running along the other's flank a fifth of a micron off its own faces
     * crosses it at a third of a degree, tens of microns from where the curves through it pass; a cowling's edge a tenth
     * of a nanometre off its face, crossing a carriage's face drawn three hundredths of a degree from it, is a quarter of
     * a micron from where the curve of the two faces crosses it.
     */
    private val crossedShallowly = LinkedHashMap<Vertex, MutableList<Slide>>()

    private val passages = Passages(edgeFaces, own, tolerance, fit)

    val corners = CornerCuts(own, tolerance, canonical)

    /** How far along [edge] the point where it crosses a face may slide ([along]). */
    private class Slide(val edge: Edge, val along: Double)

    /** The target's edges and the tool's with the faces of the other their boxes meet ([crossings]), but those the edges' solid shares. */
    private val crossedByTarget = crossing(target, tool, twins.keys, tolerance.linear, meetingReach)
    private val crossedByTool = crossing(tool, target, twinOfTarget.keys, tolerance.linear, meetingReach)

    /** The faces of the solids, on this thread, as their surfaces' parameters hold them ([followOf]): made before any is asked. */
    private val sides = LinkedHashMap<Face, Sided>()

    /**
     * The cells of space this thread tells hold no point of a face ([FaceCells]). Made before anything worked out ahead
     * ([contacts], [ahead]) as the arrangement is made, whose first piece reads them.
     */
    private val cells by lazy { FaceCells(tolerance, ::reachAlong) }

    /**
     * Where each edge crosses the searched faces its box meets, worked out ahead as [ahead] is: the parameters along
     * the edge, taken as [crossings] comes to the pair. A cowling's thread edges crossing its coupler's thread faces
     * took a seventh of their collision.
     */
    private val contacts: Map<Pair<Edge, Face>, Result<List<Double>>> = run {
        if (!split.sideBySide || split.width < 2) return@run emptyMap()
        val asks = (crossedByTarget + crossedByTool).filter { (_, face) -> face.surface.isSearched }
        if (asks.size < 2) return@run emptyMap()
        val found = sharedOut(asks) { (edge, face), own ->
            curveSurfaceContact(own.curveOf(edge), edge.start, edge.end, own.surfaceOf(face), splineRims.precision(edge, face)).parameters
        }
        asks.zip(found).mapNotNull { (ask, answer) -> answer?.let { ask to it } }.toMap()
    }

    /**
     * What [work] gives for each of [asks], in their order, shared out among [split]'s pieces ([sharedOut]): each
     * works on surfaces and curves of its own ([Own]): the first piece, on the asking thread, on the very ones, the
     * others on copies ([unshared]). A surface or curve keeps what its searches found, and two threads never share one.
     * An answer is raised again where it is taken, and null for an ask after one whose answer [ends] the work.
     */
    private fun <A, R> sharedOut(asks: List<A>, ends: (R) -> Boolean = { false }, work: (A, Own) -> R): List<Result<R>?> {
        val owns = List(minOf(split.width, asks.size)) { Own(copies = it > 0) }
        return sharedOut(split, asks, ends) { ask, piece -> wanting(going) { work(ask, owns[piece]) } }
    }

    /**
     * The surfaces, curves and faces one piece of [sharedOut] works on: the faces' and edges' own, or [copies] of its own,
     * and the cells it tells hold no point of a face ([FaceCells]).
     */
    private inner class Own(val copies: Boolean) {
        private val surfaces = LinkedHashMap<Face, Surface>()
        private val curves = LinkedHashMap<Edge, Curve>()
        private val faces = LinkedHashMap<Face, Face>()
        private val edges = LinkedHashMap<Edge, Edge>()
        private val ofCopies = LinkedHashMap<Edge, Edge>()

        val cells: FaceCells = if (copies) FaceCells(tolerance) { reachAlong(ofCopies[it] ?: it) } else this@Arrangement.cells

        /** Its faces as their surfaces' parameters hold them ([sideOf]), each seen once: the arrangement's own on its faces. */
        val sides: MutableMap<Face, Sided> = if (copies) LinkedHashMap() else this@Arrangement.sides

        fun surfaceOf(face: Face): Surface = if (copies) surfaces.getOrPut(face) { face.surface.unshared() } else face.surface

        fun curveOf(edge: Edge): Curve = if (copies) curves.getOrPut(edge) { edge.curve.unshared() } else edge.curve

        /** [face] on this piece's own surface, bounded by edges on its own curves. */
        fun faceOf(face: Face): Face = if (!copies) {
            face
        } else {
            faces.getOrPut(face) {
                val loops = face.loops.map { loop -> Loop(loop.coedges.map { Coedge(edgeOf(it.edge), it.forward) }) }
                Face(surfaceOf(face), face.forward, loops, face.name, face.origins)
            }
        }

        private fun edgeOf(edge: Edge): Edge = edges.getOrPut(edge) {
            Edge(curveOf(edge), edge.start, edge.end, edge.startVertex, edge.endVertex).also { ofCopies[it] = edge }
        }
    }

    private val splits = (splitsAtVertices(target, tool) + splitsAtVertices(tool, target))
        .plus(crossings(crossedByTarget).let { it + alongside(it, tool) })
        .plus(crossings(crossedByTool).let { it + alongside(it, target) })
        .plus(acrossOneSurface())
        .groupBy({ it.edge }, { it.vertex to it.at })
        .mapValues { (_, stops) -> stops.toMap() }
    private val pieces = target.edges.associateWith { cutIntoPieces(it, target) } + tool.edges.associateWith { cutIntoPieces(it, tool) }

    /**
     * The vertices on a file's loose edges ([Body.looseness]): one where such an edge is crossed lies as far off the
     * faces either side of the edge as the edge does, and a curve where those faces meet another passes it further off
     * still where they meet at a tangent, as a wall meets its round. A curve stops at one within [LOOSEST_FIT], or
     * [TANGENT_REACH] times as far as its edge lies off where that is further: a NIST part's round written 27 microns
     * off its wall is passed 66 microns off where a floor crosses the seam.
     */
    private val loose: Map<Vertex, Double> = LinkedHashMap<Vertex, Double>().also { loose ->
        strays.forEach { (edge, by) ->
            // As far as the edge lies off, as a tangent meeting carries it, and no nearer than LOOSEST_FIT.
            val within = maxOf(LOOSEST_FIT, by * TANGENT_REACH)
            pieces.getValue(edge).flatMap { listOf(it.startVertex, it.endVertex) }.forEach { loose[it] = maxOf(loose[it] ?: 0.0, within) }
        }
    }

    /** How far each corner of either solid stands off the ends of its own edges' curves, where a file writes it so. */
    private val standing: Map<Vertex, Double> = (target.edges + tool.edges)
        .flatMap { listOf(it.startVertex to it.curve.point(it.start), it.endVertex to it.curve.point(it.end)) }
        .groupBy({ canonical.getValue(it.first) }, { it.second })
        .mapValues { (vertex, ends) -> ends.maxOf(vertex.position::distanceTo) }

    /**
     * Each vertex a curve stopped at further off than the tolerance, with how far: the cut's edge ends there that far
     * from its vertex, as a file's tolerant vertex holds the ends of edges that miss it, and the result is checked so.
     */
    val loosened: Map<Vertex, Double> get() = stoppedOff

    private val stoppedOff = LinkedHashMap<Vertex, Double>()

    /**
     * The vertices a curve stopped at within the tolerance and yet more than [GAP] off, further than either solid's own
     * edges lie: held where they stand, they would leave the result looser than what it is made of. A vertex less than
     * that off stays where its other edges end exactly: moved, it would lie off every one of them for a gap that is none.
     */
    val looserThanBoth: Set<Vertex> get() = stoppedLooser

    private val stoppedLooser = LinkedHashSet<Vertex>()

    fun missesPlane(body: Body): Boolean = corners.missesPlane(body)

    private val caps = TangentCaps(splits, own, tolerance)
    private val vertexSets = LinkedHashMap<Face, List<Vertex>>()

    /** How far each vertex asked after lies off each face's surface ([offOf]). */
    private val vertexOffs = LinkedHashMap<Face, LinkedHashMap<Vertex, Double>>()
    private val boundaries = LinkedHashMap<Face, List<Edge>>()

    val pairs: Int get() = met.size
    val edgePairs: Int get() = crossedByTarget.size + crossedByTool.size

    /**
     * Where [face] and [other] are asked to meet: within the box both reach, no further past their surfaces' borders than
     * they reach, and, where either surface is searched, only on the two faces ([FaceValue]).
     */
    private fun askOf(face: Face, other: Face): Meet = Meet(
        face.surface,
        other.surface,
        if (passages.barely(face, other) || caps.atRounding(face, other)) own else tolerance,
        overlap(face.extent, other.extent),
        maxOf(reachPast(face), reachPast(other)),
        FacePair(FaceValue(face), FaceValue(other)).takeIf { face.surface.isSearched || other.surface.isSearched },
    )

    /**
     * Where the pairs of faces that are traced meet ([meetingOf]), worked out ahead and shared out among [split]'s
     * pieces ([sharedOut]) where it runs them side by side; none where it does not. Each answer, or the fault raised on
     * the way, is taken as [imprint] comes to its pair, its curves put on the faces' own surfaces ([onto]), so the cuts
     * are the ones made one pair after another. Where a cowling's thread meets its coupler's, 44 traces took 20 seconds
     * one after another, the longest two 5 seconds each.
     */
    private val ahead: Map<Pair<Face, Face>, Result<SurfaceIntersection>> = meetingsAhead()

    private fun meetingsAhead(): Map<Pair<Face, Face>, Result<SurfaceIntersection>> {
        if (!split.sideBySide || split.width < 2) return emptyMap()
        val traced = met.filter { (face, other) ->
            whileWanted(going)
            needsTrace(face, other)
        }
        val all = traced.map { (face, other) ->
            whileWanted(going)
            Ahead(face, other, askOf(face, other), stopsOf(face, other))
        }
        // A meeting this thread keeps is the one asked here would give: it is taken as it is, never worked out again.
        val kept = all.mapNotNull { ask ->
            remembered(ask.on(ask.face.surface, ask.other.surface))?.let { (ask.face to ask.other) to Result.success(it) }
        }.toMap()
        val asks = all.filter { (it.face to it.other) !in kept }
        if (asks.size < 2) return kept
        // A pair whose surfaces' meeting is not found fails the arrangement as it is come to: the pairs after it are
        // never asked. Worked out ahead regardless, a face of the buggy whose meetings are not built met fifty faces at
        // six million basis evaluations each, half again the whole collision search's work at width 1.
        val found = sharedOut(asks, { it.meeting is SurfaceIntersection.Unsupported }) { ask, own ->
            val (a, b) = own.surfaceOf(ask.face) to own.surfaceOf(ask.other)
            val asked = ask.on(a, b)
            val (face, other) = own.faceOf(ask.face) to own.faceOf(ask.other)
            val wanted = asked.within?.let {
                Wanted(it, own.cells.holdsNone(face, other), ask.stops?.let { stops -> followOf(face, other, stops, own.sides) })
            }
            val meeting = if (own.copies) intersectAside(asked, going, wanted) else intersect(asked, wanted, going)
            Met(a, b, meeting)
        }
        // Each piece done, its curves are put on the surfaces themselves here, on the thread that goes on with them.
        return kept + asks.zip(found).mapNotNull { (ask, met) ->
            met?.let { answer ->
                (ask.face to ask.other) to answer.map { it.meeting.onto(it.a, it.b, ask.face.surface, ask.other.surface) }
            }
        }
    }

    /** A meeting worked out on [a] and [b], the faces' own surfaces or copies of them. */
    private class Met(val a: Surface, val b: Surface, val meeting: SurfaceIntersection)

    /** A pair of faces whose surfaces are met ahead, as [asked] of their own surfaces. */
    private class Ahead(val face: Face, val other: Face, val asked: Meet, val stops: List<Vec3>?) {
        /** The meeting asked of surfaces [a] and [b], the faces' own or copies of them. */
        fun on(a: Surface, b: Surface) = asked.copy(a = a, b = b)
    }

    private val cuts = met
        // What cannot be found of where two faces meet is said of the two, at the middle of what they share.
        .flatMap { (face, other) ->
            whileWanted(going)
            about(listOf(face.name, other.name), { overlap(face.extent, other.extent).center }) { imprint(face, other) }
        }

    fun conics(): Map<Edge, List<Face>> = cuts.filter { it.face.surface is Cone }.groupBy(Cut::edge, Cut::face)
        .mapValues { it.value.distinct() }.filterValues { it.size == 2 && touchingMeeting(it[0], it[1]) != null }

    private val interiors = cuts.groupBy({ it.face }, { it.edge }).mapValues { (_, edges) -> edges.toSet() }
    private val cutters = cuts.groupBy({ it.face to it.edge }, { it.by }).mapValues { (_, names) -> names.toSet() }

    /** The edges along which one solid's boundary cuts the other's faces. */
    val cutEdges: Set<Edge> = cuts.mapTo(LinkedHashSet()) { it.edge }

    /** The cuts where a face of each solid passes through the other's, inside both: each has the other solid on one side of it only. */
    private val through = cuts.groupBy({ it.edge }, { it.face }).filterValues { it.distinct().size > 1 }.keys.toMutableSet()
    val throughEdges: Set<Edge> get() = through

    /**
     * The ends of cuts that nothing carries on, each with the face it lies inside and the faces that cut it there: no
     * other cut across the face and no edge of it starts where the cut ends. The cut of a neighbour was not found there.
     */
    fun looseEnds(): List<Pair<Vec3, List<FaceName>>> = interiors.flatMap { (face, across) ->
        val bounding = face.loops.flatMap { loop -> loop.coedges.flatMap(::piecesOf) }.map(Coedge::edge)
        val uses = (across + bounding).flatMap { listOf(it.startVertex, it.endVertex) }.groupingBy { it }.eachCount()
        across.flatMap { edge ->
            listOf(edge.startVertex, edge.endVertex).filter { uses[it] == 1 }
                .map { it.position to listOf(face.name) + cutters[face to edge].orEmpty() }
        }
    }

    /** A point where an edge is to be split, at parameter [at]. */
    private class Split(val edge: Edge, val vertex: Vertex, val at: Double)

    /** An edge lying inside [face] along which the face is to be cut, where face [by] crosses it. */
    private class Cut(val face: Face, val edge: Edge, val by: FaceName)

    /** Whether [edge], one of either solid's, is left whole: one piece, the very edge, between its own corners. */
    fun keepsWhole(edge: Edge): Boolean = pieces[edge]?.singleOrNull()?.edge === edge

    /**
     * The faces [face] falls into once cut by the other solid's boundary. A face nothing cuts, whose every edge is
     * whole and its own, is given back as it is, the very same face.
     */
    fun split(face: Face): List<Face> {
        whileWanted(going)
        if (face !in interiors && face.edges.all(::keepsWhole)) return listOf(face)
        val boundary = unfolded(face)
        val regions = about(face.name, { face.bounds.center }) {
            RegionTracer(face.surface, face.forward, tolerance).trace(boundary, interiors[face].orEmpty(), face.loops)
        }
        through -= splineRims.swallowed(face, interiors[face].orEmpty().filter { it in through }, regions)
        if (regions.size == 1) return listOf(Face(face.surface, face.forward, regions.single(), face.name, face.origins))
        val named = regions.map { loops ->
            val bounding = loops.flatMap { loop -> loop.coedges.flatMap { cutters[face to it.edge].orEmpty() } }
            Face(face.surface, face.forward, loops, pieceName(face.name, bounding), face.origins)
        }
        return disambiguated(named)
    }

    /**
     * The pieces of [face]'s boundary, but for pieces of two of its edges that are one edge, run there both ways: a file's
     * two edges meeting at a hair's angle, the one crossing the far side of the other a few microns from the corner,
     * are split there and their pieces up to the corner are one edge. The face holds nothing between them, and the
     * edge bounds the two faces on their far sides. A seam's own pieces, the one edge round both sides of it, are kept.
     */
    private fun unfolded(face: Face): List<Coedge> {
        val seams = face.loops.flatMap { it.coedges }.groupingBy { it.edge }.eachCount().filterValues { it > 1 }.keys
        val uses = face.loops.flatMap { loop -> loop.coedges.flatMap { use -> piecesOf(use).map { use.edge to it } } }
        val folded = uses.filter { (from, _) -> from !in seams }.groupBy({ it.second.edge }, { it.second.forward })
            .filterValues { ways -> true in ways && false in ways }.keys
        return uses.map { it.second }.filterNot { it.edge in folded }
    }

    fun crossings(face: Face): Set<Edge> = interiors[face].orEmpty()

    fun piecesOf(coedge: Coedge): List<Coedge> {
        val along = pieces.getValue(coedge.edge)
        return if (coedge.forward) along else along.asReversed().map(Coedge::reversed)
    }

    /**
     * How far off [edge] a point may lie and split it: the tolerance, or as far as a file's loose edge strays. A crossing
     * on a flange's edge that runs along a fitted rim half a micron off it splits the rim too, or the cut along the
     * flange's edge and the rim's pieces would end at different points, and the rim's piece beside it would be a second
     * edge between the same places.
     */
    private fun reachAlong(edge: Edge): Double = maxOf(tolerance.linear, strays[edge] ?: 0.0)

    /** Whether [edge] comes within its reach ([reachAlong]) of [point]: its box, which holds every point of it, is asked first. */
    private fun withinReach(edge: Edge, point: Vec3): Boolean {
        val reach = reachAlong(edge)
        if (!edge.bounds.contains(point, reach)) return false
        BooleanWork.neared()
        return edge.distanceTo(point) <= reach
    }

    private fun splitAt(edge: Edge, vertex: Vertex): Split? {
        if (vertex === canonical.getValue(edge.startVertex) || vertex === canonical.getValue(edge.endVertex)) return null
        val t = edge.parameterOf(vertex.position)
        val gap = edge.curve.point(t).distanceTo(vertex.position)
        val ok = (edge.isClosed || (t > edge.start && t < edge.end)) && !ownVertices.blocksSplit(edge, vertex, gap)
        return Split(edge, vertex, t).takeIf { ok && gap <= reachAlong(edge) }
    }

    private fun crossingVertex(edge: Edge, t: Double, point: Vec3): Vertex = endAt(edge, t)
        ?: (vertices.find(point) ?: cornerAt(point))?.takeIf { ownVertices.allowsSnap(edge, it, point) }
        ?: vertices.unify(Vertex(point), own.linear)

    /**
     * Where [points]' vertices split [edges]' edges. One that is a vertex of the edges' own solid splits none: it lies on
     * another of its edges only where that solid touches itself, as it does with no vertex there.
     */
    private fun splitsAtVertices(edges: Body, points: Body): List<Split> {
        val own = edges.vertices.mapTo(LinkedHashSet(), canonical::getValue)
        val others = points.vertices.map(canonical::getValue).distinct().filter { it !in own }
        return overlapping(edges.edges, others, tolerance.linear, Edge::bounds, ::pointBox)
            .mapNotNull { (edge, vertex) ->
                whileWanted(going)
                splitAt(edge, vertex)
            }
    }

    /**
     * Where the points [found], at which one solid's edges cross [faces]' faces, split [faces]' own edges besides those
     * of the face crossed: an edge of that solid lying along the crossing edge within the tolerance there, as two solids'
     * edges round one hole's rim do, each one solid's edge where the hole meets a wall. The crossing edge, passing a
     * fillet's cylinder where it runs within the tolerance of the wall, is split where it leaves that strip, and the edge
     * along it must end there too, or the two are cut into pieces that do not pair.
     */
    private fun alongside(found: List<Split>, faces: Body): List<Split> {
        val points = found.map { it.vertex }.distinct()
        val split = found.mapTo(LinkedHashSet()) { it.edge to it.vertex }
        return overlapping(faces.edges, points, tolerance.linear, Edge::bounds, ::pointBox)
            .filter { it !in split }
            .mapNotNull { (edge, vertex) -> splitAt(edge, vertex) }
    }

    /**
     * Where the edges of two faces on one surface, one of each solid's, cross each other. Each lies on the other's
     * surface all along, so no face it crosses says where it leaves the other face: a ring's whole torus is cut along its
     * widest and narrowest circles, and where it lies in a groove of its torus written in pieces round its axis, each
     * circle was laid whole round a piece holding half of it. A circle or an ellipse lies in a plane, and an edge
     * crosses it where it crosses that plane on it.
     */
    private fun acrossOneSurface(): List<Split> = met
        .filter { (face, other) -> twins[other] !== face && sameSurface(face, other, tolerance, fit) }
        .flatMap { (face, other) -> overlapping(face.edges, other.edges, tolerance.linear, Edge::bounds, Edge::bounds) }
        .distinct()
        .flatMap { (one, two) ->
            whileWanted(going)
            crossingsOf(one, two) + crossingsOf(two, one)
        }

    /** Where [edge] crosses [planar], an edge along a circle or an ellipse, as it crosses the plane that holds it. */
    private fun crossingsOf(edge: Edge, planar: Edge): List<Split> {
        val frame = when (val curve = planar.curve) {
            is Circle -> curve.frame
            is Ellipse -> curve.frame
            else -> return emptyList()
        }
        return curveSurfaceContact(edge.curve, edge.start, edge.end, Plane(frame), tolerance).parameters.flatMap { t ->
            val point = edge.curve.point(t)
            if (planar.distanceTo(point) > reachAlong(planar)) return@flatMap emptyList()
            val vertex = crossingVertex(edge, t, point)
            listOfNotNull(splitAt(edge, vertex), splitAt(planar, vertex))
        }
    }

    /** Where faces split edges, of each of [pairs] of an edge of one solid and a face of the other ([crossing]). */
    private fun crossings(pairs: List<Pair<Edge, Face>>): List<Split> = pairs.flatMap { (edge, face) ->
        whileWanted(going)
        crossings(edge, face)
    }

    /**
     * Where [edge] meets [face]: the edge splits there, and so does any edge of the face it meets on the boundary. A face's
     * boundary is known only as nearly as its loose edges stray: a point of its surface just past one, within that, is on
     * it. A cowling's thread edge lying in a collet's bottom crosses the collet's thread face 36 nanometres past the
     * edge where that face meets the bottom, which strays 87: it leaves the bottom there, and was cut nowhere.
     */
    private fun crossings(edge: Edge, face: Face): List<Split> = crossingsOf(edge, face).flatMap { (t, point) ->
        val where = face.locate(point, tolerance)
        val loosely = { face.edges.any { it in strays && withinReach(it, point) } }
        if (where == Containment.OUTSIDE && !loosely()) return@flatMap emptyList()
        val along = slideAcross(edge, face, t, point)
        val vertex = endWithin(along, edge, t, face.surface) ?: crossingVertex(edge, t, point)
        val shallow = along != null && along > tolerance.linear
        if (shallow) crossedShallowly.getOrPut(vertex) { ArrayList(1) } += Slide(edge, along)
        // A point the face holds within as far as one of its loose edges strays of that edge lies on it as nearly as
        // the file says where the edge is: it splits the edge too.
        val bounding = if (where == Containment.BOUNDARY) face.edges else face.edges.filter { it in strays }
        val met = bounding.filter { withinReach(it, point) }
        val cuts = (listOf(edge) + met).mapNotNull { splitAt(it, vertex) }
        val splitsHere = passages.noted(cuts.map(Split::edge), edge, face, vertex)
        if (shallow && edge !in strays && splitsHere) {
            corners.crossing(edge, face, vertex, along)
        }
        cuts
    }

    /**
     * Where [edge] crosses [face]'s surface, by its parameter and point. Where the surface touches the surface of one of
     * the edge's own faces along a curve, as two meshed bevel gears' cones touch along a line, the edge lies on it as
     * nearly as it lies on that line, and crosses it as flatly as a cube crosses zero: a search along the edge found the
     * crossing anywhere along a millimetre of it, or not at all, and the gears' cuts ended inside faces. There the edge,
     * the meeting of its two faces, crosses the surface where the curves its one face crosses it on (the line they touch
     * on aside: the edge only touches the surface there) cross the other's surface.
     */
    private fun crossingsOf(edge: Edge, face: Face): List<Pair<Double, Vec3>> = when {
        splineRims.onSeam(edge, face) -> curveSurfaceContact(edge.curve, edge.start, edge.end, face.surface, own).parameters
            .map { it to edge.curve.point(it) }
        else -> throughTouching(edge, face) ?: contactsOf(edge, face).map { it to edge.curve.point(it) }
    }

    /** How far along [edge] its crossing of [face] at [t], [point], may slide; null where it is held as nearly as exact work holds it. */
    private fun slideAcross(edge: Edge, face: Face, t: Double, point: Vec3): Double? {
        if (splineRims.onSeam(edge, face) || splineRims.trims(edge, face)) return null
        val sine = abs(edge.curve.derivative(t).normalized() dot face.surface.normal(face.surface.parameters(point)))
        return strays[edge]?.let { slideAt(it, edge, sine) } ?: slideOf(edge, t, face.surface, sine)
    }

    /**
     * Where [edge] crosses [face] by way of the curves along which [face] crosses one of the edge's two faces that it
     * touches besides: null where it touches neither that it meets in closed form, or crosses it nowhere else.
     */
    private fun throughTouching(edge: Edge, face: Face): List<Pair<Double, Vec3>>? {
        val sides = edgeFaces[edge]?.takeIf { it.size == 2 } ?: return null
        if (face.surface.isSearched) return null
        return sides.indices.filter { !sides[it].surface.isSearched }.mapNotNull { k ->
            val crossing = touchingMeeting(sides[k], face)?.let { met -> met.curves - met.touching.toSet() }
            crossing?.takeIf { it.isNotEmpty() }?.flatMap { curve ->
                val (from, to) = spanNear(curve, edge.bounds) ?: return@flatMap emptyList()
                curveSurfaceContact(curve, from, to, sides[1 - k].surface, tolerance).parameters.map(curve::point)
            }
        }.takeIf { it.isNotEmpty() }?.flatten()
            ?.filter { withinReach(edge, it) }
            ?.map { edge.parameterOf(it) to it }
    }

    /** Where [side] and [face] meet, where one's cone touches the other along a line: each pair worked out once. */
    private fun touchingMeeting(side: Face, face: Face): SurfaceIntersection.Curves? {
        val pair = side to face
        if (pair in touchingMeetings) return touchingMeetings[pair]
        val (a, b) = side.surface to face.surface
        val touches = apexOn(a, b, tolerance) || apexOn(b, a, tolerance)
        val met = if (touches) intersect(a, b, tolerance, overlap(side.extent, face.extent)) else null
        return (met as? SurfaceIntersection.Curves)?.takeIf { it.touching.isNotEmpty() }.also { touchingMeetings[pair] = it }
    }

    /** Where [edge] meets [face]'s surface, along the edge: as worked out ahead ([contacts]), or here. */
    private fun contactsOf(edge: Edge, face: Face): List<Double> {
        val known = contacts[edge to face]?.getOrThrow()
            ?: curveSurfaceContact(edge.curve, edge.start, edge.end, face.surface, splineRims.precision(edge, face)).parameters
        return if (known.size == 1 && edge !in strays) passages.chord(edge, face) ?: known else known
    }

    /**
     * How far along [edge] its crossing of [surface] at [t] may slide, the edge lying within the tolerance of its own faces:
     * as far either way as it stays within about the tolerance of the surface, the tolerance over the [sine] of the angle
     * it crosses at, or nearer where it bends away, as an edge does that touches a round. An edge that keeps within half
     * the tolerance of the surface that far does not cross it but lies along it, and its crossing does not slide.
     */
    private fun slideOf(edge: Edge, t: Double, surface: Surface, sine: Double): Double? {
        val speed = edge.curve.derivative(t).length
        if (speed == 0.0) return null
        val off = { a: Double ->
            listOf(t - a / speed, t + a / speed).maxOf { abs(surface.signedDistance(edge.curve.point(it.coerceIn(edge.start, edge.end)))) }
        }
        var along = slideAt(tolerance.linear, edge, sine)
        while (along > tolerance.linear && off(along) > 2 * tolerance.linear) along /= 2
        return along.takeIf { it > tolerance.linear && off(it) >= tolerance.linear / 2 }
    }

    /**
     * The vertex [edge] ends at, where its crossing of [surface] at [t] may [slide] as far as that end and the edge
     * leaves the surface no further between than exact work strays; null for a loose edge, whose end says no more than its
     * crossing.
     */
    private fun endWithin(slide: Double?, edge: Edge, t: Double, surface: Surface): Vertex? {
        if (slide == null || edge.isClosed || edge in strays) return null
        val exact = Tolerance.DEFAULT.linear
        return listOf(edge.start to edge.startVertex, edge.end to edge.endVertex)
            .filter { (end, vertex) ->
                edge.curve.point(end).distanceTo(edge.curve.point(t)) <= slide &&
                    listOf(vertex.position, edge.curve.point((t + end) / 2)).all { abs(surface.signedDistance(it)) <= exact }
            }
            .minByOrNull { (end, _) -> abs(end - t) }
            ?.let { (_, vertex) -> canonical.getValue(vertex) }
    }

    /**
     * The vertex [edge] ends at, where [t] is the parameter its curve ends at: a crossing there is the edge's end, however
     * far a file's vertex stands off where the curve ends. The side of a thread written to end a third of a micron short
     * of its corner was otherwise split there at a vertex of its own, which the cut along the top edge stopped at instead.
     */
    private fun endAt(edge: Edge, t: Double): Vertex? {
        val at = { end: Double -> abs(t - end) * edge.curve.derivative(end).length <= tolerance.linear }
        return when {
            edge.isClosed -> null
            at(edge.start) -> canonical.getValue(edge.startVertex)
            at(edge.end) -> canonical.getValue(edge.endVertex)
            else -> null
        }
    }

    private fun cutIntoPieces(edge: Edge, solid: Body): List<Coedge> {
        val stops = listOf(edge.start to canonical.getValue(edge.startVertex)) +
            splits[edge].orEmpty().entries.map { it.value to it.key }.sortedBy { it.first } +
            (edge.end to canonical.getValue(edge.endVertex))
        return stops.zipWithNext { (from, start), (to, end) ->
            val piece = registry.obtain(edge.curve, from, to, start, end, solid, edge)
            Coedge(piece, runsAlike(piece, edge, (from + to) / 2, start))
        }
    }

    private fun vertexSet(face: Face): List<Vertex> = vertexSets.getOrPut(face) {
        face.edges.flatMap { edge -> pieces.getValue(edge).flatMap { listOf(it.edge.startVertex, it.edge.endVertex) } }.distinct()
    }

    private fun meetingOf(face: Face, other: Face): SurfaceIntersection {
        whileWanted(going)
        (rollingContact(face, other) ?: tangentContacts.find(face, other))?.let { return it }
        val asked = askOf(face, other)
        caps.trace(face, other, asked)?.let { return intersect(it, null, going) }
        val raw = ahead[face to other]?.let { met ->
            // Kept by this thread as the trace asked here would have kept it.
            met.getOrThrow().also { meeting -> if (going()) remember(asked, meeting) }
        } ?: if (together(face, other)) {
            SurfaceIntersection.Coincident
        } else {
            val follow = asked.within?.let { stopsOf(face, other) }?.let { followOf(face, other, it, sides) }
            intersect(asked, asked.within?.let { Wanted(it, cells.holdsNone(face, other), follow) }, going)
        }
        return if (raw is SurfaceIntersection.Unsupported) {
            tangentContacts.fallbackCrossing(face, other) { vertexSet(face) + vertexSet(other) } ?: raw
        } else {
            raw
        }
    }

    /**
     * Where the curves where [face] and [other] meet stop, known before any curve is ([stopCandidates]): the vertices of
     * either face, crossings of edges included, within the box both reach and on both surfaces as nearly as a curve
     * stops at them. Null where the curves are not followed from them ([Follow]): where a point a surface closes to lies
     * there, as a cone's apex, which a curve through it stops at with no vertex to say so, or where an edge of either face
     * lies along the other's surface where they touch, as a blend's edge along the face it rests on ([liesAlong]).
     */
    private fun stopsOf(face: Face, other: Face): List<Vec3>? {
        val shared = face.extent.intersection(other.extent)
        val closing = (face.surface.closings() + other.surface.closings()).any { shared.contains(it.point, tolerance.linear) }
        if (closing || liesAlong(face, other, ::reachAlong) || liesAlong(other, face, ::reachAlong)) return null
        return (vertexSet(face) + vertexSet(other)).distinct().filter { vertex ->
            val reach = reachOf(vertex) * PASSED_BY
            shared.contains(vertex.position, reach) && listOf(face, other).all { offOf(vertex, it) <= reach }
        }.map { it.position }
    }

    /**
     * How far [vertex] lies off [face]'s surface, worked out once: a vertex is asked after against each face it is
     * stopped on, its own included, once for every face either meets, and each asked a whole search of a spline's or an
     * offset wall's nearest.
     */
    private fun offOf(vertex: Vertex, face: Face): Double = vertexOffs.getOrPut(face) { LinkedHashMap() }.getOrPut(vertex) {
        BooleanWork.vertexOffs++
        abs(face.surface.signedDistance(vertex.position))
    }

    /**
     * What the meeting of [face] and [other] is followed from ([Follow]), or null where either face is not seen whole
     * over its surface's parameters. Each face is seen so once, kept in [seen]: a face meets many of the other solid's,
     * as a tyre's each meet a few of its rim's, and was seen again for each, the most of the rim's collision with its tyre.
     */
    private fun followOf(face: Face, other: Face, stops: List<Vec3>, seen: MutableMap<Face, Sided>): Follow? {
        val sides = listOf(face, other).map { seen.getOrPut(it) { Sided(sideOf(it, strays, tolerance, going)) }.side ?: return null }
        return Follow(stops, sides)
    }

    /** A face as its surface's parameters hold it, or null where it is not seen whole so ([sideOf]): kept either way. */
    private class Sided(val side: FaceSide?)

    /**
     * How far [face] reaches past its surface's border, if it has one: its edges as far as they lie out there and stray
     * off it, and the tolerance. A curve of its surface further out than that is no curve of the face, and is not sought.
     */
    private fun reachPast(face: Face): Double = reachesPast.getOrPut(face) {
        val out = face.edges.maxOfOrNull { edge -> edgePast(face.surface, edge, tolerance.linear) + (strays[edge] ?: 0.0) } ?: 0.0
        out + tolerance.linear
    }

    /**
     * What was found where [face] and [other] meet, for a failure to say why one was not cut along it: each curve of
     * their surfaces with its stops, where the middle of each stretch between two of them lies in either face, and how
     * near it passes the nearest point it does not stop at. Curves found alike are said once. The middles are given with it.
     */
    fun meetingSaid(face: Face, other: Face): Pair<Message, List<Vec3>> {
        if (passages.apart(face, other)) return Message.of("they lie either side of a plane") to emptyList()
        return when (val meeting = meetingOf(face, other)) {
            SurfaceIntersection.Coincident -> Message.of("they lie on one surface") to emptyList()
            is SurfaceIntersection.Unsupported -> Message.of(meeting.reason) to emptyList()
            is SurfaceIntersection.Curves ->
                alikeSaid((meeting.curves - meeting.touching.toSet()).map { curveSaid(it, face, other, meeting.crossings) })
        }
    }

    private fun curveSaid(curve: Curve, face: Face, other: Face, crossings: List<Vec3>): CurveSaid {
        val stops = stopsOn(curve, face, other, crossings)
            ?: return CurveSaid("a closed curve with no stop", null, listOf(curve.point(0.0)))
        val middles = stops.zipWithNext { (from, _), (to, _) -> curve.point((from + to) / 2) }
        val lying = stops.zipWithNext { (_, start), (_, end) -> start to end }.zip(middles) { (start, end), middle ->
            val within = sectionFit(curve, start, end, face, other)
            val a = lies(lying(face, middle, start, end, within))
            val b = lies(lying(other, middle, start, end, within))
            "$a ${face.name} and $b ${other.name}"
        }
        val between = lying.distinct().takeIf { it.isNotEmpty() }?.joinToString(prefix = ", between them ").orEmpty()
        val passed = stopCandidates(curve, face, other, crossings).map { it.position }
            .map { curve.point(curve.parameter(it)).distanceTo(it) }.filter { it > tolerance.linear }.minOrNull()
        val count = stops.size - if (curve.period == null) 0 else 1
        return CurveSaid("a curve with $count stops$between${endsSaid(curve, face, other, tolerance)}", passed, middles)
    }

    private fun imprint(face: Face, other: Face): List<Cut> {
        whileWanted(going)
        // A face the solids share is cut by nothing the other holds of it: their boundaries are one.
        if (twins[other] === face || passages.apart(face, other) || ownPair(face, other)) return emptyList()
        return when (val meeting = meetingOf(face, other)) {
            SurfaceIntersection.Coincident -> overlap(face, other) + overlap(other, face)
            is SurfaceIntersection.Unsupported -> fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                meeting.reason,
                at = listOf(face.bounds.center, other.bounds.center),
                faces = listOf(face.name, other.name),
                remedy = "keep the two faces apart, or wait for general surface intersection",
            )
            // Where the surfaces only touch, the curve parts nothing on either face, so neither is cut along it.
            is SurfaceIntersection.Curves -> (meeting.curves - meeting.touching.toSet()).flatMap {
                whileWanted(going)
                stillWanted()
                section(it, face, other, meeting.crossings)
            }
        }
    }

    private fun together(face: Face, other: Face): Boolean =
        sameSurface(face, other, tolerance, fit) || laidTogether(face, other, tolerance)

    private fun needsTrace(face: Face, other: Face): Boolean =
        (face.surface.isSearched || other.surface.isSearched) && twins[other] !== face && !passages.apart(face, other) &&
            !ownPair(face, other) && !together(face, other) &&
            rollingContact(face, other) == null && tangentContacts.find(face, other) == null && caps.sheet(face, other) == null

    /** Whether [face] of the target and [other] of the tool are two faces of one solid, by the twin either has in the other solid. */
    private fun ownPair(face: Face, other: Face): Boolean =
        twins[other]?.let { it !== face } == true || twinOfTarget[face]?.let { it !== other } == true

    /** Whether [face] of the target and [other] of the tool are one face: one surface, one boundary, one region. */
    private fun twinned(face: Face, other: Face): Boolean {
        if (!face.surface.coincidesWith(other.surface, tolerance, face.edges.first().startVertex.position)) return false
        val corners = { of: Face -> of.edges.flatMapTo(LinkedHashSet()) { listOf(canonical[it.startVertex], canonical[it.endVertex]) } }
        val middles = { of: Face -> of.edges.map { it.midpoint } }
        val alike = { a: List<Vec3>, b: List<Vec3> -> a.all { p -> b.any { it.distanceTo(p) <= tolerance.linear } } }
        if (corners(face) != corners(other) || !alike(middles(face), middles(other)) || !alike(middles(other), middles(face))) return false
        val inner = outcomeOf { other.interiorPoints().firstOrNull() }.orNull() ?: return false
        return face.locate(inner, tolerance) == Containment.INSIDE
    }

    /** Edges of [other] that lie inside [face], where the two faces share a surface. */
    private fun overlap(face: Face, other: Face): List<Cut> = other.edges
        .flatMap { pieces.getValue(it) }
        .map(Coedge::edge)
        .filter {
            whileWanted(going)
            face.locate(it.midpoint, tolerance) == Containment.INSIDE
        }
        .map { Cut(face, it, other.name) }

    /**
     * The pieces of [curve] inside both faces, between the points where either face's boundary meets it. A closed curve
     * that meets neither face's boundary is cut whole or not at all.
     */
    private fun section(curve: Curve, face: Face, other: Face, crossings: List<Vec3>): List<Cut> {
        whileWanted(going)
        stillWanted()
        return stopsOn(curve, face, other, crossings)?.zipWithNext()?.flatMap { (from, to) ->
            whileWanted(going)
            stillWanted()
            span(curve, from, to, face, other)
        } ?: closedSection(curve, face, other)
    }

    /**
     * Where [curve] stops, in its order: at the points where either face's boundary meets it, a closed curve's first
     * given again a turn on, and null for a closed curve with none. Only those within both faces' bounds count: a piece
     * through one beyond them is outside a face all along, so leaving it out changes nothing.
     */
    private fun stopsOn(curve: Curve, face: Face, other: Face, crossings: List<Vec3>): List<Pair<Double, Vertex>>? {
        // Where an end stops beside more than one vertex, the nearest takes it.
        val passed = stopCandidates(curve, face, other, crossings).flatMap {
            whileWanted(going)
            stopsAt(curve, it, face, other)
        }
            .groupBy(Stop::t).map { (_, alike) -> alike.minBy(Stop::off) }.sortedBy { it.t }
        val stops = oncePerPlace(curve, passed)
            .onEach {
                if (it.off > tolerance.linear) stoppedOff[it.vertex] = maxOf(stoppedOff[it.vertex] ?: 0.0, it.off)
                val splineGap = own.linear < tolerance.linear && it.off > own.linear && face.openSpline && other.openSpline
                if (it.off > maxOf(fit, GAP) || splineGap) stoppedLooser += it.vertex
                if (curve is Line && it.off > own.linear && it.off <= tolerance.linear) {
                    corners.stop(face, other, it.vertex, standing[it.vertex])
                }
            }
            .map { it.t to it.vertex }
        val period = curve.period
        return when {
            period == null -> stops
            stops.isEmpty() -> null
            else -> stops + (stops.first().first + period to stops.first().second)
        }
    }

    /** Where [curve] may stop: the vertices of both faces within the bounds they share, the [crossings], and points a surface closes to. */
    private fun stopCandidates(curve: Curve, face: Face, other: Face, crossings: List<Vec3>): List<Vertex> {
        val shared = face.extent.intersection(other.extent)
        // A file's loose vertex lies as far outside the faces' boxes as off their surfaces.
        val beyondFace = corners[face]
        val beyondOther = corners[other]
        val near = (vertexSet(face) + vertexSet(other)).filter {
            it !in beyondFace && it !in beyondOther && shared.contains(it.position, reachOf(it))
        }
        // A curve through a point a surface closes to, as two lines of a cone through its apex, leaves a face holding it
        // there with no edge to say so: it stops there too.
        val closing = (face.surface.closings() + other.surface.closings()).map { it.point }
            .filter { shared.contains(it, tolerance.linear) && curve.point(curve.parameter(it)).distanceTo(it) <= tolerance.linear }
        return (near + (crossings + closing).map(vertices::at)).distinct()
    }

    /**
     * How far off a curve may pass [vertex] and stop there: the tolerance, or further at a file's loose vertex, as far as
     * the crossing of an edge there may slide along it.
     */
    private fun reachOf(vertex: Vertex): Double = maxOf(heldAt(vertex), crossedShallowly[vertex]?.maxOf { it.along } ?: 0.0)

    /** How far off a curve may pass [vertex] and stop there wherever it passes: the tolerance, or further at a file's loose vertex. */
    private fun heldAt(vertex: Vertex): Double = maxOf(tolerance.linear, loose[vertex] ?: 0.0)

    /**
     * How far off [vertex] [curve] may pass it and stop there: as [heldAt], or as far as the crossing of an edge there
     * may slide along it, where the curve comes by that edge within that slide: the crossing lies on the edge's course,
     * as near as the edge lies off its faces, and only a curve through it is stopped at it. One a millimetre beside
     * the edge all along, as where the far side of a flange level with the edge meets the face, passes it by. Only a
     * slide further than [heldAt] may hold the curve further, and the furthest that comes by holds it: they are asked
     * furthest first, and none after the first that comes by. Every slide asked, each in turns of nearest points along
     * two curves, was a seventh of a collision search among a printhead's parts.
     */
    private fun heldFrom(vertex: Vertex, curve: Curve, near: Vec3): Double {
        val held = heldAt(vertex)
        return crossedShallowly[vertex].orEmpty().filter { it.along > held }.sortedByDescending { it.along }
            .firstOrNull { slide -> comesBy(curve, near, slide, vertex) }?.along ?: held
    }

    /**
     * Whether [curve] comes within reach of [slide]'s edge, within the slide of [vertex]: within the tolerance, or the
     * reach of a file's loose edge's own crossings. The nearest points of the two are found from [near] by turns, each
     * the nearest on one to the last on the other.
     */
    private fun comesBy(curve: Curve, near: Vec3, slide: Slide, vertex: Vertex): Boolean {
        val edge = slide.edge
        val reach = strays[edge]?.let { maxOf(LOOSEST_FIT, it * TANGENT_REACH) } ?: tolerance.linear
        var across = edge.curve.point(edge.parameterOf(near))
        repeat(NEAREST_TURNS) {
            BooleanWork.turned()
            val on = curve.point(curve.parameter(across))
            // The edge's point nearest the curve's is both how near they come and where the next turn starts from.
            val next = edge.curve.point(edge.parameterOf(on))
            if (next.distanceTo(on) <= reach) return on.distanceTo(vertex.position) <= slide.along + reach
            // Turns that come back to the point they started from come to it again and again: the curves come no nearer.
            if (next == across) return false
            across = next
        }
        return false
    }

    /**
     * Where [curve], where [face] and [other] meet, passes [vertex]: both ends of a branch that leaves a touching point and
     * comes back to it, else the nearest point.
     */
    private fun stopsAt(curve: Curve, vertex: Vertex, face: Face, other: Face): List<Stop> {
        val ends = endsAt(curve, vertex, tolerance.linear)
        if (ends.isNotEmpty() || passesBy(curve, vertex, face, other)) return ends
        val t = curve.parameter(vertex.position)
        val near = curve.point(t)
        val off = near.distanceTo(vertex.position)
        val exact = own.linear < tolerance.linear && face.openSpline && other.openSpline
        val from = heldAt(vertex).takeIf { off <= it || exact } ?: heldFrom(vertex, curve, near)
        if (off > heldAt(vertex) && off <= from &&
            splineRims.shallowEnd(curve, face, other, vertex.position) { canonical[it] === vertex }
        ) {
            return emptyList()
        }
        val reached = off <= from || onBoth(face.surface, other.surface, vertex, from, near)
        val onItsFaces = off <= tolerance.linear || onTheirSurfaces(vertex, from, face, other)
        return if (reached && onItsFaces) listOf(Stop(t, vertex, off)) + endsBack(curve, vertex, t, face to other) else emptyList()
    }

    /** The other places beside [vertex], passed at [t], where [curve] ends as it comes back to it. */
    private fun endsBack(curve: Curve, vertex: Vertex, t: Double, faces: Pair<Face, Face>): List<Stop> {
        val heldTo = { end: Vec3 -> if (end.distanceTo(vertex.position) <= reachOf(vertex)) heldFrom(vertex, curve, end) else 0.0 }
        val past = { end: Vec3 ->
            faces.toList().any { it.locate(end, tolerance) == Containment.OUTSIDE } ||
                (end.distanceTo(vertex.position) <= tolerance.linear && caps.sheet(faces.first, faces.second) != null)
        }
        return endsBeside(curve, vertex.position, t, heldTo, past).map { (end, off) -> Stop(end, vertex, off) }
    }

    /**
     * Whether a traced [curve] has nothing to do with [vertex]. A piece's curve that runs on past its surface's crease,
     * beside the point the surface closes to, comes by a vertex out there that is none of its own. A vertex further off
     * either surface than the curve may pass it is passed by too, and the curve is not followed to it: a blend cutter's
     * ruled lid round a corner, carried on past its rulings' reach towards the corner's axis, narrows to a point there
     * that Newton's steps do not settle near, and its curve with a floor round was lost there.
     */
    private fun passesBy(curve: Curve, vertex: Vertex, face: Face, other: Face): Boolean {
        if (curve !is IntersectionCurve) return false
        val held = reachOf(vertex)
        return curve.runsOnPast(vertex.position, held) ||
            listOf(face, other).any { abs(it.surface.signedDistance(vertex.position)) > held * PASSED_BY }
    }

    /**
     * Whether [vertex], which a curve where [face] and [other] meet passes further off than the tolerance, lies on both
     * their surfaces: as far off one as it is [held], where it lies on the face's boundary, else as far as a file's
     * corner stands off its own edges ([standing]) or the tolerance. A thread's loose seam crossing a cowling's side
     * 19 microns above the cowling's bottom crosses it on the side and not on the bottom: the curve where the bottom
     * meets the thread passes that crossing 13 to 40 microns off and does not stop there.
     */
    private fun onTheirSurfaces(vertex: Vertex, held: Double, face: Face, other: Face): Boolean = listOf(face, other).all {
        val allowed = if (vertex in vertexSet(it)) held else maxOf(tolerance.linear, standing[vertex] ?: 0.0)
        abs(it.surface.signedDistance(vertex.position)) <= allowed
    }

    /** A closed section curve that meets neither face's boundary lies wholly inside both faces or outside one. */
    private fun closedSection(curve: Curve, face: Face, other: Face): List<Cut> {
        whileWanted(going)
        stillWanted()
        val probe = curve.point(0.0)
        if (face.locate(probe, tolerance) != Containment.INSIDE) return emptyList()
        whileWanted(going)
        stillWanted()
        if (other.locate(probe, tolerance) != Containment.INSIDE) return emptyList()
        val vertex = vertices.at(probe)
        val edge = registry.obtain(curve, 0.0, checkNotNull(curve.period), vertex, vertex)
        return listOf(Cut(face, edge, other.name), Cut(other, edge, face.name))
    }

    /**
     * Where the [middle] of a stretch of a curve from [start] to [end] lies in [face]. It is on the face's boundary only
     * where a piece of an edge runs between the two through it. A stretch across the face from one edge to another, no
     * longer than twice the tolerance, has its middle as near to both and is no piece of either: it lies as the edges
     * round it say.
     */
    private fun lying(face: Face, middle: Vec3, start: Vertex, end: Vertex, within: Tolerance): Containment {
        val where = face.locate(middle, within)
        val along = where == Containment.BOUNDARY && boundaryOf(face).any {
            setOf(it.startVertex, it.endVertex) == setOf(start, end) && it.distanceTo(middle) <= within.linear
        }
        return when {
            where != Containment.BOUNDARY || along -> where
            face.holds(middle, within) -> Containment.INSIDE
            else -> Containment.OUTSIDE
        }
    }

    private fun boundaryOf(face: Face): List<Edge> = boundaries.getOrPut(face) {
        face.edges.flatMap { edge -> pieces.getValue(edge).map(Coedge::edge) }
    }

    private fun sectionFit(curve: Curve, start: Vertex, end: Vertex, face: Face, other: Face): Tolerance {
        if (own.linear >= tolerance.linear || start === end) return tolerance
        if (passages.between(face, other, start, end)) return own
        val along = splineRims.joins(start to end, face, other, ::boundaryOf) || (
            (curve is Line || curve is Ellipse) && (registry.crossesRim(face, start, end) || registry.crossesRim(other, start, end))
            )
        val exact = along && listOf(start, end).all { curve.point(curve.parameter(it.position)).distanceTo(it.position) <= own.linear }
        return if (exact) own else tolerance
    }

    private fun misses(line: Line, stop: Pair<Double, Vertex>): Boolean =
        line.point(stop.first).distanceTo(stop.second.position) > own.linear

    private fun span(curve: Curve, from: Pair<Double, Vertex>, to: Pair<Double, Vertex>, face: Face, other: Face): List<Cut> {
        val (t0, v0) = from
        val (t1, v1) = to
        val midpoint = curve.point((t0 + t1) / 2)
        val within = sectionFit(curve, v0, v1, face, other)
        val inFace = lying(face, midpoint, v0, v1, within)
        val inOther = lying(other, midpoint, v0, v1, within)
        if (inFace == Containment.OUTSIDE || inOther == Containment.OUTSIDE) return emptyList()
        val chord = if (curve is Line &&
            (misses(curve, from) || misses(curve, to))
        ) {
            cylinderChord(v0, v1, face to other, own.linear)
        } else {
            null
        }
        val edge = chord?.let { registry.obtain(it, 0.0, v0.position.distanceTo(v1.position), v0, v1, within = within) }
            ?: registry.obtain(curve, t0, t1, v0, v1, within = within)
        return listOfNotNull(
            Cut(face, edge, other.name).takeIf { inFace == Containment.INSIDE },
            Cut(other, edge, face.name).takeIf { inOther == Containment.INSIDE },
        )
    }
}

/**
 * [edges]' edges with the faces of [faces] their boxes meet within [margin], but those [shared] with the edges' own solid,
 * which it touches only as it touches itself.
 */
private fun crossing(edges: Body, faces: Body, shared: Set<Face>, margin: Double, reach: Double): List<Pair<Edge, Face>> =
    overlapping(edges.edges, faces.faces.filter { it !in shared }, margin, Edge::bounds, Face::extent) { edge, face ->
        !supportsApart(edge, face, reach)
    }

// For nearly coaxial cylinders the cut can drift along the rims. Bound the full chord by its radial extrema.
private fun cylinderChord(start: Vertex, end: Vertex, walls: Pair<Face, Face>, within: Double): Line? {
    val first = walls.first.surface as? Cylinder ?: return null
    val second = walls.second.surface as? Cylinder ?: return null
    val direction = end.position - start.position
    if (direction.length <= within) return null
    val line = Line(start.position, direction.normalized())
    return line.takeIf { listOf(first, second).all { wall -> onWall(line, direction.length, wall, within) } }
}

private fun onWall(line: Line, length: Double, wall: Cylinder, within: Double): Boolean {
    val axis = wall.frame.z
    val across = line.direction cross axis
    val radial = (line.origin - wall.frame.origin) cross axis
    val distance = across dot across
    val nearest = if (distance == 0.0) 0.0 else (-(radial dot across) / distance).coerceIn(0.0, length)
    return listOf(0.0, nearest, length).all { abs(wall.signedDistance(line.point(it))) <= within }
}

/**
 * Whether an edge of [face] lies along [other]'s surface, its points between its ends all as near it as the edge
 * strays, where the two surfaces touch or cross too shallowly to follow at one of those points. A curve where they
 * cross at a clear angle along the edge, as a blend cutter's side along the face it starts on, is followed from the
 * edge's ends like any other.
 */
private fun liesAlong(face: Face, other: Face, reachAlong: (Edge) -> Double): Boolean = face.edges.any { edge ->
    val samples = (1 until ALONG_SAMPLES).map { k -> edge.curve.point(edge.start + (edge.end - edge.start) * k / ALONG_SAMPLES) }
    edge.bounds.overlaps(other.extent, reachAlong(edge)) && samples.all { abs(other.surface.signedDistance(it)) <= reachAlong(edge) } &&
        samples.any { (face.surface.gradient(it).normalized() cross other.surface.gradient(it).normalized()).length < CROSSING_ALONG }
}

/** Where a curve stops: at its parameter [t], at [vertex], which lies [off] the curve. */
private class Stop(val t: Double, val vertex: Vertex, val off: Double)

/**
 * [stops] in the curve's order, one for each place on it: two whose points on the curve lie no further apart than
 * either vertex lies off it are one place, which the vertex nearer the curve stops it at. A file's loose vertex is
 * reached as far off as its edge strays, and one a few microns along an edge from where the curve crosses it is
 * reached at the crossing too; a piece of the curve between the two would end that far from where it runs.
 */
private fun oncePerPlace(curve: Curve, stops: List<Stop>): List<Stop> = stops.fold(emptyList()) { kept, stop ->
    val last = kept.lastOrNull()
    when {
        last == null || last.vertex == stop.vertex -> kept + stop
        curve.point(last.t).distanceTo(curve.point(stop.t)) > maxOf(last.off, stop.off) -> kept + stop
        stop.off < last.off -> kept.dropLast(1) + stop
        else -> kept
    }
}

/** A way out of a corner: [edge], leaving it in [direction]. */
private class Way(val edge: Edge, val direction: Vec3)

/** What is said of one curve where two faces meet, how near it [passed] a point it does not stop at, and its stretches' [middles]. */
private class CurveSaid(val what: String, val passed: Double?, val middles: List<Vec3>)

/**
 * The target's corner each of the tool's vertices [ofTool] stands at where it lies further off it than [tolerance]
 * but cannot be told from it: within [tolerance] of two edges leaving the corner, of the target's at the target's
 * corner or of the tool's at its own, where those edges' tubes of that radius overlap about the corner.
 */
private fun corners(
    ofTool: Map<Vertex, Vertex>,
    targetAt: Map<Vertex, List<Way>>,
    toolAt: Map<Vertex, List<Way>>,
    tolerance: Tolerance,
): Map<Vertex, Vertex> {
    val tools = ofTool.values.distinct()
    val claims = overlapping(tools, targetAt.keys.toList(), tolerance.linear * CORNER_REACH, ::pointBox, ::pointBox)
        .filter { (mine, theirs) ->
            mine.position.distanceTo(theirs.position) > tolerance.linear &&
                (
                    atCorner(mine.position, theirs, targetAt[theirs].orEmpty(), tolerance) ||
                        atCorner(theirs.position, mine, toolAt[mine].orEmpty(), tolerance)
                    )
        }
    val once = claims.groupBy({ it.second }, { it.first }).filterValues { it.size == 1 }.keys
    return claims.filter {
        it.second in once
    }.groupBy({ it.first }, { it.second }).filterValues { it.size == 1 }.mapValues { it.value.single() }
}

/** The edges of [body] that leave each of its vertices, by the vertex [standing] takes it for. */
private fun edgesAt(body: Body, standing: Map<Vertex, Vertex>): Map<Vertex, List<Way>> = body.edges
    .flatMap { edge ->
        listOf(
            standing.getValue(edge.startVertex) to Way(edge, edge.curve.derivative(edge.start).normalized()),
            standing.getValue(edge.endVertex) to Way(edge, -edge.curve.derivative(edge.end).normalized()),
        )
    }
    .groupBy({ it.first }, { it.second })

/** Whether [p] lies within [tolerance] of two of [ways] out of [corner], where their tubes overlap about it. */
private fun atCorner(p: Vec3, corner: Vertex, ways: List<Way>, tolerance: Tolerance): Boolean {
    val through = ways.filter { it.edge.distanceTo(p) <= tolerance.linear }.map(Way::direction)
    val away = p.distanceTo(corner.position)
    return through.indices.any { i ->
        (i + 1 until through.size).any { j ->
            val half = acos((through[i] dot through[j]).coerceIn(-1.0, 1.0)) / 2
            sin(half) * CORNER_REACH >= 1.0 && away * sin(half) <= tolerance.linear
        }
    }
}

private fun alikeSaid(said: List<CurveSaid>): Pair<Message, List<Vec3>> {
    val alike = said.groupBy { it.what }.map { (what, curves) ->
        val times = if (curves.size > 1) ", ${curves.size} times" else ""
        val passed = curves.mapNotNull { it.passed }.minOrNull()
            ?.let { Message.say(", the nearest point not stopped at {} off", Message.Size.Length(it)) }
        Message.of(what + times) + (passed ?: Message.of(""))
    }
    return (Message.joined(alike, "; ").takeIf { alike.isNotEmpty() } ?: Message.of("their surfaces do not meet there")) to
        said.flatMap { it.middles }
}

/** Where the two ends of a traced [curve] that does not close lie in [face] and in [other]. */
private fun endsSaid(curve: Curve, face: Face, other: Face, tolerance: Tolerance): String {
    val ends = (curve as? IntersectionCurve)?.takeIf { it.period == null }?.let { listOf(it.knots.first(), it.knots.last()) }.orEmpty()
        .map(curve::point)
    if (ends.isEmpty()) return ""
    return listOf(face, other).joinToString(prefix = ", its ends ") { at ->
        "${ends.joinToString(" and ") { lies(at.locate(it, tolerance)) }} ${at.name}"
    }
}

/** Whether [vertex], off the nearest point [near] of where [first] and [second] meet, lies on both surfaces as nearly as [held]. */
private fun onBoth(first: Surface, second: Surface, vertex: Vertex, held: Double, near: Vec3): Boolean {
    val at = vertex.position
    val off = near.distanceTo(at)
    if (off > 2 * held || listOf(first, second).any { abs(it.signedDistance(at)) > held }) return false
    val sine = (first.gradient(near).normalized() cross second.gradient(near).normalized()).length
    return off * sine <= held
}

/**
 * Where an open traced [curve] that leaves [at] at [t] ends beside it again, by the end's parameter and how far off it
 * lies: an end the curve comes back to from further off, carried on [past] a face's border, no further off than the curve may
 * pass the point and stop there ([held]). A spring's wire seated on a screw's shank dips into the shank along the line
 * it touches on, and the curve where the two meet leaves the wire's end corner, crosses its seam and comes back to end a
 * few microns from the corner, past the wire's end, whose edge only touches the shank: stopped only where it left, its
 * last piece cut nothing.
 */
private fun endsBeside(curve: Curve, at: Vec3, t: Double, held: (Vec3) -> Double, past: (Vec3) -> Boolean): List<Pair<Double, Double>> {
    val traced = (curve as? IntersectionCurve)?.takeIf { it.period == null } ?: return emptyList()
    // The trace's own knots and points are read, as found: a point asked between them is settled anew.
    val points = traced.trace.points
    val knots = traced.knots.take(points.size)
    return listOf(0, points.lastIndex).filter { knots[it] != t }.mapNotNull { end ->
        val point = points[end]
        val off = point.distanceTo(at)
        val span = minOf(t, knots[end])..maxOf(t, knots[end])
        // A curve that runs on from the point to end beside it comes no further from it on the way than its end.
        val left = { points.indices.any { knots[it] in span && points[it].distanceTo(at) > off } }
        (knots[end] to off).takeIf { past(point) && left() && off <= held(point) }
    }
}

/** The span of [curve]'s parameters about [box]: a closed curve's turn, a traced one's whole run, a line's across the box, a parabola's through it. */
private fun spanNear(curve: Curve, box: Aabb): Pair<Double, Double>? {
    curve.period?.let { return 0.0 to it }
    return when (curve) {
        is IntersectionCurve -> curve.knots.first() to curve.knots.last()
        is BSplineCurve -> curve.from to curve.to
        is Line -> box.corners.map { curve.parameter(it) }.let { it.min() to it.max() }
        is Parabola -> curve.spanWithin(box, box.size.length)
        else -> null
    }
}

/**
 * Whether [cone] is a cone with its apex on [other], a cylinder or a cone: only so does a cone touch either along a line,
 * and that pair is met in closed form.
 */
private fun apexOn(cone: Surface, other: Surface, tolerance: Tolerance): Boolean {
    if (cone !is Cone || (other !is Cone && other !is Cylinder)) return false
    return abs(other.signedDistance(cone.frame.origin - cone.frame.z * (cone.radius / cone.slope))) <= tolerance.linear
}

/** Where two boxes overlap, grown a little so a curve on the overlap's face is wholly inside it. */
private fun overlap(a: Aabb, b: Aabb): Aabb {
    val low = Vec3(maxOf(a.minX, b.minX), maxOf(a.minY, b.minY), maxOf(a.minZ, b.minZ))
    val high = Vec3(minOf(a.maxX, b.maxX), minOf(a.maxY, b.maxY), minOf(a.maxZ, b.maxZ))
    val margin = (high - low).length * OVERLAP_MARGIN + OVERLAP_FLOOR
    return Aabb(low - Vec3(margin, margin, margin), high + Vec3(margin, margin, margin))
}

private const val OVERLAP_MARGIN = 0.01
private const val OVERLAP_FLOOR = 1e-3

/** The distance, a micron, from which an edge's end is a gap from its vertex: less is what rounding leaves. */
private const val GAP = 1e-3

/** The name of a piece of the face named [of] that faces named [cutters] part from the rest, as a Boolean names it. */
internal fun pieceName(of: FaceName, cutters: List<FaceName>): FaceName =
    FaceName("$of~${cutters.distinct().sorted().joinToString(",", "[", "]")}")

/**
 * Whether one of [a] and [b] is a plane and the other a B-spline whose control net all lies in that plane within
 * [tolerance] (or [fit], a file's own fit) and whose corner normals agree with the plane's within [tolerance].
 */
internal fun flatOnPlane(a: Surface, b: Surface, tolerance: Tolerance, fit: Double = 0.0): Boolean {
    val (spline, plane) = when {
        a is BSplineSurface && b is Plane -> a to b
        b is BSplineSurface && a is Plane -> b to a
        else -> return false
    }
    val linear = maxOf(tolerance.linear, fit)
    if (!spline.net.all { row -> row.all { abs(plane.signedDistance(it)) <= linear } }) return false
    val (u, v) = spline.spanU to spline.spanV
    val corners = listOf(
        Vec2(u.start, v.start),
        Vec2(u.endInclusive, v.start),
        Vec2(u.start, v.endInclusive),
        Vec2(u.endInclusive, v.endInclusive),
    )
    return corners.all { (spline.normal(it) cross plane.frame.z).length < CROSSING_ALONG }
}

/** Whether a face of either solid lies on the other's surface: its own trims may stray from it, as neighbours in one solid may not. */
internal fun sameSurface(face: Face, other: Face, tolerance: Tolerance, fit: Double): Boolean =
    sameWall(face, other, tolerance) || coincident(face, other, tolerance) || flatOnPlane(face.surface, other.surface, tolerance, fit)

/**
 * Whether either of two faces, one of them on a surface that is searched, lies on the other's surface all over, within the
 * tolerance and nowhere at a clear angle to it, as the narrow cap of a corner's fill lies on the wall beside it. The two
 * cross then in no curve that says more than their boundaries do, and following it, all but along both, searched twenty
 * thousand cells for each such pair.
 */
private fun laidTogether(face: Face, other: Face, tolerance: Tolerance): Boolean =
    (face.surface.isSearched || other.surface.isSearched) && (laidOn(face, other, tolerance) || laidOn(other, face, tolerance))

private fun laidOn(face: Face, other: Face, tolerance: Tolerance): Boolean {
    val on = { p: Vec3 ->
        abs(other.surface.signedDistance(p)) <= tolerance.linear &&
            (face.surface.gradient(p).normalized() cross other.surface.gradient(p).normalized()).length < CROSSING_ALONG
    }
    return face.edges.isNotEmpty() && face.edges.all { edge -> edge.samples(ALONG_SAMPLES).all(on) } &&
        face.interiorPoints().take(ALONG_SAMPLES).all(on)
}

private fun unifiedOwn(
    target: Body,
    tool: Body,
    vertices: VertexTable,
    own: Tolerance,
): Triple<Map<Vertex, Vertex>, Map<Vertex, Vertex>, Double> {
    val targetReach = ownVertexReach(target, own.linear)
    val toolReach = ownVertexReach(tool, own.linear)
    val ofTarget = target.vertices.associateWith { vertices.unify(it, targetReach) }
    val ofTool = VertexTable(own.copy(linear = toolReach)).let { apart -> tool.vertices.associateWith(apart::unify) }
    return Triple(ofTarget, ofTool, toolReach)
}

/**
 * Largest vertex-unification reach within [body] that stays strictly below its shortest open edge, so a loose file's
 * own short edges never collapse to zero-length loops when arranged at its file fit.
 */
private fun ownVertexReach(body: Body, limit: Double): Double {
    val shortest = body.edges.filterNot(Edge::isClosed)
        .map { it.startVertex.position.distanceTo(it.endVertex.position) }
        .filter { it > 0.0 }
        .minOrNull()
    return if (shortest != null && shortest <= limit) shortest / 2 else limit
}

private fun flatPlaneNamesOf(met: List<Pair<Face, Face>>, tolerance: Tolerance, fit: Double): Set<FaceName> =
    met.filter { (a, b) -> flatOnPlane(a.surface, b.surface, tolerance, fit) }
        .mapNotNullTo(LinkedHashSet()) { (a, b) ->
            when {
                a.surface is Plane -> a.name
                b.surface is Plane -> b.name
                else -> null
            }
        }

/** Whether [piece] runs the way [edge] does at its parameter [t]. */
private fun runsAlike(piece: Edge, edge: Edge, t: Double, start: Vertex): Boolean {
    if (!piece.isClosed && piece.startVertex !== piece.endVertex) return piece.startVertex === start
    val point = edge.curve.point(t)
    return piece.curve.derivative(piece.parameterOf(point)) dot edge.curve.derivative(t) > 0.0
}

private fun lies(where: Containment): String = when (where) {
    Containment.INSIDE -> "inside"
    Containment.BOUNDARY -> "on the edge of"
    Containment.OUTSIDE -> "outside"
}

// The difference of the radial vectors is affine. Its length on either box is bounded by the values at the corners.
private fun sameWall(a: Face, b: Face, tolerance: Tolerance): Boolean {
    val first = a.surface as? Cylinder ?: return false
    val second = b.surface as? Cylinder ?: return false
    val parallel = (first.frame.z cross second.frame.z).length <= tolerance.angular
    val left = tolerance.linear - abs(first.radius - second.radius)

    fun Cylinder.radialAt(p: Vec3): Vec3 {
        val offset = p - frame.origin
        return offset - frame.z * (offset dot frame.z)
    }
    return parallel && left >= 0.0 && (a.extent.corners + b.extent.corners).all {
        first.radialAt(it).distanceTo(second.radialAt(it)) <= left
    }
}

/** Whether two faces lie on one surface over both their extents. */
internal fun coincident(a: Face, b: Face, tolerance: Tolerance): Boolean {
    // A face with no edges, as a whole ball, is all of its surface: the other's edges say whether they share it.
    val at = (a.edges.firstOrNull() ?: b.edges.firstOrNull())?.startVertex?.position ?: a.surface.point(Vec2(0.0, 0.0))
    if (!a.surface.coincidesWith(b.surface, tolerance, at)) return false
    val aPoints = a.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
    val bPoints = b.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
    // A surface run on past its borders holds the other's points past them too: both are measured on it.
    val (onA, onB) = wider(a.surface, b.surface)?.let { it to it } ?: (a.surface to b.surface)
    return aPoints.all { abs(onB.signedDistance(it)) <= tolerance.linear } &&
        bPoints.all { abs(onA.signedDistance(it)) <= tolerance.linear }
}

/** Whether [a] and [b] are the very same surface, either of them run on past its borders or not, a torus wherever each wraps its tube. */
internal fun oneSurface(a: Surface, b: Surface): Boolean =
    a == b || wider(a, b) != null || (a is Torus && b is Torus && a.copy(seam = b.seam) == b)

/** Of two surfaces one of which is the other run on past its borders, that one; null where neither is. */
private fun wider(a: Surface, b: Surface): Surface? = when {
    a is BSplineSurface && b is BSplineSurface && a.runsOn(b) && a.ranOnFrom == b -> a
    a is BSplineSurface && b is BSplineSurface && b.runsOn(a) && b.ranOnFrom == a -> b
    else -> null
}

/** Gives faces that would share a name an index, ordered by position so the same model numbers them the same way. */
internal fun disambiguated(faces: List<Face>): List<Face> = faces.groupBy { it.name }.flatMap { (name, same) ->
    if (same.size == 1) {
        same
    } else {
        same.sortedWith(compareBy({ it.bounds.minX }, { it.bounds.minY }, { it.bounds.minZ }))
            .mapIndexed { index, face -> Face(face.surface, face.forward, face.loops, FaceName("$name#$index"), face.origins) }
    }
}

/** How many times as far as a file's edge lies off its faces a curve where they meet another passes its crossing. */
private const val TANGENT_REACH = 4.0

/** How many times further off a surface than a curve may pass a vertex the vertex lies where it is passed by: its distance is a surface's own measure. */
private const val PASSED_BY = 2.0

/**
 * How many tolerances off a corner a vertex of the other solid is looked for as standing at it ([Arrangement]): where
 * the corner's edges leave it at no less than two degrees apart, the tubes about them overlap no further out.
 */
private const val CORNER_REACH = 64.0

/** How many turns between a curve and an edge it crosses shallowly the nearest points of the two are sought in ([Arrangement]). */
private const val NEAREST_TURNS = 24

private fun pointBox(vertex: Vertex): Aabb = Aabb(vertex.position, vertex.position)

/** How many points along each edge of a face are asked how far past its surface's border they lie. */
private const val REACH_SAMPLES = 8

/** How many samples of an edge are asked whether it lies along a surface ([Arrangement]'s stops). */
private const val ALONG_SAMPLES = 4

/** The sine of the angle two surfaces must cross at all along an edge lying on both for their curve to be followed there. */
private const val CROSSING_ALONG = 0.05

/**
 * [face] as its surface's parameters hold it ([FaceSide]): the box of its boundary's parameters, which holds the
 * parameters of every point of a face in one piece of the surface, grown by as much as the samples of an edge leave
 * between them, but not past a border of the surface ([withinBorder]); where the boundary goes all round a period, the
 * whole period from where it was first met. Each sample of an edge is searched for from the one before it
 * ([sampleBeside]).
 */
private fun sideOf(face: Face, strays: Map<Edge, Double>, tolerance: Tolerance, going: () -> Boolean): FaceSide? {
    BooleanWork.sides++
    val surface = face.surface
    val runs = face.edges.map { edge ->
        whileWanted(going)
        val within = tolerance.linear + (strays[edge] ?: 0.0)
        var before: Vec2? = null
        (0..SIDE_SAMPLES).map { k ->
            val p = edge.curve.point(edge.start + (edge.end - edge.start) * k / SIDE_SAMPLES)
            surface.sampleBeside(p, before, within).also { before = it }
        }
    }
    val us = spanOf(runs.map { run -> run.map { it.x } }, surface.periodU) ?: return null
    val vs = spanOf(runs.map { run -> run.map { it.y } }, surface.periodV) ?: return null
    val spline = surface.splineBase
    val past = spline != null && liesPast(face, tolerance.linear)
    val (u, alongU) = withinBorder(us.first, surface.periodU, spline?.spanU, past)
    val (v, alongV) = withinBorder(vs.first, surface.periodV, spline?.spanV, past)
    val (low, high) = Vec2(u.start, v.start) to Vec2(u.endInclusive, v.endInclusive)
    val seams = listOfNotNull(
        (Vec2(low.x, low.y) to Vec2(low.x, high.y)).takeIf { us.second },
        (Vec2(low.x, low.y) to Vec2(high.x, low.y)).takeIf { vs.second },
    ) + alongU.map { at -> Vec2(at, low.y) to Vec2(at, high.y) } + alongV.map { at -> Vec2(low.x, at) to Vec2(high.x, at) }
    return FaceSide(surface, low, high, face.extent, seams) { face.locate(it, tolerance) != Containment.OUTSIDE }
}

private fun endsAt(curve: Curve, vertex: Vertex, within: Double): List<Stop> {
    fun reaches(t: Double) = curve.point(t).distanceTo(vertex.position) <= within
    val ends = when (curve) {
        is TouchingBranch -> listOf(0.0, curve.span).filter(::reaches)
        is BSplineCurve -> listOf(curve.from, curve.to).takeIf { it.all(::reaches) }.orEmpty()
        else -> emptyList()
    }
    return ends.map { Stop(it, vertex, 0.0) }
}

/**
 * The span of one parameter that [runs] of it, each along an edge, keep within, grown by the widest step between two
 * samples of a run, and whether it is a whole [period] the runs go all round. On a surface that repeats, the values
 * are taken round from the end of the widest gap between them.
 */
private fun spanOf(runs: List<List<Double>>, period: Double?): Pair<ClosedFloatingPointRange<Double>, Boolean>? {
    val values = runs.flatten().filter { it.isFinite() }
    if (values.size != runs.sumOf { it.size }) return null
    val apart = { x: Double, y: Double -> if (period == null) abs(x - y) else abs(x - y).mod(period).let { minOf(it, period - it) } }
    val step = runs.maxOf { run -> run.zipWithNext(apart).maxOrNull() ?: 0.0 }
    if (period == null) return (values.min() - step)..(values.max() + step) to false
    val sorted = values.map { it.mod(period) }.sorted()
    val gaps = sorted.zipWithNext { x, y -> y - x } + (sorted.first() + period - sorted.last())
    val widest = gaps.indices.maxBy { gaps[it] }
    val start = sorted[(widest + 1) % sorted.size]
    val width = period - gaps[widest] + 2 * step
    return if (width >= period * WRAPPED) start..(start + period) to true else (start - step)..(start - step + width) to false
}

/**
 * [span] cut at [border], the parameters a surface's points have along a way it does not repeat, and the ends it was
 * cut at where the face reaches [past] the border, along which a loop running past it crosses. Grown past the border,
 * the box reached the last piece's polynomial carried on, which is no part of the surface, and a point there where its
 * derivatives cross to nothing threw its offset's points millimetres apart across patches a millionth wide, which never
 * settled (cup, 338,000 patches in one face move). A face within its border holds no loop past it, and the line, often
 * along an edge where the other face meets it, is not searched.
 */
private fun withinBorder(
    span: ClosedFloatingPointRange<Double>,
    period: Double?,
    border: ClosedFloatingPointRange<Double>?,
    past: Boolean,
): Pair<ClosedFloatingPointRange<Double>, List<Double>> {
    if (period != null || border == null) return span to emptyList()
    val (low, high) = span.start.coerceAtLeast(border.start) to span.endInclusive.coerceAtMost(border.endInclusive)
    val cut = listOfNotNull(low.takeIf { it > span.start }, high.takeIf { it < span.endInclusive })
    return low..high to if (past) cut else emptyList()
}

/**
 * The parameters of [p], a sample along an edge, searched for first from [before], those of the sample before it, where
 * the surface is a file's B-spline or one set off from it: where steps from there come to a point of the surface
 * [within] of [p], as near as the edge lies on its face, that is taken, and the surface is not searched whole. Each
 * sample searched its whole spread, a fifth of a cup face's move.
 */
private fun Surface.sampleBeside(p: Vec3, before: Vec2?, within: Double): Vec2 = when {
    before == null -> parameters(p)
    this is BSplineSurface -> parametersNear(p, before, within)
    this is OffsetSurface -> parametersNear(p, before, within)
    else -> parameters(p)
}

/** Whether an edge of [face] lies more than [precision] past its surface's border, the slope carried on there. */
private fun liesPast(face: Face, precision: Double): Boolean =
    face.edges.any { edge -> edgePast(face.surface, edge, precision) > precision }

/**
 * How far [edge] lies past the border of [surface] at most, at [REACH_SAMPLES] steps along it ([beyond]), each sample's
 * nearest point searched for from the one before ([sampleBeside]), taken where it comes within [precision]: where a
 * sample lies that near the surface, it lies no further than that past the border, as its nearest over the whole surface
 * says. Each sample searching the whole surface was a fifth of a cup face's move.
 */
private fun edgePast(surface: Surface, edge: Edge, precision: Double): Double {
    if (surface is Ruled || surface.splineBase == null) {
        return (0..REACH_SAMPLES).maxOf { k -> surface.beyond(edge.curve.point(edge.start + (edge.end - edge.start) * k / REACH_SAMPLES)) }
    }
    var before: Vec2? = null
    return (0..REACH_SAMPLES).maxOf { k ->
        val p = edge.curve.point(edge.start + (edge.end - edge.start) * k / REACH_SAMPLES)
        surface.beyond(p, surface.sampleBeside(p, before, precision).also { before = it })
    }
}

/** How many samples of each edge give the parameters a face's boundary runs over. */
private const val SIDE_SAMPLES = 16

/** The share of a period a face's parameters span from which it is taken to go all round it. */
private const val WRAPPED = 0.95

private class OwnVertices(private val target: Body, tool: Body, private val canonical: Map<Vertex, Vertex>, private val own: Tolerance) {
    private val ofTarget = target.vertices.mapTo(LinkedHashSet(), canonical::getValue)
    private val ofTool = tool.vertices.mapTo(LinkedHashSet(), canonical::getValue)

    private fun of(edge: Edge): Set<Vertex> = if (edge in target.usesOf) ofTarget else ofTool

    fun blocksSplit(edge: Edge, vertex: Vertex, gap: Double): Boolean = vertex in of(edge) && gap > own.linear

    fun allowsSnap(edge: Edge, near: Vertex, point: Vec3): Boolean {
        val ownEnd = near === canonical.getValue(edge.startVertex) || near === canonical.getValue(edge.endVertex)
        return ownEnd || near !in of(edge) || near.position.distanceTo(point) <= own.linear
    }
}

private class TangentContacts(private val edgeFaces: Map<Edge, List<Face>>, private val tolerance: Tolerance, private val fit: Double) {
    private val cache = LinkedHashMap<Pair<Face, Face>, SurfaceIntersection.Curves?>()

    fun find(face: Face, other: Face): SurfaceIntersection.Curves? =
        cache.getOrPut(face to other) { side(face, other) ?: side(other, face) }

    fun fallbackCrossing(face: Face, other: Face, vertices: () -> List<Vertex>): SurfaceIntersection.Curves? = crossingSide(face, other)
        ?: crossingSide(other, face)
        ?: sweptBoundary(face, other)
        ?: sweptBoundary(other, face)
        ?: disjointRuled(face, other, vertices)
        ?: disjointRuled(other, face, vertices)

    private fun crossingSide(ruled: Face, support: Face): SurfaceIntersection.Curves? {
        val surf = ruled.surface as? BSplineSurface ?: return null
        if (surf.degreeV != 1 && surf.degreeU != 1) return null
        val shared = ruled.edges.filter { edge ->
            val adj = edgeFaces[edge]?.singleOrNull { it !== ruled } ?: return@filter false
            find(adj, support) != null && liesOn(edge, support) && !tangentAlong(edge, ruled, support)
        }.takeIf { it.isNotEmpty() } ?: return null
        if (!oneSided(ruled, shared.toSet(), support.surface)) return null
        return SurfaceIntersection.Curves(shared.map { it.curve }.distinct())
    }

    private fun disjointRuled(ruled: Face, support: Face, vertices: () -> List<Vertex>): SurfaceIntersection.Curves? {
        val surf = ruled.surface as? BSplineSurface ?: return null
        if (surf.degreeV != 1) return null
        val shared = ruled.extent.intersection(support.extent)
        val hasShared = vertices().any { v ->
            shared.contains(v.position, tolerance.linear) &&
                abs(support.surface.signedDistance(v.position)) <= tolerance.linear &&
                abs(surf.signedDistance(v.position)) <= tolerance.linear &&
                support.locate(v.position, tolerance) != Containment.OUTSIDE &&
                ruled.locate(v.position, tolerance) != Containment.OUTSIDE
        }
        if (hasShared) return null
        val touchesBlend = ruled.edges.any { edge ->
            val adj = edgeFaces[edge]?.singleOrNull { it !== ruled } ?: return@any false
            find(adj, support) != null
        }
        if (!touchesBlend) return null
        val distinctU = surf.knotsU.distinct()
        val us = distinctU + distinctU.zipWithNext { a, b -> (a + b) / 2.0 }
        val (v0, v1) = surf.spanV.start to surf.spanV.endInclusive
        val clear = us.all { u -> rulingClearOf(surf, u, v0 to v1, support) }
        return if (clear) SurfaceIntersection.Curves(emptyList()) else null
    }

    private fun rulingClearOf(surf: BSplineSurface, u: Double, vSpan: Pair<Double, Double>, support: Face): Boolean {
        val (vLo, vHi) = vSpan
        val p0 = surf.point(Vec2(u, vLo))
        val p1 = surf.point(Vec2(u, vHi))
        val d0 = support.surface.signedDistance(p0)
        val d1 = support.surface.signedDistance(p1)
        if (d0 * d1 > 0.0 && minOf(abs(d0), abs(d1)) > tolerance.linear) return true
        val crossing = if (abs(d0) <= tolerance.linear) {
            p0
        } else if (abs(d1) <= tolerance.linear) {
            p1
        } else {
            val (a, b) = (0 until Double.SIZE_BITS).fold(vLo to vHi) { (lo, hi), _ ->
                if (surf.point(Vec2(u, lo)).distanceTo(surf.point(Vec2(u, hi))) <= tolerance.linear) {
                    lo to hi
                } else {
                    val mid = (lo + hi) / 2.0
                    val dm = support.surface.signedDistance(surf.point(Vec2(u, mid)))
                    if ((dm >= 0.0) == (d0 >= 0.0)) mid to hi else lo to mid
                }
            }
            surf.point(Vec2(u, (a + b) / 2.0))
        }
        return support.locate(crossing, tolerance) == Containment.OUTSIDE
    }

    /**
     * Where [blend], a rolled or fitted face, touches [support] without crossing it: along those of its own edges that
     * lie on the support's surface with the two surfaces level there, the rest of its boundary to one side of the
     * support. Such an edge says so itself, whatever face lies across it: the support's own piece, a ruled back, or a
     * face a trim left there, as where a cutter's round face is trimmed at a wall and keeps its contact edge. Across
     * any other face than the first two, the edge must lie on the support as a built edge does: a face of a file
     * that passes the support within the file's looser fit does not rest on it. Two faces of one surface are left to
     * the caller: they share more than a curve.
     */
    private fun side(blend: Face, support: Face): SurfaceIntersection.Curves? {
        val rolled = blend.surface is BSplineSurface || blend.surface is Pipe
        if (!rolled ||
            blend.surface.coincidesWith(support.surface, tolerance, blend.extent.intersection(support.extent).center)
        ) {
            return null
        }
        // A contact edge is built on its support: it lies on it as nearly as a built edge does, not as a file's fit allows.
        val built = minOf(tolerance.linear, Tolerance.DEFAULT.linear)
        val shared = blend.edges.mapNotNull { edge ->
            val adj = edgeFaces[edge]?.singleOrNull { it !== blend } ?: return@mapNotNull null
            when {
                sameSurface(adj, support, tolerance, fit) && tangentAlong(edge, blend, adj) -> edge to adj.surface
                onRuledBack(edge, blend, adj, support) -> edge to support.surface
                liesOn(edge, support, built) && tangentAlong(edge, blend, support) -> edge to support.surface
                else -> null
            }
        }.takeIf { it.isNotEmpty() } ?: return null
        val surf = wider(support.surface, shared.first().second) ?: support.surface
        val sharedEdges = shared.mapTo(LinkedHashSet()) { it.first }
        val curves = shared.map { it.first.curve }.distinct()
        return SurfaceIntersection.Curves(curves, touching = curves).takeIf { oneSided(blend, sharedEdges, surf) }
    }

    private fun onRuledBack(edge: Edge, blend: Face, adj: Face, support: Face): Boolean {
        val ruled = (adj.surface as? BSplineSurface)?.let { it.degreeV == 1 || it.degreeU == 1 } == true
        if (!ruled || !liesOn(edge, support)) return false
        return tangentAlong(edge, blend, support) && !tangentAlong(edge, adj, support)
    }

    private fun liesOn(edge: Edge, face: Face, within: Double = tolerance.linear): Boolean =
        edge.bounds.overlaps(face.extent, tolerance.linear) && (1 until ALONG_SAMPLES).all { k ->
            val p = edge.curve.point(edge.start + (edge.end - edge.start) * k / ALONG_SAMPLES)
            abs(face.surface.signedDistance(p)) <= within
        }

    private fun tangentAlong(edge: Edge, a: Face, b: Face): Boolean = (1 until ALONG_SAMPLES).all { k ->
        val p = edge.curve.point(edge.start + (edge.end - edge.start) * k / ALONG_SAMPLES)
        (a.surface.gradient(p).normalized() cross b.surface.gradient(p).normalized()).length < CROSSING_ALONG
    }

    private fun oneSided(blend: Face, shared: Set<Edge>, surf: Surface): Boolean {
        val others = blend.edges.filter { it !in shared }
        if (others.isEmpty()) return false
        val dists = others.flatMap { edge ->
            (1 until ALONG_SAMPLES).map { k ->
                surf.signedDistance(edge.curve.point(edge.start + (edge.end - edge.start) * k / ALONG_SAMPLES))
            }
        }
        val pos = dists.any { it > tolerance.linear }
        val neg = dists.any { it < -tolerance.linear }
        return pos xor neg
    }
}

/** How far along [edge], at most its length, a crossing at the [sine] of an angle slides that is known only within [off]. */
private fun slideAt(off: Double, edge: Edge, sine: Double): Double {
    val length = edge.bounds.size.length
    return if (sine > 0.0) minOf(off / sine, length) else length
}
