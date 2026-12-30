package dittocad.kernel.boolean

import dittocad.kernel.Tasks
import dittocad.kernel.ambientTraces
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Rejoined
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.SurfaceMove
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.ambientGoing
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.refusingFaults
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.unlessDropped
import dittocad.kernel.diagnostics.wanting
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.crossedFrom
import dittocad.kernel.topology.cutTilesIn
import dittocad.kernel.topology.descendedBody
import dittocad.kernel.topology.facesAnsweringAny
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.refitConeTrims
import dittocad.kernel.topology.touches
import dittocad.numbers.Message
import kotlin.concurrent.Volatile
import kotlin.math.abs

enum class BooleanKind { UNION, SUBTRACTION, INTERSECTION }

/**
 * Booleans of two solids. The target keeps its face names; faces the tool adds keep the tool's. They are worked out at
 * the tolerance given, or as coarsely as the solids' own edges lie on their faces ([meeting]).
 */
object Booleans {
    /** How many Booleans have run, of any kind, anywhere: for a check that none runs where none may. */
    val runs: Long get() = BooleanWork.runs

    /**
     * Told on the thread that asks, where set, as each [intersect] asked whether it is still wanted begins (true) and
     * ends (false): so that a check counts the work around a collision search's intersections apart from theirs, which
     * is the same however large the document, and theirs, whose bytes vary from run to run as the JIT compiles them.
     */
    @kotlin.concurrent.Volatile
    var intersecting: ((Boolean) -> Unit)? = null

    fun union(target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT) = apply(BooleanKind.UNION, target, tool, tolerance)

    fun subtract(target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT) =
        apply(BooleanKind.SUBTRACTION, target, tool, tolerance)

    /**
     * The union of [solids] that share no volume, as the regions of one sketch swept alike do not, where they meet only
     * along walls they share whole: made with no Boolean, with the faces and names a union of one after another leaves.
     * Null where they meet otherwise, for [union] to work out.
     */
    fun abutted(solids: List<Body>, tolerance: Tolerance = Tolerance.DEFAULT): Body? = abutting(solids, tolerance)

    fun intersect(target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT) =
        apply(BooleanKind.INTERSECTION, target, tool, tolerance)

    /**
     * [intersect] for as long as [going] says the result is still wanted, asked before each pair of faces is met and
     * through each trace of two surfaces: null where it was dropped on the way, as a search nobody waits on is. A fault
     * of the kernel's own on the way is a failure said of the pair, never one that stops whatever asks pair after pair, as
     * the collision search of an assembly does. [going] is asked too by every deep search on the way that asks whether it
     * is still wanted, as a nearest point's on a spline, so what it counts is the work done: the collision
     * search's budget for a pair stopped a pair seconds late where the work went on such searches, and none asked.
     * The traces of surfaces met are shared out among [split]'s pieces, each on its own copies of the surfaces: the
     * result is the one worked out one after another. [going] is then asked from each piece's thread at once.
     */
    fun intersect(
        target: Body,
        tool: Body,
        tolerance: Tolerance = Tolerance.DEFAULT,
        split: Tasks = ambientTraces() ?: Tasks.ONE_BY_ONE,
        near: FacesNear? = null,
        going: () -> Boolean,
    ): Outcome<Body>? = intersecting.let { told ->
        told?.invoke(true)
        try {
            unlessDropped {
                wanting(going) {
                    outcomeOf {
                        refusingFaults(emptyList(), INTERSECTION_STOPPED) {
                            val within = tolerance.meeting(target, tool)
                            BooleanOperation(
                                BooleanKind.INTERSECTION,
                                target,
                                tool,
                                within,
                                tolerance,
                                going = ambientGoing() ?: going,
                                split = split,
                                near = near,
                            )
                                .run()
                        }
                    }
                }
            }
        } finally {
            told?.invoke(false)
        }
    }

    fun apply(kind: BooleanKind, target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        apply(kind, target, tool, tolerance, emptySet())

    /**
     * How near a face of [target] and one of [tool] must be shown to come ([FacesNear.within]) for their intersection
     * to be told which pairs of faces it need not meet: as far as a face may lie off the other solid and still be
     * arranged against it.
     */
    fun reachOf(target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT): Double =
        farReach(tolerance.meeting(target, tool), target, tool)

    /** [apply], keeping faces that answer to different names of [apart] apart as the target's own are kept. */
    internal fun apply(kind: BooleanKind, target: Body, tool: Body, tolerance: Tolerance, apart: Set<FaceName>): Outcome<Body> =
        outcomeOf { BooleanOperation(kind, target, tool, tolerance.meeting(target, tool), tolerance, apart = apart).run() }

    /**
     * [target] less [tool], with what the tool took of it: each lump of the target that lay within the tool, closed
     * by the tool's faces that parted it from the rest, its faces of the target answering to their names. Both come of
     * the one arrangement of the two solids: asking what a cut takes costs no second Boolean.
     */
    fun subtractSeeingTaken(
        target: Body,
        tool: Body,
        tolerance: Tolerance = Tolerance.DEFAULT,
        apart: Set<FaceName> = emptySet(),
    ): Outcome<Pair<Body, List<Body>>> = outcomeOf {
        val cut = BooleanOperation(
            BooleanKind.SUBTRACTION,
            target,
            tool,
            tolerance.meeting(target, tool),
            tolerance,
            apart = apart,
            collectTaken = true,
        )
        cut.run() to cut.taken
    }

    /** The Boolean with every split face classified by a point of its own, to check that spreading changes nothing. */
    internal fun classifyingEachFace(kind: BooleanKind, target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf { BooleanOperation(kind, target, tool, tolerance.meeting(target, tool), tolerance, spreading = false).run() }
}

/**
 * The faces a Boolean [kept] of which the [far] ones stand as they did: those no vertex of which a near face of their
 * solid has, of [solids] as their whole and the part of them arranged. The rest are [changed].
 */
private class Standing(private val kept: List<Face>, private val far: Set<Face>, solids: List<Pair<Body, Body>>) {
    // The arranged part already has its vertices in first edge order, including both ends of open edges.
    private val around: Set<Face> = buildSet {
        for ((whole, part) in solids) {
            val vertices = part.vertices
            BooleanWork.fans += vertices.size
            for (vertex in vertices) whole.facesAt[vertex].orEmpty().filterTo(this, far::contains)
        }
    }
    private val places = kept.indices.filter { !stands(kept[it]) }

    /** Whether a face stands at all. */
    val any: Boolean get() = places.size < kept.size

    val changed: List<Face> = places.map(kept::get)

    /** The edges where a face gone over meets one that stands: two faces share each, one of them unseen. */
    val rim: Set<Edge> = solids.flatMapTo(LinkedHashSet()) { (whole, _) ->
        around.filter { whole.holds(it) }.flatMap { face -> face.edges.filter { edge -> whole.facesOn(edge).any(::stands) } }
    }

    /** The vertices of the faces changed that the arrangement made or kept of near faces. */
    fun touched(): Set<Vertex> = buildSet {
        for (face in changed) {
            if (face in far) continue
            for (edge in face.edges) {
                add(edge.startVertex)
                add(edge.endVertex)
            }
        }
    }

    private fun stands(face: Face) = face in far && face !in around

    /** [faces], made of [changed] as [merged] says by the place of the first face each came from, among the faces that stand. */
    fun among(merged: List<Pair<Int, List<Face>>>, faces: List<Face>): List<Face> {
        val at = merged.flatMap { (first, made) -> made.map { places[first] } }
        var next = 0
        return ArrayList<Face>(kept.size).also { all ->
            kept.forEachIndexed { index, face ->
                if (stands(face)) all += face else while (next < at.size && at[next] == index) all += faces[next++]
            }
        }
    }
}

// Record the local slots while emitting the shells in the same order as separateShellVertices.
private class ShellOrder(body: Body, joined: List<Face>) {
    private val slots = ArrayList<Int>(joined.size)
    private val ordered = ArrayList<Face>(body.faces.size)

    init {
        val near = joined.toSet()
        body.shells.forEach { shell ->
            shell.forEach { face ->
                if (face in near) slots += ordered.size
                ordered += face
            }
        }
    }

    val local = slots.map(ordered::get)

    fun withFaces(settled: List<Face>): Body {
        if (settled !== local) slots.forEachIndexed { index, slot -> ordered[slot] = settled[index] }
        return Body(ordered)
    }
}

/** The Boolean with every face of its result gone over after the arrangement, to check that going over those changed alone changes nothing. */
internal fun settlingEveryFace(kind: BooleanKind, target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
    outcomeOf { BooleanOperation(kind, target, tool, tolerance.meeting(target, tool), tolerance, settlingNearChange = false).run() }

/** [target] less [tool], which meets the target's faces only as [near] says. */
internal fun subtractMeeting(target: Body, tool: Body, tolerance: Tolerance, near: FacesNear): Outcome<Body> = outcomeOf {
    BooleanOperation(BooleanKind.SUBTRACTION, target, tool, tolerance.meeting(target, tool), tolerance, near = near).run()
}

internal fun unionAt(target: Body, tool: Body, worked: Tolerance, asked: Tolerance): Outcome<Body> =
    outcomeOf { BooleanOperation(BooleanKind.UNION, target, tool, worked, asked).run() }

internal fun unionLocally(target: Body, tool: Body, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> = outcomeOf {
    BooleanOperation(BooleanKind.UNION, target, tool, tolerance.meeting(target, tool), tolerance, localTolerance = true).run()
}

// A concave fillet needs the union and each connected piece added by its wedge.
internal fun unionSeeingAdded(target: Body, tool: Body, tolerance: Tolerance): Outcome<Pair<Body, List<Body>>> = outcomeOf {
    val join = BooleanOperation(BooleanKind.UNION, target, tool, tolerance.meeting(target, tool), tolerance, collectAdded = true)
    val made = join.run()
    val added = join.added ?: Booleans.subtract(tool, target, tolerance).orFail()
    made to added.shells.map(::Body)
}

internal fun subtractSeeingTakenLocally(
    target: Body,
    tool: Body,
    tolerance: Tolerance = Tolerance.DEFAULT,
): Outcome<Pair<Body, List<Body>>> = outcomeOf {
    val cut = BooleanOperation(
        BooleanKind.SUBTRACTION,
        target,
        tool,
        tolerance.meeting(target, tool),
        tolerance,
        localTolerance = true,
        collectTaken = true,
    )
    cut.run() to cut.taken
}

/**
 * The Booleans run, the pairs of faces, one of each solid, whose boxes met in them, the loops walked round to split
 * faces, and the holes of split faces looked for in the faces that might hold them: work, counted and never timed.
 */
internal object BooleanWork {
    @Volatile
    var runs = 0L
        private set

    @Volatile
    var pairs = 0L
        private set

    @Volatile
    var edgePairs = 0L
        private set

    @Volatile
    var holes = 0L
        private set

    @Volatile
    var loops = 0L
        private set

    /**
     * The faces seen whole over their surfaces' parameters, to follow where they meet another from their stops
     * ([Arrangement]'s sides): each the parameters of points along every edge of it, searched for on a spline.
     */
    @Volatile
    var sides = 0L
        internal set

    /** How many vertices' distances off a face's surface were worked out, to tell where curves stop ([Arrangement]). */
    @Volatile
    var vertexOffs = 0L
        internal set

    // Faces around a vertex are read once per arranged vertex of each operand with distant faces.
    @Volatile
    var fans = 0L
        internal set

    // Faces grouped by shared edges to return the material removed by a cut.
    @Volatile
    var takenFaces = 0L
        internal set

    fun sought() {
        holes++
    }

    fun walked(count: Int) {
        loops += count
    }

    fun count(met: Int, crossings: Int) {
        runs++
        pairs += met
        edgePairs += crossings
    }

    /** The faces of both solids, or of their tiles, arranged against each other's: counted, never timed. */
    @Volatile
    var faces = 0L
        private set

    fun arranged(count: Int) {
        faces += count
    }

    /**
     * The faces gone over after the arrangement to part the edges more than two share, merge faces of one surface,
     * join edges of one curve and part pinched vertices: those a Boolean changed and the far faces round them, or every
     * face of the result where it keeps no far face standing. Counted, never timed.
     */
    @Volatile
    var settled = 0L
        private set

    fun settled(count: Int) {
        settled += count
    }

    /**
     * The edges asked for their nearest point to where an edge crosses a face, to tell whether the crossing lies on them:
     * those whose box the crossing lies by. Counted, never timed.
     */
    @Volatile
    var neared = 0L
        private set

    fun neared() {
        neared++
    }

    /** The turns of nearest points taken to tell whether a curve comes by an edge a crossing slides along: counted, never timed. */
    @Volatile
    var slideTurns = 0L
        private set

    fun turned() {
        slideTurns++
    }
}

// Each part encloses a solid, so a point outside every part's extent is outside the compound.
internal class CompoundTool(private val parts: List<Body>) {
    val body = Body(parts.flatMap { it.faces })

    fun subtractFrom(target: Body, tolerance: Tolerance = Tolerance.DEFAULT, apart: Set<FaceName> = emptySet()): Outcome<Body> = outcomeOf {
        BooleanOperation(BooleanKind.SUBTRACTION, target, body, tolerance.meeting(target, body), tolerance, apart = apart).run(parts)
    }
}

/** A Boolean's result, and how it was made from an operand where it keeps that one's faces ([descendedBody]). */
private typealias Made = Pair<Body, Body.Descent?>

/** Where a split face of one operand lies relative to the other operand. */
private enum class Side { INSIDE, OUTSIDE, SHARED_SAME, SHARED_OPPOSITE }

private class BooleanOperation(
    val kind: BooleanKind,
    val target: Body,
    val tool: Body,
    val tolerance: Tolerance,
    val asked: Tolerance,
    val spreading: Boolean = true,
    /** Names whose faces stay apart from faces of other names on one surface, as the target's own do ([Simplifier]). */
    val apart: Set<FaceName> = emptySet(),
    val going: () -> Boolean = ambientGoing() ?: { true },
    /** How the traces of surfaces met are shared out ([Arrangement]): as the thread says ([sharingTraces]), or one after another. */
    val split: Tasks = ambientTraces() ?: Tasks.ONE_BY_ONE,
    /** Which pairs of faces may come near ([FacesNear]): no others are met. Taken only where it reaches as far as [farReach]. */
    near: FacesNear? = null,
    private val localTolerance: Boolean = false,
    private val localFit: Double = maxOf(target.fit, tool.fit),
    /** Whether the passes after the arrangement go over the faces changed alone where far faces stand ([settledNearChange]). */
    private val settlingNearChange: Boolean = true,
    private val collectTaken: Boolean = false,
    /** Whether pieces of one surface join however loosely a file drew their edges, where the work is finer than those ([Simplifier]). */
    private val joiningBySurface: Boolean = false,
    private val fittedCones: Boolean = false,
    private val collectAdded: Boolean = false,
) {
    private val near = near?.takeIf { it.within >= farReach(tolerance, target, tool) }

    var added: Body? = null
        private set

    // Only requested cuts keep lumps, each closed by the tool's faces inside the target.
    var taken: List<Body> = emptyList()
        private set

    fun run(parts: List<Body> = emptyList()): Body = try {
        arrange(parts)
    } catch (failure: FailureException) {
        if (kind != BooleanKind.INTERSECTION || tolerance.linear <= asked.linear) throw failure
        when (failure.failure.kind) {
            FailureKind.NON_MANIFOLD_RESULT, FailureKind.UNCLASSIFIABLE_REGION, FailureKind.OPEN_BOUNDARY ->
                outcomeOf { onFittedTrims() }.orNull() ?: throw failure
            else -> throw failure
        }
    }

    private fun onFittedTrims(): Body? {
        val a = target.refitConeTrims(tool, asked)
        val b = tool.refitConeTrims(target, asked)
        if (a === target && b === tool) return null
        val cut = BooleanOperation(kind, a, b, asked.meeting(a, b), asked, spreading, apart, going, split, fittedCones = true)
        val hit = cut.arrange(emptyList()).joinCones(asked)
        return hit.takeIf { !it.isEmpty && BodyCheck.wholeSince(it, listOf(target, tool), asked.over(it)) }
    }

    private fun arrange(parts: List<Body>): Body {
        stillWanted()
        if (target.isEmpty || tool.isEmpty || !target.bounds.overlaps(tool.bounds, tolerance.linear)) return disjoint()
        // The faces of each solid the other cannot reach lie outside it whole, and are carried over or left as they are.
        val far = farFaces(target, tool, parts) + farFaces(tool, target)
        if (far.isNotEmpty()) {
            val (nearTarget, nearTool) = listOf(target, tool).map { body ->
                if (body.faces.none(far::contains)) body else Body(body.faces.filterNot(far::contains))
            }
            closeBy(far, nearTarget, nearTool)?.let { return it }
        }
        return made(emptySet(), target, tool) ?: error("a Boolean of the whole solids is always made")
    }

    // A loose edge beyond the contact may make two distinct cuts at a seat indistinguishable.
    private fun closeBy(far: Set<Face>, nearTarget: Body, nearTool: Body): Body? {
        if (localTolerance) runLocal(far, nearTarget, nearTool)?.let { return it }
        return try {
            made(far, nearTarget, nearTool)
        } catch (failure: FailureException) {
            val loose = kind == BooleanKind.INTERSECTION && tolerance.linear > asked.linear
            (if (loose) afterMiss(failure.failure.kind, far, nearTarget, nearTool) else null) ?: throw failure
        }
    }

    private fun afterMiss(missed: FailureKind, far: Set<Face>, nearTarget: Body, nearTool: Body): Body? = when (missed) {
        FailureKind.UNCLASSIFIABLE_REGION -> runLocal(far, nearTarget, nearTool)
        FailureKind.OPEN_BOUNDARY, FailureKind.INVALID_RESULT, FailureKind.NON_MANIFOLD_RESULT ->
            Body.EMPTY.takeIf { seatedPin(target, tool, tolerance) || seatedPin(tool, target, tolerance) }
        else -> null
    }

    private fun runLocal(far: Set<Face>, nearTarget: Body, nearTool: Body): Body? {
        val local = asked.meeting(nearTarget, nearTool)
        if (local.linear >= tolerance.linear) return null
        val inner = BooleanOperation(
            kind,
            target,
            tool,
            local,
            asked,
            spreading,
            apart,
            going,
            split,
            near,
            localTolerance = false,
            localFit = maxOf(nearTarget.fit, nearTool.fit),
            collectTaken = collectTaken,
        )
        return outcomeOf { inner.made(far, nearTarget, nearTool) }.orNull()?.also { taken = inner.taken }
    }

    /**
     * The result, the target's [far] faces carried over as they are and the rest arranged against the tool; null where
     * the arrangement did not leave whole each edge such a face shares with the rest, as where a corner of it lay within
     * the tolerance of another, and those faces would not meet the rest: then every face is arranged.
     */
    private fun made(far: Set<Face>, nearTarget: Body, nearTool: Body): Body? {
        // Each face is cut in pieces that hold no pole and no whole surface ([cutTilesOf]); the result joins them again.
        val (cutTarget, cutTool) = listOf(nearTarget, nearTool).map { body ->
            cutTilesIn(body)
        }
        val arrangement = Arrangement(cutTarget, cutTool, tolerance, asked, going, split, near)
        BooleanWork.count(arrangement.pairs, arrangement.edgePairs)
        BooleanWork.arranged(cutTarget.faces.size + cutTool.faces.size)
        if (parted(nearTarget, target, far, arrangement) || parted(nearTool, tool, far, arrangement)) return null
        val targetPieces = cutTarget.faces.flatMap { parent ->
            stillWanted()
            arrangement.split(parent).map { it to parent.name }
        }
        val toolPieces = cutTool.faces.flatMap { parent ->
            stillWanted()
            arrangement.split(parent).map { it to parent.name }
        }
        // Each solid's pieces are placed in the whole of the other: where none of its faces is far, as it was cut in tiles.
        val wholeTarget = if (nearTarget === target) cutTarget else target
        val wholeTool = if (nearTool === tool) cutTool else tool
        val targetFaces = targetPieces.map { it.first }
        val toolFaces = toolPieces.map { it.first }
        val crossings = ConeCrossings(arrangement, targetFaces, toolFaces, fittedCones, asked)
        val targetSides = sides(targetFaces, wholeTarget, wholeTool, arrangement, crossings)
        val toolSides = sides(toolFaces, wholeTool, wholeTarget, arrangement, crossings)
        if (collectTaken) taken = takenBodies(targetFaces, targetSides, toolFaces, toolSides)
        val thin = slivers(targetFaces) + slivers(toolFaces)
        val left = Pieces(nearTarget, targetPieces, targetSides)
        val right = Pieces(nearTool, toolPieces, toolSides)
        val made = assembled(left, right, thin, far, arrangement)
        if (collectAdded) {
            // The same split separates the part of the tool outside the target. Check it as a subtraction.
            val adding = BooleanOperation(BooleanKind.SUBTRACTION, tool, target, tolerance, asked)
            added = outcomeOf { adding.assembled(right, left, thin, far, arrangement) }.orNull()
        }
        return made
    }

    private class Pieces(val near: Body, val faces: List<Pair<Face, FaceName>>, val sides: Map<Face, Side>)

    private fun assembled(left: Pieces, right: Pieces, thin: Set<Face>, far: Set<Face>, arrangement: Arrangement): Body {
        val keptNear = left.faces.filter { (piece, _) -> piece !in thin && keepsTargetFace(left.sides.getValue(piece)) }
        val fromTarget = carried(left.near, target, keptNear, far, keepsTargetFace(Side.OUTSIDE))
        val keptTool = right.faces.mapNotNull { (piece, parent) ->
            toolFace(piece, right.sides.getValue(piece))?.takeIf { piece !in thin }?.let { it to parent }
        }
        val fromTool = carried(right.near, tool, keptTool, far, kind == BooleanKind.UNION)
        // Every piece of the target kept and none of the tool's: the target as it stands, not its like made anew.
        val whole = keptNear.size == left.faces.size && (left.near === target || keepsTargetFace(Side.OUTSIDE))
        val kept = withParentNames(fromTarget + fromTool)
        return when {
            whole && fromTool.isEmpty() -> target
            kept.isEmpty() -> Body.EMPTY
            else -> settledResult(kept, arrangement, far, listOf(left.near, right.near))
        }
    }

    private fun takenBodies(
        targetFaces: List<Face>,
        targetSides: Map<Face, Side>,
        toolFaces: List<Face>,
        toolSides: Map<Face, Side>,
    ): List<Body> {
        val takenTarget = { piece: Face -> targetSides[piece].let { it == Side.INSIDE || it == Side.SHARED_SAME } }
        val fromTarget = targetFaces.filter(takenTarget)
        if (fromTarget.isEmpty()) return emptyList()
        val within = fromTarget + toolFaces.filter { toolSides.getValue(it) == Side.INSIDE }
        BooleanWork.takenFaces += within.size
        return Body(within).shells.filter { lump -> lump.any(takenTarget) }.map(::Body)
    }

    /** Whether the arrangement parted an edge [near], the faces of [whole] not [far], shares with a far one. */
    private fun parted(near: Body, whole: Body, far: Set<Face>, arrangement: Arrangement): Boolean =
        near !== whole && near.edges.any { edge -> whole.facesOf[edge].orEmpty().any(far::contains) && !arrangement.keepsWhole(edge) }

    /** What is [kept] of [whole], with its [far] faces in their places where the result [keeps] faces outside the other solid. */
    private fun carried(
        near: Body,
        whole: Body,
        kept: List<Pair<Face, FaceName>>,
        far: Set<Face>,
        keeps: Boolean,
    ): List<Pair<Face, FaceName>> = if (near === whole || !keeps) kept else inOrder(whole, kept, far)

    /** The result of the faces [kept], made manifold, simplified and settled, and checked for what its operands did not have. */
    private fun settledResult(kept: List<Face>, arrangement: Arrangement, far: Set<Face>, near: List<Body>): Body {
        val (made, loosened) = settledNearChange(kept, arrangement, far, near) ?: settledWhole(kept, arrangement, far)
        val (body, since) = made
        if (kind == BooleanKind.INTERSECTION && !fittedCones && loosened.values.any { it > LOOSEST_FIT }) {
            outcomeOf { onFittedTrims() }.orNull()?.let { return it }
        }
        val gapped = arrangement.corners.missesPlane(body) || (arrangement.looserThanBoth.isNotEmpty() && gapped(body, far, near))
        if (kind == BooleanKind.SUBTRACTION && tolerance.linear > asked.linear && gapped) {
            preciseCut(far, near)?.let { return it }
        }
        val carried = flatOnPlaneCarried(body, arrangement)
        val findings = BodyCheck.newFindings(body, listOf(target, tool), tolerance, loosened = loosened, carried = carried, since = since)
        if (findings.isNotEmpty()) {
            fail(
                FailureKind.INVALID_RESULT,
                Message.of("the ${kind.name.lowercase()} produced an invalid solid: ") + Message.joined(findings.map { it.said }, "; "),
                at = findings.mapNotNull { it.at },
                faces = findings.flatMap { it.faces },
            )
        }
        return body
    }

    /** Whether an edge of [body] near the cut lies further off than any edge of the solids does there, and than a file's may. */
    private fun gapped(body: Body, far: Set<Face>, near: List<Body>): Boolean =
        Body(body.faces.filterNot(far::contains)).fit > maxOf(LOOSEST_FIT, near.maxOf { it.fit })

    // Keep the same nearby faces. At the requested precision there is no further refinement.
    private fun preciseCut(far: Set<Face>, pieces: List<Body>): Body? {
        val tight = BooleanOperation(
            kind,
            target,
            tool,
            asked,
            asked,
            spreading,
            apart,
            going,
            split,
            near,
            settlingNearChange = settlingNearChange,
            collectTaken = collectTaken,
            joiningBySurface = true,
        )
        return outcomeOf { tight.made(far, pieces.first(), pieces.last()) }.orNull()?.also { taken = tight.taken }
    }

    private fun simplifier() = Simplifier(tolerance, apart, HeldBy(listOf(target, tool)), bySurface = joiningBySurface)

    /** The faces [kept] with every pass made over all of them, and the vertices left loose. */
    private fun settledWhole(kept: List<Face>, arrangement: Arrangement, far: Set<Face>): Pair<Made, Map<Vertex, Double>> {
        BooleanWork.settled(kept.size)
        val manifold = separateAtSharedEdges(kept)
        requireManifold(manifold)
        val joined = Body(simplifier().run(manifold))
        val parted = separatePinchedVertices(separateShellVertices(joined))
        val (settled, loosened) = settled(parted, arrangement.loosened, arrangement.looserThanBoth, arrangement.corners)
        if (settled === joined) settled.settledAt = tolerance
        return descended(settled, far).also { it.first.settledAt = settled.settledAt } to loosened
    }

    /**
     * [settledWhole] where [far] faces are kept, its passes made over the faces changed and the far faces round them
     * alone: the same faces, in the same order. A far face no vertex of which a [near] face of its solid has stands as
     * it did: every face at a vertex of a face changed is a face changed or a far face that shares that vertex, so what
     * the passes ask at such a vertex, they are told whole; they join or part nothing where only faces that stand
     * meet, since the solid they come from was left as it is by them ([Body.settledAt]). Null where no far face stands
     * so, where a solid was not left so, or where shells must part a vertex.
     */
    private fun settledNearChange(
        kept: List<Face>,
        arrangement: Arrangement,
        far: Set<Face>,
        near: List<Body>,
    ): Pair<Made, Map<Vertex, Double>>? {
        val solids = listOf(target, tool).zip(near).filter { (whole, part) -> settlingNearChange && whole !== part }
        val standing = Standing(kept, far, solids)
        if (solids.isEmpty() || !standing.any || !solids.all { (whole, _) -> leftAsItIs(whole) }) return null
        BooleanWork.settled(standing.changed.size)
        val manifold = separateAtSharedEdges(standing.changed)
        requireManifold(manifold, standing.rim)
        val merged = simplifier().mergeFacesPlaced(manifold)
        val touched = standing.touched()
        val joined = simplifier().joinEdgesFrom(merged.flatMap { it.second }, touched)
        val source = solids.first().first
        val made = { faces: List<Face> -> standing.among(merged, faces).let { descendedBody(source, it) ?: (Body(it) to null) } }
        val whole = made(joined)
        val body = whole.first
        val order = if (body.shelledHeld.value.count > 1) {
            if (shareVertex(body, joined)) return null
            ShellOrder(body, joined)
        } else {
            null
        }
        // Keep the whole pass's edge order when centring loose vertices, even across a split.
        val local = order?.local ?: joined
        val parted = separatePinchedVertices(local, touched::contains)
        val edges = parted.flatMap(Face::edges).distinct()
        val (settled, loosened) = settled(parted, edges, arrangement.loosened, arrangement.looserThanBoth, arrangement.corners)
        val result = when {
            order != null -> descended(order.withFaces(settled), far)
            settled === joined -> whole
            else -> made(settled)
        }
        if (settled === local) result.first.settledAt = tolerance
        return result to loosened
    }

    // Away from the cut each vertex still has one connected fan, hence one shell.
    private fun shareVertex(body: Body, joined: List<Face>): Boolean {
        val shells = body.shelledHeld.value
        val owners = mutableMapOf<Vertex, Int>()
        return joined.any { face ->
            val shell = shells.shellOf(face)
            face.edges.any { edge ->
                owners.getOrPut(edge.startVertex) { shell } != shell || owners.getOrPut(edge.endVertex) { shell } != shell
            }
        }
    }

    /** Whether the passes over a Boolean's result leave [solid], whole, as it is at this tolerance: found once for it. */
    private fun leftAsItIs(solid: Body): Boolean {
        if (solid.settledAt == tolerance) return true
        // A face that uses an edge twice, as one closed round a seam, is traced anew alone: it is not left as it is.
        val left = solid.faces.all { face -> face.loops.sumOf { it.coedges.size } == face.edges.size } &&
            usesOf(solid.faces).values.all { it.size == 2 } && Simplifier(tolerance).joinsNone(solid.faces) &&
            separatePinchedVertices(solid) === solid
        if (left) solid.settledAt = tolerance
        return left
    }

    /** The faces the [solids] hold, told by each solid's own lookup: no set of them all is made. */
    private class HeldBy(private val solids: List<Body>) : AbstractSet<Face>() {
        override val size: Int get() = solids.sumOf { it.faces.size }

        override fun contains(element: Face): Boolean = solids.any { it.holds(element) }

        override fun iterator(): Iterator<Face> = solids.asSequence().flatMap { it.faces }.iterator()
    }

    /**
     * [made] as a body made from the operand whose [far] faces it keeps as they were, in their order ([descendedBody]),
     * with how it was made: what that solid had worked out of its faces is carried to it, and its check asks the faces
     * made and those beside them alone. [made] itself where it keeps no far face so.
     */
    private fun descended(made: Body, far: Set<Face>): Made = listOf(target, tool)
        .filter { solid -> solid.faces.any(far::contains) }
        .firstNotNullOfOrNull { descendedBody(it, made.faces) } ?: (made to null)

    /**
     * The faces of [solid] that lie wholly further from [other] than anything the arrangement finds can reach: each
     * face's box, grown where its face reaches past its edges, clear of the other's by [FAR_MARGIN] times the furthest
     * either solid's edges stray from their faces, or the tolerance where that is more. Such a face is outside the
     * other all over, no edge of it is cut and no corner of it met, and nothing of the other runs along it. None where
     * every face is near, and none where none is: a solid within the other, clear of all its faces, makes a void.
     * A pin cut into a file's part of five hundred faces arranged all five hundred, met by none of them but a few, and
     * two parts of hundreds of faces each that collide where they touch were intersected whole.
     */
    private fun farFaces(solid: Body, other: Body, parts: List<Body> = emptyList()): Set<Face> {
        val margin = farReach(tolerance, target, tool)
        val reach = other.extent
        val near = if (parts.size > 1 && !localTolerance && solid.fit <= tolerance.linear) {
            nearComponents(solid, parts, margin)
        } else {
            null
        }
        val far = solid.faces.filterIndexedTo(LinkedHashSet()) { index, face ->
            if (near != null) index !in near else !face.extent.overlaps(reach, margin)
        }
        return if (far.size == solid.faces.size) emptySet() else far
    }

    private fun nearComponents(solid: Body, parts: List<Body>, margin: Double): Set<Int>? {
        val tree = solid.faceTree
        val near = parts.flatMapTo(LinkedHashSet()) { part ->
            stillWanted()
            if (part.isEmpty) emptyList() else tree.overlapping(part.extent, margin)
        }
        if (near.isEmpty()) return null
        // Tiling can split shared edges before arrangement, so keep its original operands.
        val tiled = tree.overlapping(tool.extent, margin).any { index ->
            val face = solid.faces[index]
            face.tiled || face.surface is Sphere
        }
        return near.takeUnless { tiled }
    }

    /**
     * The faces of [solid] in its order, each [far] one as it is and in place of each near one, the pieces of it
     * [kept], in theirs: a cut leaves the faces it did not reach where they stood among the rest.
     */
    private fun inOrder(solid: Body, kept: List<Pair<Face, FaceName>>, far: Set<Face>): List<Pair<Face, FaceName>> {
        val piecesOf = kept.groupBy { it.second }
        val placed = LinkedHashSet<FaceName>()
        return solid.faces.flatMap { face ->
            when {
                face in far -> listOf(face to face.name)
                placed.add(face.name) -> piecesOf[face.name].orEmpty()
                else -> emptyList()
            }
        }
    }

    /** A face of which only one piece is kept has only lost area: the piece keeps the face's own name. */
    private fun withParentNames(pieces: List<Pair<Face, FaceName>>): List<Face> {
        val survivors = pieces.groupingBy { it.second }.eachCount()
        return pieces.map { (piece, parent) ->
            if (survivors.getValue(parent) == 1 && piece.name != parent) {
                Face(piece.surface, piece.forward, piece.loops, parent, piece.origins)
            } else {
                piece
            }
        }
    }

    private fun disjoint(): Body = when (kind) {
        BooleanKind.UNION -> Body(target.faces + tool.faces)
        BooleanKind.SUBTRACTION -> target
        BooleanKind.INTERSECTION -> Body.EMPTY
    }

    private fun keepsTargetFace(side: Side): Boolean = when (kind) {
        BooleanKind.UNION -> side == Side.OUTSIDE || side == Side.SHARED_SAME
        BooleanKind.SUBTRACTION -> side == Side.OUTSIDE || side == Side.SHARED_OPPOSITE
        BooleanKind.INTERSECTION -> side == Side.INSIDE || side == Side.SHARED_SAME
    }

    private fun toolFace(face: Face, side: Side): Face? = when {
        kind == BooleanKind.UNION && side == Side.OUTSIDE -> face
        kind == BooleanKind.INTERSECTION && side == Side.INSIDE -> face
        kind == BooleanKind.SUBTRACTION && side == Side.INSIDE ->
            Face(face.surface, !face.forward, face.loops.map(Loop::reversed), face.name, face.origins)

        else -> null
    }

    /**
     * Where each of one operand's split faces lies relative to [other]. A face classified by a point of its own passes an
     * inside or outside on to the faces it meets across an edge that neither a cut nor [other]'s boundary touches: near
     * such an edge [other] lies wholly to one side, so the faces on both sides of it lie alike. One point classifies each
     * stretch of faces no cut crosses. Where a face of [other] passes through one of these, the pieces either side of the
     * cut lie one inside and one outside: two that lie alike were reached round the end of a cut that was not found,
     * and the solid they would make is the whole operand or nothing of it. That is said with the faces the side was
     * passed along from one to the other, what was found where the one [other] passes through meets it, and where a
     * cut ends with nothing to carry it on. A piece no point of its own proves, as one narrower than twice the tolerance
     * between two such cuts, lies the other way from a proven piece across one of them ([acrossACut]), or as the face of
     * [other] it lies on all over ([lyingOn]).
     */
    private fun sides(pieces: List<Face>, whole: Body, other: Body, arrangement: Arrangement, crossings: ConeCrossings): Map<Face, Side> {
        val cuts = arrangement.cutEdges
        val byEdge = LinkedHashMap<Edge, MutableList<Face>>()
        pieces.forEach { piece -> piece.edges.forEach { byEdge.getOrPut(it) { ArrayList(2) } += piece } }
        val clear = LinkedHashMap<Edge, Boolean>()
        val sides = LinkedHashMap<Face, Side>()
        val passedFrom = LinkedHashMap<Face, Face>()
        fun spread(seed: Face, side: Side) {
            sides[seed] = side
            val frontier = ArrayDeque(listOf(seed))
            while (frontier.isNotEmpty()) {
                val from = frontier.removeFirst()
                from.edges
                    .filter { edge -> clear.getOrPut(edge) { edge !in cuts && !other.touches(edge.midpoint, tolerance) } }
                    .flatMap(byEdge::getValue)
                    .filter { it !in sides }
                    .forEach { next ->
                        sides[next] = side
                        passedFrom[next] = from
                        frontier += next
                    }
            }
        }
        val give = { seed: Face, side: Side -> if (spreading) spread(seed, side) else sides[seed] = side }
        val unproven = ArrayList<Face>()
        // The pieces of fewest edges first: a point inside one is soonest found, and its side passes on to the rest.
        pieces.sortedBy { it.edges.size }.forEach { seed ->
            stillWanted()
            if (seed in sides) return@forEach
            when (val side = sideOf(seed, other)) {
                null -> unproven += seed
                Side.INSIDE, Side.OUTSIDE -> give(seed, side)
                else -> sides[seed] = side
            }
        }
        generateSequence { acrossACut(unproven, sides, byEdge, crossings) }.forEach { (piece, side) -> give(piece, side) }
        // Across a surviving spline intersection, a narrow strip can be inside despite lying within the fit.
        val crossed = unproven.filter { piece -> piece.edges.any { it in crossings.through && it.splineCrossing } }
        refineUnproven(crossed, sides, other, give)
        sides += lyingOnTheirFaces(unproven.filter { it !in sides }, other)
        sides += acrossFittedCones(unproven.filter { it !in sides }, crossings)
        refineUnproven(unproven, sides, other, give)
        unproven.firstOrNull { it !in sides }?.let(::unclassifiable)
        unpartedAt(crossings, byEdge, sides)?.let { unparted(it, passedAlong(it, passedFrom), arrangement, whole, other) }
        return sides
    }

    private fun acrossFittedCones(pieces: List<Face>, crossings: ConeCrossings): Map<Face, Side> =
        if (fittedCones) pieces.mapNotNull { piece -> crossings.side(piece)?.let { piece to it } }.toMap() else emptyMap()

    private fun refineUnproven(unproven: List<Face>, sides: Map<Face, Side>, other: Body, give: (Face, Side) -> Unit) {
        val tighter = listOfNotNull(
            asked.takeIf { tolerance.linear > asked.linear },
            Tolerance.DEFAULT.takeIf { minOf(tolerance.linear, asked.linear) > Tolerance.DEFAULT.linear },
        )
        tighter.forEach { tol ->
            unproven.filter { it !in sides }.forEach { piece ->
                stillWanted()
                val refined = sideOfAt(piece, other, tol)
                if (refined == Side.INSIDE || refined == Side.OUTSIDE) give(piece, refined)
            }
        }
    }

    /** The two pieces of one face either side of a cut where a face of each solid passes through the other's that lie alike, if any. */
    private fun unpartedAt(crossings: ConeCrossings, byEdge: Map<Edge, List<Face>>, sides: Map<Face, Side>): List<Face>? =
        crossings.through.firstNotNullOfOrNull { edge ->
            byEdge[edge]?.takeIf { it.size == 2 && oneFace(it[0], it[1]) && alike(sides[it[0]], sides[it[1]]) }
        }

    /**
     * Whether [one] and [other] are pieces of one face of their solid. Where a cut runs along an edge of the solid's own, as
     * a cowling's rim along the edge of a fan seated against it, the faces either side of it are two faces that meet
     * there, and both may lie outside the other solid, touching it along the edge: only the two pieces of one face that a
     * cut parts lie one either side of the other solid's face through them.
     */
    private fun oneFace(one: Face, other: Face): Boolean = one.origins.first() == other.origins.first()

    private fun alike(one: Side?, other: Side?): Boolean = one == other && (one == Side.INSIDE || one == Side.OUTSIDE)

    /**
     * The first of [unproven] with no side yet that lies across a cut from a piece with one, where a face of the other
     * solid passes through both, and the side that gives it: inside where that piece is outside, outside where it is
     * inside. Null where none is left that such a neighbour proves.
     */
    private fun acrossACut(
        unproven: List<Face>,
        sides: Map<Face, Side>,
        byEdge: Map<Edge, List<Face>>,
        crossings: ConeCrossings,
    ): Pair<Face, Side>? = unproven.filter { it !in sides }.firstNotNullOfOrNull { piece ->
        if (crossings.seams.isNotEmpty()) {
            val known = piece.edges.filter { it in crossings.seams }.flatMap(byEdge::getValue)
                .filter { oneFace(it, piece) }.mapNotNull { sides[it] }.distinct().singleOrNull()
            if (known == Side.INSIDE || known == Side.OUTSIDE) return@firstNotNullOfOrNull piece to known
        }
        piece.edges.filter {
            it in crossings.through
        }.flatMap(byEdge::getValue).filter { oneFace(it, piece) }.firstNotNullOfOrNull { beside ->
            when (sides[beside]) {
                Side.INSIDE -> piece to Side.OUTSIDE
                Side.OUTSIDE -> piece to Side.INSIDE
                else -> null
            }
        }
    }

    /** The faces a side was passed along from one of [beside] to the other, or none where each was given its own. */
    private fun passedAlong(beside: List<Face>, passedFrom: Map<Face, Face>): List<Face> {
        val (one, other) = beside.map { generateSequence(it, passedFrom::get).toList() }
        val both = one.firstOrNull { it in other } ?: return emptyList()
        return (one.takeWhile { it !== both } + both + other.takeWhile { it !== both }.reversed()).filter { it !in beside }
    }

    /**
     * Whether [other]'s boundary passes through [piece], which was not cut there: points of its edges lie inside
     * [other] and points of them outside. A point no ray places says nothing, so the refusal this goes into is said.
     */
    private fun passesThrough(piece: Face, other: Body): Boolean {
        var inside = false
        var outside = false
        return piece.edges.asSequence().flatMap { it.samples(STRADDLE_STEPS).asSequence() }.any { sample ->
            stillWanted()
            when (outcomeOf { other.locate(sample, tolerance) }.orNull()) {
                Containment.INSIDE -> inside = true
                Containment.OUTSIDE -> outside = true
                else -> Unit
            }
            inside && outside
        }
    }

    private fun unparted(beside: List<Face>, along: List<Face>, arrangement: Arrangement, whole: Body, other: Body): Nothing {
        val parent = { face: Face -> face.origins.first() }
        val loose = arrangement.looseEnds()
        val uncut = along.firstOrNull { face ->
            stillWanted()
            passesThrough(face, other)
        }?.let { whole.faceNamed(parent(it)) }
        // With no face found uncut, the cut between the two is said as it was found: where their face meets the faces that made it.
        val between = beside.first().edges.filter { it in beside.last().edges }.map(Edge::midpoint)
        val asked = uncut ?: whole.faceNamed(parent(beside.first()))
        val meeting = other.faces.filter { face ->
            if (uncut != null) {
                face.extent.overlaps(uncut.extent, tolerance.linear)
            } else {
                between.any { face.extent.contains(it, tolerance.linear) && abs(face.surface.signedDistance(it)) <= tolerance.linear }
            }
        }
        val met = asked?.let { face ->
            meeting.take(MEETINGS_SAID).map {
                stillWanted()
                it to outcomeOf { arrangement.meetingSaid(face, it) }
            }
        }.orEmpty()
        val found = Message.joined(
            met.map { (meets, said) ->
                val what = when (said) {
                    is Outcome.Done -> said.value.first
                    is Outcome.Failed -> said.failure.said
                }
                Message.of("; where ${asked?.name} meets ${meets.name}: ") + what
            },
            "",
        )
        val route = along.map(parent).distinct().takeIf { it.isNotEmpty() }?.joinToString(prefix = ", reached from one another by way of ")
        val proofs = beside.map { piece -> piece to proof(piece, other) }
        val proven = proofs.takeIf { along.isEmpty() }.orEmpty().mapNotNull { (piece, proof) -> proof?.let { sideSaid(piece, it, other) } }
        val why = listOfNotNull(
            uncut?.let { Message.of("${it.name} passes through the other solid and was not cut") + found },
            loose.firstOrNull()?.second?.let { Message.of("the cut across ${it.first()} ends inside it") },
        ).takeIf { it.isNotEmpty() }?.let { Message.joined(it, "; ") }
            ?: (Message.of("a cut beside it was not found") + found + Message.joined(proven, ""))
        fail(
            FailureKind.UNCLASSIFIABLE_REGION,
            Message.of("the faces either side of a cut through ${parent(beside.first())} lie on one side of the other solid") +
                "${route.orEmpty()}: " + why,
            at = met.flatMap { (_, said) -> (said as? Outcome.Done)?.value?.second.orEmpty() } + loose.map { it.first } +
                proofs.mapNotNull { (piece, proof) -> proof?.first ?: piece.interiorPoints().firstOrNull() },
            faces = (
                listOfNotNull(uncut?.name) + met.map { it.first.name } + loose.firstOrNull()?.second.orEmpty() + along.map(parent) +
                    beside.map(parent)
                ).distinct(),
        )
    }

    /** The point of [piece] that says which side of [other] it lies, with the side. */
    private fun proof(piece: Face, other: Body): Pair<Vec3, Side>? =
        piece.interiorPoints().take(SAMPLE_LIMIT).firstNotNullOfOrNull { at -> sideAt(piece, at, other)?.let { at to it } }

    /** How [piece] came by its side: the point of it that says so, and the faces of [other] a ray from that point passes through. */
    private fun sideSaid(piece: Face, proof: Pair<Vec3, Side>, other: Body): Message {
        val (point, side) = proof
        val through = other.crossedFrom(point, tolerance).joinToString { (face, times) -> "${face.name} $times" }.ifEmpty { "no face" }
        return Message.say(
            "; a piece of ${piece.origins.first()} is ${side.name.lowercase()} by a ray from {} through $through",
            Message.Size.Point(point.x, point.y, point.z),
        )
    }

    /** Classifies a split face by a point of its interior, against the other operand, or null where no point proves it. */
    private fun sideOf(face: Face, other: Body): Side? = sideOfAt(face, other, tolerance)

    private fun sideOfAt(face: Face, other: Body, tol: Tolerance): Side? =
        face.interiorPoints().take(SAMPLE_LIMIT).firstNotNullOfOrNull { sideAt(face, it, other, tol) }

    private fun unclassifiable(face: Face): Nothing = fail(
        FailureKind.UNCLASSIFIABLE_REGION,
        "no interior point of ${face.name} could be classified without touching the other solid's boundary",
        at = face.interiorPoints().take(1),
        faces = listOf(face.name),
    )

    /**
     * Where [point] of [face] lies relative to [other], or null where it proves nothing: on the other's boundary, or where
     * a face of the other only touches this one there, on a surface it does not share.
     */
    private fun sideAt(face: Face, point: Vec3, other: Body, tol: Tolerance = tolerance): Side? {
        val reach = if (tol === tolerance) maxOf(tol.linear, localFit) else tol.linear
        val sharing = other.faceTree.holding(point, reach).map(other.faces::get)
            .filter {
                val d = abs(it.surface.signedDistance(point))
                d <= tol.linear || (d <= reach && flatOnPlane(it.surface, face.surface, tol, reach))
            }
            .map { it to it.locate(point, tol) }
            .filter { it.second != Containment.OUTSIDE }
        val touching = sharing.any { (otherFace, _) ->
            !otherFace.surface.coincidesWith(face.surface, tol, point) && !flatOnPlane(otherFace.surface, face.surface, tol, reach) &&
                !flushWhereBothReach(face, otherFace, tol)
        }
        if (touching || sharing.any { it.second == Containment.BOUNDARY }) return null
        val shared = sharing.firstOrNull()?.first ?: return outsideOrInside(point, other, tol)
        val alignment = face.normalAt(point) dot shared.normalAt(point)
        return when {
            abs(alignment) < PARALLEL -> null
            alignment > 0.0 -> Side.SHARED_SAME
            else -> Side.SHARED_OPPOSITE
        }
    }

    /**
     * The pieces among [pieces], all of one operand, that come in pairs bounded by the same edges and lying within the
     * tolerance of each other all over: the two sides of a sliver of the operand thinner than the tolerance, which holds
     * no material at it, so that neither is a face of the result. Where a round's fill runs into a wall within the
     * tolerance of it, a hole's rim on the wall cuts its cylinder and its wall side alike into such a pair: both were
     * kept, and three faces met at the rim. The two sides of a sliver cover one another; two tiles of one surface bounded
     * by the same edges, as the halves of a whole torus between its two seam circles are, cover each other nowhere and are
     * no sliver.
     */
    private fun slivers(pieces: List<Face>): Set<Face> = pieces.filter { it.edges.isNotEmpty() }.groupBy { it.edges.toSet() }.values
        .filter { it.size == 2 && within(it[0], it[1]) && within(it[1], it[0]) && covers(it[0], it[1]) }.flatten().toSet()

    /** Whether a point inside [one] lies on [other], not outside it. */
    private fun covers(one: Face, other: Face): Boolean =
        one.interiorPoints().firstOrNull()?.let { other.locate(it, tolerance) != Containment.OUTSIDE } ?: true

    /** Whether each point sampled of [one], along its edges and inside it, lies within the tolerance of [other]'s surface. */
    private fun within(one: Face, other: Face): Boolean =
        (one.edges.flatMap { it.samples(STRADDLE_STEPS) } + one.interiorPoints().take(SAMPLE_LIMIT))
            .all { abs(other.surface.signedDistance(it)) <= tolerance.linear }

    /** The side of each of [pieces] that lies on one face of [other] all over ([lyingOn]). */
    private fun lyingOnTheirFaces(pieces: List<Face>, other: Body): Map<Face, Side> =
        pieces.mapNotNull { piece -> lyingOn(piece, other)?.let { piece to it } }.toMap()

    /**
     * The side of [piece], which no point of its own proves, where it lies on one face of [other] all over, within the
     * tolerance: each point along its edges and inside it lies on that face's surface and not outside the face. It is
     * shared with that face, the same way where their normals agree. A piece narrower than twice the tolerance has no
     * point clear of the other solid's boundary: where a hole passes a ball's touch with a plane, the crescent of the
     * plane between the two is parted at the hole two microns wide.
     */
    private fun lyingOn(piece: Face, other: Body): Side? {
        val interior = piece.interiorPoints().take(SAMPLE_LIMIT)
        val edgePts = piece.edges.flatMap { it.samples(STRADDLE_STEPS) }
        val probe = interior.firstOrNull() ?: edgePts.first()
        val edgeTol = Tolerance(maxOf(tolerance.linear, localFit), tolerance.angular)
        val shared = other.faceTree.holding(probe, tolerance.linear).map(other.faces::get).firstOrNull { face ->
            val analyticMismatch = piece.surface.isAnalytic() && face.surface.isAnalytic() &&
                !face.surface.coincidesWith(piece.surface, tolerance, probe) && !flushWhereBothReach(piece, face, tolerance)
            val interiorLimit = if (analyticMismatch) minOf(tolerance.linear, asked.linear) else tolerance.linear
            val edgeLimit = if (analyticMismatch) minOf(edgeTol.linear, asked.linear) else edgeTol.linear
            interior.all { p ->
                abs(face.surface.signedDistance(p)) <= interiorLimit && face.locate(p, tolerance) != Containment.OUTSIDE
            } &&
                edgePts.all { p ->
                    abs(face.surface.signedDistance(p)) <= edgeLimit && face.locate(p, edgeTol) != Containment.OUTSIDE
                }
        } ?: return null
        val alignment = piece.normalAt(probe) dot shared.normalAt(probe)
        return when {
            alignment > 0.0 -> Side.SHARED_SAME
            alignment < 0.0 -> Side.SHARED_OPPOSITE
            else -> null
        }
    }

    private fun Surface.isAnalytic(): Boolean = this is Plane || this is Cylinder || this is Cone || this is Sphere || this is Torus

    private fun outsideOrInside(point: Vec3, other: Body, tol: Tolerance = tolerance): Side? = when (other.locate(point, tol)) {
        Containment.INSIDE -> Side.INSIDE
        Containment.OUTSIDE -> Side.OUTSIDE
        Containment.BOUNDARY -> null
    }

    /** Edges of a plane matched to a nearly flat B-spline face within the file's own fit ([flatOnPlane]). */
    private fun flatOnPlaneCarried(body: Body, arrangement: Arrangement): Map<Edge, Double> {
        if (localFit <= tolerance.linear || arrangement.flatPlaneNames.isEmpty()) return emptyMap()
        val carried = LinkedHashMap<Edge, Double>()
        body.facesAnsweringAny(arrangement.flatPlaneNames).forEach { face ->
            val plane = face.surface as? Plane ?: return@forEach
            face.edges.forEach { edge ->
                val gap = edge.samples(STRADDLE_STEPS).maxOf { abs(plane.signedDistance(it)) }
                if (gap > tolerance.linear && gap <= localFit) carried[edge] = localFit
            }
        }
        return carried
    }

    /** [faces] may be some of a solid's: an edge of [rim] lies between one of them and a face not given. */
    private fun requireManifold(faces: List<Face>, rim: Set<Edge> = emptySet()) {
        val crowded = usesOf(faces).filter { (edge, uses) -> uses.size != 2 && edge !in rim }
        if (crowded.isEmpty()) return
        fail(
            FailureKind.NON_MANIFOLD_RESULT,
            Message.of("the result would meet itself along ${crowded.size} edge(s), where more than two faces share an edge"),
            at = crowded.keys.map { it.midpoint },
            faces = crowded.values.flatten().map { it.first.name }.distinct(),
            fix = Message.say("move the operands so they overlap by more than {} or stay apart", Message.Size.Length(tolerance.linear)),
        )
    }

    companion object {
        const val SAMPLE_LIMIT = 16

        /** Into how many steps each edge of a face is cut to see whether the other solid passes through the face. */
        const val STRADDLE_STEPS = 8

        /** Of how many of the other solid's faces a failure says what was found where an uncut face meets them. */
        const val MEETINGS_SAID = 2

        /** How many times the furthest stray of either solid, or the tolerance, a face's box keeps from the tool's to be far. */
        const val FAR_MARGIN = 100.0
    }
}

/** How far off a solid a face of the other may lie and still be reached by what arranging the two finds ([FAR_MARGIN]). */
private fun farReach(tolerance: Tolerance, target: Body, tool: Body): Double =
    BooleanOperation.FAR_MARGIN * maxOf(tolerance.linear, target.fit, tool.fit)

/** What an intersection says where a fault of the kernel's own stopped it. */
private const val INTERSECTION_STOPPED = "the intersection stopped"

// A cut left along just one solid after splitting is a seam, with no change of side across it.
private class ConeCrossings(
    arrangement: Arrangement,
    target: List<Face>,
    tool: List<Face>,
    fitted: Boolean,
    private val tolerance: Tolerance,
) {
    private val cones = if (fitted) arrangement.conics() else emptyMap()

    private fun used(pieces: List<Face>) = pieces.asSequence().filter { it.surface is Cone }
        .flatMap { it.edges }.filter { it in cones }.toSet()

    val seams = if (cones.isEmpty()) emptySet() else cones.keys - used(target).intersect(used(tool))
    val through = if (seams.isEmpty()) arrangement.throughEdges else arrangement.throughEdges - seams

    // The inward tangent on a piece points into the other solid where it opposes that solid's outward normal.
    fun side(piece: Face): Side? {
        if (piece.surface !is Cone || cones.isEmpty()) return null
        val signs = piece.loops.flatMap { it.coedges }.mapNotNull { use ->
            val edge = use.edge
            if (edge in seams) return@mapNotNull null
            val faces = cones[edge] ?: return@mapNotNull null
            val other = faces.singleOrNull { it.surface !== piece.surface } ?: return@mapNotNull null
            val direction = edge.curve.derivative((edge.start + edge.end) / 2).normalized() * (if (use.forward) 1.0 else -1.0)
            val way = (piece.normalAtMiddleOf(edge) cross direction) dot other.normalAtMiddleOf(edge)
            when {
                way < -tolerance.angular -> Side.INSIDE
                way > tolerance.angular -> Side.OUTSIDE
                else -> null
            }
        }.distinct()
        return signs.singleOrNull()
    }
}

// A rim inherited from one cone can miss the corner where a different cone now meets it.
internal fun Body.joinCones(tolerance: Tolerance): Body {
    if (isEmpty || fit <= LOOSEST_FIT) return this
    val rims = looseness.filter { (edge, stray) ->
        stray > LOOSEST_FIT && edge.curve is Circle && facesOn(edge).let { pair -> pair.size == 2 && pair.all { it.surface is Cone } }
    }.keys
    if (rims.isEmpty()) return this
    return Resurfacing(this, FixedCones, tolerance, rejoinedBefore = Rejoined(rims, emptySet())).result()
}

private object FixedCones : SurfaceMove {
    override fun surfaceOf(face: Face) = face.surface
    override fun distanceOf(face: Face) = 0.0
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? = null
}

/** Work done checking whether abutting solids meet loosely: counted, never timed. */
internal object AbuttingWork {
    @Volatile
    var pairs = 0L
        internal set

    @Volatile
    var edgeChecks = 0L
        internal set
}

/** Work done repairing non-manifold edges and pinched vertices: counted, never timed. */
internal object ManifoldWork {
    @Volatile
    var pinchedCorners = 0L
        internal set

    @Volatile
    var sharedFacesRebuilt = 0L
        internal set
}
