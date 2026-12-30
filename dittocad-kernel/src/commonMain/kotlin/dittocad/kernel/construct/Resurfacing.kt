package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.RemadeLoops
import dittocad.kernel.check.boundedArea
import dittocad.kernel.check.misses
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.diagnostics.withCause
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.CurveStretch
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.Touch
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.bendAlong
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.boxOver
import dittocad.kernel.geometry.branchAcross
import dittocad.kernel.geometry.branchFromSteepEnd
import dittocad.kernel.geometry.branchToward
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.isFlat
import dittocad.kernel.geometry.level
import dittocad.kernel.geometry.levelsAlong
import dittocad.kernel.geometry.mayMeet
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.offCurve
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.ranOnTo
import dittocad.kernel.geometry.runBack
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.geometry.touchingCurves
import dittocad.kernel.geometry.tracedThrough
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.RunFaces
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.box
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.closedBand
import dittocad.kernel.topology.contactWith
import dittocad.kernel.topology.edgesAround
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.over
import dittocad.kernel.topology.poledRound
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import dittocad.kernel.geometry.CROSSING as FOLLOWED_ALONE

/**
 * How each face of a body takes a new surface: offset along its normal, or tilted to a draft. [distanceOf] is how far it
 * moves along its outward normal to first order, which starts the search for where corners now lie; [smooth] is a
 * smooth edge's curve moved with its two faces.
 */
internal interface SurfaceMove {
    val followOnly: Boolean get() = false

    val railEnds: Map<Vertex, Vec3> get() = emptyMap()

    fun surfaceOf(face: Face): Surface

    fun distanceOf(face: Face): Double

    /** Whether [face] on the surface the move gives it holds the body on that surface's own side: as it did, unless the surface is turned. */
    fun forwardOf(face: Face): Boolean = face.forward

    /** Whether the move closes [face] up: takes a curved face's radius to nothing or past it. */
    fun closesUp(face: Face): Boolean = false

    /** Whether faces the move closes up are taken out and the faces round them brought together, flat ones too. */
    val closing: Boolean get() = false

    /** Which edges of a face the move closes up are its rails, along which the faces beside it go on: null for those it meets smoothly. */
    val railOf: ((Face, Edge) -> Boolean)? get() = null

    /**
     * Whether a cone that ends at its widest on a face that closes, along a rail of it, stays: a face the fillet
     * rounds, as a drafted bore under its rim's round, which goes on past the rail, not a turn that closes with it.
     */
    val keepsRounded: Boolean get() = false

    /** Whether [face], closing up, rounds the face beside it along [edge], which then stays ([keepsRounded]). */
    fun rounds(face: Face, edge: Edge): Boolean = keepsRounded && railOf?.invoke(face, edge) == true

    /**
     * Whether an edge the move closes up between faces that part is given up for the one the faces at its ends meet on,
     * and a corner of four faces that no longer meet at one point split in two ([CornerSplits]).
     */
    val flips: Boolean get() = closing

    /** Whether an edge the move closes up where one face comes through at both its ends is given up too ([EdgeMerges]). */
    val merges: Boolean get() = false

    /** Whether the body the move makes is a step on the way to the one asked for, passed through and not kept. */
    val onItsWay: Boolean get() = false

    /** [edge]'s curve where its faces [a] and [b] meet smoothly, moved with them to run [start] to [end]; null where the move parts them to cross and meet anew. */
    fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve?

    /** Where the move takes [p], a corner of [faces], with one of them it carries whole; null where it carries none so. */
    fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? = null

    /** [edge]'s curve carried whole with its faces [a] and [b]; null where the two meet anew. */
    fun curveCarried(edge: Edge, a: Face, b: Face): Curve? = null

    /**
     * [edge]'s curve where one of its faces [a] and [b] is carried along it, gone as that face goes there, its ends
     * wherever that takes them: a corner sought on it is checked against it, not fitted to it. Null where neither is.
     */
    fun curveGone(edge: Edge, a: Face, b: Face): Gone? = null

    /**
     * [edge]'s curve from [start] to [end] where one of its faces [a] and [b] is carried along it as the other goes, so
     * the two go alike there, smooth or not; null where neither is.
     */
    fun goneAlike(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? = null
}

/**
 * An edge's curve gone as the face carrying it goes ([SurfaceMove.curveGone]), its ends free; [curve] null where the
 * edge cannot follow the face so, nor then pinned at both ends to a corner.
 */
internal class Gone(val curve: Curve?)

/**
 * [edge]'s curve between its moved corners [ends] as this move carries it with its [faces]: whole with both, gone alike
 * with both, or along the line they meet smoothly on; null where they cross and meet anew.
 */
private fun SurfaceMove.carriedCurve(edge: Edge, faces: Pair<Face, Face>, ends: Pair<Vec3, Vec3>, tolerance: Tolerance): Curve? {
    val (a, b) = faces
    val (start, end) = ends
    return curveCarried(edge, a, b) ?: goneAlike(edge, a, b, start, end)
        ?: (if (smoothAlong(edge, a, b, tolerance)) smooth(edge, a, b, start, end) else null)
        ?: (this as? ShiftMove)?.roundJoint(edge, faces, ends, tolerance)
}

/**
 * [whole] with each face on the surface [move] gives it, its topology kept but for the faces the move closes up, which
 * are taken out first: each vertex where its faces' new surfaces
 * meet, each edge where its two faces meet at an angle on where their new surfaces meet near it, and each edge where they
 * meet smoothly as [move] carries it, each spanned between its moved corners and running the way it ran. The faces are
 * named by [rename]. A move that would close a flat face up or turn a face inside out is not built yet.
 *
 * What the move leaves where it was is kept as it is, and nothing is asked of it: a corner whose faces all keep their
 * surfaces, an edge between two such corners, a face of such edges. An edge whose faces stay and whose corner moves, as
 * one that runs into the moved face, keeps its curve between its moved corners where the curve reaches them.
 */
internal class Resurfacing(
    whole: Body,
    private val move: SurfaceMove,
    asked: Tolerance,
    private val rename: (FaceName) -> FaceName = sameName,
    private val depth: Int = 0,
    private val anew: Set<Edge> = emptySet(),
    private val going: () -> Boolean = { true },
    private val unsplit: Set<Vertex> = emptySet(),
    began: Began? = null,
    private val rejoinedBefore: Rejoined = Rejoined.NONE,
    private val walks: WallWalks? = (move as? OntoWalls)?.walks,
) {
    /** What the body the move began on held, however many changes in how its faces meet lie between. */
    private val given: Began by lazy { began ?: Began(whole) }

    /** The resolution the body is worked on at: a file's solid at its own, so that its looseness is not taken for the move's fault. */
    private val tolerance: Tolerance = asked.over(whole)

    /** The body without the faces the move closes up, the faces round each brought together ([Collapse]). */
    private val shut: Set<Face> = move.closedIn(whole, tolerance)

    /**
     * The rails of each face that closes: those the move gives for its own, and for a chamfer's turn closing with the
     * round it turned about, the edges it runs on smoothly into the chamfer's flat pieces along, so that it closes to
     * the edge where those meet, as the chamfer mitred at the corner the round leaves, and not to a point.
     */
    private val railsOf: ((Face, Edge) -> Boolean?)? = move.railOf?.let { given ->
        val turns = shut.filterNot(move::closesUp).toSet()
        if (turns.isEmpty()) given else { face, edge -> if (face in turns) null else given(face, edge) }
    }

    // Where no face closes there is nothing to collapse: the body is the one given, its edges never gathered again.
    private val body: Body = if (shut.isEmpty()) {
        whole
    } else {
        val closed = Collapse(whole, shut, tolerance.linear, railsOf).result()
        if (move is Unrounding) TangentRail(closed, tolerance).restored(whole, shut) else closed
    }

    /**
     * The edges the faces closed up leave between the faces round them, and the corners at their ends: met anew where
     * those faces' surfaces now meet, though the faces stay, as the sharp edge a fillet taken off leaves.
     */
    private val rejoined: Set<Edge> = rejoinedBefore.edges + body.rejoinedEdges(whole, shut)

    /**
     * The corners met anew: those of the faces closed up, and those the edges [rejoined] end at that the closing made.
     * The far end of such an edge, a corner of the body as it was whose faces all stay, stays where it was: the faces
     * there meet as they met, and a search for where they meet, as a file's round touching a cone, may not settle again.
     */
    private val rejoinedAt: Set<Vertex> =
        rejoinedBefore.corners + (rejoined + shut.flatMap { it.edges }).flatMap { listOf(it.startVertex, it.endVertex) }

    private val local = if (rename === sameName) body.atClosure(move, rejoinedAt, anew, tolerance) else body
    private val unrounding =
        if (move is Unrounding && rename === sameName) unroundingScope(local, given, rejoined, anew, rejoinedAt) else null
    private val facesOf: Map<Edge, List<Face>> = facesOfEdges(body).also { MoveWork.begun += 1 }

    /** The edges that end at each corner. */
    private val edgesAt: Map<Vertex, List<Edge>> by lazy { edgesAtOf(local) }

    private val strips = StripsLeft(edgesAt, facesOf, rejoined, anew, tolerance)

    private val pieces by lazy { Pieces(surfaces, tolerance, facesAt, edgesAt, facesOf) }

    private val changes = SurfaceChanges(local, move, unrounding)

    private val surfaces = changes.byFace

    /** The faces of no area that stay, carried with their corners, which the faces round each place ([NoAreaFaces]). */
    private val noArea = NoAreaFaces(changes.points, surfaces)

    private val facesAt: Map<Vertex, List<Face>> = noArea.without(facesAtVertices(local))

    /**
     * The branches followed alone so far, by the two surfaces they lie on: two edges of one face on one closed curve,
     * as a round's two edges on a wall about it, take the one branch, followed once.
     */
    private val followed = Followed()

    /** Corners on the curves two of their faces touch along ([TouchingCorners]). */
    private val meetings by lazy { SurfaceMeetings(body, facesOf, tolerance, whole.takeUnless { body === local }, going) }

    /** The edges between faces that stay, kept on their curves, and the corners on them ([KeptEdges]). */
    private val keptEdges by lazy {
        KeptEdges(whole, facesOf, facesAt, edgesAt, KeptEdges.MadeAnew(::stays, rejoined, anew), tolerance, given::looseOf)
    }

    private val touching = TouchingCorners(move, tolerance, surfaces, ::stays, facesOf, edgesAt)

    /** Corners of four faces whose offsets do not meet at one point: they split in two ([CornerSplits]). */
    private val unmet = LinkedHashSet<Vertex>()

    /**
     * Corners of three faces whose offsets no longer meet, and why: the edge between two of them has closed up, as the
     * arc a chamfer's cone ends on at a flat face that stays, once the cone moved in comes to its point below that
     * face. An edge with such a corner at each end is given up for the one between the faces at its ends ([EdgeFlips]).
     */
    private val lost = LinkedHashMap<Vertex, FailureException>()

    /** Corners of five faces or more whose offsets do not meet at one point: a face of each is taken to a corner of its own. */
    private val fanned = LinkedHashSet<Vertex>()

    /**
     * How near [end]'s moved corner an edge's curve ends: a file's loose corner is held as loosely as the file held it,
     * where it stays and where its edges' curves are carried with it, each as far off it as it lay before.
     */
    private fun reachOf(end: Vertex): Double = maxOf(tolerance.linear * ENDS, given.loose[end] ?: 0.0)

    /** Whether the move leaves [face] on its surface. */
    private fun stays(face: Face): Boolean = surfaces.getValue(face) == face.surface

    private val seams = SeamCorners(facesOf::getValue, facesAt::getValue, { edgesAt.getValue(it) }, ::stays, surfaces::getValue, tolerance)

    private val carriedSnap = CarriedSnap(facesOf, surfaces, move, ::stays, tolerance)

    private val looseKept = LooseKept(given, surfaces, rejoined + anew, tolerance)

    private val cornersMet = (unrounding?.vertices(facesAt) ?: local.vertices)
        .also { MoveWork.cornersRead += it.size }
        .associateWithTo(LinkedHashMap()) { vertex ->
            stillWanted()
            whileWanted(going)
            val splitting = move.flips && depth < LEVELS
            when {
                vertex in given.placed.corners || (facesAt.getValue(vertex).all(::stays) && vertex !in rejoinedAt) -> vertex
                vertex in move.railEnds -> Vertex(move.railEnds.getValue(vertex))
                vertex !in rejoinedAt && looseKept.at(vertex, facesAt.getValue(vertex)) -> vertex
                // A corner whose faces all stay, whose edges all run on as they ran, each between the faces it lay between,
                // and which lies on them as near as those edges do, is where it was: an edge a face closed up beside left
                // that only ends elsewhere at its other end.
                vertex in rejoinedAt && keptEdges.whereItWas(vertex) -> vertex
                vertex in rejoinedBefore.split && touching.stillMeets(vertex, facesAt.getValue(vertex)) -> vertex
                depth > 0 && staysAtCorner(facesAt.getValue(vertex), vertex.position, ::stays, tolerance) -> vertex
                depth > 0 && vertex !in rejoinedAt && pieces.laidCorner(facesAt.getValue(vertex), vertex.position) ->
                    Vertex(vertex.position)
                splitting && facesAt.getValue(vertex).size == CornerSplits.SPLIT ->
                    outcomeOf { meeting(vertex) }.orNull()?.takeUnless { vertex !in unsplit && pieces.across(vertex) }
                        ?.takeIf { touching.onCurves(vertex, it) }
                        ?.let(::Vertex)
                        ?: Vertex(vertex.position).also { unmet += vertex }
                splitting && (depth == 0 || vertex in rejoinedBefore.peeling) &&
                    facesAt.getValue(vertex).size >= CornerSplits.PEELED && partedAt(vertex) == null ->
                    outcomeOf { meeting(vertex) }.orNull()?.let(::Vertex) ?: Vertex(vertex.position).also { fanned += vertex }
                splitting && facesAt.getValue(vertex).size == CORNER -> try {
                    Vertex(meeting(vertex).also { at -> if (move.merges) touching.keepsOnCurve(vertex, at, facesAt, ::meeting) })
                } catch (refused: FailureException) {
                    Vertex(vertex.position).also { lost[vertex] = refused }
                }
                // A point a change left between two edges of one curve, to be made one, lies where its two faces now meet.
                vertex in rejoinedBefore.joining && facesAt.getValue(vertex).size == 2 -> Vertex(alongTwo(vertex))
                else -> Vertex(partedAt(vertex)?.let { refuseParted(it, PARTED) } ?: meeting(vertex))
            }
        }.let { if (unrounding != null) withSplitNeighbours(it, edgesAt) else it }

    private val spread = SplitPoints(edgesAt::getValue, facesOf::getValue, surfaces::getValue, tolerance).spread(cornersMet)
    private val vertices = if (unrounding != null) IdentityDefaultMap(spread.vertices) else spread.vertices
    private val changingFaces by lazy { spread.faces(local) }
    private val changingEdges by lazy { spread.edges(changingFaces) }

    /**
     * A face that moves and one that stays on the surface the two share, meeting at [vertex] alone: a cross recess's
     * flanks, each in two pieces either side of its point. No face lies between them there to take up the step.
     */
    private fun partedAt(vertex: Vertex): Pair<Face, Face>? = partedAtVertex(facesAt.getValue(vertex), ::stays, tolerance)

    /** The edges whose moved curve runs from their end to their start: a curve that cannot be turned round is kept as found. */
    private val backwards = LinkedHashSet<Edge>()

    private val placement by lazy {
        val source = unrounding?.edges(changingEdges, edgesAt, facesOf) ?: local.edges
        placeResurfacedEdges(source, unrounding != null, going, ::moved) { placed, mapped ->
            if (move.closing && anew.isNotEmpty()) strips.balanceArcs(placed, ::stays) { movedLoop(it, mapped) }
        }
    }

    private val edges: Map<Edge, Edge> get() = placement.first

    fun result(): Body {
        stillWanted()
        whileWanted(going)
        if (body.isEmpty) {
            fail(
                FailureKind.INVALID_INPUT,
                "the move closes every face up and leaves nothing of the volume",
                remedy = "use a smaller distance",
            )
        }
        val change = change() ?: return placed()
        val nextPeeling = nextPeelingFor(body, fanned, facesAt)
        val first = outcomeOf { onward(change, nextPeeling).result() }
        // A change that may be made more ways than one is made the first way that leaves a body.
        val other = change.others.takeIf { first is Outcome.Failed }.orEmpty()
            .firstNotNullOfOrNull { way -> if (given.another()) outcomeOf { onward(way(), nextPeeling).result() }.orNull() else null }
        return when (val changed = other?.let { Outcome.Done(it) } ?: first) {
            is Outcome.Done -> changed.value
            is Outcome.Failed -> change.refused(changed.failure, listOf(WallCrossings.RUN_INTO, MEETS_ANEW, FACE_CLOSES), REFUSALS)
        }
    }

    /** The move begun again on the body [change] makes. */
    private fun onward(change: Change, peeling: Set<Vertex> = emptySet()): Resurfacing = onward(change.made(), peeling)

    private fun onward(way: Pair<Body, Set<Edge>>, peeling: Set<Vertex> = emptySet()): Resurfacing = way.let { (changed, made) ->
        val carriedAnew = carriedEdges(anew, changed, made, given.edges) + made
        val carriedRejoined = carriedEdges(rejoined, changed, made, given.edges)
        val rejoining = Rejoined(
            carriedRejoined,
            rejoinedAt,
            rejoinedBefore.joining + ended + runsAnew.ended + banded?.ended.orEmpty(),
            peeling,
            touching.splitEnds(made),
        )
        Resurfacing(changed, partedMove(move, banded), tolerance, rename, depth + 1, carriedAnew, going, keptWhole, given, rejoining, walks)
    }

    /** The column a change took out of a band ([CornerBands]): the corners it left, and the faces it parted, which move on as they were. */
    private var banded: CornerBands? = null

    /** The corners a change left between two edges of one curve, as a wall's foot either side of a corner that sank, joined once placed. */
    private var ended: Set<Vertex> = emptySet()

    /** The corners edges closed to on the way to the body [onward] begins on, which are not split again there. */
    private var keptWhole: Set<Vertex> = emptySet()

    /** Whether the faces meet once moved as they do now: no corner is lost, and no edge or face given up. */
    fun meetsAsItDid(): Boolean = change() == null

    /** Whether every change the move brings to how the faces meet can be made: the moved body is not built or checked. */
    fun settles(): Boolean = change()?.let { change ->
        val nextPeeling = nextPeelingFor(body, fanned, facesAt)
        onward(change, nextPeeling).settles() ||
            change.others.any { way -> given.another() && tried { onward(way(), nextPeeling).settles() } == true }
    } ?: true

    /**
     * The first change the move brings to how the body's faces meet, the rest found once it is made: corners whose faces
     * no longer meet at one point split; flat faces the move closes up, found by where the corners now lie, are taken
     * out; short edges whose corners have passed each other while no face closed are given up, their faces parting and
     * the faces at their ends meeting between them. None where the faces meet as they did.
     */
    private fun change(): Change? = fanned.takeIf { it.isNotEmpty() }?.let(::peeled)
        ?: runsAnew.takeIf { depth < LEVELS }?.let {
            it.clearing(MEETS_ANEW) { it.handing(MEETS_ANEW, ::laterChange) ?: laterChange() }
                ?: it.handing(MEETS_ANEW, ::laterChange)
        }
        ?: laterChange()

    /** Changes that leave or clear runs of edges between moving faces and one that stays ([AnewChanges]). */
    private val runsAnew by lazy {
        val gap = { face: Face, at: Vec3 -> surfaces.getValue(face).signedDistance(at) * (if (move.forwardOf(face)) 1.0 else -1.0) }
        AnewChanges(body, facesAt, changes, gap, { on, near -> settled(on, near) }, tolerance)
    }

    /** The changes looked for once no corner is fanned and no edge is handed over or cleared. */
    private fun laterChange(): Change? = stepsPassed() ?: bridgingChange() ?: meetingChange()

    /** The change that bridges or slides each section between two rounds that the move parts ([BlendBridges]). */
    private fun bridgingChange(): Change? {
        val bridges = BlendBridges(body, surfaces::getValue, move, tolerance, edgesAt)
        val built = bridges.of(unmet + lost.keys)
        return if (built.isEmpty()) null else bridging(UNMET, bridges, built, given.placed, facesAt::getValue)
    }

    /** [change] where no step has been passed: how the faces round the moved ones meet anew. */
    private fun meetingChange(): Change? {
        val changing = move.closing && depth < LEVELS
        val settled = unmet.isEmpty() && lost.isEmpty()
        val closed = if (changing && settled) flatFacesClosed() else emptySet()
        val quiet = move.flips && depth < LEVELS && settled && closed.isEmpty()
        val reshaped = if (quiet) reshaping() else null
        val flips = if (quiet && reshaped == null) flipping() else emptyList()
        val shut = closed.ifEmpty { if (changing) emptySet() else closedBetween(flips) }
        return when {
            unmet.isNotEmpty() -> Change(
                UNMET,
                unmet.map { it.position },
                unmet.flatMap { facesAt.getValue(it) }.map { it.name }.distinct(),
            ) { CornerSplits(body, unmet, ::splitCorner, tolerance, seams = touching).let { it.result() to it.made } }
            lost.isNotEmpty() -> regained()
            reshaped != null -> reshaped
            // Where what is left does not move either, the move has turned the body inside out, not closed a face of it.
            shut.isNotEmpty() -> Change(CLOSES, listOf(shut.first().bounds.center), shut.map { it.name }) {
                val moving = changes.moving.takeIf(shut::containsAll).orEmpty()
                closing(moving) { Collapse(body, shut, tolerance.linear) { _, edge -> !turned(edge) }.result() } to emptySet()
            }
            flips.isNotEmpty() -> changeAt(flips)
            else -> null
        }
    }

    private fun changeAt(flips: List<Edge>): Change {
        joinedStrip(flips)?.let { return it }
        val running = RunOnEdges.Finder(body, ::stays, { vertices.getValue(it).position }, surfaces::getValue, ::settled, tolerance)
        return flipsChange(body, flips, running, CLOSES) { flipped(flips) }
    }

    private fun joinedStrip(flips: List<Edge>): Change? {
        if (move !is ShiftMove || !move.resizing) return null
        val (joined, placed) = RoundStrip(body, surfaces::getValue, tolerance, ::turned).of(flips) ?: return null
        val faces = flips.flatMap { facesOf.getValue(it) }.map { it.name }.distinct()
        return Change(CLOSES, placed.corners.map { it.position }, faces) {
            given.placed.add(placed)
            joined to emptySet()
        }
    }

    /** The change that takes one face off each non-adjacent corner of [corners], of five faces or more, to a corner of its own ([CornerSplits.peeling]). */
    private fun peeled(corners: Set<Vertex>): Change {
        val chosen = chosenToPeel(body, corners, facesAt)
        val faces = chosen.flatMap { facesAt.getValue(it) }.map { it.name }.distinct()
        val ways = CornerSplits.peeling(body, chosen, ::splitCorner, tolerance, stood::had)
        val refused = { fail(FailureKind.UNSUPPORTED_GEOMETRY, UNMET, chosen.map { it.position }, faces) }
        return Change(UNMET, chosen.map { it.position }, faces, ways.drop(1), ways.firstOrNull() ?: refused)
    }

    /** The change the steps a face has moved past bring ([StepsPassed]): their walls go, or turn over where the step stands. */
    private fun stepsPassed(): Change? {
        val passed = if (move.flips &&
            depth < LEVELS
        ) {
            StepsPassed.of(changes.moving, facesOf, surfaces::getValue, ::stays, tolerance)
        } else {
            emptyList()
        }
        return passed.takeIf { it.isNotEmpty() }?.let {
            Change(CLOSES, passed.map { it.floor.bounds.center }, passed.flatMap { it.walls + it.floor }.map { it.name }) {
                StepsPassed(body, passed, CLOSES).let { it.result() to it.made }
            }
        }
    }

    /**
     * The change that gives up the edges between corners that are [lost]: flipped where the faces at its ends now meet
     * between its own ([EdgeFlips]), merged round where one face has come through between them ([EdgeMerges]).
     */
    private fun regained(): Change =
        Change(UNMET, lost.keys.map { it.position }, lost.keys.flatMap { facesAt.getValue(it) }.map { it.name }.distinct()) {
            GrooveEnds(body, tolerance).joined(move, lost.keys, facesAt::getValue)?.let { return@Change it }
            val (flips, merges) = closedUp()
            if (flips.isEmpty()) {
                EdgeMerges(body, merges, tolerance, ::stays).let { it.result() to it.made }
            } else {
                flipped(flips)
            }
        }

    /** The body with each of [flips] given up for the edge the faces at its ends meet on ([EdgeFlips]), and those edges. */
    private fun flipped(flips: List<Edge>) = EdgeFlips(body, flips, ::meetingOf, tolerance).let { it.result() to it.made }

    /** The change that closes the edges [collapsing] finds to points, or else takes out a corner's column that sinks ([sinkingChange]). */
    private fun reshaping(): Change? = collapsing().takeIf { it.isNotEmpty() }?.let(::collapse) ?: sinkingChange() ?: partingChange()

    /**
     * The change that takes out the column of a corner the move sinks into a band round it ([CornerBands]), or else puts
     * back the column of one it takes out through a wall ([CornerParts]); none where there is neither.
     */
    private fun partingChange(): Change? {
        val moved = CornerParts.Finder.Moved(surfaces::getValue, ::stays, { vertices.getValue(it).position }) { on, near ->
            outcomeOf { meetings.meetingOf(on, near) }.orNull()
        }
        val bands = CornerBands.Finder(facesOf, facesAt, edgesAt, moved, tolerance)
        val parts = CornerParts.Finder(facesOf, facesAt, edgesAt, moved, tolerance)
        return changes.moving.columnBanding(body, bands, tolerance, CLOSES) { banded = it }
            ?: spread.movedVertices.columnParting(body, parts, tolerance, MEETS_ANEW) { ended = it }
    }

    /** The change that takes out the column of a corner the move sinks into a wall ([CornerSinks]); none where there is none. */
    private fun sinkingChange(): Change? =
        changingFaces.columnSinking(body, CornerSinks.Finder(facesOf, facesAt, edgesAt, tolerance, ::turned), tolerance, CLOSES) {
            ended = it
        }

    /** The change that closes each of [collapses] to a point ([EdgeCollapses]), its corner then not split again. */
    private fun collapse(collapses: List<Edge>): Change =
        Change(CLOSES, collapses.map { it.midpoint }, collapses.flatMap { facesOf.getValue(it) }.map { it.name }.distinct()) {
            EdgeCollapses(body, collapses).let { merged -> (merged.result() to emptySet<Edge>()).also { keptWhole = merged.corners } }
        }

    /**
     * The flat faces a face moved alone closes up, where none of the [flips] its corners ask for can be made: a
     * groove's flank moved further than its flat root is wide passes the root's ends, but the flank across it meets
     * neither the root nor the side the root ends on at a point with it, running along both. The root is gone from
     * between the flanks, which meet.
     */
    private fun closedBetween(flips: List<Edge>): Set<Face> {
        if (flips.isEmpty() || flips.any(::meetsFlipped)) return emptySet()
        val shut = flatFacesClosed()
        val ends = shut.flatMap { face -> face.edges.filter(::turned) }.toSet()
        return shut.takeIf { ends == flips.toSet() && shut.all(::meetAcross) }.orEmpty()
    }

    /**
     * Whether the two faces either side of flat [face], which closes up, then meet where it was: their moved surfaces
     * cross near it. The sides of a block whose top is moved down past its bottom close up so too, but the top and the
     * bottom lie along each other and meet nowhere: the block is turned inside out, and no face of it has closed.
     */
    private fun meetAcross(face: Face): Boolean {
        val across = face.edges.filterNot(::turned).mapNotNull { edge -> facesOf.getValue(edge).firstOrNull { it !== face } }.distinct()
        val moved = across.map(surfaces::getValue)
        // Flat flanks only, so far: what a curved one comes to across a face that closes is still found step by step.
        if (across.size != 2 || across.any { !it.surface.isFlat(tolerance) }) return false
        val at = settled(moved, face.bounds.center)
        val crossing = (moved.first().gradient(at).normalized() cross moved.last().gradient(at).normalized()).length > tolerance.angular
        return crossing && moved.all { abs(it.signedDistance(at)) <= tolerance.linear }
    }

    /** Whether the faces at [edge]'s ends, moved, meet each of its own two at a point: the corners a flip of it would make. */
    private fun meetsFlipped(edge: Edge): Boolean {
        val beside = facesOf.getValue(edge)
        val ends = listOf(edge.startVertex, edge.endVertex).mapNotNull { end -> facesAt.getValue(end).firstOrNull { it !in beside } }
        return beside.all { face -> outcomeOf { meetingOf(listOf(face) + ends, edge) } is Outcome.Done }
    }

    internal fun remadeFaces(): Map<Face, List<Face>> {
        val remade = LinkedHashMap<Face, List<Face>>()
        changes.toRemake(body, local, rename) { placement.second }.forEach { face ->
            // A face that stays as it was, its names too, is kept: its names are looked at, never made anew.
            if (!stays(face) || face.edges.any { edges.getValue(it) !== it } || !keepsNames(face, rename)) {
                val named = rename(face.name) to face.origins.map(rename).toSet()
                val rebuilt = RemadeLoops(face, ::movedLoop)
                val surface = ranOn(noArea.surfaceOf(face, edges, tolerance), rebuilt.loops, tolerance)
                val made = Face(surface, move.forwardOf(face), rebuilt.loops, named.first, named.second)
                remade[face] = listOf(made.also(rebuilt::carryTo))
            }
        }
        return remade
    }

    private fun assembled(remade: Map<Face, List<Face>>): Body {
        fun build(): Body {
            MoveWork.bodiesAssembled++
            val laid = carriedBody(body, remade, emptyList())
            return laid.joinedAt(rejoinedBefore.joining, tolerance).withSidesChanged(body, move, tolerance)
        }
        if (move.closing || move.onItsWay) return build()
        // Joins and changed sides can fail in their own right before a crossing is considered.
        val ready = if (rejoinedBefore.joining.isNotEmpty() || (move is ShiftMove && move.resizing)) build() else null
        return MovedCrossings(placement.second, edges, facesOf, surfaces, tolerance, remade).joined { ready ?: build() }
    }

    private fun placed(): Body {
        whileWanted(going)
        MoveWork.built += 1
        val remade = remadeFaces()
        val landed = assembled(remade)
        // A step on the way of a move made in steps may pass its faces' edges through each other; its last step may not.
        // What the body held before the move, a file's edge off its vertex, is carried over, not the move's fault.
        val before = if (anew.isEmpty()) body else given.whole
        val (moved, findings) = GrooveEnds(landed, tolerance).checked(move) { candidate ->
            val carried = looseCarriedFor(local, placement.second, edges)
            BodyCheck.newFindings(candidate, listOf(before), tolerance, onItsWay = move.onItsWay, carried = carried)
        }
        // A body turned inside out is one of the check's findings: its volume is not measured to tell.
        if (findings.isNotEmpty()) {
            // Two faces that have run into each other across a face that stays where it is, as one a shell is opened
            // through, are named: a shell says of them that its walls merge. Across a face that moves, edges that cross
            // may as well be that face closing up, and it is said as the check found it.
            val across = WallCrossings(tolerance).of(moved)?.takeIf { met ->
                val was = body.faces[moved.faces.indexOf(met.on)]
                move.distanceOf(was) == 0.0 && standsAsItStood(met.on, was)
            }
            across?.let { met ->
                val (one, other) = met.walls.map { it.name }
                val said = "${WallCrossings.RUN_INTO}: $one meets $other, and a body whose faces merge is not built yet"
                fail(FailureKind.UNSUPPORTED_GEOMETRY, said, listOf(met.at), listOf(one, other))
            }
            // What the check found of the moved body is said, and where: it is what there is to look at.
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "$CLOSES: with its faces moved, ${findings.first().message}",
                listOfNotNull(findings.first().at),
                findings.flatMap { it.faces }.distinct(),
            )
        }
        refuseClosedToNothing(remade, tolerance, CLOSES)
        val gone = local.faces.map { face -> abs(move.distanceOf(face)).takeUnless { stays(face) } }
        return if (move.onItsWay) moved else notPassedThrough(moved, gone, tolerance, CLOSES)
    }

    /** [loop] with its edges moved: the very loop where they all stay as they were, as a plate's holes round its moved outline. */
    private fun movedLoop(loop: Loop, placed: Map<Edge, Edge> = edges): Loop =
        loop.takeIf { loop.coedges.all { placed.getValue(it.edge) === it.edge && it.edge !in backwards } }
            ?: Loop(loop.coedges.map { Coedge(placed.getValue(it.edge), it.forward != (it.edge in backwards)) })

    /**
     * The edges that have closed up between corners that are [lost], no two sharing a corner: those to flip, each with
     * a lost corner at both ends, its two faces' offsets no longer meeting near it, one [EdgeFlips.flippable] allows;
     * and those to merge round, whose two lost corners hold the same third face ([EdgeMerges.mergeable]), which has
     * come through between its faces. A lost corner on none of them is refused as it was found.
     */
    private fun closedUp(): Pair<List<Edge>, List<Edge>> {
        val taken = LinkedHashSet<Vertex>()
        val ends = { edge: Edge -> listOf(edge.startVertex, edge.endVertex) }
        val free = { edge: Edge -> ends(edge).all { it in lost } && ends(edge).none { end -> taken.any { it === end } } }
        val take = { edge: Edge -> taken.addAll(ends(edge)) }
        val candidates = lostCandidateEdges(local, lost, edgesAt)
        val flips = candidates.filter { edge -> free(edge) && EdgeFlips.flippable(edge, facesOf, facesAt) && apart(edge) && take(edge) }
        val merges = candidates.filter { edge ->
            (move.merges || edge in rejoined) && free(edge) && EdgeMerges.mergeable(edge, facesOf, facesAt) && passedBy(edge) && take(edge)
        }
        lost.entries.firstOrNull { it.key !in taken }?.let { throw it.value }
        return flips to merges
    }

    /**
     * Whether the third face at both [edge]'s corners has come through between its two faces: where their offsets meet
     * nearest the middle of the corners lies outside that face, moved. Of the two edges between two such corners, this
     * is the one that has closed up; the other, on the third face, runs on where the corners were.
     */
    private fun passedBy(edge: Edge): Boolean {
        val faces = facesOf.getValue(edge)
        if (edge !in rejoined && smoothAlong(edge, faces[0], faces[1], tolerance)) return false
        val third = facesAt.getValue(edge.startVertex).single { it !in faces }
        val at = settled(faces.map(surfaces::getValue), (edge.startVertex.position + edge.endVertex.position) / 2.0)
        val signed = surfaces.getValue(third).signedDistance(at) * (if (move.forwardOf(third)) 1.0 else -1.0)
        return signed > tolerance.linear || (edge in rejoined && abs(signed) > tolerance.linear)
    }

    /** Whether the offsets of [edge]'s two faces no longer meet near it: steps towards both from its middle end on neither. */
    private fun apart(edge: Edge): Boolean {
        val moved = facesOf.getValue(edge).map(surfaces::getValue)
        val nearest = settled(moved, edge.midpoint)
        return moved.any { abs(it.signedDistance(nearest)) > tolerance.linear }
    }

    /**
     * The edges the move closes to a point, neither corner passing the other, to be taken out and their corners made one
     * ([EdgeCollapses]): each a corner of three faces at either end, its own two at both and a third at each, the thirds
     * pieces of one surface, the reverse of a corner of four faces split where pieces of one surface lay across it, as
     * a nut's cone either side of where its top circle touched a flat; no two sharing a corner.
     */
    private fun collapsing(): List<Edge> {
        val taken = LinkedHashSet<Vertex>()
        return changingEdges.filter { edge ->
            val (start, end) = vertices.getValue(edge.startVertex) to vertices.getValue(edge.endVertex)
            val moved = start !== edge.startVertex && end !== edge.endVertex
            if (!moved || edge.isClosed) return@filter false
            // Where the edge's corners came apart where two surfaces touched, as a nut's top circle at a flat, they come
            // back together only as near as the square root of the resolution over the edge's own length: that is together.
            val length = edge.startVertex.position.distanceTo(edge.endVertex.position)
            val closes = length > tolerance.linear && start.position.distanceTo(end.position) <= sqrt(tolerance.linear * length)
            val faces = facesOf.getValue(edge)
            val ends = listOf(edge.startVertex, edge.endVertex).map(facesAt::getValue)
            val thirds = ends.map { at -> at.filterNot { it in faces } }
            val shaped = faces.distinct().size == 2 && ends.all { it.size == CORNER && it.containsAll(faces) } &&
                thirds.all { it.size == 1 } && thirds.first().single() !== thirds.last().single() &&
                coincident(thirds.first().single(), thirds.last().single(), tolerance)
            closes && shaped && taken.none { it === edge.startVertex || it === edge.endVertex } &&
                taken.addAll(listOf(edge.startVertex, edge.endVertex))
        }
    }

    /**
     * The edges to flip ([EdgeFlips]): those whose moved corners have passed each other and that [EdgeFlips.flippable]
     * allows, no two sharing a corner.
     */
    private fun flipping(): List<Edge> {
        val taken = LinkedHashSet<Vertex>()
        return changingEdges.filter { edge ->
            turned(edge) && EdgeFlips.flippable(edge, facesOf, facesAt) &&
                taken.none { it === edge.startVertex || it === edge.endVertex } && taken.addAll(listOf(edge.startVertex, edge.endVertex))
        }
    }

    /**
     * Where [faces] meet, unmoved and moved: found from [edge]'s middle, and from between its moved corners
     * ([TouchingCorners.flipMeeting]).
     */
    private fun meetingOf(faces: List<Face>, edge: Edge): Pair<Vec3, Vec3> {
        val moved = (vertices.getValue(edge.startVertex).position + vertices.getValue(edge.endVertex).position) / 2.0
        val where = touching.flipMeeting(faces, edge.midpoint, moved, meetings::meetingOf)
        if (!faces.all(::stays)) return where
        val onEnd = trimmedCrossing(faces, where.first, tolerance) { given.whole.faceCalled(it.name) }
        return if (onEnd == null) where else onEnd to onEnd
    }

    /** Whether [edge]'s moved corners have passed each other: it now runs the other way, or has no length left. */
    private fun turned(edge: Edge): Boolean {
        val (start, end) = vertices.getValue(edge.startVertex) to vertices.getValue(edge.endVertex)
        // Corners that stand where they stood have not passed each other, though a file's curve may run back on itself there.
        if (edge.isClosed || (start === edge.startVertex && end === edge.endVertex)) return false
        return ((end.position - start.position) dot lie(edge, tolerance)) <= tolerance.linear
    }

    /**
     * The chamfer-like faces the move closes up, flat or on a cone: some of their edges' corners have passed each other,
     * and too few are left that have not to bound anything. A chamfer narrower than an offset can hold closes so, its
     * two long edges left; a corner's facet with none. A chamfer round a hole or a boss is a band between two edges that
     * each close on themselves, with no corner to pass another along an edge: it has closed where the two edges' own
     * corners have passed each other across it.
     */
    private fun flatFacesClosed(): Set<Face> = changingFaces.filter { face ->
        val chamfer = face.surface is Cone || face.surface.isFlat(tolerance)
        val band = face.closedBand
        when {
            !chamfer -> false
            band -> spread.passed(face.loops.first().coedges.single().startVertex, face.loops.last().coedges.single().startVertex)
            else -> face.loops.size == 1 && face.edges.any(::turned) && face.edges.count { !turned(it) } <= 2
        }
    }.toSet()

    /**
     * Where [vertex]'s faces' offsets meet: first the least move that puts it on each face's moved tangent plane, which
     * is where they meet when they are planes and moves it along the shared normal where they meet smoothly, then
     * Gauss–Newton steps on the moved surfaces themselves.
     */
    private fun meeting(vertex: Vertex): Vec3 {
        val faces = facesAt.getValue(vertex)
        val found = if (move is DraftMove && faces.size == CORNER && vertex !in rejoinedAt) {
            draftCorner(vertex, faces, move)
        } else {
            sought(vertex, faces)
        }
        // Settled on the far crossing of the edge between two that stay: the near one on the corner's side is taken.
        val kept = edgesAt.getValue(vertex).firstOrNull { edge -> facesOf.getValue(edge).let { it.size == 2 && it.all(::stays) } }
        val third = kept?.let { edge -> faces.singleOrNull { it !in facesOf.getValue(edge) } }
        if (kept == null || third == null || carriedSnap.sameHand(faces, vertex.position, found)) return found
        return crossingsEitherWay(kept.curve, surfaces.getValue(third), found, body.bounds.size.length)
            .filter { at -> surfaces.hold(faces, at, tolerance) && carriedSnap.sameHand(faces, vertex.position, at) }
            .minByOrNull { it.distanceTo(found) }
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, UNMET, listOf(vertex.position))
    }

    private fun sought(vertex: Vertex, faces: List<Face>): Vec3 = meetings.within(
        touching.corner(vertex, faces) ?: alongKept(vertex) ?: carriedSnap.onSeam(vertex, seams, edgesAt, facesAt)
            ?: touching.runOut.nearest(vertex, faces) { meeting(faces, vertex.position, reachAt(vertex)) }
            ?: carriedSnap.knifeCorner(vertex, faces, edgesAt)
            ?: meeting(faces, vertex.position, reachAt(vertex)),
        vertex.position,
    )

    private fun draftCorner(vertex: Vertex, faces: List<Face>, draft: DraftMove): Vec3 {
        val edges = edgesAt.getValue(vertex)
        if (edges.any { it in anew || it in rejoined }) return sought(vertex, faces)
        val sides = edges.map { edge -> facesOf.getValue(edge).map(faces::indexOf) }
        if (sides.any { -1 in it }) return sought(vertex, faces)
        val corner = DraftCorner(draft, tolerance, edges, sides, faces)
        return given.draftCorners.find(vertex, corner, meetings) { sought(vertex, faces) }
    }

    /**
     * Where the one face of [vertex]'s three that moves crosses the edge between the two that stay: the corner slides
     * along that edge. Along a smooth one the two touch alone, though they lie within the tolerance of each other a long
     * way either side of it, so a corner found by steps onto all three may settle that far off it (a file's round written
     * as a B-spline beside a cylinder it runs on from, at a flat face pulled). Along one they cross on, steps from the
     * corner's tangent planes go astray where the moved face meets the edge at a graze, as a threaded hole's end face
     * meets the edge between its flanks, and the corner slides millimetres along it for a tenth of one: it is found within
     * the edge or past its end, nearest the corner. None where no such edge is there or the face does not cross it.
     */
    private fun alongKept(vertex: Vertex): Vec3? {
        val faces = facesAt.getValue(vertex)
        // Carried with its face it stays where that puts it only on the edge itself: two that stay and touch lie within
        // the tolerance of each other well beside the edge, and a corner carried there is on every face and off the edge.
        val (kept, third) = (if (faces.size == CORNER) keptCrossingAt(keptEdges, anew, vertex, vertex in rejoinedAt) else null)
            ?.takeUnless { onCurves(it.first, carried(faces, vertex.position, reachAt(vertex)), reachAt(vertex)) } ?: return null
        val smooth = kept.firstOrNull { edge -> facesOf.getValue(edge).let { pair -> smoothAlong(edge, pair[0], pair[1], tolerance) } }
        val moving = surfaces.getValue(third)
        val on = keptEdges.holding(faces, kept, surfaces::getValue)
        val edge = kept.first()
        val within = crossingAlong(edge, if (edge.startVertex === vertex) edge.start else edge.end, moving)?.takeIf(on)
        val past = pastEnd(edge, vertex, third, moving)?.takeIf(on)
        val found = smooth?.let { crossingOn(it.curve, moving, vertex.position, MEETING_STEPS) }?.takeIf(on)
            ?: listOfNotNull(within, past).minByOrNull { it.distanceTo(vertex.position) }
        return found?.let { carriedSnap.refine(edgesAt.getValue(vertex), faces, (smooth ?: edge).curve, it) }
    }

    private fun pastEnd(kept: Edge, vertex: Vertex, third: Face, moving: Surface): Vec3? {
        val pair = facesOf.getValue(kept)
        val walk = WallWalk.off(kept, vertex, pair.map(surfaces::getValue), moving, tolerance) ?: return null
        return if (walks == null) walk.crossing() else walks.past(pair.map { it.name } + third.name, walk)
    }

    /**
     * Where [three] faces of [corner], which splits, now meet, found from it, and whether the corner's [fourth] face,
     * moved, keeps that point, judged by its whole surface; null where they do not meet. Two corners of one pin's foot on a
     * disk's rim may have the same four faces round them: the corner was once found by its faces alone, the same one for
     * both, and the other's new corner was placed across the pin from it.
     */
    private fun splitCorner(corner: Vertex, three: List<Face>, fourth: Face): Pair<Vec3, Boolean>? {
        stillWanted()
        whileWanted(going)
        val near = stood.of(three, corner.position) ?: splitMeeting(corner, three, fourth) ?: return null
        val found = touching.retained(corner, three, near) ?: near
        val outside = surfaces.getValue(fourth).signedDistance(found) * if (move.forwardOf(fourth)) 1.0 else -1.0
        return found to (outside <= tolerance.linear)
    }

    /**
     * Where three faces at a corner that splits meet. A corner of many faces is asked with each of the rest as the fourth
     * in turn: where the three meet hangs on the fourth only where it runs smoothly into the two that stay
     * ([TouchingCorners.besideFourth]), so every other search is made once for the three.
     */
    private fun splitMeeting(corner: Vertex, three: List<Face>, fourth: Face): Vec3? {
        val key = corner to three
        val moved = three.map(surfaces::getValue)
        val on = onAll(moved, tolerance)
        val first = splitFirst.once(key) { touching.corner(corner, three) ?: touching.onStayingEdge(corner, three)?.takeIf(on) }
        val beside = if (first == null) touching.besideFourth(corner, three, fourth) else null
        // Two of them may touch along a line, as a flat face along a cone, which the third crosses: steps towards where
        // all three meet stall beside that line, so the point is taken on it.
        val near = {
            keptRound(three) { strips.boreEnd(corner, three) }
                ?: pieces.towards(corner, three, facesAt.getValue(corner).maxOf { abs(move.distanceOf(it)) })
        }
        val onSide = { at: Vec3 -> three.all { onCylinderSide(it, surfaces.getValue(it), corner, at, tolerance) } }
        val offAxis = {
            offCylinderAxis(three, surfaces, near(), tolerance)?.let { outcomeOf { meeting(three, it) }.orNull() }?.takeIf(onSide)
        }
        if (beside != null) return beside.takeIf(onSide) ?: offAxis()
        return splitFound.once(key) {
            MoveWork.splitMeetings += 1
            // Faces whose normals at the corner lie in one plane give steps from it no way to go.
            val level = handOf(three.map { it.normalAt(corner.position) }) == null
            val reach = { levelReach(corner.position, three.maxOf { abs(move.distanceOf(it)) }, body.bounds.size.length) }
            val raw = keptRound(three) { strips.alongCylinder(corner, three) }?.takeIf(on) ?: first
                ?: (if (level) touching.onStayingMeeting(corner, three, reach()) else null)
                ?: outcomeOf { meeting(three, near()) }.orNull() ?: meetings.onTouching(moved, near())?.takeIf(on)
            raw?.takeIf(onSide) ?: offAxis()
        } ?: splitAnalytic(corner, three, fourth, near, onSide)
    }

    private fun keptRound(three: List<Face>, at: () -> Vec3?): Vec3? = if (move.keepsRounded && three.all(::stays)) at() else null

    private fun splitAnalytic(corner: Vertex, three: List<Face>, fourth: Face, near: () -> Vec3, onSide: (Vec3) -> Boolean): Vec3? {
        if (!three.all(::stays) || handOf(three.map { it.normalAt(corner.position) }) != null) return null
        val moved = three.map(surfaces::getValue)
        return onAnalyticMeeting(
            Triple(corner.position, near(), body.bounds.size.length),
            surfaces.getValue(fourth) to move.forwardOf(fourth),
            moved,
            tolerance,
            onAll(moved, tolerance),
        )?.takeIf(onSide)
    }

    private val stood = StoodCorners(whole, shut, surfaces::getValue, tolerance)

    private val splitFirst = SplitMeetings()

    private val splitFound = SplitMeetings()

    /**
     * Where the corner of [faces] at [p] goes with a face carried whole, if the move says so and that point lies on every
     * moved surface, within [reach]: a face shifted along carries its corners straight, which holds only where the faces
     * that stay run on along the shift, and not where a thread's flanks wind round.
     */
    private fun carried(faces: List<Face>, p: Vec3, reach: Double = tolerance.linear): Vec3? = move.cornerCarried(faces, p)
        ?.takeIf { at -> faces.all { abs(surfaces.getValue(it).signedDistance(at)) <= reach } }

    /**
     * How near its faces [vertex] carried is held: a file's corner at a loose edge's end as near as a cut's curve reaches
     * it there ([Began.loose]), the faces having met there no more nearly; any other to the tolerance.
     */
    private fun reachAt(vertex: Vertex): Double = maxOf(tolerance.linear, given.loose[vertex] ?: 0.0)

    /** Where the offsets of [vertex]'s two faces now meet, stepped onto both from it carried along their normals. */
    private fun alongTwo(vertex: Vertex): Vec3 {
        val faces = facesAt.getValue(vertex)
        val p = vertex.position
        val moved = faces.map(surfaces::getValue)
        val stepped = settled(moved, p + leastSquares(faces.map { it.normalAt(p) }, faces.map(move::distanceOf)))
        return stepped.takeIf { at -> moved.all { abs(it.signedDistance(at)) <= tolerance.linear } }
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, UNMET, listOf(p))
    }

    /** Where the offsets of [faces], which meet at [p], now meet. */
    private fun meeting(faces: List<Face>, p: Vec3, reach: Double = tolerance.linear): Vec3 {
        val normals = faces.map { it.normalAt(p) }
        val distances = faces.map(move::distanceOf)
        val moved = faces.map(surfaces::getValue)
        // A corner of a face carried whole goes with it, where the faces that stay run on along the move.
        carried(faces, p, reach)?.let { return it }
        return meetings.cornerAt(p, normals, distances, moved, tolerance)
    }

    /** [edge] moved: on its faces' offsets, between its moved vertices, running the way it ran. */
    private fun moved(edge: Edge): Edge {
        // An edge a change made between corners it placed where they now lie is placed with them ([BlendBridges]).
        if (edge in given.placed.edges) return edge
        val (a, b) = facesOf.getValue(edge).let { it.first() to it.last() }
        val (start, end) = vertices.getValue(edge.startVertex) to vertices.getValue(edge.endVertex)
        // The point a face of no area touches a corner at goes with the corner.
        if (noArea.touches(a, b)) return pointAt(edge, start)
        // An edge a change has made on no curve yet is found where its faces meet, though both stay.
        val staying = stays(a) && stays(b) && edge !in rejoined && edge !in anew
        val whereItWas = start === edge.startVertex && end === edge.endVertex
        // An edge a flip has left with a new corner ([EdgeFlips]) still spans to its old one, and is spanned anew.
        if (whereItWas && looseKept.rests(edge, a, b, staying)) return edge
        val middle = edge.midpoint
        val (curve, from, to) = respanned(edge, a to b, start.position to end.position, staying)
        val (first, last) = if (edge in backwards) end to start else start to end
        if (!ends(edge, curve, from to first.position, to to last.position)) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, "an edge's offset misses its corners' offsets", listOf(middle))
        }
        return Edge(curve, from, to, first, last)
    }

    /** Whether [curve] ends at the moved corners of [edge], [from] its start's and [to] its end's, each as near as [reachOf] asks. */
    private fun ends(edge: Edge, curve: Curve, from: Pair<Double, Vec3>, to: Pair<Double, Vec3>): Boolean {
        val reaches = listOf(edge.startVertex, edge.endVertex).map(::reachOf).let { if (edge in backwards) it.reversed() else it }
        return curve.point(from.first).distanceTo(from.second) <= reaches[0] && curve.point(to.first).distanceTo(to.second) <= reaches[1]
    }

    /** Whether [curve] passes both moved corners of [edge], [start] and [end], each as near as [reachOf] asks. */
    private fun passes(curve: Curve, edge: Edge, start: Vec3, end: Vec3): Boolean {
        val off = { at: Vec3 -> curve.point(curve.parameter(at)).distanceTo(at) }
        return off(start) <= reachOf(edge.startVertex) && off(end) <= reachOf(edge.endVertex)
    }

    /**
     * [span] of [edge]'s moved curve with its start below its end. A curve that does not close on itself has one piece
     * between two points, so where its parameter falls from the edge's start to its end it runs against the edge: the
     * edge keeps it and runs from its end to its start, or, its corners having passed each other, has closed up.
     */
    private fun ordered(edge: Edge, span: Triple<Curve, Double, Double>): Triple<Curve, Double, Double> {
        val (curve, from, to) = span
        if (edge.isClosed || curve.period != null || to > from) return span
        val (start, end) = vertices.getValue(edge.startVertex).position to vertices.getValue(edge.endVertex).position
        if (((end - start) dot lie(edge, tolerance)) <= 0.0) facesOf.getValue(edge).let { closedUp(it.first(), it.last(), start) }
        if (edge in backwards) backwards -= edge else backwards += edge
        return Triple(curve, to, from)
    }

    /** Refuses a move that takes the corners of the edge between [a] and [b] past each other, at [at]. */
    private fun closedUp(a: Face, b: Face, at: Vec3): Nothing {
        // Of one face moved alone that is said of the edge and its two faces.
        val said = if (move.closing) CLOSES else "$MEETS_ANEW: the edge between ${a.name} and ${b.name} would close up"
        fail(FailureKind.UNSUPPORTED_GEOMETRY, said, listOf(at), listOf(a.name, b.name))
    }

    /** [edge]'s curve from [start] to [end] as the move carries it with its faces [a] and [b], or where they now meet. */
    private fun spanned(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Triple<Curve, Double, Double> =
        ordered(edge, (if (edge in anew) null else carried(edge, a, b, start, end)) ?: met(edge, a, b, start, end))

    /**
     * [edge]'s curve as the move carries it from [start] to [end]: whole with both its faces [a] and [b], or along the
     * line they meet smoothly on; null where they cross and meet anew, or where both stay and the curve stops short of a
     * corner that moved on along it ([endsShort]).
     */
    private fun carried(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Triple<Curve, Double, Double>? =
        pieces.laidSeam(edge, a, b, start, end)
            ?: move.carriedCurve(edge, a to b, start to end, tolerance)
                ?.let { closedSpanAsBefore(it, edge, start, reachOf(edge.startVertex)) ?: spanOf(it, start, end, edge.isClosed, tolerance) }
                ?.takeIf { (curve) -> edge.isClosed || !stays(a) || !stays(b) || !endsShort(curve, edge, vertices, ::reachOf) }

    private fun kept(edge: Edge, start: Vec3, end: Vec3): Triple<Curve, Double, Double>? =
        keptCurve(edge, start to end, given.looseOf(edge.curve), seams.of(edge), tolerance)

    /** [edge]'s curve between its moved corners [ends], on its faces [between]: as it was, where it [stays] and still runs through them. */
    private fun respanned(edge: Edge, between: Pair<Face, Face>, ends: Pair<Vec3, Vec3>, stays: Boolean): Triple<Curve, Double, Double> {
        val (a, b) = between
        val (start, end) = ends
        if (stays && (move as? ShiftMove)?.sectionOn(edge) != null) return spanned(edge, a, b, start, end)
        return (if (stays) kept(edge, start, end) ?: parting(edge, a, b, ends, tolerance) else null) ?: spanned(edge, a, b, start, end)
    }

    /** Where faces [a] and [b]'s offsets meet near [edge], from [start] to [end], running the way [edge] ran. */
    private fun met(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Triple<Curve, Double, Double> =
        kept(edge, start, end)?.takeIf { edge !in anew && fittedStill(a, b, surfaces) }
            ?: if (touchingStill(edge, a, b)) unsearched(edge, a to b, start to end) ?: unfound(edge) else searched(edge, a, b, start, end)

    private fun searched(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Triple<Curve, Double, Double> {
        val (first, second) = surfaces.getValue(a) to surfaces.getValue(b)
        val placeholder = edge in anew && edge.curve is Line
        val seed = if (placeholder) (start + end) / 2.0 else edge.midpoint
        val middle = meetingSteps(listOf(first, second), seed, MEETING_STEPS)
        val reach = edge.box.size.length + start.distanceTo(edge.startVertex.position) + end.distanceTo(edge.endVertex.position) +
            tolerance.linear
        val region = about(listOf(start, end, middle), reach)
        val judge = EdgeReach(edge, Triple(start, end, middle), first to second, tolerance) { passes(it, edge, start, end) }
        val parts = { (move as? ShiftMove)?.parts(edge, a, b, edge in anew) == true }
        val branches = followed.on(first, second, listOf(a, b).all(::stays))
        val searching = Searching(region, tolerance, going, ::reachOf, branches, parts, move.followOnly)
        val ends = MeetingEnds(first to second, start to end, searching)
        val (curves, byEnds) = meetingIn(edge, ends, middle) { judge.reaches(it, emptySet()) }
        val reached = curves.filter { judge.reaches(it, byEnds) }.ifEmpty {
            // No search reaches a corner the two touch at: their branch is followed out of it.
            listOfNotNull(leavingTouch(edge, ends) { true }?.takeIf { judge.reaches(it, setOf(it)) })
        }
        if (reached.isEmpty()) unsearched(edge, a to b, start to end)?.let { return it }
        val found = pickReached(reached, edge.isClosed, middle) { judge.miss(it, byEnds) } ?: unfound(edge)
        val between = (a.surface to b.surface) to (surfaces.getValue(a) to surfaces.getValue(b))
        val held = if (placeholder) null else heldAs(move, a, b, between)
        val (crossing, passed) = held?.let { runOf(edge, it, found, start to end, tolerance) } ?: (null to false)
        if (passed) closedUp(a, b, start)
        val (spanned, flipped) = spanOriented(found, edge, Triple(start, end, middle), crossing to placeholder, tolerance)
        if (flipped) backwards += edge
        return spanned
    }

    /**
     * Whether [a] and [b] stay where they were and touch along [edge]: they meet along its own line alone, no other line
     * of theirs is the edge, and a search where two surfaces only touch is long and finds none.
     */
    private fun touchingStill(edge: Edge, a: Face, b: Face): Boolean =
        edge !in anew && edge.curve !is TouchingBranch && stays(a) && stays(b) && smoothAlong(edge, a, b, tolerance)

    /** [edge]'s curve between [ends] where a search of the offsets of its faces [between] finds none: carried along, or its own. */
    private fun unsearched(edge: Edge, between: Pair<Face, Face>, ends: Pair<Vec3, Vec3>): Triple<Curve, Double, Double>? {
        val offsets = surfaces.getValue(between.first) to surfaces.getValue(between.second)
        return carriedAlong(edge, offsets, ends, tolerance)?.let { Triple(it, edge.start, edge.end) }
            ?: kept(edge, ends.first, ends.second)?.takeIf {
                lyingStill(edge in anew, stays(between.first) && stays(between.second), it, offsets, tolerance)
            }
    }
}

private fun SurfaceMeetings.cornerAt(
    p: Vec3,
    normals: List<Vec3>,
    distances: List<Double>,
    moved: List<Surface>,
    tolerance: Tolerance,
): Vec3 {
    // Faces moving alike carry their smooth corner along their shared normal.
    val carried = p + normals.first() * distances.first()
    val together = normals.all { it.distanceTo(normals.first()) <= SMOOTH } &&
        distances.all { abs(it - distances.first()) <= tolerance.linear } &&
        moved.all { abs(it.signedDistance(carried)) <= tolerance.linear }
    if (together) return carried
    val stepped = settled(moved, p + leastSquares(normals, distances))
    // At a smooth join the third face locates the corner along the line of contact.
    val settled = onAll(moved, tolerance)
    // Beyond a spline border a point can meet all three surfaces away from their contact line.
    val off = moved.any { it.beyond(stepped) > tolerance.linear }
    val found = planeTangentPairMeeting(moved, tolerance)?.takeIf(settled)
        ?: touchingMeeting(normals, moved, stepped, carried, smoothToo = false)
        // A try only: where the line they touch on cannot be found, the corner stays where the steps settled.
        ?: tried { touchingMeeting(normals, moved, stepped, carried, smoothToo = true) }
            ?.takeIf { (off || it.distanceTo(stepped) <= NUDGE) && settled(it) }
        ?: stepped
    return found.takeIf(settled) ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, UNMET, listOf(p))
}

/** How a curve two moved surfaces meet on is judged against an edge's moved corners and the middle point found between them. */
private class EdgeReach(
    private val edge: Edge,
    private val corners: Triple<Vec3, Vec3, Vec3>,
    private val offsets: Pair<Surface, Surface>,
    private val tolerance: Tolerance,
    private val passes: (Curve) -> Boolean,
) {
    // Two round faces of one radius whose axes cross meet in two curves that cross each other, as two fillets at a
    // corner do: once little is left of their radius the two lie close together, and the steps towards a middle
    // point may end on the other one. An open edge's curve is the one through both its corners; the middle only
    // chooses between several of those, and places a closed edge, which has no two corners.
    // Where the two touch along the edge, as a round under a plane it meets smoothly, the steps cannot tell which way to
    // go and stop off both offsets, between the two curves an offset round's crossing of the plane gives: such a middle
    // places nothing, and the closed edge's curve is the one through its corner.
    private val placed = listOf(offsets.first, offsets.second).all { abs(it.signedDistance(corners.third)) <= tolerance.linear }

    // Along a curve the two only touch on, the steps towards a middle point crawl and stop short: its ends place it.
    fun miss(curve: Curve, byEnds: Set<Curve>): Double {
        val (start, end, middle) = corners
        val placed = if (curve in byEnds) listOf(start, end) else listOf(start, end, middle)
        return placed.maxOf { curve.point(curve.parameter(it)).distanceTo(it) }
    }

    fun reaches(curve: Curve, byEnds: Set<Curve>): Boolean = when {
        !edge.isClosed -> passes(curve)
        placed -> placedBy(miss(curve, byEnds), curve, offsets, corners.third, tolerance)
        else -> miss(curve, byEnds + curve) <= tolerance.linear * ENDS
    }
}

/**
 * Whether [curve], [missed] by the middle point the steps placed at [middle] on both [offsets], is placed by it:
 * passed as near as the ends ask, or touched along there ([touchesAlong]).
 */
private fun placedBy(missed: Double, curve: Curve, offsets: Pair<Surface, Surface>, middle: Vec3, tolerance: Tolerance): Boolean =
    missed <= tolerance.linear * ENDS || touchesAlong(curve, offsets, middle, tolerance)

/** Refuses [edge], where its faces' offsets were found to meet nowhere near it. */
private fun unfound(edge: Edge): Nothing =
    fail(FailureKind.UNSUPPORTED_GEOMETRY, "where two faces' offsets meet near an edge was not found", listOf(edge.midpoint))

/**
 * [curve], [edge]'s own carried point by point, over the span [edge] had, where [edge] is closed on a curve that does
 * not repeat and that span still runs from [start] round to it within [reach]. Null for any other edge.
 */
private fun closedSpanAsBefore(curve: Curve, edge: Edge, start: Vec3, reach: Double): Triple<Curve, Double, Double>? =
    Triple(curve, edge.start, edge.end).takeIf {
        edge.isClosed && curve.period == null &&
            listOf(edge.start, edge.end).all { t -> curve.point(t).distanceTo(start) <= reach }
    }

/**
 * [edge]'s own curve between [ends], the way it ran; null where the curve does not reach both, or they have
 * passed each other. A closed edge on a curve that does not repeat keeps its span where its corner stays.
 */
private fun keptCurve(
    edge: Edge,
    ends: Pair<Vec3, Vec3>,
    loose: Double,
    seam: Curve?,
    tolerance: Tolerance,
): Triple<Curve, Double, Double>? {
    val (start, end) = ends
    return if (edge.isClosed && edge.curve.period == null) {
        Triple(edge.curve, edge.start, edge.end).takeIf { start.distanceTo(edge.startVertex.position) <= tolerance.linear }
    } else {
        val line = straight(edge.curve, maxOf(Tolerance.DEFAULT.linear, loose))
        listOfNotNull(edge.curve, line, seam).firstNotNullOfOrNull { kept ->
            spanOf(kept, start, end, edge.isClosed, tolerance).takeIf { (curve, from, to) ->
                from < to && curve.point(from).distanceTo(start) <= tolerance.linear && curve.point(to).distanceTo(end) <= tolerance.linear
            }
        }
    }
}

private fun lyingStill(
    isNew: Boolean,
    bothStay: Boolean,
    spanned: Triple<Curve, Double, Double>,
    offsets: Pair<Surface, Surface>,
    tolerance: Tolerance,
): Boolean {
    if (!isNew) return bothStay
    val (curve, from, to) = spanned
    val (first, second) = offsets
    return List(STILL + 1) { curve.point(from + (to - from) * it / STILL) }.all { at ->
        abs(first.signedDistance(at)) <= tolerance.linear && abs(second.signedDistance(at)) <= tolerance.linear
    }
}

/** How far apart two unit normals may be for their faces to meet smoothly. */
internal const val MEETING_STEPS = 12
private const val CLOSES = OFFSETS_CLOSE
private const val UNMET = UNMET_CORNER

/** How a face is refused that would move away from another piece of its own surface it meets at a corner alone. */
private const val PARTED = "at a corner alone: a face moved away from one it meets so is not built yet"

/** How a move is refused that would take an edge across another of its face: no corner passes another to say so. */
internal const val MEETS_ANEW = "moved this far its faces would meet differently, which is not built yet"

/** What a change in how the faces meet is refused as, where it cannot be made. */
private val REFUSALS = listOf(CLOSES, UNMET)

/** The faces at a plain corner. */
private const val CORNER = 3

/** How many times at most the faces that close and the edges that flip are found again, a level each. */
private const val LEVELS = 8

/** How far, in millimetres, a corner settled on two touching faces may be moved along the line they touch on. */
private const val NUDGE = 1e-3

/** The pieces an edge kept as it lies is checked at. */
private const val STILL = 4

/**
 * What faces closed up on the way to a body left to be met anew, though the faces beside stay: the [edges] between those
 * faces, and the [corners] at their ends. A change in how the faces meet made since does not settle them. [joining] are
 * the corners changes left between two edges of one curve, joined once the body is placed.
 */
internal class Rejoined(
    val edges: Set<Edge>,
    val corners: Set<Vertex>,
    val joining: Set<Vertex> = emptySet(),
    val peeling: Set<Vertex> = emptySet(),
    val split: Set<Vertex> = emptySet(),
) {
    companion object {
        val NONE = Rejoined(emptySet(), emptySet())
    }
}

/** How many times as far as a file's edge lies off its faces a curve may pass a corner the edge ends at. */
private const val LOOSE_REACH = 4.0

/**
 * How far from a file's edge lying [by] off its faces a curve or a line of a surface's parameters may pass and still be
 * where the edge is, as a cut's curve holds it ([Body.looseness]): within [LOOSEST_FIT], or [LOOSE_REACH] times as far
 * where that is further. Across a tangent face a small stray across the edge is a larger one along the face.
 */
internal fun looseReach(by: Double): Double = maxOf(LOOSEST_FIT, by * LOOSE_REACH)

internal object DraftCornerWork {
    var searches = 0L
        internal set
    var reused = 0L
        internal set
}

// A draft gives each named face one slope. Smoothness and a crossing's reach also depend on the face's span.
internal class DraftCorner(
    private val move: DraftMove,
    private val fit: Tolerance,
    private val edges: List<Edge>,
    private val sides: List<List<Int>>,
    private val faces: List<Face>,
) {
    fun matches(other: DraftCorner): Boolean = move === other.move && fit == other.fit && edges == other.edges && sameFaces(other)

    private fun sameFaces(other: DraftCorner): Boolean = sides == other.sides && faces.indices.all { i -> alike(faces[i], other.faces[i]) }

    private fun alike(a: Face, b: Face): Boolean = a === b || (sameSide(a, b) && a.bounds.size.length == b.bounds.size.length)

    private fun sameSide(a: Face, b: Face): Boolean = a.surface === b.surface && a.forward == b.forward && a.name == b.name
}

// One successful search per vertex of this edit. A search along a touching line can read edges elsewhere on the body.
internal class DraftCorners {
    private val found = LinkedHashMap<Vertex, Pair<DraftCorner, Vec3>>()

    fun find(vertex: Vertex, corner: DraftCorner, meetings: SurfaceMeetings, search: () -> Vec3): Vec3 {
        val previous = found[vertex]
        if (previous != null && previous.first.matches(corner)) {
            DraftCornerWork.reused++
            return previous.second
        }
        DraftCornerWork.searches++
        val before = meetings.linesSought
        val point = search()
        if (meetings.linesSought == before) found[vertex] = corner to point
        return point
    }
}

/**
 * What [whole], the body a move began on, held as a file left it: its [edges], one of which at rest is kept as it is,
 * its vertices off its curve's ends or not; and how [loose] each corner one of its loose edges ends at is held, as a
 * cut's curve holds it ([looseReach]).
 */
internal class Began(val whole: Body) {
    val draftCorners by lazy { DraftCorners() }
    val edges: Set<Edge> get() = whole.facesOf.keys

    /** The corners and edges a change made where they now lie, which are not moved again ([BlendBridges]). */
    val placed = Placed()

    val loose: Map<Vertex, Double> by lazy {
        whole.looseness.flatMap { (edge, by) -> listOf(edge.startVertex, edge.endVertex).map { it to looseReach(by) } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.max() }
    }

    /** How loosely the file wrote the curves of [whole]'s loose edges, by curve. */
    private val looseCurves: Map<Curve, Double> by lazy {
        whole.looseness.entries.groupBy({ it.key.curve }, { it.value }).mapValues { it.value.max() }
    }

    /** How loosely the file wrote [curve], as the curve of an edge of the body the move began on: none where it wrote no such edge. */
    fun looseOf(curve: Curve): Double = looseCurves[curve] ?: 0.0

    private var others = 0

    /** Whether another way of making a change may be tried: a few in all, as each may ask for more in its turn. */
    fun another(): Boolean = others++ < OTHER_WAYS

    private companion object {
        /** How many other ways of making its changes one move may try. */
        const val OTHER_WAYS = 2
    }
}

/**
 * A straight [edge] that parts two pieces of one surface, [a] and [b], as a file parts a flat face where the
 * sweep that made it turns from a straight to an arc: a line between its moved corners, [ends], where it still
 * lies on the surface. The two pieces do not meet along any one line; where the corners go, the line goes, as far
 * along the wall beside it as the round end slides (a slot's tapered wall moved slides its end many times as far).
 */
private fun parting(edge: Edge, a: Face, b: Face, ends: Pair<Vec3, Vec3>, tolerance: Tolerance): Triple<Curve, Double, Double>? {
    val (start, end) = ends
    val surface = a.surface.takeIf { edge.curve is Line && it.coincidesWith(b.surface, tolerance, edge.midpoint) } ?: return null
    val length = start.distanceTo(end)
    if (length <= tolerance.linear) return null
    val line = Line(start, (end - start) * (1.0 / length))
    return Triple<Curve, Double, Double>(line, 0.0, length).takeIf {
        abs(surface.signedDistance(line.point(length / 2))) <=
            tolerance.linear
    }
}

/**
 * Whether [a] and [b] both lie on the surfaces they had, by [surfaces], one of them a file's B-spline: they meet where
 * they met, and an edge between them that its own line still spans is not searched for again. Two of a file's fillets
 * end to end all but touch along their seam, and a search for where they cross there is long and finds nothing.
 */
private fun fittedStill(a: Face, b: Face, surfaces: Map<Face, Surface>): Boolean =
    surfaces[a] === a.surface && surfaces[b] === b.surface && (a.surface is BSplineSurface || b.surface is BSplineSurface)

/**
 * Whether [a] and [b] meet smoothly along [edge]: at its middle their normals are one, or lie so near that either
 * surface moved by less than the resolution would touch the other and not cross it, as a file's fillet meets the
 * face it runs out on. Surfaces that cross at a small angle and bend apart across the edge lie within the angle's
 * square over twice that bend of each other between their two crossings, and within the faces by no more than the
 * angle over their size. A surface whose bend is not known crosses, but for that.
 */
internal fun smoothAlong(edge: Edge, a: Face, b: Face, tolerance: Tolerance): Boolean {
    val middle = edge.midpoint
    val (first, second) = a.normalAt(middle) to b.normalAt(middle)
    val apart = first.distanceTo(second)
    if (apart <= SMOOTH_NORMALS) return true
    // An edge that stands square to the first face there, as one between faces a delete is yet to bring together, runs along neither.
    val square = edge.curve.derivative((edge.start + edge.end) / 2) cross first
    val across = square.takeIf { it.length > 0.0 }?.normalized()
    val sense = if ((a.surface.gradient(middle) dot b.surface.gradient(middle)) < 0.0) 1.0 else -1.0
    val bend = across?.let {
        outcomeOf {
            abs(bendAtBoundary(a.surface, middle, it, tolerance) + bendAtBoundary(b.surface, middle, it, tolerance) * sense)
        }.orNull()
    }
    // A file's B-spline round touches its sides as nearly as the file fits it, not as the tolerance asks.
    val gap = if (a.surface is BSplineSurface || b.surface is BSplineSurface) maxOf(tolerance.linear, LOOSEST_FIT) else tolerance.linear
    // However little they bend apart, within the faces themselves they part by no more than the angle over their size:
    // two pieces of one of a file's rounds either side of a section, alike in bend, whose normals the file left that
    // little apart.
    val parting = apart * maxOf(a.bounds.size.length, b.bounds.size.length)
    return parting <= gap || (bend != null && apart * apart <= 2.0 * bend * gap)
}

private fun bendAtBoundary(surface: Surface, at: Vec3, across: Vec3, tolerance: Tolerance): Double {
    val past = if (surface is BSplineSurface) surface.beyond(at) else 0.0
    val interior = if (past > tolerance.linear) {
        val step = past + past + tolerance.linear
        listOf(at + across * step, at - across * step)
            .minByOrNull { surface.beyond(it) }
            ?.takeIf { surface.beyond(it) <= tolerance.linear }
    } else {
        null
    }
    return surface.bendAlong(interior ?: at, across)
}

private fun curveCrossing(first: Curve, second: Curve, near: Vec3, tolerance: Tolerance): Vec3? {
    var ts = first.parameter(near)
    var tc = second.parameter(near)
    repeat(MEETING_STEPS) {
        val p = first.point(ts)
        val q = second.point(tc)
        if (p.distanceTo(q) <= tolerance.linear) return (p + q) / 2.0
        val u = first.derivative(ts)
        val v = second.derivative(tc)
        val a = u dot u
        val b = -(u dot v)
        val c = v dot v
        val det = a * c - b * b
        if (det <= tolerance.angular * tolerance.angular * a * c) return null
        val r = p - q
        ts += (c * -(u dot r) - b * (v dot r)) / det
        tc += (a * (v dot r) - b * -(u dot r)) / det
    }
    val p = first.point(ts)
    val q = second.point(tc)
    return ((p + q) / 2.0).takeIf { p.distanceTo(q) <= tolerance.linear }
}

private fun keptCrossingAt(keptEdges: KeptEdges, anew: Set<Edge>, vertex: Vertex, metAnew: Boolean): Pair<List<Edge>, Face>? =
    keptEdges.crossedAt(vertex, metAnew)?.let { (raw, face) -> raw.filter { it !in anew }.takeIf { it.isNotEmpty() }?.let { it to face } }

private fun partedAtVertex(faces: List<Face>, stays: (Face) -> Boolean, tolerance: Tolerance): Pair<Face, Face>? {
    val (staying, moving) = faces.partition(stays)
    return moving.firstNotNullOfOrNull { moved ->
        val matching = staying.filter { coincident(moved, it, tolerance) }
        if (matching.isEmpty()) {
            null
        } else {
            val movedEdges = moved.edges.toSet()
            matching.firstOrNull { it.edges.none(movedEdges::contains) }?.let { moved to it }
        }
    }
}

private class CarriedSnap(
    private val facesOf: Map<Edge, List<Face>>,
    private val surfaces: Map<Face, Surface>,
    private val move: SurfaceMove,
    private val stays: (Face) -> Boolean,
    private val tolerance: Tolerance,
) {
    fun onSeam(vertex: Vertex, seams: SeamCorners, edgesAt: Map<Vertex, List<Edge>>, facesAt: Map<Vertex, List<Face>>): Vec3? =
        seams.corner(vertex)?.let { raw ->
            val edges = edgesAt.getValue(vertex)
            edges.firstNotNullOfOrNull(seams::of)?.let { refine(edges, facesAt.getValue(vertex), it, raw) } ?: raw
        }

    fun refine(edges: List<Edge>, faces: List<Face>, rail: Curve, raw: Vec3): Vec3 {
        val on = { at: Vec3 -> faces.all { abs(surfaces.getValue(it).signedDistance(at)) <= tolerance.linear } }
        return edges.firstNotNullOfOrNull { edge ->
            val pair = facesOf.getValue(edge).takeIf { it.size == 2 && it.first() !== it.last() && !it.all(stays) }
                ?: return@firstNotNullOfOrNull null
            val curve = tried { move.carriedCurve(edge, pair[0] to pair[1], raw to raw, tolerance) } ?: return@firstNotNullOfOrNull null
            if (curve.point(curve.parameter(raw)).distanceTo(raw) <= tolerance.linear) return@firstNotNullOfOrNull null
            val snapped = curveCrossing(rail, curve, raw, tolerance) ?: curve.point(curve.parameter(raw))
            snapped.takeIf { on(it) && rail.point(rail.parameter(it)).distanceTo(it) <= tolerance.linear }
        } ?: raw
    }

    fun knifeCorner(vertex: Vertex, faces: List<Face>, edgesAt: Map<Vertex, List<Edge>>): Vec3? {
        val p = vertex.position
        val folded = faces.size == 2 && edgesAt.getValue(vertex).all { it.isClosed } &&
            (faces[0].normalAt(p) + faces[1].normalAt(p)).length <= KNIFE
        val kept = faces.takeIf { folded }?.singleOrNull(stays) ?: return null
        val met = intersect(surfaces.getValue(faces[0]), surfaces.getValue(faces[1]), tolerance) as? SurfaceIntersection.Curves
        return met?.curves.orEmpty().map { curve -> curve.point(curve.parameter(p)) }
            .filter { at -> faces.all { abs(surfaces.getValue(it).signedDistance(at)) <= tolerance.linear } && kept.holds(at, tolerance) }
            .minByOrNull { it.distanceTo(p) }
    }

    fun sameHand(faces: List<Face>, was: Vec3, found: Vec3): Boolean {
        val sign = { forward: Boolean -> if (forward) 1.0 else -1.0 }
        val before = handOf(faces.map { it.surface.gradient(was).normalized() * sign(it.forward) }) ?: return true
        val after = handOf(faces.map { surfaces.getValue(it).gradient(found).normalized() * sign(move.forwardOf(it)) }) ?: return true
        return before * after > 0.0
    }
}

/**
 * The least-squares δ with each `rows[i] · δ = values[i]`, the smallest where they leave a choice: by the normal
 * equations, a whisker of the identity added so a direction no row fixes stays where it was. Each row is taken at unit
 * length, its value with it, which leaves the equations as they were: a row far longer than the others, as a distance's
 * gradient where the nearest point leaps along a surface's border, would else swamp them in the sums and leave nothing
 * of them past rounding.
 */
internal fun leastSquares(given: List<Vec3>, said: List<Double>): Vec3 =
    leastSquares(given.size, Array(given.size) { given[it] }, DoubleArray(said.size) { said[it] })

/**
 * The least-squares step for the first [count] of [given] rows and [said] values, each row and its value scaled to a
 * unit row first. Indexed, so the Gauss-Newton steps of a drag, thousands a step, make no list and walk none.
 */
private fun leastSquares(count: Int, given: Array<Vec3>, said: DoubleArray): Vec3 {
    // The sums of each unit row's outer product with itself, and of the row times its value, entry by entry as
    // Matrix3.outer and Vec3's sums make them, in the same order: the same numbers, no matrix or vector made for each.
    var xx = WHISKER
    var xy = 0.0
    var xz = 0.0
    var yx = 0.0
    var yy = WHISKER
    var yz = 0.0
    var zx = 0.0
    var zy = 0.0
    var zz = WHISKER
    var rx = 0.0
    var ry = 0.0
    var rz = 0.0
    for (i in 0 until count) {
        val row = given[i]
        val length = row.length
        val scale = if (length > 0.0) length else 1.0
        val x = row.x / scale
        val y = row.y / scale
        val z = row.z / scale
        val value = said[i] / scale
        xx += x * x
        xy += y * x
        xz += z * x
        yx += x * y
        yy += y * y
        yz += z * y
        zx += x * z
        zy += y * z
        zz += z * z
        rx += x * value
        ry += y * value
        rz += z * value
    }
    val a = Vec3(xx, xy, xz)
    val b = Vec3(yx, yy, yz)
    val c = Vec3(zx, zy, zz)
    val determinant = a dot (b cross c)
    return ((b cross c) * rx + (c cross a) * ry + (a cross b) * rz) / determinant
}

private const val WHISKER = 1e-12

/** Gauss–Newton steps from [start] towards where [moved] all meet ([meetingSteps]). */
internal fun settled(moved: List<Surface>, start: Vec3): Vec3 = meetingSteps(moved, start, MEETING_STEPS)

/**
 * At most [steps] Gauss–Newton steps from [start] towards where [surfaces] all meet. Where their normals there lie in
 * one plane, as where two faces run on smoothly into each other, a step may run off to no point at all: the steps end
 * where they stood, and whoever asked finds the point off the surfaces.
 */
internal fun meetingSteps(surfaces: List<Surface>, start: Vec3, steps: Int): Vec3 {
    val count = surfaces.size
    val splines = Array(count) { surfaces[it] as? BSplineSurface }
    val near = arrayOfNulls<Vec2>(count)
    val gradients = Array(count) { Vec3.ZERO }
    val distances = DoubleArray(count)
    var q = start
    // Each step lands on a finite point, so only a start off every point takes none.
    repeat(if (start.isFinite) steps else 0) {
        // Each step lands beside the last: where a B-spline's nearest searched for from the last one's lies on [q] at
        // the model's resolution, it is the same place, and the whole surface is not searched again.
        for (i in 0 until count) near[i]?.let { splines[i]?.parametersNear(q, it, Tolerance.DEFAULT.linear) }
        for (i in 0 until count) gradients[i] = surfaces[i].gradient(q)
        for (i in 0 until count) distances[i] = surfaces[i].signedDistance(q)
        val next = (q - leastSquares(count, gradients, distances)).takeIf { it.isFinite } ?: return q
        // A spline can still refine its foot while the point stands still.
        var fixed = next == q
        for (i in 0 until count) {
            val foot = splines[i]?.parameters(q)
            if (foot != near[i]) fixed = false
            near[i] = foot
        }
        if (fixed && surfaces.none { it is Pipe || it is Ruled }) {
            stillWanted()
            return next
        }
        q = next
    }
    return q
}

/** How far apart two unit normals may be for their faces to meet smoothly. */
internal const val SMOOTH_NORMALS = 1e-6

private const val SMOOTH = SMOOTH_NORMALS

/**
 * The line a B-spline [curve] lies on, where all its control points lie on one [within] it: as nearly as the file wrote
 * the curve, not the solid's fit, as a curve on a cone that turns by less than the fit is no line. None for any other curve.
 */
private fun straight(curve: Curve, within: Double): Line? = (curve as? BSplineCurve)?.points?.let { points ->
    val (first, last) = points.first() to points.last()
    val length = first.distanceTo(last)
    Line(first, (last - first) / length).takeIf { line ->
        length > within && points.all { it.distanceTo(line.point(line.parameter(it))) <= within }
    }
}

/**
 * [curve] from [start] to [end], or once round from [start] for a closed edge, by its parameters.
 *
 * A branch that comes back to the touching point it left has that point at both ends of its span, and nothing
 * about the point says which is meant. An edge runs the way its curve's parameter does, so an end of it that lies
 * there is the branch's start where the edge starts and the branch's end where the edge ends: by the other the edge
 * would run the long way round the loop, and backwards.
 */
internal fun spanOf(curve: Curve, start: Vec3, end: Vec3, closed: Boolean, tolerance: Tolerance): Triple<Curve, Double, Double> {
    val from = curve.parameter(start)
    val period = curve.period
    val to = when {
        closed -> period?.let { from + it } ?: closedSpline(curve, start, tolerance)?.let { return it }
            // A closed edge on a line is a point, as a file's face of no area has: it stays one.
            ?: from.takeIf { curve is Line }
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, UNCLOSED, listOf(start))
        period != null -> from + wrapped(curve.parameter(end) - from, 0.0, period)
        else -> curve.parameter(end)
    }
    val loop = (curve as? TouchingBranch)?.takeIf { !closed && it.point(0.0).distanceTo(it.point(it.span)) <= tolerance.linear }
        ?: return Triple(curve, from, to)
    val joint = loop.point(0.0)
    val there = { p: Vec3 -> p.distanceTo(joint) <= tolerance.linear * ENDS }
    return when {
        there(start) && !there(end) -> Triple(curve, 0.0, to)
        there(end) && !there(start) -> Triple(curve, from, loop.span)
        else -> Triple(curve, from, to)
    }
}

/** All of [curve], a B-spline that closes on itself at [start], from its start to its end; null where it is none such. */
private fun closedSpline(curve: Curve, start: Vec3, tolerance: Tolerance): Triple<Curve, Double, Double>? =
    (curve as? BSplineCurve)?.takeIf { spline ->
        val (first, last) = spline.point(spline.from) to spline.point(spline.to)
        first.distanceTo(last) <= tolerance.linear && first.distanceTo(start) <= tolerance.linear
    }?.let { Triple(it, it.from, it.to) }

private const val UNCLOSED = "a closed edge moved onto a curve that does not close on itself is not built yet"

private val sameName: (FaceName) -> FaceName = { it }

/** Whether [rename] leaves [face]'s name and the names it answers to as they are. */
private fun keepsNames(face: Face, rename: (FaceName) -> FaceName): Boolean =
    rename(face.name) == face.name && (face.origins.all { rename(it) == it } || face.origins.map(rename).toSet() == face.origins)

/** The refusal of a move that would part [parted], a face moved and one that stays on the surface they share, [said] so. */
private fun refuseParted(parted: Pair<Face, Face>, said: String): Nothing {
    val (moved, other) = parted.toList().map { it.name }
    fail(FailureKind.UNSUPPORTED_GEOMETRY, "$moved meets $other, which lies on the same surface, $said", faces = listOf(moved, other))
}

/** How far, in tolerances, an edge's offset may pass from its corners' offsets. */
private const val ENDS = 10.0

/**
 * The change that makes each of [built], stretches where two rounds that ran on into each other across a section part
 * and sections slid along a stretch made before ([BlendBridges]), its corners and edges kept in [placed].
 */
private fun bridging(
    refusal: String,
    bridges: BlendBridges,
    built: List<BlendBridges.Bridge>,
    placed: Placed,
    facesAt: (Vertex) -> List<Face>,
): Change = built.flatMap { it.was }.let { was ->
    Change(refusal, was.map { it.position }, was.flatMap(facesAt).map { it.name }.distinct()) {
        val (bridged, made) = bridges.result(built)
        placed.add(made)
        bridged to emptySet()
    }
}

/**
 * Refuses, as [refusal] says, a move that brings a flat face to no width, as a step's riser once its floor
 * comes flush with the top: that face has closed up, and what is left either side of it is for the faces round it to
 * meet anew ([Reimprint]). One that had no width before, as a point a file wrote as a face, is as it was.
 */
private fun refuseClosedToNothing(remade: Map<Face, List<Face>>, tolerance: Tolerance, refusal: String) {
    val noWidth = { face: Face -> face.surface is Plane && face.boundedArea() <= tolerance.linear * face.bounds.size.length }
    val shut = remade.firstNotNullOfOrNull { (was, faces) -> faces.single().takeIf { noWidth(it) && !noWidth(was) } } ?: return
    fail(FailureKind.UNSUPPORTED_GEOMETRY, "$refusal: ${shut.name} closes to no width", listOf(shut.bounds.center), listOf(shut.name))
}

/** How a move is refused that closes up every face it moves: past where they close it goes no further. */
internal const val FACE_CLOSES = "the face closes up between the faces beside it"

/** What [collapse] makes, where [moving], the faces a move moves when they all close up, is empty: nothing is left to move on. */
private fun closing(moving: List<Face>, collapse: () -> Body): Body = if (moving.isEmpty()) {
    collapse()
} else {
    fail(FailureKind.INVALID_INPUT, FACE_CLOSES, moving.map { it.bounds.center }, moving.map { it.name })
}

/**
 * The edges of a body as a move would place them ([edges], by the edge each was) that cross another edge of one of their
 * faces, on the faces' moved [surfaces].
 */
private class MovedCrossings(
    private val changed: List<Edge>,
    private val edges: Map<Edge, Edge>,
    private val facesOf: Map<Edge, List<Face>>,
    private val surfaces: Map<Face, Surface>,
    private val tolerance: Tolerance,
    private val remade: Map<Face, List<Face>>,
) {
    fun joined(placed: () -> Body): Body {
        val crossings = crossings().iterator()
        if (!crossings.hasNext()) return placed()
        val met = crossings.next()
        val beside = facesOf.getValue(met.other).singleOrNull { it !== met.on } ?: refuseCrossed(met)
        if (beside.surface is Torus) {
            val pairs = (sequenceOf(met) + crossings.asSequence()).map { edges.getValue(it.edge) to edges.getValue(it.other) }
            return RimCrossings(placed(), tolerance).joined(pairs) ?: refuseCrossed(met)
        }
        val joined = groove(placed, met, beside)
        crossings.asSequence().firstOrNull { !met.between(it.edge, it.other) }?.let(::refuseCrossed)
        return joined
    }

    private fun groove(placed: () -> Body, met: Crossed, beside: Face): Body {
        val was = met.on.surface as? Cylinder ?: refuseCrossed(met)
        val now = surfaces.getValue(met.on) as? Cylinder ?: refuseCrossed(met)
        val coaxial = was.frame.offAxis(now.frame.origin) <= tolerance.linear && (was.frame.z cross now.frame.z).length <= tolerance.angular
        val fixed = surfaces.getValue(met.through) == met.through.surface && surfaces.getValue(beside) == beside.surface
        if (!coaxial || now.radius <= was.radius || !fixed) refuseCrossed(met)
        val body = placed()
        return outcomeOf {
            GrooveEnds(body, tolerance).grown(edges.getValue(met.edge), edges.getValue(met.other))
        }.orNull() ?: refuseCrossed(met)
    }

    /** The refusal of a move that has carried an edge across another ([met]): which would cross which, and the three faces to show. */
    private fun refuseCrossed(met: Crossed): Nothing {
        val beside = facesOf.getValue(met.other).firstOrNull { it !== met.on }
        val crossing = beside?.let { "the edge between ${met.on.name} and ${it.name}" } ?: "another edge of ${met.on.name}"
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "$MEETS_ANEW: the edge between ${met.on.name} and ${met.through.name} would cross $crossing",
            listOf(met.at),
            listOfNotNull(met.on.name, met.through.name, beside?.name).distinct(),
        )
    }

    /**
     * Where a moved edge is crossed by another edge of one of its faces that shares no corner with it: the face's
     * boundary would cross itself there, as a floor's does once raised past the low side of a slanted rim above it,
     * where no corner passes another to say so. The edge lies where its two faces meet at an angle, so an edge of one
     * that crosses it passes through the other's surface on it.
     */
    private fun crossings(): Sequence<Crossed> = changed.asSequence().flatMap { edge ->
        val faces = facesOf.getValue(edge)
        val a = faces.first()
        val b = faces.last()
        if (a === b || smoothAlong(edge, a, b, tolerance)) {
            emptySequence()
        } else {
            across(edge, a, b) + across(edge, b, a)
        }
    }

    private fun across(edge: Edge, on: Face, through: Face): Sequence<Crossed> = near(edge, on).mapNotNull { other ->
        MoveWork.crossingPairs++
        crossingOf(other, edge, surfaces.getValue(through))?.let { Crossed(it, on, through, other, edge) }
    }

    // Moved loops keep coedge order. Distinct edges keep their indices unless two become one.
    private fun near(edge: Edge, on: Face): Sequence<Edge> {
        val moved = remade[on]?.singleOrNull() ?: return on.edges.asSequence()
        val original = on.edges
        if (moved.edges.size != original.size) return original.asSequence()
        return moved.edgeTree.overlapping(enclosure(edges.getValue(edge)), tolerance.linear).asSequence().map(original::get)
    }

    /**
     * Where [other], moved, passes through [surface] on moved [edge], with which it shares no corner: from one side of
     * the surface to the other, read [BESIDE] tolerances either side of where it meets it. One that touches it there
     * and turns back does not cross.
     */
    private fun crossingOf(other: Edge, edge: Edge, surface: Surface): Vec3? {
        val (crossing, met) = edges.getValue(other) to edges.getValue(edge)
        val apart = other !== edge && listOf(other.startVertex, other.endVertex).none { it === edge.startVertex || it === edge.endVertex }
        val (box, metBox) = enclosure(crossing) to enclosure(met)
        if (!apart || !box.overlaps(metBox, tolerance.linear)) return null
        // Where it crosses lies on the surface and within a tolerance of both edges' boxes.
        if (misses(surface, box, metBox, tolerance.linear * BESIDE)) return null
        MoveWork.contacts += 1
        val side = { t: Double -> surface.signedDistance(crossing.curve.point(t)) }
        return contactsNear(crossing, surface, met, tolerance.linear * BESIDE, tolerance).firstOrNull { t ->
            val beside = tolerance.linear * BESIDE / crossing.curve.derivative(t).length
            met.passing(crossing.curve.point(t), tolerance.linear) != null && side(t - beside) * side(t + beside) < 0.0
        }?.let(crossing.curve::point)
    }
}

/** How many tolerances either side of where an edge meets a surface its side of the surface is read. */
private const val BESIDE = 1e3

/** A moved edge, between [on] and [through], crossed at [at] by [other], an edge of [on] that shares no corner with it. */
private class Crossed(val at: Vec3, val on: Face, val through: Face, val other: Edge, val edge: Edge) {
    fun between(a: Edge, b: Edge): Boolean = (a === edge && b === other) || (a === other && b === edge)
}

/**
 * The change, said as [refusal] where it fails, that puts back the column of the first corner [finder] finds coming out
 * through a wall ([CornerParts]), handing [ending] the corners it leaves between two edges of one curve once made.
 */
private fun Collection<Vertex>.columnParting(
    body: Body,
    finder: CornerParts.Finder,
    tolerance: Tolerance,
    refusal: String,
    ending: (Set<Vertex>) -> Unit,
): Change? = finder.find(this)?.let { column ->
    val parts = CornerParts(body, column, tolerance)
    parts.result()?.let { parted ->
        Change(
            refusal,
            listOf(column.v5.position),
            column.faces.map {
                it.name
            },
        ) { (parted to parts.made).also { ending(parts.ended) } }
    }
}

/**
 * The change, said as [refusal] where it fails, that takes out the column of the first corner [finder] finds sinking
 * into a wall ([CornerSinks]), handing [ending] the corners it leaves between two edges of one curve once made.
 */
private fun List<Face>.columnSinking(
    body: Body,
    finder: CornerSinks.Finder,
    tolerance: Tolerance,
    refusal: String,
    ending: (Set<Vertex>) -> Unit,
): Change? = finder.find(this)?.let { sunk ->
    Change(refusal, listOf(sunk.v0.position), sunk.faces.map { it.name }) {
        CornerSinks(body, sunk, tolerance).let { sinks -> (sinks.result() to sinks.made).also { ending(sinks.ended) } }
    }
}

/** [move], where [banded] parted faces, moving each piece as the face it was ([PartedMove]). */
private fun partedMove(move: SurfaceMove, banded: CornerBands?): SurfaceMove =
    banded?.parted?.takeIf { it.isNotEmpty() }?.let { PartedMove(move, it) } ?: move

/**
 * The change, said as [refusal] where it fails, that takes out the column of the first corner [finder] finds sinking
 * into a band ([CornerBands]), handing [ending] what it made once made: the corners it leaves between two edges of one curve, and the faces it parts.
 */
private fun List<Face>.columnBanding(
    body: Body,
    finder: CornerBands.Finder,
    tolerance: Tolerance,
    refusal: String,
    ending: (CornerBands) -> Unit,
): Change? = finder.find(this)?.let { band ->
    val bands = CornerBands(body, band, tolerance)
    bands.result()?.let { banded ->
        Change(refusal, listOf(band.low.at, band.high.at), band.faces.map { it.name }) {
            (banded to bands.made).also { ending(bands) }
        }
    }
}

/**
 * The change that gives up each edge of [flips], whose corners the move takes past each other, or rather runs each on
 * the other way where [running] finds it may ([RunOnEdges]), giving them up only where that leaves no body; said as
 * [refusal] where neither does.
 */
private fun flipsChange(
    body: Body,
    flips: List<Edge>,
    running: RunOnEdges.Finder,
    refusal: String,
    flipped: () -> Pair<Body, Set<Edge>>,
): Change {
    val at = flips.map { it.midpoint }
    val faces = flips.flatMap { body.facesOf.getValue(it) }.map { it.name }.distinct()
    val runs = running.runs(flips).ifEmpty { return Change(refusal, at, faces, made = flipped) }
    return Change(refusal, at, faces, listOf(flipped)) {
        RunOnEdges(body, runs).let { (it.result() ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, refusal, at, faces)) to it.made }
    }
}

/**
 * A change in how the faces meet that the move brings, the body with it made, with the edges it made that lie on no
 * curve yet, and what is said where it cannot be.
 */

private class Change(
    val refusal: String,
    val at: List<Vec3>,
    val faces: List<FaceName>,
    val others: List<() -> Pair<Body, Set<Edge>>> = emptyList(),
    val made: () -> Pair<Body, Set<Edge>>,
) {
    /**
     * What stopped the body once the change was made, [inner], said with the change, and where: of changes made one
     * inside another, the first, and what the last of them ran into. What begins as one of [asFound] is said as found;
     * [refusals] are what a change says of itself.
     */
    fun refused(inner: Failure, asFound: List<String>, refusals: List<String>): Nothing {
        // What names the faces that ran into each other, or the edge that would close or cross, is said as found.
        if (asFound.any(inner.message::startsWith)) throw FailureException(inner)
        val found = generateSequence(inner.message) { said ->
            refusals.firstNotNullOfOrNull { refusal -> said.removePrefix("$refusal: ").takeIf { it != said } }
        }.last()
        val said = if (found in refusals) refusal else withCause(refusal, found)
        fail(FailureKind.UNSUPPORTED_GEOMETRY, said, (at + inner.at).distinct(), (faces + inner.faces).distinct())
    }
}

/**
 * Whether [found] runs from [start] to [end] the way [edge] runs between its own ends: by its direction at each of
 * them against the edge's there, the two together. Faces that move keep near the direction they had at each point,
 * so where two of them meet runs as it ran, at an edge's ends as anywhere. A point between the ends does not serve:
 * found by steps from the edge's old middle, it may lie past an end of what little the move leaves of the edge,
 * where the curve has turned away, as a crease round an upright with a fifth of a millimetre left of its rounding.
 * An end at the point a branch leaves and comes back to says nothing, the branch having two directions there; null
 * where both ends lie there.
 */
private fun runsLike(found: Curve, edge: Edge, start: Vec3, end: Vec3, tolerance: Tolerance): Boolean? {
    val joint = (found as? TouchingBranch)?.takeIf { it.point(0.0).distanceTo(it.point(it.span)) <= tolerance.linear }?.point(0.0)
    val ends = listOf(start to edge.start, end to edge.end)
        .filter { (at, _) -> joint == null || at.distanceTo(joint) > tolerance.linear * ENDS }
    if (ends.isEmpty()) return null
    return ends.sumOf { (at, t) -> found.derivative(found.parameter(at)).normalized() dot edge.curve.derivative(t).normalized() } >= 0.0
}

/**
 * Whether [curve], which closes on itself, runs from [start] to [end] past [middle] as it is, rather than the other
 * way round: of its two arcs between them, the one whose own middle lies nearer [middle]. The steps towards [middle]
 * may stop a little past an end of the arc, where the curve's direction says nothing of which arc it is.
 */
private fun shorterBy(curve: Curve, start: Vec3, end: Vec3, middle: Vec3): Boolean {
    val period = checkNotNull(curve.period)
    val from = curve.parameter(start)
    val onward = wrapped(curve.parameter(end) - from, 0.0, period)
    val (ahead, behind) = curve.point(from + onward / 2) to curve.point(from - (period - onward) / 2)
    return ahead.distanceTo(middle) <= behind.distanceTo(middle)
}

/**
 * Whether [curve], a [TouchingBranch] that closes on itself at its joint, runs from [start] to [end] past [middle]
 * forward rather than backward; null where [curve] is not such a closed branch ending at its joint.
 */
private fun closedBranchAlong(curve: Curve, start: Vec3, end: Vec3, middle: Vec3, tolerance: Tolerance): Boolean? {
    val loop = (curve as? TouchingBranch)?.takeIf { it.point(0.0).distanceTo(it.point(it.span)) <= tolerance.linear } ?: return null
    val joint = loop.point(0.0)
    val there = { p: Vec3 -> p.distanceTo(joint) <= tolerance.linear * ENDS }
    val (atStart, atEnd) = there(start) to there(end)
    if (atStart == atEnd) return null
    val other = loop.parameter(if (atStart) end else start)
    val (firstHalf, secondHalf) = loop.point(other / 2.0) to loop.point((other + loop.span) / 2.0)
    val nearFirst = firstHalf.distanceTo(middle) <= secondHalf.distanceTo(middle)
    return if (atStart) nearFirst else !nearFirst
}

/** Whether closed [curve] runs round the way [edge] did, judged at its point nearest [at]. */
private fun runsAlong(curve: Curve, edge: Edge, at: Vec3): Boolean =
    (curve.derivative(curve.parameter(at)) dot edge.curve.derivative(edge.parameterOf(at))) >= 0.0

/** How far round its two corners, against the way between them, a branch from where two rounds touched is traced: as a fillet's own seam is. */
private const val SEAM_MARGIN = 0.5

/**
 * The branches followed where two surfaces meet. Two faces that both stay through a move meet where they met at each
 * trial move of a range, on the same surfaces: theirs are kept with a B-spline of the two ([BSplineSurface.met]),
 * the last [KEPT_MEETINGS], for every move. The rest are kept for this move alone.
 */
private class Followed {
    private val moved = LinkedHashMap<Pair<Surface, Surface>, MutableList<Curve>>()

    fun on(first: Surface, second: Surface, staying: Boolean): Branches {
        val spline = (first as? BSplineSurface ?: second as? BSplineSurface)?.takeIf { staying }
        if (spline != null) {
            val with = setOf(first, second)
            return Branches({ spline.met.of(with) }) { spline.met.add(with, it, KEPT_MEETINGS) }
        }
        val branches = moved.getOrPut(first to second) { mutableListOf() }
        return Branches({ branches }, branches::add)
    }
}

/** The branches followed where two surfaces meet, as [read], each more followed [kept]: [Followed]. */
private class Branches(private val read: () -> List<Curve>, private val kept: (Curve) -> Unit) {
    fun firstOrNull(taken: (Curve) -> Boolean): Curve? = read().firstOrNull(taken)

    fun add(branch: Curve) = kept(branch)
}

/** How many branches are kept where two surfaces whose faces stay meet ([Followed]). */
private const val KEPT_MEETINGS = 4

/** The box of [points] with [reach] more on every side. */
private fun about(points: List<Vec3>, reach: Double): Aabb = Aabb.of(points).let {
    Aabb(it.min - Vec3(reach, reach, reach), it.max + Vec3(reach, reach, reach))
}

/**
 * A region a meeting is searched for in, to a tolerance, while the search is [going]; [parts] where the two surfaces may
 * touch at one corner of the edge and cross at the other ([leavingTouch]). The curve wanted passes each corner of the edge
 * as near as [reach] says.
 */
private class Searching(
    val region: Aabb,
    val tolerance: Tolerance,
    val going: () -> Boolean,
    val reach: (Vertex) -> Double,
    val followed: Branches = mutableListOf<Curve>().let { Branches({ it }, it::add) },
    val parts: () -> Boolean = { false },
    val followOnly: Boolean = false,
)

/**
 * The branch of [surfaces]' meeting that leaves the corner of [ends] where [branch], [edge]'s curve, left the point
 * the two touched at, toward its other corner, traced about the two alone: as the fillets the two are met there.
 */
private fun fromTouch(edge: Edge, surfaces: Pair<Surface, Surface>, ends: Pair<Vec3, Vec3>): Curve? {
    val branch = edge.curve as? TouchingBranch ?: return null
    val atStart = branch.point(0.0).distanceTo(edge.startVertex.position) <= branch.point(0.0).distanceTo(edge.endVertex.position)
    return if (atStart) branchBetween(surfaces, ends.first, ends.second) else branchBetween(surfaces, ends.second, ends.first)
}

/**
 * The branch from the one of [edge]'s corners at [ends] the surfaces touch at towards the other, which they
 * cross at: as a round made smaller beside one that keeps its radius meets it, from where both touch the face they run
 * along to where the smaller one's other rail crosses the larger. A search of the region ends at the touching point.
 * Null where the two do not part in the move, where neither or both corners are such points, or where no
 * branch leaves the point.
 */
private fun leavingTouch(edge: Edge, ends: MeetingEnds, parts: () -> Boolean): Curve? {
    if (edge.isClosed) return null
    val from = ends.touching.singleOrNull() ?: return null
    if (!(rollsOnATrace(ends.surfaces) || parts())) return null
    return branchBetween(ends.surfaces, from, ends.points.toList().first { it !== from })
}

/**
 * The branch of [surfaces]' meeting that leaves [from], where they touch, toward [to], traced only about the two points:
 * the surfaces may touch again further on, as a round on an end and one on a cone beside it do two radii up from the
 * face both run on. Null where none does.
 */
private fun branchBetween(surfaces: Pair<Surface, Surface>, from: Vec3, to: Vec3): Curve? {
    val (first, second) = surfaces
    val margin = Vec3(1.0, 1.0, 1.0) * (from.distanceTo(to) * SEAM_MARGIN)
    val box = Aabb.of(listOf(from, to)).let { Aabb(it.min - margin, it.max + margin) }
    return outcomeOf { branchToward(Meeting(first, second), Touch(first, second, from), to - from, box) }.orNull()
}

/** Follow a branch from a touching corner or the middle before searching the region. */
private fun meetingIn(edge: Edge, ends: MeetingEnds, middle: Vec3, alone: (Curve) -> Boolean): Pair<List<Curve>, Set<Curve>> {
    val within = ends.within
    val surfaces = ends.surfaces
    val (first, second) = surfaces
    (fromTouch(edge, surfaces, ends.points) ?: leavingTouch(edge, ends, within.parts)?.takeIf(alone))
        ?.let { return listOf(it) to setOf(it) }
    // The branch through the middle is followed alone first, kept where it reaches the edge as [alone] asks: a search of
    // the region for every branch was most of each move of a face beside a file's B-spline faces. A branch another edge
    // of the move followed on the same two surfaces is taken where it reaches this one ([Searching.followed]).
    val through = within.followed.firstOrNull(alone)
        ?: (if (edge.curve is TouchingBranch) null else ends.traced(middle))?.takeIf(alone)?.also(within.followed::add)
    val followed = through?.let(::listOf)
        ?: ends.fromCorner(edge)?.let { listOfNotNull(it.takeIf(alone)?.also(within.followed::add)) }
        ?: acrossEnds(edge, ends, middle)?.takeIf(alone)?.let(::listOf)
        ?: emptyList<Curve>().takeIf { cornerOff(edge, surfaces, ends.points, within) }
        ?: towardShallowCorner(edge, surfaces, ends.points, within)?.takeIf { it.all(alone) }
    if (followed != null) return followed to emptySet()
    val region = within.region.takeUnless { within.followOnly }
    val meeting = intersect(first, second, within.tolerance, region, going = within.going) as? SurfaceIntersection.Curves
    return meeting?.curves.orEmpty() to meeting?.touching.orEmpty().toSet()
}

/**
 * Whether [curve], carried for [edge] between two faces that stay, stops short of one of its corners, [moved] there,
 * that moved on along it, further than [reachOf] the corner: as a file's B-spline ends where its edge ended once a
 * fillet beyond it is taken off, and the two surfaces meet on past it. A corner off to the side of the curve, as where
 * a face beside closes up, is no curve's end.
 */
private fun endsShort(curve: Curve, edge: Edge, moved: Map<Vertex, Vertex>, reachOf: (Vertex) -> Double): Boolean =
    listOf(edge.startVertex, edge.endVertex).any { vertex ->
        val corner = moved.getValue(vertex).position
        val at = curve.parameter(corner)
        val off = corner - curve.point(at)
        val along = curve.derivative(at).normalized()
        off.length > reachOf(vertex) && (off - along * (off dot along)).length <= reachOf(vertex)
    }

/**
 * [surface], a face's between [loops], run on past its sides where a B-spline's span ends short of them
 * ([ranOnTo]): a round of a file's whose face now reaches on past where the file ended it, where the curves it meets
 * others in were found on its slope carried on. A sphere is turned so one of its loops runs round its poles ([poledRound]).
 */
private fun ranOn(surface: Surface, loops: List<Loop>, tolerance: Tolerance): Surface {
    if (surface is Sphere) return poledRound(surface, loops)
    val spline = surface as? BSplineSurface ?: return surface
    // A face reaches furthest out at its corners, and an edge that bulges past them at its middle.
    val points = loops.flatMap { loop ->
        loop.coedges.flatMap { coedge -> coedge.edge.let { listOf(it.startVertex.position, it.midpoint, it.endVertex.position) } }
    }
    return spline.ranOnTo(points, tolerance.linear) ?: surface
}

/** Whether one of [surfaces] is a tube, which meets no other in closed form and whose every cell of a search asks for a foot on its path. */
private fun rollsOnATrace(surfaces: Pair<Surface, Surface>): Boolean = surfaces.first is Pipe || surfaces.second is Pipe

/** Follow a tube or a previously traced intersection between its two crossing corners. */
private fun acrossEnds(edge: Edge, ends: MeetingEnds, middle: Vec3): Curve? {
    val traced = ends.within.followOnly && edge.curve is IntersectionCurve
    if (edge.isClosed || edge.curve is TouchingBranch) return null
    if (!traced && !rollsOnATrace(ends.surfaces)) return null
    return branchAcross(ends.surfaces.first, ends.surfaces.second, ends.within.tolerance, middle, ends.points)
}

/**
 * Whether one of the open [edge]'s moved corners, [ends], lies further off the curve where [surfaces] meet than the
 * curve wanted may pass it: none passes it then, and none is searched for.
 */
private fun cornerOff(edge: Edge, surfaces: Pair<Surface, Surface>, ends: Pair<Vec3, Vec3>, within: Searching): Boolean =
    !edge.isClosed && listOf(edge.startVertex to ends.first, edge.endVertex to ends.second).any { (corner, at) ->
        (Meeting(surfaces.first, surfaces.second).offCurve(at) ?: 0.0) > within.reach(corner) + within.tolerance.linear
    }

/** The branches of a tube between [ends], the corners of [edge], one of them shallow ([branchFromSteepEnd]). */
private fun towardShallowCorner(edge: Edge, surfaces: Pair<Surface, Surface>, ends: Pair<Vec3, Vec3>, within: Searching): List<Curve>? =
    if (edge.isClosed || edge.curve is TouchingBranch || !rollsOnATrace(surfaces)) {
        null
    } else {
        branchFromSteepEnd(surfaces.first, surfaces.second, within.tolerance, within.region, ends)
    }

private class MeetingEnds(val surfaces: Pair<Surface, Surface>, val points: Pair<Vec3, Vec3>, val within: Searching) {
    private val first = surfaces.first
    private val second = surfaces.second
    private val corners = points.toList()

    private val onBoth by lazy {
        corners.filter { p ->
            MoveWork.meetingEnds++
            abs(first.signedDistance(p)) <= within.tolerance.linear && abs(second.signedDistance(p)) <= within.tolerance.linear
        }
    }

    val touching by lazy {
        onBoth.filter { p -> (first.gradient(p).normalized() cross second.gradient(p).normalized()).length < FOLLOWED_ALONE }
    }

    private val past by lazy { corners.maxOf { p -> maxOf(first.beyond(p), second.beyond(p)) } }

    fun traced(at: Vec3): Curve? = tracedThrough(first, second, within.tolerance, within.region, at, touching, past)

    // Only an open edge has a crossing corner that fixes its branch when the middle misses.
    fun fromCorner(edge: Edge): Curve? = if (edge.isClosed || edge.curve is TouchingBranch) null else onBoth.firstNotNullOfOrNull(::traced)
}

/**
 * The way [edge] runs, as a unit vector: its curve's at the middle of its span, which for an edge on a line or an
 * arc is the way from its start to its end. An edge a flip has made ([EdgeFlips]) runs the way it runs once moved,
 * though its corners, which stand where its faces meet unmoved, lie the other way round.
 */
private fun way(edge: Edge): Vec3 = edge.curve.derivative((edge.start + edge.end) / 2).normalized()

/**
 * The way [edge]'s corners lie from its start to its end, as a unit vector: what their moved places are held against
 * to tell whether they have passed each other. For a line it is the way the line runs ([way]); for a curve it is the
 * chord between the curve's own ends, since a curve that turns more than half round, as a thread's helix along a bore,
 * runs back against its middle's tangent from end to end. A curve that closes nearly on itself has no such chord, and
 * its middle's tangent is all there is.
 */
private fun lie(edge: Edge, tolerance: Tolerance): Vec3 = (edge.curve.point(edge.end) - edge.curve.point(edge.start))
    .takeIf { edge.curve !is Line && it.length > tolerance.linear }?.normalized() ?: way(edge)

/** Where [off] changes sign between [a] and [b], [atA] and [atB] there, by the Illinois method. */
private fun bisected(a: Double, atA: Double, b: Double, atB: Double, off: (Double) -> Double): Double =
    monotoneRoot({ off(it) }, a, b, atA, atB)

/**
 * Whether [edge]'s corners, moved to [ends] on [found], which runs the way the edge ran or, not [forward], the other
 * way, have passed each other: the end comes before the start along it. Round a curve that closes on itself every
 * point comes after every other, and corners have passed each other where the arc between them has jumped by more
 * than half the way round from what it was; null where the edge's own curve does not close, as an arc of a file's
 * B-spline, and says nothing of what part of the way round it took.
 */
internal fun passedOn(edge: Edge, found: Curve, forward: Boolean, ends: Pair<Vec3, Vec3>, tolerance: Tolerance): Boolean? {
    if (found is TouchingBranch && edge.curve is TouchingBranch) {
        // The point where the branch returns has a parameter at each end. Use the same one as the trimmed edge, which
        // only an edge on such a branch has.
        val (start, end) = if (forward) ends else ends.second to ends.first
        val (_, lo, hi) = spanOf(found, start, end, false, tolerance)
        return hi <= lo
    }
    val (from, to) = found.parameter(ends.first) to found.parameter(ends.second)
    val period = found.period ?: return (to - from) * (if (forward) 1.0 else -1.0) <= 0.0
    val was = edge.curve.period?.let { wrapped(edge.end - edge.start, 0.0, it) / it } ?: return null
    val now = (wrapped(to - from, 0.0, period) / period).let { if (forward) it else 1.0 - it }
    return abs(now - was) > HALF
}

/** Whether [tangent] runs along the cross product of [faces]' normals at [p]; null where they lie too nearly along each other, or one has none. */
private fun sideOf(tangent: Vec3, faces: Pair<Surface, Surface>, p: Vec3): Boolean? {
    val (first, second) = faces.first.gradient(p) to faces.second.gradient(p)
    val across = first cross second
    return if (across.length <= CROSSING * first.length * second.length) null else (tangent dot across) > 0.0
}

/** Stretches an edge between two faces that stay is searched in for where a moved face crosses it. */
private const val KEPT_EDGE_SAMPLES = 64

/** Half of the way round a curve that closes on itself. */
private const val HALF = 0.5

/** How far from parallel, as a sine, two surfaces' normals are for the line they meet on to have a side each. */
private const val CROSSING = 1e-2

/**
 * Where [moving] crosses [kept]'s curve within the edge, nearest the parameter [from]: none where it does not cross it,
 * or where the edge's bounds lie clear of the surface's pieces. Each point along it is read once for the surface and its
 * offsets alike ([levelsAlong]), and none at the ends of a stretch whose box lies clear of them.
 */
private fun crossingAlong(kept: Edge, from: Double, moving: Surface): Vec3? {
    val tolerance = Tolerance.DEFAULT.linear
    if (!moving.mayMeet(kept.bounds, tolerance)) return null
    val off = { t: Double -> moving.level(kept.curve.point(t)) }
    val along = CurveStretch(kept.curve, kept.start, kept.end, KEPT_EDGE_SAMPLES)
    val value = moving.levelsAlong(along)
    val t = along::parameter
    return (1..KEPT_EDGE_SAMPLES).map { it - 1 to it }
        .filter { (a, b) -> kept.curve.boxOver(minOf(t(a), t(b))..maxOf(t(a), t(b)))?.let { moving.mayMeet(it, tolerance) } ?: true }
        .filter { (a, b) -> value(a) * value(b) <= 0.0 }
        .minByOrNull { (a, b) -> minOf(abs(t(a) - from), abs(t(b) - from)) }
        ?.let { (a, b) -> kept.curve.point(bisected(t(a), value(a), t(b), value(b), off)) }
}

/**
 * The surfaces of [a] and [b], as they were and as they are moved ([between]), each pair in the order that holds the body
 * as the faces hold it: a face [move] turns over holds the body on its surface's other side, so the line its offset
 * meets the other's on runs the other way round them, as it does round the two taken the other way about.
 */
private fun heldAs(
    move: SurfaceMove,
    a: Face,
    b: Face,
    between: Pair<Pair<Surface, Surface>, Pair<Surface, Surface>>,
): Pair<Pair<Surface, Surface>, Pair<Surface, Surface>> {
    val turned = (move.forwardOf(a) != a.forward) != (move.forwardOf(b) != b.forward)
    return if (turned) between.first to between.second.let { (first, second) -> second to first } else between
}

/**
 * Which way [found], where [edge]'s two faces meet once moved, runs, and whether the edge's corners, moved
 * to [ends], have passed each other along it. Along a line two faces cross on, which way it runs is told by which of
 * them lies on its left, there as before, wherever the move has taken it: a thread's end face moved half a turn along
 * it takes the edge where it cuts a flank half round the axis, and only the faces say which way it runs there. The way
 * is null where the edge closes on itself, or the two meet too nearly smoothly to tell, at the edge's middle or at the
 * moved start; the corners are then held against the way they lay ([lie]). The faces' [surfaces] are as they were and
 * as they are moved.
 */
private fun runOf(
    edge: Edge,
    surfaces: Pair<Pair<Surface, Surface>, Pair<Surface, Surface>>,
    found: Curve,
    ends: Pair<Vec3, Vec3>,
    tolerance: Tolerance,
): Pair<Boolean?, Boolean> {
    if (edge.isClosed) return null to false
    val middle = (edge.start + edge.end) / 2
    val before = sideOf(edge.curve.derivative(middle), surfaces.first, edge.curve.point(middle))
    val u = found.parameter(ends.first)
    val after = sideOf(found.derivative(u), surfaces.second, found.point(u))
    val way = if (before == null || after == null) null else before == after
    val passed = way?.let { passedOn(edge, found, it, ends, tolerance) } ?: (((ends.second - ends.first) dot lie(edge, tolerance)) <= 0.0)
    return way to passed
}

/**
 * Whether flat [moved], two of whose edges cross, stands as [was] stood: each of its loops still runs the way
 * round it ran, bounding area of the sign it bounded. Then two faces that were apart have run into each other
 * across it, as the walls of a hole and of a side do. A loop turned inside out is a face that has closed up, its
 * sides having passed each other, which is a change in how the faces meet and no meeting of walls.
 */
private fun standsAsItStood(moved: Face, was: Face): Boolean = moved.loops.indices.all { index ->
    val area = { face: Face -> Face(face.surface, face.forward, listOf(face.loops[index]), face.name).boundedArea() }
    (area(moved) > 0.0) == (area(was) > 0.0)
}

/**
 * Where [moving] crosses the curve two [surfaces] meet on, past [from], the end of the edge
 * that it no longer crosses within: a threaded hole's end face pulled out takes the corners where it cut the flanks on
 * round the thread past where the file's edges end, on the flanks run on along their helix ([screwedOnPast]). The
 * curve is followed from its own end at the vertex, which a corner rejoined where faces closed up may not yet stand
 * on, out the way the edge leaves it, in steps a [PAST_STEPS]th of the edge's length, each taken onto both surfaces,
 * until the moved face is crossed, at most [PAST_MOST] times the edge's length on; null
 * where the moved face lies back along the edge, the steps do not stay on the surfaces, or the curve comes round to the
 * vertex again uncrossed.
 */
internal data class WallWalk(
    val from: Vec3,
    val out: Vec3,
    val extent: Double,
    val surfaces: List<Surface>,
    val moving: Surface,
    val tolerance: Tolerance,
    val side: Double,
) {
    fun crossing(): Vec3? = if (moving is Cone && missesRing(moving)) null else followed()

    fun followed(): Vec3? {
        MoveWork.wallWalks++
        val onBoth = onBoth(surfaces, tolerance)
        val step = extent / PAST_STEPS
        val most = extent * PAST_MOST
        // A distance off a surface changes by no more than the way gone, so a point that far off the moved surface has
        // that far to go before the curve can cross it: the step is as long as half that, and never shorter than a share
        // of the edge. Far off, the curve is followed in a few steps where a share of the edge at a time took thousands.
        var (at, way) = from to out
        var off = moving.signedDistance(at)
        var gone = 0.0
        var crossed: Pair<Vec3, Vec3>? = null
        val round = ComingRound(from)
        while (crossed == null && gone < most) {
            val length = maxOf(step, abs(off) * PAST_SHARE)
            // A point that falls off either surface ends the curve there, as one does where they run on into each other
            // and say no way on.
            val next = onBoth(at + way * length)
            val nextOff = if (next != null) moving.signedDistance(next) else off
            if (next != null && nextOff * side <= 0.0) crossed = at to next
            // A curve that comes round to the corner again is closed, and crosses the moved surface nowhere it has not been.
            val onward = next?.takeUnless { round.closes(it, length) }?.let { wayOn(surfaces, it, way) } ?: break
            way = onward
            gone += length
            at = checkNotNull(next)
            off = nextOff
        }
        return crossed?.let { (from, to) -> crossingBetween(from, to, onBoth) { moving.signedDistance(it) * side > 0.0 } }
    }

    companion object {
        /** The walk out of [kept]'s end at [vertex], along its curve, where [moving] lies ahead of it; null where it lies back along the edge. */
        fun off(kept: Edge, vertex: Vertex, surfaces: List<Surface>, moving: Surface, tolerance: Tolerance): WallWalk? {
            val atStart = kept.startVertex === vertex
            val end = if (atStart) kept.start else kept.end
            val out = kept.curve.derivative(end).normalized() * (if (atStart) -1.0 else 1.0)
            val from = kept.curve.point(end)
            val side = moving.signedDistance(from)
            if (side * (moving.gradient(from) dot out) >= 0.0) return null
            return WallWalk(from, out, kept.bounds.size.length, surfaces, moving, tolerance, side)
        }
    }
}

internal class WallWalks {
    private data class Answer(val walk: WallWalk, val point: Vec3?)

    // The same three faces may meet at several corners of the kept edges.
    private val last = mutableMapOf<Pair<List<FaceName>, Vec3>, Answer>()

    fun past(names: List<FaceName>, walk: WallWalk): Vec3? {
        if (!analytic(walk.moving) || walk.surfaces.any { it !is BSplineSurface && !analytic(it) }) return walk.crossing()
        stillWanted()
        val corner = names to walk.from
        val known = last[corner]
        if (known != null && sameSupports(known.walk, walk) && known.walk == walk) {
            MoveWork.wallWalksReused++
            return known.point
        }
        return walk.crossing().also { last[corner] = Answer(walk, it) }
    }

    // Comparing different splines by value would walk their control nets.
    private fun sameSupports(first: WallWalk, second: WallWalk): Boolean =
        first.surfaces.size == second.surfaces.size && first.surfaces.indices.all { i ->
            val surface = first.surfaces[i]
            surface !is BSplineSurface || surface === second.surfaces[i]
        }

    private fun analytic(surface: Surface): Boolean = when (surface) {
        is Plane, is Cylinder, is Cone, is Torus, is Sphere -> true
        else -> false
    }
}

private fun WallWalk.missesRing(cone: Cone): Boolean {
    if (surfaces.size != 2) return false
    val tube = (surfaces[0] as? Cylinder ?: surfaces[1] as? Cylinder) ?: return false
    val cap = (surfaces[0] as? Plane ?: surfaces[1] as? Plane) ?: return false
    val axis = tube.frame.z
    val normal = cap.frame.z
    val cosine = axis dot normal
    if (abs(cosine) <= tolerance.angular) return false
    val centre = tube.frame.origin - axis * (cap.signedDistance(tube.frame.origin) / cosine)
    val fit = tolerance.linear
    // Every point held by both faces lies this far along the tube from the centre plane at most.
    val height = (fit + (tube.radius + fit) * (axis cross normal).length) / abs(cosine)
    val direction = cone.frame.z
    val tilt = minOf((axis - direction).length, (axis + direction).length)
    // Rotate the ring square to the cone and centre it on its axis. Signed distance changes by at most the travel.
    val travel = hypot(height, fit) + tube.radius * tilt + cone.frame.offAxis(centre)
    val radius = cone.radius + cone.slope * ((centre - cone.frame.origin) dot direction)
    val gap = (tube.radius - radius) / hypot(1.0, cone.slope)
    return side * gap > 0.0 && abs(gap) > travel + fit
}

/** The way on from [at] along the line two [surfaces] meet on, nearest [way]; null where they touch there and it has none. */
private fun wayOn(surfaces: List<Surface>, at: Vec3, way: Vec3): Vec3? =
    (surfaces[0].gradient(at) cross surfaces[1].gradient(at)).takeIf { it.length > 0.0 }?.normalized()?.let {
        if ((it dot way) <
            0.0
        ) {
            -it
        } else {
            it
        }
    }

/** A point taken onto all of [surfaces] by steps from it, null where it does not settle on them within [tolerance], or is none. */
private fun onBoth(surfaces: List<Surface>, tolerance: Tolerance): (Vec3) -> Vec3? = { q ->
    meetingSteps(surfaces, q, PAST_SETTLE).takeIf { at -> at.isFinite && onAll(surfaces, at, tolerance) }
}

/** Whether [at] lies on each of [surfaces] within [tolerance], asked by index: no list walked for each point. */
private fun onAll(surfaces: List<Surface>, at: Vec3, tolerance: Tolerance): Boolean =
    surfaces.indices.all { abs(surfaces[it].signedDistance(at)) <= tolerance.linear }

/** A walk along a curve from [start]: whether it has come round to it again, having been more than two steps away. */
private class ComingRound(private val start: Vec3) {
    private var away = false

    fun closes(at: Vec3, step: Double): Boolean {
        val back = at.distanceTo(start)
        return (away && back <= step).also { away = away || back > 2 * step }
    }
}

/** A box [edge] keeps within ([Edge.box]): a box of its own extremes would be a search along it, of every edge moved, at every trial of a move. */
private fun enclosure(edge: Edge): Aabb = edge.box

/**
 * Where [edge] meets [surface] near [other], within [margin] of it: a traced edge is searched only along the runs of its
 * pieces whose boxes come that near a box of [other]'s, the boxes of its pieces where it is traced too. A search of all
 * of it, of every moved edge whose box another's overlaps, at every trial of a move, was half of the motor's face9
 * range and found nothing. Any other edge is searched whole.
 */
private fun contactsNear(edge: Edge, surface: Surface, other: Edge, margin: Double, tolerance: Tolerance): List<Double> {
    val pieces = piecesOf(edge) ?: return edge.contactWith(surface, tolerance).parameters
    val near = boxesOf(other).filter { box -> pieces.any { it.second.overlaps(box, margin) } }
    val runs = pieces.filter { (_, box) ->
        near.any { it.overlaps(box, margin) }
    }.map { it.first }.fold(emptyList<ClosedFloatingPointRange<Double>>()) { runs, span ->
        val last = runs.lastOrNull()
        if (last != null && last.endInclusive >= span.start) runs.dropLast(1) + (last.start..span.endInclusive) else runs + span
    }
    return runs.flatMap { curveSurfaceContact(edge.curve, it.start, it.endInclusive, surface, tolerance).parameters }
}

/** [edge]'s pieces, with a box each keeps within, where it is traced ([IntersectionCurve.pieceBoxes]); null for any other. */
private fun piecesOf(edge: Edge): List<Pair<ClosedFloatingPointRange<Double>, Aabb>>? =
    (edge.curve as? IntersectionCurve)?.pieceBoxes(edge.start, edge.end)

/** Boxes [edge] keeps within, together: its pieces' ([piecesOf]), or its own. */
private fun boxesOf(edge: Edge): List<Aabb> = piecesOf(edge)?.map { it.second } ?: listOf(edge.bounds)

/** The share of the way to the moved surface a step past a kept edge's end takes. */
private const val PAST_SHARE = 0.5

/** Where between [from], [before] it, and [to], past it, a curve that [onBoth] takes points onto crosses, by halving; null where a point falls off. */
private fun crossingBetween(from: Vec3, to: Vec3, onBoth: (Vec3) -> Vec3?, before: (Vec3) -> Boolean): Vec3? {
    var (near, far) = from to to
    repeat(PAST_HALVINGS) {
        val middle = onBoth((near + far) / 2.0) ?: return null
        if (before(middle)) near = middle else far = middle
    }
    return onBoth((near + far) / 2.0)
}

/** The steps along an edge's length a corner is followed in past its end. */
private const val PAST_STEPS = 64

/** How many times the edge's length a corner is followed past its end, at most. */
private const val PAST_MOST = 64

/** Gauss-Newton steps that take a point onto two surfaces. */
private const val PAST_SETTLE = 8

/** Halvings that narrow where the moved face is crossed to well below the tolerance. */
private const val PAST_HALVINGS = 50

/** Where the faces of corners that split were found to meet, by the corner and three of its faces, each searched for once. */
private class SplitMeetings {
    private val kept = LinkedHashMap<Pair<Vertex, List<Face>>, List<Vec3>>()

    /** The point kept for [key], found by [find] the first time it is asked; none found is kept as none. */
    fun once(key: Pair<Vertex, List<Face>>, find: () -> Vec3?): Vec3? = kept.getOrPut(key) { listOfNotNull(find()) }.firstOrNull()
}

/**
 * Pieces of one surface at the corners of a body under a move: two across a corner from each other, and the corners
 * and seams a change on the way made between such pieces, already where the surfaces as moved put them
 * ([CornerSplits]). Pieces of one surface and a third face meet along a whole curve, and a search from such a corner
 * slides along it, off the seam the change made; the seam itself, carried again, would stand off the pieces by the
 * move once more.
 */
private class Pieces(
    private val surfaces: Map<Face, Surface>,
    private val tolerance: Tolerance,
    private val facesAt: Map<Vertex, List<Face>>,
    private val edgesAt: Map<Vertex, List<Edge>>,
    private val facesOf: Map<Edge, List<Face>>,
) {
    /**
     * Whether two of the four faces at [vertex] across from each other are pieces of one surface, as a chamfered nut's
     * cone either side of where its top circle touches a flat. Their three surfaces meet at two points once the top or the
     * flat moves, one each side, or the circle comes away from the flat, so the corner splits even where it finds one.
     * Four pieces of surfaces two by two across, as the quarters of a bend, meet where two seams cross, and stay so.
     */
    fun across(vertex: Vertex): Boolean = facesAt.getValue(vertex).any { face ->
        val across = acrossFrom(vertex, face) ?: return@any false
        // Where the other two are pieces of one surface too, as four quarters of a tube's bend, two seams cross there.
        val others = facesAt.getValue(vertex).filter { it !== face && it !== across }
        others.size != 2 || !coincident(others.first(), others.last(), tolerance)
    }

    /**
     * Where the search for the corner of [three] faces starts: at [corner], or where the middle one lies on the same
     * surface as the face across from it, a step into the middle one, between its two edges there, that the search finds
     * the point on its side and not the one on the other's, [step] in.
     */
    fun towards(corner: Vertex, three: List<Face>, step: Double): Vec3 {
        val (first, middle, last) = three
        if (acrossFrom(corner, middle) == null) return corner.position
        val sides = listOf(first, last).map { other ->
            edgesAt.getValue(corner).single { edge -> facesOf[edge].orEmpty().let { middle in it && other in it } }.let { edge ->
                val t = if (edge.startVertex === corner) edge.start else edge.end
                edge.curve.derivative(t).normalized() * if (edge.startVertex === corner) 1.0 else -1.0
            }
        }
        return corner.position + (sides[0] + sides[1]).normalized() * step
    }

    private val across = LinkedHashMap<Pair<Vertex, Face>, Face?>()

    fun acrossFrom(vertex: Vertex, face: Face): Face? {
        stillWanted()
        val key = vertex to face
        if (key in across) return across[key]
        val beside = edgesAt.getValue(vertex).flatMapTo(LinkedHashSet()) { edge -> facesOf[edge].orEmpty().takeIf { face in it }.orEmpty() }
        return facesAt.getValue(vertex).firstOrNull { other ->
            other !== face && other !in beside && other.forward == face.forward && coincident(face, other, tolerance)
        }.also { across[key] = it }
    }

    /** Whether [at], a corner of [faces], two of them pieces of one surface, lies on every one of their moved surfaces. */
    fun laidCorner(faces: List<Face>, at: Vec3): Boolean {
        val pieces = faces.indices.any { i -> (i + 1 until faces.size).any { oneSurface(faces[i], faces[it], at) } }
        return pieces && faces.all { abs(surfaces.getValue(it).signedDistance(at)) <= tolerance.linear }
    }

    /**
     * [edge]'s own curve from [start] to [end], where its faces [a] and [b] are pieces of one surface and the curve runs
     * through both corners and lies on the pieces as moved; null where not.
     */
    fun laidSeam(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Triple<Curve, Double, Double>? {
        if (!oneSurface(a, b, edge.midpoint)) return null
        val (curve, from, to) = tried { spanOf(edge.curve, start, end, edge.isClosed, tolerance) } ?: return null
        val through = curve.point(from).distanceTo(start) <= tolerance.linear && curve.point(to).distanceTo(end) <= tolerance.linear
        val middle = curve.point((from + to) / 2)
        // A loose face elsewhere must not let a seam stay behind when its surface moves.
        val on = listOf(a, b).all { face ->
            val moved = surfaces.getValue(face)
            val gap = abs(moved.signedDistance(middle))
            gap <= tolerance.linear &&
                (moved == face.surface || gap <= Tolerance.DEFAULT.linear || gap <= abs(face.surface.signedDistance(middle)))
        }
        return Triple(curve, from, to).takeIf { through && on }
    }

    /** Whether [a] and [b] lie on one surface, asked beside [near]: a corner or seam made on the moved surfaces lies off their own. */
    private fun oneSurface(a: Face, b: Face, near: Vec3): Boolean =
        a.surface.coincidesWith(b.surface, tolerance, a.surface.point(a.surface.parameters(near)))
}

/**
 * The edges of [body] the move carries, as [edges] holds them now, each with how loose it lay, however little: they stay
 * as loose, each within the resolution besides. An edge a hair within it off a face, carried with faces each fitted
 * within the resolution, may end a hair past it.
 */
internal fun looseCarried(body: Body, edges: Map<Edge, Edge>): Map<Edge, Double> =
    body.strayBy.entries.mapNotNull { (edge, by) -> edges.getValue(edge).takeIf { it !== edge }?.let { it to by } }.toMap()

/**
 * The box round [at] where a face moved [by] crosses a curve that runs level with it there: the curve leaves the face by
 * the square of the way along it, so the crossing lies within the square root of the move times the body's [size].
 */
private fun levelReach(at: Vec3, by: Double, size: Double): Aabb = (sqrt(by * size) + by).let { reach ->
    Aabb(at - Vec3(reach, reach, reach), at + Vec3(reach, reach, reach))
}

private fun RunFaces.closedAtRest(tolerance: Tolerance): Sequence<Face> = tree?.bandsWithin(tolerance.linear).orEmpty()
    .filter { it.surface is Cone || it.surface.isFlat(tolerance) }

// A disconnected band can already be within tolerance. The rest of the search follows the changed vertex fans.
private fun Body.atClosure(move: SurfaceMove, joined: Set<Vertex>, made: Set<Edge>, tolerance: Tolerance): Body {
    if (move !is Unrounding || faces !is RunFaces) return this
    if (shelledHeld.isInitialized() && shelledHeld.value.count == 1) return this
    val reached = LinkedHashSet<Face>()
    val pending = ArrayDeque<Vertex>()
    val visited = LinkedHashSet<Vertex>()
    fun visit(v: Vertex) {
        if (visited.add(v)) pending.addLast(v)
    }
    joined.forEach(::visit)
    faces.closedAtRest(tolerance).forEach { visit(it.loops.first().coedges.single().startVertex) }
    made.forEach { edge ->
        visit(edge.startVertex)
        visit(edge.endVertex)
    }
    while (pending.isNotEmpty()) {
        stillWanted()
        facesAt[pending.removeFirst()].orEmpty().filter(reached::add).forEach { face ->
            face.edges.forEach { edge ->
                visit(edge.startVertex)
                visit(edge.endVertex)
            }
        }
    }
    return if (reached.isEmpty() || reached.size == faces.size) this else Body(reached.sortedWith(inBodyOrder))
}

// The searches for runs and steps need only the moving faces, in their body's order.
private class SurfaceChanges(body: Body, move: SurfaceMove, unrounding: UnroundingScope? = null) {
    val byFace: Map<Face, Surface>
    val moving: List<Face>
    val points: Set<Face>

    init {
        if (unrounding != null) {
            byFace = UnchangedSurfaces
            moving = emptyList()
            points = unrounding.noAreaFaces()
        } else {
            val moved = ArrayList<Face>()
            val kept = LinkedHashSet<Face>()
            MoveWork.surfacesRead += body.faces.size
            byFace = body.faces.associateWith { face ->
                val to = move.surfaceOf(face)
                if (to != face.surface) {
                    moved += face
                } else if (face.ofNoArea()) {
                    kept += face
                }
                to
            }
            moving = moved
            points = kept
        }
    }

    // A rename can reach every face. Keep the existing order where no ranks have been built.
    fun toRemake(body: Body, local: Body, rename: (FaceName) -> FaceName, changed: () -> List<Edge>): List<Face> {
        if (rename !== sameName || !body.ranksHeld.isInitialized() || moving.size == body.faces.size) return local.faces
        val beside = changed().flatMapTo(LinkedHashSet(), body::facesOn)
        return (beside + moving).sortedWith(body.inBodyOrder)
    }
}

/**
 * The changes that hand over or clear runs of edges between moving faces and a face that stays, in [body] whose faces
 * move onto [surfaces]: [gap] is how far a point lies outside a moving face once moved, [settle] steps a point onto
 * surfaces.
 */
private class AnewChanges(
    private val body: Body,
    private val facesAt: Map<Vertex, List<Face>>,
    private val changes: SurfaceChanges,
    private val gap: (Face, Vec3) -> Double,
    private val settle: (List<Surface>, Vec3) -> Vec3,
    private val tolerance: Tolerance,
) {
    /** The corners the last change made left between two edges of one curve, made one once placed. */
    var ended: Set<Vertex> = emptySet()
        private set

    private val facesOf = body.facesOf

    private val surfaces = changes.byFace

    private fun stays(face: Face): Boolean = surfaces.getValue(face) == face.surface

    /**
     * The change that clears a run of edges moving faces leave a face that stays by, its edge with the faces either
     * side running on across ([ClearedEdges]), the change found [otherwise] tried where that leaves no body; none where
     * there is no such run.
     */
    fun clearing(refusal: String, otherwise: () -> Change?): Change? {
        val run = ClearedEdges.Finder(body, facesOf, facesAt, ::stays, surfaces::getValue, tolerance).run(changes.moving) ?: return null
        val meetingAt = { moving: Face, rim: Face, near: Vec3 ->
            tried { settle(listOf(moving.surface, rim.surface), near) }
                ?.takeIf { at -> listOf(moving, rim).all { abs(it.surface.signedDistance(at)) <= tolerance.linear } }
        }
        return change(refusal, run.edges, listOf(run.first, run.last), otherwise()) {
            ClearedEdges(body, run, meetingAt).let { cleared ->
                cleared.result()?.let { it to cleared.made }.also { ended = cleared.ended }
            }
        }
    }

    /**
     * The change that hands each run of edges a moving face leaves, lying along a third face that stays, to the face
     * that stays and that third face ([HandedEdges]), the change found [otherwise] tried where that leaves no body; none
     * where there is no such run.
     */
    fun handing(refusal: String, otherwise: () -> Change?): Change? {
        val runs = HandedEdges.Finder(changes.moving, facesOf, facesAt, ::stays, gap, tolerance).runs().ifEmpty { return null }
        return change(refusal, runs.flatMap { it.edges }, runs.map { it.onto }, otherwise()) {
            HandedEdges(body, runs, ::stays).let { handed -> handed.result()?.let { it to handed.made } }
        }
    }

    /**
     * A change in how the faces meet about [edges] and [also], made by [make], or else by the ways [otherwise] would
     * make its own change; refused as [refusal] where none of them leaves a body.
     */
    private fun change(
        refusal: String,
        edges: List<Edge>,
        also: List<Face>,
        otherwise: Change?,
        make: () -> Pair<Body, Set<Edge>>?,
    ): Change {
        val faces = (edges.flatMap { facesOf.getValue(it) } + also).map { it.name }.distinct()
        val at = edges.map { it.midpoint }
        return Change(refusal, at, faces, otherwise?.let { listOf(it.made) + it.others }.orEmpty()) {
            make() ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, refusal, at, faces)
        }
    }
}

// The edges that meet anew are the rails a closing face leaves and the new edges of the walls that take its place.
internal fun Body.rejoinedEdges(whole: Body, shut: Set<Face>): Set<Edge> {
    if (shut.isEmpty()) return emptySet()
    val retained = shut.flatMap { it.edges }.filterTo(LinkedHashSet()) { holds(it) }
    return facesSince(whole).flatMap { it.edges }.filterNotTo(retained) { whole.holds(it) }
}

/**
 * Carries [existing] across a change to [changed], adding rebuilt edges ending at endpoints of [existing] or [made]
 * that share a curve with [existing] and are not original edges from [original].
 */
private fun carriedEdges(existing: Set<Edge>, changed: Body, made: Set<Edge>, original: Set<Edge>): Set<Edge> {
    if (existing.isEmpty()) return existing
    val curves = existing.map { it.curve }.toSet()
    val endpoints = LinkedHashSet<Vertex>().apply {
        existing.forEach {
            add(it.startVertex)
            add(it.endVertex)
        }
        made.forEach {
            add(it.startVertex)
            add(it.endVertex)
        }
    }
    val rebuilt = endpoints.asSequence()
        .flatMap { changed.edgesAround(it).asSequence() }
        .filter { it !in original && it.curve in curves }
        .toSet()
    return if (rebuilt.isEmpty()) existing else existing + rebuilt
}

/**
 * Where [corner] lies on [surface]'s cylinder axis, or off a staying cylinder altogether (as a corner collapsed from a
 * removed chamfer), [at] may land on the opposite side of the cylinder from [face]; require [at] to stay on the radial
 * side occupied by [face]'s edges where [face] is not closed round the cylinder.
 */
private fun onCylinderSide(face: Face, surface: Surface, corner: Vertex, at: Vec3, tolerance: Tolerance): Boolean {
    val cylinder = surface as? Cylinder ?: return true
    val dist = cylinder.signedDistance(corner.position)
    val skip = (surface !== face.surface && dist > -cylinder.radius + tolerance.linear) ||
        abs(dist) <= tolerance.linear ||
        face.edges.any { it.isClosed }
    if (skip) return true
    val axis = cylinder.frame.z
    val radial = { point: Vec3 -> (point - cylinder.frame.origin).let { it - axis * (it dot axis) } }
    val atRadial = radial(at)
    val bound = tolerance.linear * tolerance.linear
    return face.edges.any { edge ->
        listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).any { (atRadial dot radial(it)) > bound }
    }
}

private fun offCylinderAxis(three: List<Face>, surfaces: Map<Face, Surface>, at: Vec3, tolerance: Tolerance): Vec3? {
    if (three.any { surfaces.getValue(it) !is Cylinder }) return null
    val onAxis = three.firstOrNull { face ->
        val cyl = surfaces.getValue(face) as Cylinder
        cyl.signedDistance(at) <= -cyl.radius + tolerance.linear
    } ?: return null
    val cyl = surfaces.getValue(onAxis) as Cylinder
    val axis = cyl.frame.z
    val sum = onAxis.edges.fold(Vec3.ZERO) { acc, edge ->
        val delta = edge.midpoint - cyl.frame.origin
        acc + (delta - axis * (delta dot axis))
    }
    val length = sum.length
    return if (length > tolerance.linear) at + sum * (cyl.radius / length) else null
}

private fun spanOriented(
    found: Curve,
    edge: Edge,
    points: Triple<Vec3, Vec3, Vec3>,
    orientation: Pair<Boolean?, Boolean>,
    tolerance: Tolerance,
): Pair<Triple<Curve, Double, Double>, Boolean> {
    val (start, end, middle) = points
    val (crossing, isNew) = orientation
    // An open edge runs from its start to its end; a closed one round the way it ran before.
    val along = when {
        edge.isClosed -> runsAlong(found, edge, middle)
        isNew -> when {
            found.period != null -> shorterBy(found, start, end, middle)
            else -> closedBranchAlong(found, start, end, middle, tolerance) ?: (found.parameter(end) > found.parameter(start))
        }
        else -> crossing ?: runsLike(found, edge, start, end, tolerance) ?: when {
            found.period != null -> shorterBy(found, start, end, middle)
            else -> (found.derivative(found.parameter(middle)) dot way(edge)) >= 0.0
        }
    }
    val curve = if (along) found else runBack(found)
    // Where it runs the other way and has no turned form, the edge keeps it and runs from its end to its start.
    return if (curve == null) {
        spanOf(found, end, start, edge.isClosed, tolerance) to true
    } else {
        spanOf(curve, start, end, edge.isClosed, tolerance) to false
    }
}

/**
 * Where a plane and two cylinders tangent to it meet: the crossing of their two lines of tangency on the plane.
 * Null where [moved] are not such a triple or the two lines run parallel.
 */
private fun planeTangentPairMeeting(moved: List<Surface>, tolerance: Tolerance): Vec3? {
    val (planes, rest) = moved.partition { it is Plane }
    val plane = planes.singleOrNull() as? Plane ?: return null
    val cylinders = rest.filterIsInstance<Cylinder>().takeIf { it.size == 2 && it.size == rest.size }
    val lines = cylinders?.mapNotNull { planeTangentLine(plane, it, tolerance) }?.takeIf { it.size == 2 }
    return lines?.let { linePairCrossing(it[0], it[1], tolerance) }
}

private fun planeTangentLine(plane: Plane, cylinder: Cylinder, tolerance: Tolerance): Line? {
    val normal = plane.frame.z
    val axis = cylinder.frame.z
    if (abs(axis dot normal) > tolerance.angular) return null
    val offset = plane.signedDistance(cylinder.frame.origin)
    if (abs(abs(offset) - cylinder.radius) > tolerance.linear) return null
    return Line(cylinder.frame.origin - normal * offset, axis)
}

private fun linePairCrossing(first: Line, second: Line, tolerance: Tolerance): Vec3? {
    val dot = first.direction dot second.direction
    val denom = 1.0 - dot * dot
    if (denom <= tolerance.angular * tolerance.angular) return null
    val gap = first.origin - second.origin
    val alongFirst = first.direction dot gap
    val alongSecond = second.direction dot gap
    val onFirst = first.point((dot * alongSecond - alongFirst) / denom)
    val onSecond = second.point((alongSecond - dot * alongFirst) / denom)
    return ((onFirst + onSecond) / 2.0).takeIf { onFirst.distanceTo(onSecond) <= tolerance.linear }
}

private fun axisFrameOf(surface: Surface): Frame? = when (surface) {
    is Cylinder -> surface.frame
    is Cone -> surface.frame
    is Torus -> surface.frame
    else -> null
}

/** Whether [a] and [b] intersect in closed form without tracing. */
private fun isAnalyticPair(a: Surface, b: Surface, tolerance: Tolerance): Boolean {
    val (first, second) = if (b is Plane && a !is Plane) b to a else a to b
    val fa = axisFrameOf(first)
    val fb = axisFrameOf(second)
    return when {
        first is Plane && (second is Plane || second is Cylinder || second is Sphere) -> true
        first is Plane && fb != null -> (first.frame.z cross fb.z).length <= tolerance.angular
        first is Sphere && second is Sphere -> true
        first is Cylinder && second is Cylinder -> (first.frame.z cross second.frame.z).length <= tolerance.angular
        fa != null && fb != null ->
            (fa.z cross fb.z).length <= tolerance.angular && ((fb.origin - fa.origin) cross fa.z).length <= tolerance.linear
        else -> false
    }
}

private fun staysAtCorner(faces: List<Face>, at: Vec3, stays: (Face) -> Boolean, tolerance: Tolerance): Boolean =
    faces.size == CORNER && faces.all(stays) &&
        faces.all { abs(it.surface.signedDistance(at)) <= tolerance.linear } &&
        handOf(faces.map { it.normalAt(at) }) != null

private fun chosenToPeel(body: Body, corners: Set<Vertex>, facesAt: Map<Vertex, List<Face>>): List<Vertex> =
    if (corners.size > 1 && corners.all { facesAt.getValue(it).size == CornerSplits.PEELED }) {
        CornerSplits.nonAdjacent(body, corners)
    } else {
        listOf(corners.first())
    }

private fun nextPeelingFor(body: Body, fanned: Set<Vertex>, facesAt: Map<Vertex, List<Face>>): Set<Vertex> = when {
    fanned.isEmpty() -> emptySet()
    fanned.size == 1 -> fanned.toSet()
    fanned.all { facesAt.getValue(it).size == CornerSplits.PEELED } ->
        fanned - CornerSplits.nonAdjacent(body, fanned).toSet()
    else -> setOf(fanned.first())
}

private fun pickReached(reached: List<Curve>, closed: Boolean, middle: Vec3, miss: (Curve) -> Double): Curve? =
    if (!closed && reached.size > 1) {
        reached.minByOrNull { it.point(it.parameter(middle)).distanceTo(middle) }
    } else {
        reached.minByOrNull(miss)
    }

/**
 * Where [moved] surfaces meet along a closed-form curve of two of them crossed by the third, where steps from
 * [where]'s near point stalled (as when their normals at the corner lie in one plane and all three stay). Between
 * crossings, one kept by [fourth] is preferred, nearest the near point.
 */
private fun onAnalyticMeeting(
    where: Triple<Vec3, Vec3, Double>?,
    fourth: Pair<Surface, Boolean>,
    moved: List<Surface>,
    tolerance: Tolerance,
    on: (Vec3) -> Boolean,
): Vec3? {
    val (_, near, reach) = where ?: return null
    val (fourthSurface, fourthForward) = fourth
    val sign = if (fourthForward) 1.0 else -1.0
    val pick = { hits: List<Vec3> ->
        val kept = hits.filter { fourthSurface.signedDistance(it) * sign <= tolerance.linear }
        (kept.ifEmpty { hits }).minByOrNull { it.distanceTo(near) }
    }
    val pairs = listOf(0 to 1, 1 to 2, 0 to 2).filter { (i, j) ->
        moved[3 - i - j].splineBase == null && isAnalyticPair(moved[i], moved[j], tolerance)
    }
    return pairs.firstNotNullOfOrNull { (i, j) ->
        val k = 3 - i - j
        val met = tried { intersect(moved[i], moved[j], tolerance) } as? SurfaceIntersection.Curves ?: return@firstNotNullOfOrNull null
        if (met.curves.any { it is IntersectionCurve }) return@firstNotNullOfOrNull null
        val hits = met.curves.flatMap { curve -> crossingsEitherWay(curve, moved[k], near, reach).filter(on) }
        pick(hits)
    }
}

/** Whether a point lies on each of [surfaces]. */
private fun onAll(surfaces: List<Surface>, tolerance: Tolerance): (Vec3) -> Boolean =
    { at -> surfaces.all { abs(it.signedDistance(at)) <= tolerance.linear } }

/** Whether [at] is a point that lies on the curve of each of [edges], as near as [reach]. */
private fun onCurves(edges: List<Edge>, at: Vec3?, reach: Double): Boolean =
    at != null && edges.all { it.curve.point(it.curve.parameter(at)).distanceTo(at) <= reach }
