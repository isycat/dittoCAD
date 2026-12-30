package dittocad.kernel.check

import dittocad.kernel.Tasks
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.exact.Predicates
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.closings
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Answers
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FirstExit
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.RunFaces
import dittocad.kernel.topology.Shelled
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.box
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.hasRingAlone
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.keptOrCarried
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.outwardSample
import dittocad.kernel.topology.parameterArea
import dittocad.kernel.topology.parameterPolyline
import dittocad.kernel.topology.reachable
import dittocad.kernel.topology.reaching
import dittocad.kernel.topology.tracksFacesSince
import dittocad.kernel.topology.windings
import dittocad.numbers.Message
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt
import kotlin.math.ulp

/** A defect the structural check found, with where it is. */
data class Finding(val said: Message, val at: Vec3? = null, val faces: List<FaceName> = emptyList()) {
    constructor(message: String, at: Vec3? = null, faces: List<FaceName> = emptyList()) : this(Message.of(message), at, faces)

    /** What is wrong, its sizes in millimetres. */
    val message: String get() = said.toString()
}

/**
 * What the check has done since the kernel was loaded: what a test counts that work by, whatever else the machine
 * does. Read between two points of one thread's work.
 */
object CheckWork {
    /** Boundary uses read to check closure, including a moved circular wall's old and new rims. */
    var boundaryReads: Long = 0L
        internal set

    /** Faces returned by the swept wall's query of the original face tree. */
    var rimFaces: Long = 0L
        internal set

    /** How many whole solids the check has gone over. */
    var solids: Long = 0L
        internal set

    /** How many loops have been held against the others of their face, to see that they lie apart. */
    var loops: Long = 0L
        internal set

    /** How many edges have been held against the others of their face, to find the pairs that might cross. */
    var edges: Long = 0L
        internal set

    /** How many faces have had the area their loops bound worked out in full, to see that they bound some. */
    var areas: Long = 0L
        internal set

    /** How many faces have had their own check made: their edges against their surface, their boundary and its area. */
    var faces: Long = 0L
        internal set

    /** How many shells have been asked which way they face, a ray cast through the solid from one of their faces. */
    var shells: Long = 0L
        internal set

    /** Faces returned by the face tree between a wall's old and new positions. */
    var sweptFaces: Long = 0L
        internal set

    /** How many edges have been sought through a face whose box theirs meets. */
    var pierced: Long = 0L
        internal set

    /**
     * How many pairs of an edge and a face whose boxes meet have been weighed for one passing through the other, before
     * either is asked whether it is new ([Piercings]).
     */
    var piercingPairs: Long = 0L
        internal set

    /** How many points along edges have been asked which side of a face's surface they lie on, seeking one passing through it. */
    var sides: Long = 0L
        internal set

    /** How many edges have had their two faces asked whether they turn back on each other there, a lid of no thickness ([Lids]). */
    var folds: Long = 0L
        internal set

    /**
     * How many vertices, edges, edge ends and faces have been looked up to weigh what a check found against what the
     * operands had ([newFindings]): each finding's own, never all of them.
     */
    var excused: Long = 0L
        internal set
}

/** Structural and geometric checks every solid must pass. An empty list means the body is a valid closed solid. */
object BodyCheck {
    // Only a whole, clean check can be carried across an unchanged topology with a proven clear sweep.
    internal fun checkedRims(before: Body, moved: Body, tolerance: Tolerance): Boolean {
        val descent = moved.descent?.takeIf { it.from === before.answers } ?: return false
        val rims = descent.rims ?: return false
        if (before.fit > minOf(tolerance.linear, Tolerance.DEFAULT.linear)) return false
        if (!RimSweep(before, moved, tolerance).clear(rims)) return false
        val prior = findings(before, Tasks.ONE_BY_ONE, crossings = true) { tolerance }
        if (prior.isNotEmpty() || !before.answers.paired) return false
        if (moved.checked(tolerance, crossings = true) { prior }.isNotEmpty()) return false
        moved.answers.paired = true
        return true
    }

    private const val VERTEX_OFF_ITS_CURVE = "vertex is off its curve"
    private const val EDGE_OFF_A_FACE = "an edge lies "

    /** How near, in tolerances, a result's finding lies to an operand's of the same kind to be that one carried over. */
    private const val INHERITED_REACH = 10.0

    /** What is wrong with [body]. What is checked of each face alone is [tasks]' work: a face's check shares nothing with another's. */
    fun findings(body: Body, tolerance: Tolerance = Tolerance.DEFAULT, tasks: Tasks = Tasks.ONE_BY_ONE): List<Finding> =
        findings(body, tasks) { tolerance }

    /**
     * What is wrong with [body] at the resolution [worked] gives for it once each face's edges are gauged, as one that
     * takes the solid's own [Body.fit] for a file's accuracy: the faces are handed to [tasks] once for both.
     */
    fun findings(body: Body, tasks: Tasks, worked: (Body) -> Tolerance): List<Finding> =
        findings(body, tasks, crossings = true, worked = worked, gaugedFirst = true)

    /**
     * What is wrong with [result], made from [operands], that they did not already have, at [tolerance]: what a bench or
     * a caller that made the result asks, as the operation itself did ([newFindings]), and whether it measures as a
     * closed solid ([movedVolume]).
     */
    fun findingsSince(result: Body, operands: List<Body>, tolerance: Tolerance): List<Finding> =
        newFindings(result, operands, tolerance) + listOfNotNull(movedVolume(result, operands, tolerance))

    /**
     * Whether [findingsSince] finds nothing: what is sound is measured, and nothing else is. A try with a fault already
     * found, as most of those a blend turns down have, had its new faces measured only to be turned down as well.
     */
    fun wholeSince(result: Body, operands: List<Body>, tolerance: Tolerance): Boolean =
        newFindings(result, operands, tolerance).isEmpty() && movedVolume(result, operands, tolerance) == null

    /**
     * What [result] finds measured as it stands and moved, where its volume changes with it and that of no operand did: a
     * closed solid's volume is the same wherever it stands. Moved by [d], the volume changes by `d · Σ ∫ n dA / 3`, the
     * faces' outward areas summed, which a closed solid's cancel to nothing: one that is left changes it where a face
     * leaves a gap, in its shape or as it is measured. Each edge may leave a gap as wide as the solid's fit or the model's
     * resolution, and the measure is good to [MEASURED] of what it sums. Measuring is what the bench and the checks of
     * an edit that ask this then do: the check of each step of an operation does not ask it.
     */
    private fun movedVolume(result: Body, operands: List<Body>, tolerance: Tolerance): Finding? {
        val (change, shift) = unclosed(result, tolerance, operands.singleOrNull(), operands.firstOrNull()) ?: return null
        if (operands.any { unclosed(it, tolerance) != null }) return null
        return Finding(
            Message.say("the solid's volume changes by {} when it is moved {}", Message.Size.Volume(change), Message.Size.Length(shift)),
            result.bounds.let { (it.min + it.max) * HALF },
        )
    }

    // The change in volume under any unit translation is bounded by the change in oriented area divided by three.
    private fun balanced(added: List<Face>, gone: List<Face>): Boolean {
        fun facing(faces: List<Face>) = faces.fold(Vec3.ZERO) { sum, face -> sum + face.measure.facing }
        val change = facing(added) - facing(gone)
        return change.length / SPACE_DIMENSIONS <= MEASURED * abs(added.sumOf { it.measure.area })
    }

    /**
     * How much [body]'s volume changes moved by its box's diagonal, and how far that is, where more than its gaps allow:
     * the faces' outward areas summed, as their volumes sum them, times the move over 3. Each shell's volume is summed
     * about its own middle ([MassProperties.of]), so measuring it moved would find nothing.
     */
    private fun unclosed(body: Body, tolerance: Tolerance, before: Body? = null, carryFrom: Body? = before): Pair<Double, Double>? {
        if (body.isEmpty) return null
        val diff = carryFrom?.let { faceDiff(body, it) }
        val sameBefore = before != null && before === carryFrom
        if (sameBefore && diff != null && balanced(diff.first, diff.second)) return null
        val d = body.bounds.let { it.max - it.min }
        val shift = d.length
        if (shift == 0.0) return null
        val sums = closureSums(body, carryFrom, diff, EDGE_PIECES)
        val change = -(d dot sums.facing) / SPACE_DIMENSIONS
        val gap = shift * maxOf(body.fit, tolerance.linear) * sums.edges.first / SPACE_DIMENSIONS
        val allowedMin = gap + MEASURED * shift * sums.area
        val allowedMax = allowedMin + MEASURED * (sums.absVolume + maxCornerDistance(body.bounds) * sums.absFacing / SPACE_DIMENSIONS)
        val drift = closureDrift(body.faces.size, shift, gap, sums, MEASURED)
        return when {
            abs(change) + drift <= allowedMin -> null
            abs(change) - drift > allowedMax -> change to shift
            else -> unclosedFull(body, tolerance, d, MEASURED, EDGE_PIECES)
        }
    }

    /**
     * What is wrong with [result], an operation's, that its [operands] did not already have: a file's edge whose vertex
     * lies a fraction of a micron off its curve, or that strays from its face as the writer left it, is the operand's,
     * and a cut elsewhere in the solid carries it over as it is. A finding is the operand's where one of them finds the
     * same at the same place, no larger. The operands are checked only where the result has findings, so a result that
     * is clean costs nothing more. [onItsWay] checks a step on the way of a move ([findingsOnItsWay]). [since] tells how
     * the result was made from one of the operands where the result itself is not told ([carriedWith]).
     */
    internal fun newFindings(
        result: Body,
        operands: List<Body>,
        tolerance: Tolerance,
        onItsWay: Boolean = false,
        loosened: Map<Vertex, Double> = emptyMap(),
        carried: Map<Edge, Double> = emptyMap(),
        since: Body.Descent? = null,
    ): List<Finding> {
        val found = findings(result, Tasks.ONE_BY_ONE, crossings = !onItsWay, before = operands, since = since) { tolerance }
        return unexcused(found, result, operands, tolerance, onItsWay, loosened, carried)
    }

    /**
     * Whether [result] has nothing wrong that its [operands] did not ([newFindings] finds nothing). What each face made
     * anew is on its own is asked first ([faceFindings]): one wrong there, as a face a delete closed the wrong way round
     * that bounds no area, settles it without the crossings of edges, the facing of shells and the rest of a whole
     * check. A failing try at closing a gap had cost a whole check of what it made. Where nothing is found so, the
     * whole check is made, as [newFindings] makes it.
     */
    internal fun soundSince(result: Body, operands: List<Body>, tolerance: Tolerance): Boolean =
        unexcused(faceFindings(result, operands, tolerance), result, operands, tolerance).isEmpty() &&
            newFindings(result, operands, tolerance).isEmpty()

    /** What the faces of [result] not kept from [operands] are found on their own ([checked] finds them so too). */
    private fun faceFindings(result: Body, operands: List<Body>, tolerance: Tolerance): List<Finding> = if (result.isEmpty) {
        emptyList()
    } else {
        handedOut(result, Tasks.ONE_BY_ONE, Kept.of(result, operands)).flatMap { alone ->
            offEdges(alone.face, alone.strays, tolerance) + listOfNotNull(alone.crossing, noArea(alone.face, alone.area, tolerance))
        }
    }

    /** Those of [found] in [result] that its [operands] did not already have ([newFindings]). */
    private fun unexcused(
        found: List<Finding>,
        result: Body,
        operands: List<Body>,
        tolerance: Tolerance,
        onItsWay: Boolean = false,
        loosened: Map<Vertex, Double> = emptyMap(),
        carried: Map<Edge, Double> = emptyMap(),
    ): List<Finding> {
        if (found.isEmpty()) return found
        val check = { body: Body -> findings(body, Tasks.ONE_BY_ONE, crossings = !onItsWay) { tolerance } }
        val near = tolerance.linear * INHERITED_REACH
        // What the operands' edges and faces alone find is a part of what a whole check of them finds: what it excuses,
        // the whole check excuses too, and the whole check is made only for a finding left unexcused by everything else.
        val places = found.mapNotNullTo(LinkedHashSet()) { it.at }
        if (places.isEmpty()) return found
        val alone = Inherited(operands.flatMap { ownFindings(it, tolerance, places, near) }, near)
        val whole = lazy { Inherited(operands.flatMap(check), near) }
        val index by lazy(LazyThreadSafetyMode.NONE) { Excusing(result, operands, carried, tolerance) }
        val held by lazy(LazyThreadSafetyMode.NONE) { heldAt(loosened, index, tolerance) }
        return found.filterNot { finding ->
            val at = finding.at ?: return@filterNot false
            val inherited = { before: Inherited ->
                before.near(finding, at).any { old ->
                    val sizes = finding.said.lengths().zip(old.said.lengths())
                    old.at!!.distanceTo(at) <= near && sizes.all { (now, was) -> now <= was + near }
                }
            }
            inherited(alone) || looselyKnown(finding, at, index, tolerance) ||
                heldLoosely(finding, at, index, loosened.keys, held) || alongAnOperand(finding, at, result, index, tolerance) ||
                looseAsBefore(finding, at, index, tolerance) || inherited(whole.value)
        }
    }

    // Only the whole check can rule out inheritance. The preliminary check can prove it from nearby faces alone.
    private fun ownFindings(body: Body, tolerance: Tolerance, places: Set<Vec3>, near: Double): List<Finding> {
        val faces = if (body.faceLevelsHeld.isInitialized()) {
            places.flatMapTo(LinkedHashSet()) { body.facesMeeting(Aabb(it, it), near) }.toList()
        } else {
            body.faces
        }
        val alone = faces.map { it.alone }
        val ends = if (faces === body.faces) edgeUses(body, tolerance) else nearbyUses(body, faces, tolerance)
        return closedLoops(faces) + ends + alone.flatMap { offEdges(it.face, it.strays, tolerance) } +
            alone.mapNotNull { it.crossing } + alone.mapNotNull { noArea(it.face, it.area, tolerance) }
    }

    private fun nearbyUses(body: Body, faces: List<Face>, tolerance: Tolerance): List<Finding> {
        val edges = faces.flatMapTo(LinkedHashSet()) { it.edges }
        val uses = if (body.usesOfHeld.isInitialized()) body.usesOf else usesNear(body, edges)
        return buildList { edges.forEach { edge -> edgeUse(edge, uses.getValue(edge), tolerance, emptyList()) } }
    }

    /**
     * Whether [finding], an edge off a face at [at], the edge's middle, is a piece of an operand's edge off a face of it
     * on the same surface: the operand's curve lies as far off its surface there, only not gauged at that point, as a
     * file's B-spline edge between the points its face's rim was found through.
     */
    private fun alongAnOperand(finding: Finding, at: Vec3, result: Body, index: Excusing, tolerance: Tolerance): Boolean {
        if (!finding.said.texts.first().startsWith(EDGE_OFF_A_FACE)) return false
        val surface = finding.faces.singleOrNull()?.let { name -> result.faceCalled(name) }?.surface ?: return false
        return index.operandFacesOn(surface).any { face -> face.edges.any { it.distanceTo(at) <= tolerance.linear } }
    }

    /**
     * Whether [finding] at [at] is no more than edges an operation carried whole bring with them, each lying no further
     * off than the edge it was ([carried]): a file's loose edge moved with its faces stays as loose. An edge off a face
     * is found at the edge's middle; a vertex off its curve where the corner, placed anew on the moved surfaces, misses
     * the carried curves by no more than they missed those surfaces before.
     */
    private fun looseAsBefore(finding: Finding, at: Vec3, index: Excusing, tolerance: Tolerance): Boolean {
        val text = finding.said.texts.first()
        val within = { gap: Double, by: Double? -> gap <= tolerance.linear || (by != null && gap <= by * FIT_MARGIN + tolerance.linear) }
        return when {
            text.startsWith(EDGE_OFF_A_FACE) -> finding.said.lengths().firstOrNull()?.let { gap ->
                index.carriedAt(at).any { (_, by) -> within(gap, by) }
            } == true
            text.endsWith(VERTEX_OFF_ITS_CURVE) -> index.vertexAt(at)?.let { vertex ->
                index.result.edgesEnding(vertex).all { edge ->
                    val ends = listOf(edge.start to edge.startVertex, edge.end to edge.endVertex).filter { it.second === vertex }
                    within(ends.maxOf { (t, end) -> end.position.distanceTo(edge.curve.point(t)) }, index.carried[edge])
                }
            } == true
            else -> false
        }
    }

    /**
     * Whether [finding], a vertex off its edge at [at], is one a cut's curve stopped at as far off as the edge misses it
     * ([stopped]): a file's loose vertex, held as loosely as the file wrote it. Each end of each edge there lies within
     * what its own vertex is [held] to.
     */
    private fun heldLoosely(finding: Finding, at: Vec3, index: Excusing, stopped: Set<Vertex>, held: (Vertex, Vec3) -> Boolean): Boolean {
        if (!finding.said.texts.first().endsWith(VERTEX_OFF_ITS_CURVE)) return false
        val vertex = index.vertexAt(at) ?: return false
        if (vertex !in stopped) return false
        return index.result.edgesEnding(vertex).all { edge ->
            held(edge.startVertex, edge.curve.point(edge.start)) && held(edge.endVertex, edge.curve.point(edge.end))
        }
    }

    /**
     * Whether a vertex lies as near the end of an edge's curve at [point] as it is held: as loosely as a cut's curve was
     * stopped at it ([loosened]), or as an operand's edge ends there, a file's corner as far off its curve as the file
     * wrote it (a thread's edge's piece from the crossing a cut stopped at runs to the file's corner, a tenth of a micron
     * off its curve there).
     */
    private fun heldAt(loosened: Map<Vertex, Double>, index: Excusing, tolerance: Tolerance): (Vertex, Vec3) -> Boolean {
        val written = { end: Vertex ->
            index.operandEndsNear(end.position).filter { (own, _) -> own.position.distanceTo(end.position) <= tolerance.linear }
                .maxOfOrNull { (own, point) -> own.position.distanceTo(point) } ?: 0.0
        }
        return { end, point -> end.position.distanceTo(point) <= (loosened[end] ?: written(end)) + tolerance.linear }
    }

    private fun Edge.gapAt(at: Vec3): Double = maxOf(
        if (startVertex.position == at) curve.point(start).distanceTo(at) else 0.0,
        if (endVertex.position == at) curve.point(end).distanceTo(at) else 0.0,
    )

    /**
     * Whether [finding], a vertex off its edge or an edge off its face at [at], is no more than an operand's loose edge
     * makes it: where a file's edge that lies off its faces is crossed, the crossing is that far off them, and the curve
     * the cut follows passes the crossing as far off ([Body.looseness]).
     */
    private fun looselyKnown(finding: Finding, at: Vec3, index: Excusing, tolerance: Tolerance): Boolean {
        val text = finding.said.texts.first()
        val gap = when {
            text.endsWith(VERTEX_OFF_ITS_CURVE) -> index.edgesEndingAt(at).maxOfOrNull { it.gapAt(at) }
            text.startsWith(EDGE_OFF_A_FACE) -> finding.said.lengths().firstOrNull()
            else -> null
        } ?: return false
        val onLoose = { point: Vec3 ->
            index.looseNear(point).any { (edge, by) ->
                val within = { off: Double -> maxOf(gap, edge.distanceTo(point)) <= off * FIT_MARGIN + tolerance.linear }
                // How loose an edge lies is gauged at some points along it: at this very one it may lie further off.
                within(by) || within(index.offAt(edge, point))
            }
        }
        // Across the seam of two fillets, an edge ends on the one their sides meet along, and lies as far off as those do.
        val endsOnLoose = text.startsWith(EDGE_OFF_A_FACE) &&
            index.edgesAlong(at).any { onLoose(it.startVertex.position) || onLoose(it.endVertex.position) }
        return endsOnLoose || onLoose(at) || (
            text.endsWith(VERTEX_OFF_ITS_CURVE) && index.edgesEndingAt(at).any { edge ->
                // A corner on an operand's loose edge's own curve, run on to where another face now crosses it, misses the
                // curves met anew there by as much as that edge's faces missed each other: the file's gap, carried along it.
                index.looseOn(edge.curve)?.let { by -> gap <= by * FIT_MARGIN + tolerance.linear } == true
            }
            )
    }

    private fun Message.lengths(): List<Double> = sizes.mapNotNull { (it as? Message.Size.Length)?.millimetres }

    /**
     * What weighing a check's findings asks of [result], its [operands] and the edges an operation [carried] whole, found
     * once a check and looked up for each finding, never walked: a file's loose solid has findings in proportion to its
     * edges, and walking every vertex, edge and operand edge end for each made the check grow with their product.
     */
    private class Excusing(val result: Body, operands: List<Body>, val carried: Map<Edge, Double>, tolerance: Tolerance) {
        private val vertices = CheckedCorners(result)

        private val carriedByMiddle: Map<Vec3, List<Pair<Edge, Double>>> by lazy {
            carried.entries.groupBy({ it.key.midpoint }, { it.key to it.value })
        }
        private val loose: List<Map.Entry<Edge, Double>> by lazy { operands.flatMap { it.checkedLooseness().entries } }
        private val looseCurves: Map<Curve, Double> by lazy {
            loose.groupBy({ it.key.curve }, { it.value }).mapValues { (_, by) -> by.max() }
        }

        /** How loose the operands' loosest edge on [curve] lies, the very curve; null where none of theirs is on it. */
        fun looseOn(curve: Curve): Double? = looseCurves[curve].also { CheckWork.excused++ }

        private val facesOf = operands.map { it.facesOf }

        /** How far the operands' [edge] lies off its faces at its point nearest [point]. */
        fun offAt(edge: Edge, point: Vec3): Double {
            val on = edge.curve.point(edge.parameterOf(point))
            val beside = facesOf.firstNotNullOfOrNull { it[edge] }.orEmpty().counted()
            return beside.maxOfOrNull { abs(it.surface.signedDistance(on)) } ?: 0.0
        }

        // Each loose edge's box grown by as far off it a finding may be and still be the edge's.
        private val looseTree: BoxTree by lazy {
            BoxTree(loose.map { (edge, by) -> edge.box.grown(by * FIT_MARGIN + tolerance.linear) })
        }
        private val ends: List<Pair<Vertex, Vec3>> by lazy {
            operands.flatMap { it.edges }.flatMap {
                listOf(it.startVertex to it.curve.point(it.start), it.endVertex to it.curve.point(it.end))
            }
        }
        private val endsTree: BoxTree by lazy { BoxTree(ends.map { (own, _) -> Aabb(own.position, own.position) }) }
        private val reach = tolerance.linear
        private val faces: Map<Surface, List<Face>> by lazy { operands.flatMap { it.faces }.groupBy { it.surface } }

        /** The first vertex of the result at [at]. */
        fun vertexAt(at: Vec3): Vertex? = vertices.at(at).firstOrNull().also { CheckWork.excused++ }

        /** The result's edges with an end at a vertex at [at]. */
        fun edgesEndingAt(at: Vec3): List<Edge> = vertices.at(at).flatMap(result::edgesEnding).distinct().counted()

        /** The result's edges whose middle is [at]. */
        fun edgesAlong(at: Vec3): List<Edge> = vertices.along(at).counted()

        /** The edges carried whose middle is [at], with how far off each was. */
        fun carriedAt(at: Vec3): List<Pair<Edge, Double>> = carriedByMiddle[at].orEmpty().counted()

        /** The operands' loose edges, with how loose, whose grown boxes hold [at]: those a finding there may be of. */
        fun looseNear(at: Vec3): List<Map.Entry<Edge, Double>> = looseTree.holding(at, 0.0).map(loose::get).counted()

        /** The operands' edge ends whose vertices lie within the tolerance of [at], each with its curve's own end. */
        fun operandEndsNear(at: Vec3): List<Pair<Vertex, Vec3>> = endsTree.holding(at, reach).map(ends::get).counted()

        // Each looked up counted as weighed ([CheckWork.excused]).
        private fun <T> List<T>.counted(): List<T> = also { CheckWork.excused += it.size.toLong() + 1 }

        /** The operands' faces on [surface]. */
        fun operandFacesOn(surface: Surface): List<Face> = faces[surface].orEmpty().counted()
    }

    /**
     * What is wrong with [body] as a step on the way of a move made in steps, which is not the move's result and is
     * never given back: a face carried across a plate passes its edges through others' on the way, as a hole moved
     * onto another's axis crosses that hole's rim, so edges that cross are not asked of it. They are asked of the
     * move's last step, as of every body that is a result.
     */
    internal fun findingsOnItsWay(body: Body, tolerance: Tolerance): List<Finding> =
        findings(body, Tasks.ONE_BY_ONE, crossings = false) { tolerance }

    /** [before], the solids [body] was made from, tell which pairs of edges of a face made anew are known not to cross. */
    private fun findings(
        body: Body,
        tasks: Tasks,
        crossings: Boolean,
        before: List<Body> = emptyList(),
        gaugedFirst: Boolean = false,
        since: Body.Descent? = null,
        worked: (Body) -> Tolerance,
    ): List<Finding> {
        if (body.isEmpty) return emptyList()
        val kept = Kept.of(body, before, since)
        // A resolution worked out of the fit gauges every face's edges: handed out with the rest of each face's own check.
        val alone = lazy { handedOut(body, tasks, kept) }
        if (gaugedFirst) alone.value
        val tolerance = worked(body)
        // What is found where the solid was changed alone is not all a check of it finds: it is not kept as that.
        if (kept.faces.isNotEmpty()) return checked(body, alone.value, crossings, tolerance, tasks, kept)
        return body.checked(tolerance, crossings) { checked(body, alone.value, crossings, tolerance, tasks, kept) }
    }

    /** What each face of [body] alone is, but those it [kept], handed to [tasks] face by face. */
    private fun handedOut(body: Body, tasks: Tasks, kept: Kept): List<Alone> = tasks.all(kept.changed(body).map { face -> { face.alone } })

    /** The [faces] of a solid but [fresh]: told whether it holds one of them by [fresh] alone, walked only if asked to. */
    private class AllBut(private val faces: List<Face>, private val fresh: Set<Face>) : AbstractSet<Face>() {
        override val size: Int get() = faces.size - fresh.size

        override fun contains(element: Face): Boolean = element !in fresh

        override fun iterator(): Iterator<Face> = faces.asSequence().filter { it !in fresh }.iterator()
    }

    /**
     * What a solid made from others, [before], kept of them as it was: the very [faces] of one of them, whose own check finds of the
     * new solid what it found of that one, so nothing new; and whether each of its shells [faces the same way] as the
     * one it came from, holding such a face. Edges used once each way tie a shell's faces to turn as one: a shell
     * holding a face as it was, turned as it was, faces out where the shell that face came from did. A shell the
     * change sweeps past may no longer be held and is asked again.
     */

    private class Kept(
        val before: List<Body>,
        val faces: Set<Face>,
        val facesTheSameWay: Boolean,
        /** The faces not kept, in the solid's order, where any were kept. */
        val fresh: List<Face>? = null,
        /** The faces of the one solid it was made from that it does not have, where it was made by changing a few ([Body.Descent]). */
        val gone: Set<Face>? = null,
        /** Its shells carried, where they tell which shells alone may face otherwise than those they came from ([Shelled.asked]). */
        val shelled: Shelled? = null,
    ) {
        /** The faces of [body] not kept as they were: each of them where none was. */
        fun changed(body: Body): List<Face> = fresh ?: body.faces

        /**
         * The faces of [body] whose edges may cross where those of the face it came from did not: each but those kept
         * with every face beside them kept too. Whether two edges of a face cross turns on the face and on the faces
         * along its edges ([EdgeCrossings]); kept with them, it is as it was.
         */
        fun changedBeside(body: Body): List<Face> = if (faces.isEmpty()) {
            body.faces
        } else if (fresh != null && faces is AllBut) {
            // A kept face with a changed face beside it shares an edge with a fresh one: the faces gone left none behind.
            val across = body.facesOf
            fresh.flatMap { face -> face.edges.flatMap { across[it].orEmpty() } }.distinct().filter { it in fresh || it in faces }
                .let { it.toSet().sortedWith(body.inBodyOrder) }
        } else {
            val across = body.facesOf
            body.faces.filterNot { face -> face in faces && face.edges.all { edge -> across.getValue(edge).all { it in faces } } }
        }

        companion object {
            fun of(result: Body, operands: List<Body>, since: Body.Descent? = null): Kept {
                if (operands.isEmpty()) return Kept(operands, emptySet(), facesTheSameWay = false)
                return carried(result, operands, since ?: result.descent)
                    ?: operands.singleOrNull()?.let { indexed(result, it) }
                    ?: sinceRuns(result, operands)
                    ?: found(result, operands)
            }

            private fun Body.indexed(): Boolean =
                ranksHeld.isInitialized() && ranksHeld.value.ranks.size == faces.size && shelledHeld.isInitialized()

            private fun indexed(result: Body, operand: Body): Kept? {
                if (result.faces !is RunFaces || !result.indexed() || !operand.indexed()) return null
                val fresh = result.facesSince(operand).filterNot { face ->
                    val edge = face.loops.firstOrNull()?.coedges?.firstOrNull()?.edge
                    edge != null && operand.facesOn(edge).any { old ->
                        old.surface === face.surface && old.forward == face.forward && old.loops == face.loops
                    }
                }
                if (fresh.size == result.faces.size) return Kept(listOf(operand), emptySet(), facesTheSameWay = false)
                if (fresh.any { it.edges.isEmpty() }) return null
                val faces = AllBut(result.faces, fresh.toSet())
                val shells = result.shelledHeld.value
                val same = operand.shelledHeld.value.count == shells.count && shells.keepFaces(result, fresh, faces)
                val gone = operand.facesSince(result).toCollection(LinkedHashSet())
                return Kept(listOf(operand), faces, same, fresh, gone)
            }

            // In a connected shell holding both old and fresh faces, some edge joins one of each.
            private fun Shelled.keepFaces(result: Body, fresh: List<Face>, kept: Set<Face>): Boolean {
                if (count == 1) return true
                val touched = fresh.mapTo(LinkedHashSet(), ::shellOf)
                val witnessed = fresh.filter { face -> face.edges.any { edge -> result.facesOn(edge).any(kept::contains) } }
                return witnessed.mapTo(LinkedHashSet(), ::shellOf) == touched
            }

            // What [result] kept, found by looking for each of its faces among those of [operands].
            private fun found(result: Body, operands: List<Body>): Kept {
                val nothing = Kept(operands, emptySet(), facesTheSameWay = false)
                // A face made again on the same surface, the same way round, with the same loops, is the face as it was.
                // Faces and edges are each equal to themselves alone: a face is looked for among those of its first edge.
                val whole = LinkedHashMap<Face, Body>()
                val from = LinkedHashMap<Edge, MutableList<Pair<Face, Body>>>()
                operands.forEach { operand ->
                    operand.faces.forEach { face ->
                        val first = face.loops.firstOrNull()?.coedges?.firstOrNull()?.edge
                        if (first == null) whole[face] = operand else from.getOrPut(first) { ArrayList(2) } += face to operand
                    }
                }
                val source = { face: Face ->
                    val first = face.loops.firstOrNull()?.coedges?.firstOrNull()?.edge
                    if (first == null) {
                        whole[face]
                    } else {
                        from[first]?.firstOrNull { (old, _) ->
                            old === face || (old.surface === face.surface && old.forward == face.forward && old.loops == face.loops)
                        }?.second
                    }
                }
                val sources = LinkedHashMap<Face, Body>()
                result.faces.forEach { face -> source(face)?.let { sources[face] = it } }
                if (sources.isEmpty()) return nothing
                val sameWay = result.shells.all { shell ->
                    shell.firstNotNullOfOrNull { sources[it] }?.let { it.shells.size == result.shells.size } == true
                }
                return Kept(operands, sources.keys, sameWay, result.faces.filterNot { it in sources })
            }

            /**
             * What [result] kept of the one solid it was made from, where it was made by changing a few of that solid's
             * faces ([Body.Descent]): every face but those made, and of those, each made again just as a face it
             * replaced was, found among the faces of its first edge. The rest of the solid is not gone over.
             */
            private fun carried(result: Body, operands: List<Body>, descent: Body.Descent?): Kept? {
                if (descent == null) return null
                val operand = operands.firstOrNull { descent.from === it.answers } ?: return null
                val added = descent.added ?: return null
                val fresh = added.filterTo(LinkedHashSet()) { face -> isFresh(face, operands) }
                val faces = AllBut(result.faces, fresh)
                if (faces.isEmpty()) return Kept(operands, emptySet(), facesTheSameWay = false)
                // Shells carried by the faces made joining the rest as those gone did ([Shelled.carried]) are as many,
                // each still holding a face kept.
                // Where they are carried but not each proven so, they tell which are to be asked: no other shell is gone over.
                val shelled = result.shelledHeld.takeIf { it.isInitialized() }?.value
                val sameCount = shelled?.asked == null && operand.shelledHeld.value.count == result.shelledHeld.value.count
                val sameWay = shelled?.carried == true || (sameCount && allShellsKeepAFace(result, fresh))
                return Kept(operands, faces, sameWay, fresh.sortedWith(result.inBodyOrder), descent.gone, shelled)
            }

            /**
             * What [result] kept of an operand over several carried edits, using shared [RunFaces] trees so unchanged
             * faces are never walked even when [Body.Descent] only names the last intermediate step.
             */
            private fun sinceRuns(result: Body, operands: List<Body>): Kept? {
                val operand = (operands.singleOrNull() ?: operands.firstOrNull(result::tracksFacesSince))
                    ?.takeIf(result::tracksFacesSince) ?: return null
                val added = result.facesSince(operand).takeIf { it.size < result.faces.size } ?: return null
                val fresh = added.filterTo(LinkedHashSet()) { face -> isFresh(face, operands) }
                val faces = AllBut(result.faces, fresh)
                if (faces.isEmpty()) return Kept(operands, emptySet(), facesTheSameWay = false)
                val gone = operand.facesSince(result).toCollection(LinkedHashSet())
                val oneShell = result.shelledHeld.value.count == 1 && operand.shelledHeld.value.count == 1
                val sameCount = operand.shelledHeld.value.count == result.shelledHeld.value.count
                val addedSet = if (operands.size > 1) added.toCollection(LinkedHashSet()) else fresh
                val sameWay = oneShell || (sameCount && allShellsKeepAFace(result, addedSet))
                return Kept(operands, faces, sameWay, fresh.sortedWith(result.inBodyOrder), gone)
            }

            // Every shell without a fresh face already keeps all its faces; only fresh clusters need to reach a kept neighbour.
            private fun allShellsKeepAFace(body: Body, fresh: Set<Face>): Boolean {
                val checked = LinkedHashSet<Face>(fresh.size)
                for (seed in fresh) {
                    if (!checked.add(seed)) continue
                    if (!reachesKeptFace(body, seed, fresh, checked)) return false
                }
                return true
            }

            private fun reachesKeptFace(body: Body, seed: Face, fresh: Set<Face>, checked: MutableSet<Face>): Boolean {
                val queue = ArrayDeque<Face>().apply { add(seed) }
                var kept = false
                while (queue.isNotEmpty()) {
                    val next = queue.removeFirst().edges.asSequence().flatMap { body.facesOn(it).asSequence() }
                    for (other in next) {
                        when {
                            other !in fresh -> kept = true
                            checked.add(other) -> queue.add(other)
                        }
                    }
                }
                return kept
            }
            private fun isFresh(face: Face, operands: List<Body>): Boolean {
                val first = face.loops.firstOrNull()?.coedges?.firstOrNull()?.edge ?: return true
                return operands.none { before ->
                    before.facesOf[first].orEmpty().any { old -> old === face || sameFace(old, face) }
                }
            }

            private fun sameFace(old: Face, face: Face): Boolean =
                old.surface === face.surface && old.forward == face.forward && old.loops == face.loops
        }
    }

    private fun Kept.swept(body: Body, tolerance: Tolerance): List<Face> {
        if (fresh == null || body.shelledHeld.value.count <= 1) return emptyList()
        return fresh.flatMap { face ->
            before.flatMap { it.facesCalled(face.name) }
                .filter { it.surface !== face.surface && (gone == null || it in gone) }
                .flatMap { body.shellsSweptBy(face, it.box, tolerance) }
        }.distinctBy(body.shelledHeld.value::shellOf)
    }

    private fun checked(
        body: Body,
        alone: List<Alone>,
        crossings: Boolean,
        tolerance: Tolerance,
        tasks: Tasks,
        kept: Kept = Kept.of(body, emptyList()),
    ): List<Finding> {
        CheckWork.solids += 1
        val found = closedLoops(kept.changed(body)) +
            edgeUses(body, tolerance, kept) +
            alone.flatMap { offEdges(it.face, it.strays, tolerance) } +
            alone.mapNotNull { it.crossing } +
            alone.mapNotNull { noArea(it.face, it.area, tolerance) } +
            (
                if (crossings) {
                    crossedEdges(body, tolerance, tasks, kept) +
                        kept.changed(body).mapNotNull {
                            it.loopsApart(tolerance) { loopsApart(it, tolerance, kept.before) }
                        } + piercedFaces(body, tolerance, kept) +
                        ringedFaces(body, tolerance, kept)
                } else {
                    emptyList()
                }
                ) +
            euler(body)
        // A shell holding a face kept as it was faces as the one it came from did only where its faces are sound: a face
        // whose loops lie wrong throws the ray that tells which way a shell faces, as an inside-out shell shows.
        if (found.isNotEmpty()) return found + orientation(body, tolerance)
        val asked = kept.shelled?.asked ?: if (kept.facesTheSameWay) Shelled.Asked.NONE else return orientation(body, tolerance)
        val swept = kept.swept(body, tolerance)
        return if (swept.isEmpty() && kept.facesTheSameWay) {
            emptyList()
        } else {
            orientation(body, asked + Shelled.Asked(swept, emptyList()), tolerance)
        }
    }

    /**
     * What one face's own check found: its boundary crossing itself, and the [area] its boundary bounds, if that is asked
     * of it; how far its edges stray from its surface is the face's own ([Face.strays]), read from it, so it is let go
     * at rest with what else is worked out of the face, not held here: the RC buggy's front suspension held 3 MB of
     * strays here at rest (2026-12-02).
     */
    internal class Alone(val face: Face, val crossing: Finding?, val area: Double?) {
        val strays: Map<Edge, Double> get() = face.strays
    }

    internal fun alone(face: Face): Alone {
        CheckWork.faces++
        return Alone(face, simpleBoundary(face), boundedArea(face))
    }

    private fun closedLoops(faces: List<Face>): List<Finding> = faces.flatMap { face ->
        face.loops.flatMap { loop ->
            loop.coedges.indices.mapNotNull { index ->
                CheckWork.boundaryReads++
                val here = loop.coedges[index]
                val next = loop.coedges[(index + 1) % loop.coedges.size]
                if (here.endVertex === next.startVertex) {
                    null
                } else {
                    Finding("a loop of ${face.name} does not close", here.endVertex.position, listOf(face.name))
                }
            }
        }
    }

    /**
     * Every edge is used exactly twice, once in each direction: the surface is closed and consistently oriented. Of a
     * solid made by changing a few faces of another ([Kept.gone]), only the edges of the faces changed are asked, in the
     * solid's order of edges: every other edge has the uses it had.
     */
    private fun edgeUses(body: Body, tolerance: Tolerance, kept: Kept? = null): List<Finding> {
        val gone = kept?.gone
        val fresh = kept?.fresh
        val changed = if (gone == null || fresh == null) null else (gone + fresh).flatMapTo(LinkedHashSet()) { it.edges }
        val local = changed?.takeUnless { body.usesOfHeld.isInitialized() }?.let { usesNear(body, it) }
        val uses = local ?: body.usesOf
        val edges = if (changed == null || local != null) uses.keys else changed.filter { it in uses }.sortedWith(body.inEdgeOrder)
        val findings = buildList {
            edges.forEach { edge -> edgeUse(edge, uses.getValue(edge), tolerance, kept?.before.orEmpty()) }
        }
        val total = if (local == null) uses.size else body.facesOf.size
        if (findings.isEmpty() && edges.size == total) body.answers.paired = true
        return findings
    }

    // Visit each incident face once in body order. An edge on a seam has both uses on the same face.
    private fun usesNear(body: Body, edges: Set<Edge>): Map<Edge, List<Pair<Face, Coedge>>> {
        val faces = edges.flatMapTo(LinkedHashSet(), body::facesOn)
        return faces.sortedWith(body.inBodyOrder).flatMap { face ->
            face.loops.flatMap { loop -> loop.coedges.mapNotNull { use -> if (use.edge in edges) face to use else null } }
        }.groupBy { it.second.edge }
    }

    private fun MutableList<Finding>.edgeUse(edge: Edge, users: List<Pair<Face, Coedge>>, tolerance: Tolerance, before: List<Body>) {
        when {
            users.size != 2 -> add(Finding("an edge has ${users.size} uses", edge.midpoint, users.map { it.first.name }))
            users[0].second.forward == users[1].second.forward ->
                add(Finding("an edge is used twice in one direction", edge.midpoint, users.map { it.first.name }))
            else -> {
                val within = if (edge.endGap <= tolerance.linear) {
                    tolerance.linear
                } else {
                    maxOf(tolerance.linear, slantedMiss(edge, users.map { it.first }, tolerance))
                }
                if (edge.endGap > within) {
                    checkEnds(edge, within)
                } else {
                    Lids.at(edge, users[0].first, users[1].first, tolerance, before)?.let { add(it) }
                }
            }
        }
    }

    private fun MutableList<Finding>.checkEnds(edge: Edge, within: Double) {
        if (edge.startVertex.position.distanceTo(edge.curve.point(edge.start)) > within) {
            add(Finding("an edge's start vertex is off its curve", edge.startVertex.position))
        }
        if (edge.endVertex.position.distanceTo(edge.curve.point(edge.end)) > within) {
            add(Finding("an edge's end vertex is off its curve", edge.endVertex.position))
        }
    }

    /**
     * How far a corner within the tolerance of both of [faces] may lie off [edge], the curve they cross in: the more
     * nearly they run along each other there, the further. 0 where a corner of it is off either face.
     */
    private fun slantedMiss(edge: Edge, faces: List<Face>, tolerance: Tolerance): Double {
        val ends = listOf(edge.startVertex.position, edge.endVertex.position)
        val onBoth = ends.all { at -> faces.all { abs(it.surface.signedDistance(at)) <= tolerance.linear } }
        if (!onBoth) return 0.0
        val along = ends.minOf { at -> abs(faces[0].normalAt(at) dot faces[1].normalAt(at)) }
        // Two bands as wide as the tolerance, crossing at an angle, reach furthest across their acute corners.
        return tolerance.linear * sqrt(2.0 / (1.0 - along))
    }

    private fun offEdges(face: Face, strays: Map<Edge, Double>, tolerance: Tolerance): List<Finding> =
        strays.filterValues { it > tolerance.linear }.map { (edge, gap) ->
            Finding(Message.say("an edge lies {} off ${face.name}", Message.Size.Length(gap)), edge.midpoint, listOf(face.name))
        }

    /**
     * No two straight edges of a flat face cross: drawn in its plane, with exact orientation tests, none that are not
     * neighbours in one loop pass through each other. A face whose boundary does bounds no region, however well its
     * edges are used: a contact line run through a notch makes one. Curved edges are not tested here.
     */
    private fun simpleBoundary(face: Face): Finding? {
        val plane = face.surface as? Plane ?: return null
        val pieces = face.loops.flatMapIndexed { ring, loop ->
            loop.coedges.mapIndexedNotNull { index, use ->
                Piece(ring, index, loop.coedges.size, plane.parameters(use.startVertex.position), plane.parameters(use.endVertex.position))
                    .takeIf { use.edge.curve is Line }
            }
        }.sortedBy { minOf(it.from.x, it.to.x) }
        val crossing = pieces.indices.firstNotNullOfOrNull { i ->
            val first = pieces[i]
            val reach = maxOf(first.from.x, first.to.x)
            pieces.asSequence().drop(i + 1).takeWhile {
                minOf(it.from.x, it.to.x) <= reach
            }.firstOrNull { first.crosses(it) }?.let { first }
        }
        return crossing?.let {
            Finding("the boundary of ${face.name} crosses itself", plane.point((it.from + it.to) * HALF), listOf(face.name))
        }
    }

    /**
     * No two edges of a face that share no corner cross ([EdgeCrossings]), on any surface: the first that do are said,
     * with the face they cross on and the faces beside it along the two. The faces are asked through [tasks], side by
     * side where the platform can: a solid of many curved edges, as a file's, is most of its reading in this.
     */
    private fun crossedEdges(body: Body, tolerance: Tolerance, tasks: Tasks, kept: Kept): List<Finding> = listOfNotNull(
        EdgeCrossings(tolerance).of(body, kept.changedBeside(body), tasks.takeIf { it !== Tasks.ONE_BY_ONE }, kept.before)?.let { met ->
            val beside = met.walls.joinToString(" and ") { it.name.value }
            Finding(
                "two edges of ${met.on.name} cross: the faces beside it there, $beside, pass through each other",
                met.at,
                listOf(met.on.name) + met.walls.map { it.name },
            )
        },
    )

    /**
     * An edge passing through its shell or across a void ([Piercings]), though no face's
     * boundary crosses another. Of a solid made from others, only the faces it did not keep as they were are asked, with
     * the faces their edges run beside.
     */
    private fun piercedFaces(body: Body, tolerance: Tolerance, kept: Kept): List<Finding> = listOfNotNull(
        Piercings(tolerance).of(body, kept.fresh, kept.before)?.let { met ->
            val shell = if (met.sameShell) "its own shell" else "another shell"
            Finding(
                "an edge passes through a face of $shell: ${met.beside.joinToString(" and ") {
                    it.name.value
                }} pass through ${met.face.name.value}",
                met.at,
                listOf(met.face.name) + met.beside.map { it.name },
            )
        },
    )

    /** Two faces of one shell crossing along a ring inside both ([Rings]), asked as [piercedFaces] asks its edges. */
    private fun ringedFaces(body: Body, tolerance: Tolerance, kept: Kept): List<Finding> = listOfNotNull(
        Rings(tolerance).of(body, kept.fresh, kept.before)?.let { ring ->
            Finding(
                "a shell passes through itself: ${ring.faces.first.name.value} and ${ring.faces.second.name.value} " +
                    "cross along a ring inside both",
                ring.at.first(),
                listOf(ring.faces.first.name, ring.faces.second.name),
            )
        },
    )

    /**
     * The loops of a face lie apart: each wholly to one side of what the others bound, a hole within its outline and
     * clear of the other holes. A loop whose corners lie some inside and some outside the rest crosses one of them, and
     * the face is no region of its surface, though every edge of it is used rightly and its area is more than nothing:
     * so a chamfer's cone came out when it was pulled until its rim on the wall had risen past a pocket cut into it, the
     * pocket's loop left hanging below the rim, and was drawn (regression case 381). Corners that lie on another loop say
     * nothing; where all of a loop's do, its edges' middles are asked: a hole whose two corners lie on the outline's edge
     * may bulge out across it between them, as a bore's rim did past a fillet's rail once the fillet was rolled anew. A face of one loop is not asked, nor one on a searched surface, whose points cost a search each, nor one worked out of its tiles ([Face.tiled]). A loop
     * is held against those a point of it may lie within or on ([Lay.near]), and not at all where a face of [before]
     * was found sound with it among the same ([knownApart]): [CheckWork.loops] counts those that are.
     */
    private fun loopsApart(face: Face, tolerance: Tolerance, before: List<Body>): Finding? {
        // A face round a torus's tube is no region of its surface's parameters: its loops lie apart where its tiles trace.
        if (face.loops.size < 2 || face.surface.isSearched || face.tiled) return null
        // Loops lie near each other as near as the face's edges lie on it: a rim a file drew just off it is still beside a hole in it.
        val stray = face.strays.values.filter { it <= LOOSEST_FIT }.maxOrNull() ?: 0.0
        val beside = tolerance.copy(linear = maxOf(tolerance.linear, stray))
        val lays = face.loops.map { lazy(LazyThreadSafetyMode.NONE) { lay(it, face) } }
        val known = knownApart(face, lays, tolerance, before)
        return face.loops.indices.filterNot(known::get).firstNotNullOfOrNull { at ->
            CheckWork.loops += 1
            val loop = face.loops[at]
            val near = if (face.surface is Plane) {
                face.loopTree.overlapping(lays[at].value.box, beside.linear).filter { it != at }.map(face.loops::get)
            } else {
                face.loops.indices.filter { it != at && lays[it].value.near(lays[at].value, beside) }.map(face.loops::get)
            }
            val rest = Face(face.surface, face.forward, near, face.name)
            val located = { points: List<Vec3> ->
                points.map { it to rest.locate(it, tolerance) }.filter { it.second != Containment.BOUNDARY }
            }
            val corners = loop.coedges.map { it.startVertex.position }
            val curves = curvedLoopPoints(face, at, loop, tolerance)
            val sides = located(corners + curves).ifEmpty { located(loop.coedges.map { it.edge.midpoint }) }
            sides.firstOrNull { it.second != sides.first().second }?.let { (at, _) ->
                Finding("a loop of ${face.name} crosses another of its loops: its corners lie either side of it", at, listOf(face.name))
            } ?: sides.firstOrNull()?.takeIf { it.second == Containment.OUTSIDE && hole(face, loop) }?.let { (at, _) ->
                Finding("a hole of ${face.name} lies outside what the rest of its boundary bounds", at, listOf(face.name))
            }
        }
    }

    /**
     * How a loop lies on its face: the [box] of its edges ([Edge.box]), and whether what it bounds lies within that box, [boxed]. A
     * loop that closes without a turn round a plane, a cylinder or a cone bounds a piece of the surface within its own
     * edges' box, since no point of such a surface lies further out than the edges round it; a point outside that box
     * is outside what the loop bounds, and a line from the point crosses the loop an even number of times, so leaving
     * the loop out changes nothing of where the point lies. A wall with a hundred pockets is then asked about each
     * pocket against its outline alone, and not against every edge of the other ninety-nine. On other surfaces no loop
     * is boxed.
     */
    private class Lay(val box: Aabb, val boxed: Boolean) {
        /** Whether a point of the loop that lies as [other] may lie within this loop or on it. */
        fun near(other: Lay, tolerance: Tolerance): Boolean = !boxed || box.overlaps(other.box, tolerance.linear)
    }

    private fun lay(loop: Loop, face: Face): Lay {
        val period = face.surface.periodU
        // Where the surface does not repeat, no loop turns round it.
        val turns = { outcomeOf { loop.parameterPolyline(face.surface, face.forward).windings(period) }.orNull() }
        val bounding = face.surface is Plane || face.surface is Cylinder || face.surface is Cone
        return Lay(loop.coedges.map { it.edge.box }.reduce(Aabb::union), bounding && (period == null || turns() == 0))
    }

    /**
     * Which loops of [face], in their order, a face it was made from already has lying apart: a face of one of
     * [before] on the very same surface, facing the same way, whose loops lie apart at [tolerance], asked once and kept
     * where no check has asked it, as a drag's first step asks the face it starts from, that
     * holds the loop, where no loop only one of the two faces has may hold a point of it. Where a loop lies turns on
     * the loop and on those near it alone, so it lies in the face made as it lay in the face before. A plate's face
     * with a hundred holes, cut with one more, is asked about that hole, those beside it and its outline. On a plane,
     * the loops a change may reach are found in the old face's tree of loops ([changedAround]).
     */
    private fun knownApart(face: Face, lays: List<Lazy<Lay>>, tolerance: Tolerance, before: List<Body>): List<Boolean> {
        val now = face.loops.toCollection(LinkedHashSet())
        val sources = before.flatMap { solid -> face.edges.flatMap { solid.facesOf[it].orEmpty() } }.distinct()
            .filter { old ->
                old.surface === face.surface && old.forward == face.forward &&
                    old.loopsApart(tolerance) { loopsApart(old, tolerance, emptyList()) } == null
            }
            .map { old ->
                val then = old.loops.toCollection(LinkedHashSet())
                val made = face.loops.filter { it !in then }
                val gone = old.loops.filter { it !in now }
                val plane = face.surface as? Plane
                if (plane != null) {
                    val reached = changedAround(old, plane, made, gone, tolerance).mapTo(LinkedHashSet()) { old.loops[it] }
                    then.filterTo(LinkedHashSet()) { it !in reached }
                } else {
                    val changed = made.map { lay(it, face) } + gone.map { lay(it, old) }
                    face.loops.indices.filter { at -> face.loops[at] in then && changed.none { it.near(lays[at].value, tolerance) } }
                        .mapTo(LinkedHashSet()) { face.loops[it] }
                }
            }
        return face.loops.map { loop -> sources.any { loop in it } }
    }

    /**
     * The places of the loops of [old], a flat face, that the change from its loops [gone] to [made] may reach: those
     * whose box a changed edge comes near ([reaching]), or that lie where the changed loops bound one region before and
     * another after. A box no changed edge comes near meets the plane in one piece no changed loop crosses, so all of it
     * lies on one side of each of them, as a point of it does: a node of [old]'s tree of loops ([Face.loopTree]) found
     * so is passed over whole, and a plate's outline moved asks about the holes along it alone.
     */
    private fun changedAround(old: Face, plane: Plane, made: List<Loop>, gone: List<Loop>, tolerance: Tolerance): List<Int> {
        val edges = (made + gone).flatMap { loop -> loop.coedges.map { it.edge.reaching(tolerance.linear) } }
        val within = { loops: List<Loop> -> if (loops.isEmpty()) null else Face(old.surface, old.forward, loops, old.name) }
        val before = within(gone)
        val after = within(made)
        val inside = { bounded: Face?, at: Vec3 -> bounded?.holds(at, tolerance) == true }
        return old.loopTree.where { box ->
            val at = box.center.let { it - plane.frame.z * ((it - plane.frame.origin) dot plane.frame.z) }
            edges.any { it(box) } || !box.contains(at, tolerance.linear) ||
                inside(before, at) != inside(after, at)
        }
    }

    /**
     * Whether [loop] is a hole of [face]: it runs no whole turn round the surface, and alone bounds less than nothing
     * of it. A hole lies within what the face's other loops bound; an outline lies outside its holes, and a ring round
     * a cylinder or a tube has no inside to lie in: neither is asked. A hole left wholly outside its outline passes
     * every other check: so the same chamfer came out, pulled on until its rim had passed the pocket altogether, the
     * pocket's loop hanging clear below it.
     */
    internal fun hole(face: Face, loop: Loop): Boolean = outcomeOf {
        val drawn = loop.parameterPolyline(face.surface, face.forward)
        val tubeTurns = face.surface.periodV?.let { period ->
            drawn.map { it.y }.runningReduce { before, v -> wrapped(v, before - period / 2.0, period) }.let {
                (it.last() - it.first()) /
                    period
            }
        } ?: 0.0
        drawn.windings(face.surface.periodU) == 0 && abs(tubeTurns) < HALF &&
            Face(face.surface, face.forward, listOf(loop), face.name).boundedArea() < 0.0
    }.orNull() ?: false

    /**
     * A face's loops bound an area on its surface. A boundary that runs the wrong way round its face, or the long
     * way round a surface that closes on itself, bounds what is left of the surface instead, and its area comes out
     * less than nothing: every edge of such a face can be used rightly and lie on it, and the solid's volume still be
     * wrong. Where the surface is a formula the area is integrated; where its points are found by a search, as a
     * B-spline's, the integral would cost more than all the rest of the check, and the area is read in the surface's
     * parameters from a few points of each edge. A searched surface that closes to a point is not asked, nor a face a
     * rough sum shows bounds more than nothing ([boundsClearlyMoreThan]).
     */
    private fun boundedArea(face: Face): Double? = when {
        // A face that bounds more than nothing, as a rough sum tells beyond doubt, has nothing to find.
        !face.surface.isSearched -> if (outcomeOf { face.boundsClearlyMoreThan(0.0) }.orNull() ==
            true
        ) {
            null
        } else {
            face.boundedArea().also { CheckWork.areas++ }
        }
        face.surface.closings().isNotEmpty() -> null
        else -> outcomeOf { if (face.hasRingAlone()) Double.NEGATIVE_INFINITY else face.parameterArea() }.orNull()
    }

    /** A flat or rolled face's area may come out a little less than nothing where the face is a sliver; one read in parameters may not. */
    private fun noArea(face: Face, area: Double?, tolerance: Tolerance): Finding? {
        if (area == null || area >= if (face.surface.isSearched) 0.0 else -tolerance.linear * face.bounds.size.length) return null
        return Finding(
            "the boundary of ${face.name} bounds no area: it runs the wrong way round the face, or the long way round its surface",
            face.bounds.center,
            listOf(face.name),
        )
    }

    private class Piece(val ring: Int, val index: Int, val size: Int, val from: Vec2, val to: Vec2) {
        private fun neighbours(other: Piece): Boolean =
            ring == other.ring && ((index + 1) % size == other.index || (other.index + 1) % size == index)

        fun crosses(other: Piece): Boolean = !neighbours(other) &&
            Predicates.orient2d(from, to, other.from) * Predicates.orient2d(from, to, other.to) < 0 &&
            Predicates.orient2d(other.from, other.to, from) * Predicates.orient2d(other.from, other.to, to) < 0
    }

    /** The Euler–Poincaré relation, `V - E + F - (L - F) = 2 (1 - G)`, gives a whole non-negative genus for every shell. */
    private fun euler(body: Body): List<Finding> =
        if (body.shelledHeld.isInitialized() && body.shelledHeld.value.troubled == 0) emptyList() else eulerOfEach(body)

    private fun eulerOfEach(body: Body): List<Finding> = body.shells.mapNotNull { shell ->
        // A solid of one shell has its edges and corners counted once for it, as its other checks ask of them.
        val (edges, vertices) = if (body.shelledHeld.value.count == 1) {
            body.facesOf.size to body.facesAt.size
        } else {
            shell.flatMap { it.edges }.distinct().let { edges ->
                edges.size to
                    edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().size
            }
        }
        val loops = shell.sumOf { it.loops.size }
        val characteristic = vertices - edges + shell.size - (loops - shell.size)
        if (characteristic % 2 == 0 && characteristic <= 2) {
            null
        } else {
            Finding("a shell's Euler characteristic is $characteristic", shell.first().edges.first().midpoint)
        }
    }

    /**
     * Every shell faces outward. Each edge used once in each direction ties a face's orientation to its neighbours', so one
     * face decides its shell: a ray leaving it on its outward side crosses the shell's own faces an even number of times,
     * or an odd number for a void another shell holds. Where no
     * ray proves anything, the volume decides, integrated over every face.
     */
    private fun orientation(body: Body, tolerance: Tolerance): List<Finding> {
        if (FirstExit.proves(body, tolerance)) return emptyList()
        val alone = body.shells.takeIf { it.size > 1 }?.map(::Body)
        val shells = body.shells.mapIndexed { index, shell ->
            CheckWork.shells++
            shell to (alone?.get(index) ?: body).outwardSample(shell, tolerance, single = alone == null)
        }
        if (shells.any { it.second == null }) return volume(body)
        return shells.mapIndexedNotNull { index, (shell, sample) ->
            val (at, outward) = checkNotNull(sample)
            // A void faces in, one shell holding it whole; a lump in a void faces out again, two holding it.
            val holding = alone?.let { lumps ->
                lumps.indices.count { it != index && encloses(lumps[it], lumps[index], at, outward, tolerance) }
            } ?: 0
            val held = holding % 2 == 1
            Finding("a shell is inside out", at, shell.map(Face::name)).takeIf { outward == held }
        }
    }

    /**
     * Every shell [asked] about faces outward, as [orientation] tells it of each shell, the rest
     * not gone over: a shell holding a face kept faces as the one it came from did. A shell holds another whole only
     * where a ray from the other passes through it, so only those shells whose faces lie along the shortest ray to the
     * edge of the solid's box are asked whether they hold it.
     */
    private fun orientation(body: Body, asked: Shelled.Asked, tolerance: Tolerance): List<Finding> {
        val shelled = body.shelledHeld.value
        val across = body.facesOf
        val shellFrom = { seed: Face -> reachable(seed) { face -> face.edges.flatMap(across::getValue) } }
        // Each shell's faces as the solid's shells list them: gone through from its first face in the solid's order.
        val shellOf = { seed: Face -> shellFrom(shellFrom(seed).minWith(body.inBodyOrder)) }
        val seeds = asked.faces.filter(body::holds) + asked.around.flatMap { body.facesMeeting(it, tolerance.linear) }
        val shells = seeds.distinctBy(shelled::shellOf).map(shellOf).sortedWith(compareBy(body.inBodyOrder) { it.first() })
        val alone = shelled.count > 1
        val lumps = LinkedHashMap<Int, Body>()
        val lumpOf = { face: Face -> lumps.getOrPut(shelled.shellOf(face)) { Body(shellOf(face)) } }
        val sampled = shells.map { shell ->
            CheckWork.shells++
            val lump = if (alone) lumpOf(shell.first()) else body
            Triple(shell, lump, lump.outwardSample(shell, tolerance) ?: return volume(body))
        }
        return sampled.mapNotNull { (shell, lump, sample) ->
            val (at, outward) = sample
            val own = shelled.shellOf(shell.first())
            val holding = if (!alone) {
                0
            } else {
                body.facesMeeting(rayOut(at, body.extent), tolerance.linear).distinctBy(shelled::shellOf)
                    .filter { shelled.shellOf(it) != own }
                    .count { encloses(lumpOf(it), lump, at, outward, tolerance) }
            }
            Finding("a shell is inside out", at, shell.map(Face::name)).takeIf { outward == (holding % 2 == 1) }
        }
    }

    /** The box of the shortest ray along an axis from [at] to the edge of [box]: a shell holding [at] has a face in it. */
    private fun rayOut(at: Vec3, box: Aabb): Aabb = listOf(
        box.maxX - at.x to Aabb(at.x, at.y, at.z, box.maxX, at.y, at.z),
        at.x - box.minX to Aabb(box.minX, at.y, at.z, at.x, at.y, at.z),
        box.maxY - at.y to Aabb(at.x, at.y, at.z, at.x, box.maxY, at.z),
        at.y - box.minY to Aabb(at.x, box.minY, at.z, at.x, at.y, at.z),
        box.maxZ - at.z to Aabb(at.x, at.y, at.z, at.x, at.y, box.maxZ),
        at.z - box.minZ to Aabb(at.x, at.y, box.minZ, at.x, at.y, at.z),
    ).minBy { it.first }.second

    /**
     * Whether [outer], one shell of a body, holds [inner], another, whole, as a void: within its box, no corner of [inner]
     * outside it, where a cavity may touch the outside at a corner, and a point of [inner] off [outer]'s faces within
     * it: [at], or where that lies on them, as a bearing's ball touches the races of the cavity round it, the first of
     * its faces' points that does not. A shell is told outward by its own faces alone, and a void faces in: the faces
     * of another lump it overlaps, as a bearing's shield pressed into its ring, are none of its own, and the shield is
     * no void of the ring however far into it it is pressed (RC buggy file, report 405). A point no ray can place, as in a
     * shell whose face's boundary crosses itself and leaves a line passing in more often than out, tells nothing.
     * Where every point sampled of [inner]'s faces lies on [outer]'s, as a ball seated in races of its own radius lies on
     * them all along the band where they meet, and a ball is one face, sampled at a few points, each point is taken a
     * little way into [inner], the way [outward] says its faces turn: a point within a shell [outer] holds whole lies
     * within [outer], wherever the two touch.
     */
    private fun encloses(outer: Body, inner: Body, at: Vec3, outward: Boolean, tolerance: Tolerance): Boolean {
        val box = edgesBox(inner)
        if (!outer.bounds.contains(box.min, tolerance.linear) || !outer.bounds.contains(box.max, tolerance.linear)) return false
        if (inner.vertices.any { outcomeOf { outer.locate(it.position, tolerance) }.orNull() == Containment.OUTSIDE }) return false
        val onFaces = inner.faces.asSequence().flatMap { it.interiorPoints().take(SAMPLED_POINTS) }
        return (sequenceOf(at) + onFaces + within(inner, outward, tolerance))
            .mapNotNull { outcomeOf { outer.locate(it, tolerance) }.orNull() }
            .firstOrNull { it != Containment.BOUNDARY } == Containment.INSIDE
    }

    /** Points a little way into the shell [inner] from its faces' sampled points, its faces turned out of it where [outward]. */
    private fun within(inner: Body, outward: Boolean, tolerance: Tolerance): Sequence<Vec3> {
        val depth = STEP_IN * tolerance.linear * if (outward) -1.0 else 1.0
        return inner.faces.asSequence().flatMap { face ->
            face.interiorPoints().take(SAMPLED_POINTS).asSequence().mapNotNull { p ->
                outcomeOf { p + face.normalAt(p) * depth }.orNull()
            }
        }
    }

    /**
     * The box of [body]'s edges. Shells that do not cross hold each other whole or not at all, which the points below
     * tell; this only spares them where the edges already lie outside. A face's own box may reach well past its edges,
     * an offset drawn over a B-spline's parameters as far as the distance every way, past a shell that holds it. A shell
     * of whole faces alone, as a ball is, has no edge: its faces' box serves.
     */
    private fun edgesBox(body: Body): Aabb = body.edges.map { it.bounds }.reduceOrNull(Aabb::union) ?: body.bounds

    private fun volume(body: Body): List<Finding> {
        val volume = MassProperties.of(body).volume
        if (volume > 0.0) return emptyList()
        return listOf(Finding(Message.say("the body encloses a volume of {}", Message.Size.Volume(volume))))
    }

    private const val HALF = 0.5

    /** How near the measure's volume comes, as a share of what it sums: the volume and the area times how far it was moved. */
    private const val MEASURED = 1e-8

    /** The pieces each edge's length is taken over to bound the gaps its solid's faces may leave along it. */
    private const val EDGE_PIECES = 8
    private const val SAMPLED_POINTS = 4

    /** How many tolerances into a shell a point is taken where its faces' own points all lie on another's. */
    private const val STEP_IN = 10.0
}

/**
 * The operands' findings that have a place, by what they say and by the cell of side [near] they lie in: a finding
 * of the result is held against those of the cells round it alone. A file's solid of hundreds of loose edges, each
 * found again in what a blend of one edge made of it, had each held against every one of the operand's.
 */
internal class Inherited(findings: List<Finding>, private val near: Double) {
    private val cells = LinkedHashMap<Pair<String, Long>, MutableList<Finding>>().also { cells ->
        findings.forEach { finding ->
            val at = finding.at ?: return@forEach
            cells.getOrPut(finding.said.texts.first() to key(cellOf(at), Triple(0, 0, 0))) { ArrayList(1) } += finding
        }
    }

    private fun cellOf(at: Vec3): Triple<Long, Long, Long> =
        Triple(floor(at.x / near).toLong(), floor(at.y / near).toLong(), floor(at.z / near).toLong())

    private fun key(cell: Triple<Long, Long, Long>, by: Triple<Int, Int, Int>): Long =
        ((cell.first + by.first) * MIX_X) xor ((cell.second + by.second) * MIX_Y) xor (cell.third + by.third)

    /** The findings saying what [finding] says that may lie within [near] of [at]: those of its cell and the cells round it. */
    fun near(finding: Finding, at: Vec3): List<Finding> {
        val text = finding.said.texts.first()
        val cell = cellOf(at)
        return AROUND.flatMap { cells[text to key(cell, it)].orEmpty() }.distinct()
    }

    private companion object {
        const val MIX_X = 73_856_093L
        const val MIX_Y = 19_349_663L
        val AROUND = (-1..1).flatMap { dx -> (-1..1).flatMap { dy -> (-1..1).map { dz -> Triple(dx, dy, dz) } } }
    }
}

/**
 * Interior points along curved edges of [loop] where a curved loop can bulge across another loop while its corners
 * still lie inside: each curved edge's midpoint, and on a plane its exact [Curve.outermost] points along the plane's
 * axes and along the normals or centre lines of edges in other loops that the curved edge reaches ([Edge.reaching]).
 */
private fun curvedLoopPoints(face: Face, at: Int, loop: Loop, tolerance: Tolerance): List<Vec3> {
    val curved = loop.coedges.map { it.edge }.filter { it.curve !is Line }
    if (curved.isEmpty()) return emptyList()
    val plane = face.surface as? Plane
    return curved.flatMap { edge ->
        val hit = face.loopTree.where(edge.reaching(tolerance.linear)).filter { it != at }
        if (hit.isEmpty()) return@flatMap emptyList()
        val points = mutableListOf(edge.midpoint)
        if (plane != null) {
            val axes = curvedProbeAxes(face, hit, edge, plane, tolerance)
            val lo = minOf(edge.start, edge.end)
            val hi = maxOf(edge.start, edge.end)
            outcomeOf { edge.curve.outermost(axes, lo, hi) }.orNull().orEmpty().forEach { points += edge.curve.point(it) }
        }
        points
    }
}

private fun curvedProbeAxes(face: Face, hit: List<Int>, edge: Edge, plane: Plane, tolerance: Tolerance): List<Vec3> {
    val axes = mutableListOf(plane.frame.x, plane.frame.y)
    fun addAxis(raw: Vec3, minLength: Double) {
        val len = raw.length
        if (len <= minLength) return
        val unit = raw / len
        if (axes.none { abs(it dot unit) > 1.0 - tolerance.angular }) axes += unit
    }
    val reaches = edge.reaching(tolerance.linear)
    val circle = edge.curve as? Circle
    hit.asSequence()
        .flatMap { face.loops[it].coedges.asSequence() }
        .map { it.edge }
        .filter { reaches(it.box) }
        .forEach { other ->
            when (val curve = other.curve) {
                is Line -> addAxis(plane.frame.z cross curve.direction, tolerance.angular)
                is Circle -> if (circle != null) addAxis(curve.frame.origin - circle.frame.origin, tolerance.linear)
                else -> Unit
            }
        }
    return axes
}

private data class ClosureKey(val owner: Answers)

private class ClosureSums(
    val facing: Vec3,
    val absFacing: Double,
    val area: Double,
    val absArea: Double,
    val absVolume: Double,
    val edges: Pair<Double, Int>,
) {
    operator fun plus(other: ClosureSums): ClosureSums = ClosureSums(
        facing = facing + other.facing,
        absFacing = absFacing + other.absFacing,
        area = area + other.area,
        absArea = absArea + other.absArea,
        absVolume = absVolume + other.absVolume,
        edges = (edges.first + other.edges.first) to (edges.second + other.edges.second),
    )

    operator fun minus(other: ClosureSums): ClosureSums = ClosureSums(
        facing = facing - other.facing,
        absFacing = (absFacing - other.absFacing).coerceAtLeast(0.0),
        area = area - other.area,
        absArea = (absArea - other.absArea).coerceAtLeast(0.0),
        absVolume = (absVolume - other.absVolume).coerceAtLeast(0.0),
        edges = (edges.first - other.edges.first).coerceAtLeast(0.0) to (edges.second - other.edges.second).coerceAtLeast(0),
    )

    companion object {
        val ZERO = ClosureSums(Vec3.ZERO, 0.0, 0.0, 0.0, 0.0, 0.0 to 0)
    }
}

private fun faceDiff(result: Body, before: Body): Pair<List<Face>, List<Face>>? {
    val added = result.facesSince(before)
    if (added.size == result.faces.size) return null
    val gone = before.facesSince(result)
    return if (added.size + gone.size >= result.faces.size) null else added to gone
}

private fun closureSums(body: Body, before: Body?, diff: Pair<List<Face>, List<Face>>?, pieces: Int): ClosureSums =
    body.keptOrCarried(ClosureKey(body.answers)) {
        val computed = if (before != null && diff != null) {
            carriedClosureSums(closureSums(before, null, null, pieces), body, before, diff, pieces)
        } else {
            fullClosureSums(body, pieces)
        }
        computed to emptySet()
    }

private fun fullClosureSums(body: Body, pieces: Int): ClosureSums {
    val faces = faceClosureSums(body.faces)
    val edges = body.edges
    val edgeLen = edges.sumOf { edgeSpan(it, pieces) }
    return ClosureSums(faces.facing, faces.absFacing, faces.area, faces.absArea, faces.absVolume, edgeLen to edges.size)
}

private fun carriedClosureSums(
    was: ClosureSums,
    result: Body,
    before: Body,
    diff: Pair<List<Face>, List<Face>>,
    pieces: Int,
): ClosureSums {
    val (added, gone) = diff
    val merged = (was + faceClosureSums(added)) - faceClosureSums(gone)
    val addedEdges = added.flatMapTo(LinkedHashSet()) { it.edges }.filterNot(before::holds)
    val removedEdges = gone.flatMapTo(LinkedHashSet()) { it.edges }.filterNot(result::holds)
    val edgeLen = (was.edges.first + addedEdges.sumOf { edgeSpan(it, pieces) } - removedEdges.sumOf { edgeSpan(it, pieces) })
        .coerceAtLeast(0.0)
    val edgeCount = (was.edges.second + addedEdges.size - removedEdges.size).coerceAtLeast(0)
    return ClosureSums(merged.facing, merged.absFacing, merged.area, merged.absArea, merged.absVolume, edgeLen to edgeCount)
}

private fun faceClosureSums(faces: List<Face>): ClosureSums = faces.fold(ClosureSums.ZERO) { sum, face ->
    val m = face.measure
    ClosureSums(
        facing = sum.facing + m.facing,
        absFacing = sum.absFacing + m.facing.length,
        area = sum.area - m.area,
        absArea = sum.absArea + abs(m.area),
        absVolume = sum.absVolume + abs(m.volume),
        edges = sum.edges,
    )
}

private fun edgeSpan(edge: Edge, pieces: Int): Double = if (edge.curve is Line) {
    edge.curve.point(edge.start).distanceTo(edge.curve.point(edge.end))
} else {
    (0 until pieces).sumOf { i ->
        val a = edge.start + (edge.end - edge.start) * i / pieces
        val b = edge.start + (edge.end - edge.start) * (i + 1) / pieces
        edge.curve.point(a).distanceTo(edge.curve.point(b))
    }
}

private fun maxCornerDistance(box: Aabb): Double = Vec3(
    maxOf(abs(box.min.x), abs(box.max.x)),
    maxOf(abs(box.min.y), abs(box.max.y)),
    maxOf(abs(box.min.z), abs(box.max.z)),
).length

private fun closureDrift(faceCount: Int, shift: Double, gap: Double, sums: ClosureSums, measured: Double): Double {
    val faceFactor = 1.0.ulp * (faceCount + 1)
    val edgeFactor = 1.0.ulp * (sums.edges.second + 1)
    val facingDrift = (shift * sums.absFacing / SPACE_DIMENSIONS) * faceFactor
    val areaDrift = (measured * shift * sums.absArea) * faceFactor
    return facingDrift + gap * edgeFactor + areaDrift
}

private fun unclosedFull(body: Body, tolerance: Tolerance, d: Vec3, measured: Double, pieces: Int): Pair<Double, Double>? {
    val shift = d.length
    val here = body.properties
    val change = -(d dot body.faces.fold(Vec3.ZERO) { sum, face -> sum + face.measure.facing }) / SPACE_DIMENSIONS
    val base = measured * (abs(here.volume) + shift * here.area)
    if (abs(change) <= base) return null
    val edges = body.edges.sumOf { edgeSpan(it, pieces) }
    val allowed = shift * maxOf(body.fit, tolerance.linear) * edges / SPACE_DIMENSIONS + base
    return if (abs(change) > allowed) change to shift else null
}
