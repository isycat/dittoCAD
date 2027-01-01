// It works out joints where each face's solid stands and draws them where the face is ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import dittocad.constraints.Motion
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FaceReference
import dittocad.model.document.HandleOwner
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.Part
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.document.SnapLink
import dittocad.model.document.joining
import dittocad.model.document.placedSince
import dittocad.model.document.sameBoardGroups
import dittocad.model.document.withJoints
import dittocad.model.evaluation.AxisInference
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Joined
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.PartLinks
import dittocad.model.evaluation.PartPlaceSolving
import dittocad.model.evaluation.PartsPlaced
import dittocad.model.evaluation.Pull
import dittocad.model.evaluation.changedFrom
import dittocad.model.evaluation.direction
import dittocad.model.evaluation.laidOutView
import dittocad.numbers.Notation
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.Ray
import dittocad.viewport.drawnAlong
import dittocad.viewport.drawnAt
import dittocad.viewport.inPart
import dittocad.viewport.standingAt
import kotlin.math.abs

/** The document's parts placed so its joints hold, as each part is made now. */
internal fun Session.joined(): Joined = placing?.joined ?: Joined(emptyMap(), emptyMap(), 0)

/** The two faces picked, of two parts, while the document is looked at whole: what a joint joins. */
internal fun Session.facesToJoin(): Pair<PartFace, PartFace>? = facesPickedToJoin()?.let { (a, b) -> partFaceOf(a) to partFaceOf(b) }

/**
 * Two parts picked whole by their rows are held as one at their origins, their axes running the same way. Else joins the two picked faces, or the faces two parts were picked by, as their shapes suggest: two flat faces mated, against each other; two round faces on
 * one axis; two balls at one centre; a round face resting on a flat one; any other two running the same way. The parts are placed so it holds at once, the first part they hold staying where it stands;
 * where it cannot hold, it is not kept and why is said.
 */
internal fun Session.join() {
    // Two parts picked by their faces are joined by those faces; picked by their rows, at their origins.
    partsToJoin()?.takeIf { facesPickedToJoin() == null }?.let { (one, other) ->
        val origins = Joint(freeName(JOINT, document.joints.map { it.name }), PartFace.origin(one), PartFace.origin(other), JointKind.FIXED)
        setJoints(document.joints + origins, document.joints.size)?.let(::refuse) ?: view.select(Selection.Empty)
        return
    }
    partToJoinTo()?.let { return offerJoint(it) }
    val (a, b) = facesToJoin() ?: return
    val holds = kindOf(checkNotNull(facesPickedToJoin()).toList())
    val name = freeName(JOINT, document.joints.map { it.name })
    val problem = setJoints(document.joints + inferredOnAxis(Joint(name, a, b, holds)), document.joints.size)
    if (problem == null) view.select(Selection.Empty) else refuse(problem)
}

/**
 * Adds stops between the two picked faces, as their shapes suggest: where the second runs square to the first, flat,
 * how far it may slide from it, from where it is to nothing; else how far apart they may turn, from where they stand to
 * a right angle or as far as they stand now. The stops are typed in the document's inspector.
 */
internal fun Session.addStops() {
    val (a, b) = facesToJoin() ?: return
    val (one, other) = checkNotNull(facesPickedToJoin())
    // Each face where it is drawn, its volume read through its placement.
    val plane = one.face.surface as? Plane
    val normal = directionOf(one)?.takeIf { plane != null }
    val along = directionOf(other)
    val slides = normal != null && along != null && (normal cross along).length <= SQUARE
    val stops = if (slides) {
        val now = abs(checkNotNull(plane).signedDistance(view.shown.asDrawn(one).standingAt(drawnMiddle(other))))
        Joint(freeName(SLIDE, document.joints.map { it.name }), a, b, JointKind.SLIDE_STOPS, startingSize(0.0), startingSize(now))
    } else {
        val (u, w) = directionOf(one) to along
        val now = if (u != null && w != null) kotlin.math.acos((u.normalized() dot w.normalized()).coerceIn(-1.0, 1.0)) else 0.0
        val far = Units.written.angle(maxOf(now, kotlin.math.PI / 2))
        Joint(freeName(TURN, document.joints.map { it.name }), a, b, JointKind.TURN_STOPS, Units.written.angle(0.0), far)
    }
    setJoints(document.joints + stops, document.joints.size)?.let(::refuse) ?: view.select(Selection.Empty)
}

/**
 * [joint], where it holds two round faces on one axis, made a hinge where, so placed, the parts touch across the axis
 * too, or a slider where they touch along it ([AxisInference]); else as it is.
 */
internal fun Session.inferredOnAxis(joint: Joint): Joint {
    val kind = axisKindOf(joint) ?: return joint
    val none = if (kind.length) startingSize(0.0) else Units.written.angle(0.0)
    return joint.copy(holds = kind, value = none, upTo = none)
}

/** What [joint], concentric, would hold as once placed: a hinge or a slider, or null where neither or it is not concentric. */
private fun Session.axisKindOf(joint: Joint): JointKind? {
    val bodies = { part: PartId -> resultOf(part).evaluation.bodies.values }
    val axis = concentricAxisOf(joint)?.takeIf { joint.holds == JointKind.CONCENTRIC } ?: return null
    val next = document.joining(listOf(joint))
    val placing = JointPlacing.of(next, { resultOf(it).evaluation }, null, Units.shown)
    if (placing.joined.problems.isNotEmpty()) return null
    val placed = placing.withJointsPlaced()
    val world = Joining.placementOf(placed, joint.a.part).direction(axis)
    return AxisInference.heldOn(placed, bodies, joint.a.part, joint.b.part, world).takeIf { it != JointKind.CONCENTRIC }
}

/** The axis of [joint]'s first face, round, in its part's own frame; null where that face is not round. */
private fun Session.concentricAxisOf(joint: Joint): Vec3? = resultOf(joint.a.part).evaluation.bodies.values.firstNotNullOfOrNull { volume ->
    volume.solid.faceNamed(FaceName(joint.a.face.value))?.let { face ->
        (face.surface as? Cylinder)?.frame?.z?.let(volume::direction)
    }
}

/** The way [key] runs where it is drawn: a flat face's normal, a round face's axis; null for any other. */
private fun Session.directionOf(key: FaceKey): Vec3? = when (val surface = key.face.surface) {
    is Plane -> surface.frame.z
    is Cylinder -> surface.frame.z
    else -> null
}?.let(view.shown.asDrawn(key)::drawnAlong)

/**
 * Sets the document's joints to [joints] and places its parts so they hold: kept where joint [checked] holds, else left
 * as they were, its problem given back.
 */
internal fun Session.setJoints(joints: List<Joint>, checked: Int? = null): dittocad.model.evaluation.Problem? {
    val next = document.withJoints(joints)
    val placing = JointPlacing.of(next, { resultOf(it).evaluation }, null, Units.shown)
    checked?.let { placing.joined.problems[it] }?.let { return it }
    changeDocument(placing.withJointsPlaced())
    return null
}

/**
 * Each joint that cannot hold, as a failure, while the document is looked at whole: why, drawn at its faces as the view
 * draws them, with its removal and undo as fixes.
 */
internal fun Session.jointFailures(): List<Failure> {
    if (view.inPart || document.joints.isEmpty()) return emptyList()
    val joints = document.joints
    return joined().problems.entries.sortedBy { it.key }.mapNotNull { (index, problem) ->
        val joint = joints.getOrNull(index) ?: return@mapNotNull null
        val at = jointFacesAt(joint)
        Failure(
            Language.spoken.doesNotHold(joint.name),
            FailureWords.said(problem.message),
            at = at,
            hint = problem.remedy?.let(FailureWords::said),
            fixes = listOfNotNull(
                Fix("Remove ${joint.name}", FixRole.DELETE) { setJoints(joints.filterIndexed { other, _ -> other != index }) },
            ),
        )
    }
}

/** The middles of [joint]'s two faces as the document looked at whole draws them; an end not drawn is left out. */
internal fun Session.jointFacesAt(joint: Joint): List<Vec3> = listOf(joint.a, joint.b).mapNotNull { end ->
    view.drawing.bodiesOf(end.part).firstNotNullOfOrNull {
        view.shown.keyNamed(it.value, FaceName(end.face.value))
    }?.let { drawnMiddle(it) }
}

/** [key], a face of a part drawn while the document is looked at whole, as the part and the face's name in it. */
internal fun Session.partFaceOf(key: FaceKey) = partFaceOf(key, view.drawing)

/** [key]'s face as the face of the part [drawing] says its body is of. */
internal fun partFaceOf(key: FaceKey, drawing: Drawing) = PartFace(drawing.partOf(key.body), FaceReference(key.name.value))

/**
 * The parts placed so the links holding their places and then the joints hold, found as an evaluation ends, off the
 * interface thread, and again only where what they read changed: their [key], the joints, the links, the parts' places and
 * ids, the document's values and how each part a joint or a link names is made (each part's evaluation the same object
 * while it is). [placed] says where the links put the parts, [joined] where the joints then do; [solves] counts the
 * times they were placed.
 */
internal class JointPlacing private constructor(
    private val key: List<Any>,
    // The document as the links left its places, which the joints were placed from.
    // Its parts, of whose ids it read the order, are those it placed: placing them changes their places alone.
    private val start: Document,
    private val made: List<Evaluation>,
    val placed: PartsPlaced,
    val joined: Joined,
    val solves: Int,
) {
    fun withJointsPlaced(): Document = Joining.placing(start, joined.reached.associateWith { joined.placements.getValue(it) })

    // The links that hold parts' places, and the parts a joint or one of them names: [key]'s.
    @Suppress("UNCHECKED_CAST")
    private val links get() = key[1] as List<SnapLink>

    @Suppress("UNCHECKED_CAST")
    private val named get() = key[2] as List<PartId>

    private val namedSet: Set<PartId> by lazy { named.toHashSet() }

    // The parts whose places the links hold.
    private val heldByLinks: Set<PartId> by lazy { links.mapTo(HashSet()) { it.handle.part } }

    /**
     * Whether this placing read [key] and the parts as made in [now], each the very same evaluation; the parts' ids as it
     * read them, or those with only [came] added or taken away.
     */
    private fun reads(key: List<Any>, parts: List<Part>, now: List<Evaluation>, came: Set<PartId>?): Boolean =
        this.key == key && (came != null || sameIds(parts)) &&
            (now === made || (made.size == now.size && made.zip(now).all { (was, then) -> was === then }))

    /**
     * The parts added to the parts this placing placed or taken from them in [document], an evaluation carried on
     * ([remade] known), where no joint or link names one: found from the parts by id ([changedFrom]), never from every
     * part. Null where the parts are those it placed, or that is not known, or a joint or a link names one of them.
     */
    private fun cameOrWent(document: Document, remade: Set<PartId>?): Set<PartId>? {
        val changed = cameOrGone(document, remade) ?: return null
        val came = changed.filterTo(HashSet()) { (it in document.partsById) != (it in start.partsById) }
        return came.takeIf { parts -> parts.none { it in namedSet || it in heldByLinks } }
    }

    /**
     * Whether [document] holds the joints and links this placing read and the same parts: then it names the same parts,
     * found again from none of them.
     */
    private fun namesAsIn(document: Document): Boolean =
        document.joints === key[0] && document.parts === start.parts && document.snapLinks === start.snapLinks

    /**
     * What the links holding parts' places solve again from in [document], where it is the one this placing solved them
     * in with only some parts placed elsewhere since and [remade] made again: what they placed, and those parts.
     */
    private fun linksAgain(document: Document, writes: Notation, remade: Set<PartId>?): Pair<PartsPlaced, Set<PartId>>? {
        if (remade == null || key.last() != writes) return null
        return document.placedSince(start)?.let { moved -> placed to (moved + remade) }
    }

    /** The evaluations of the parts it names, where only [remade] may be made otherwise since and none of them is named: its own. */
    private fun madeAgain(remade: Set<PartId>?): List<Evaluation>? = made.takeIf { remade != null && remade.none { it in namedSet } }

    /**
     * The parts [start] places elsewhere than this placing's start did, with [came], added or taken away, placed again
     * with them: where they stand, or nowhere; null where that is not known.
     */
    private fun movedIn(start: Document, came: Set<PartId>?): Set<PartId>? =
        start.placedSince(this.start)?.let { if (came == null) it else it + came }

    /**
     * The parts taken from those this placing placed in [document], their joints with them and nothing else changed: the
     * links, values and notation it read, every part left standing where it stood in [start], as the links leave the
     * places, and none of the parts the joints now [named] made again. Found from the parts by id ([changedFrom]), never
     * from every part; null where anything else changed.
     */
    private fun goneFrom(document: Document, start: Document, key: List<Any>, named: List<PartId>, remade: Set<PartId>?): Set<PartId>? {
        val gone = cameOrGone(document, remade)?.takeIf { parts -> parts.none { it in document.partsById || it in heldByLinks } }
        val kept = key[1] == this.key[1] && key[3] == this.key[3] && key[4] == this.key[4]
        val placed = gone?.let { start.placedSince(this.start) }
        val readers = named.toHashSet()
        val stands = placed != null && placed.all { it in gone.orEmpty() } && links.none { it.to.part in gone.orEmpty() }
        return gone.takeIf { kept && stands && remade?.none { it in readers } == true }
    }

    /** The parts added to the parts this placing placed or taken from them in [document], found from the parts by id. */
    private fun cameOrGone(document: Document, remade: Set<PartId>?): Set<PartId>? =
        if (remade == null || document.parts.size == start.parts.size) null else document.partsById.changedFrom(start.partsById)

    /** Whether [start], [moved] from this placing's start and [came] added or taken away, stands as its start did. */
    private fun standsIn(start: Document, moved: Set<PartId>?, came: Set<PartId>?): Boolean =
        if (moved == null) came == null && start.places == this.start.places else moved.isEmpty()

    // Whether [parts] have the ids of the parts it placed, in their order: compared one by one, never listed, which made
    // a list of every part's id for each edit of one (PERF-28).
    private fun sameIds(parts: List<Part>): Boolean =
        parts === start.parts || (parts.size == start.parts.size && parts.indices.all { parts[it].id == start.parts[it].id })

    companion object {
        /**
         * [document]'s parts placed, each as [evaluationOf] gives it, a place a link holds written by [writes]; [previous]
         * kept where nothing it read changed, and carried on where only some parts were placed elsewhere since, their
         * joints' pieces alone placed again ([Joining.placedAgain]).
         */
        fun of(
            document: Document,
            evaluationOf: (PartId) -> Evaluation,
            previous: JointPlacing?,
            writes: Notation,
            remade: Set<PartId>? = null,
        ): JointPlacing {
            // The same joints, links and parts as [previous]: what they name is its, and where no part it names was made
            // again, so are their evaluations, none of them looked at (PERF-60).
            val carried = previous?.takeIf { it.namesAsIn(document) }
            val links = carried?.links ?: document.snapLinks.filter { it.handle.of == HandleOwner.Part }
            val named = carried?.named ?: (document.joints.flatMap { listOf(it.a.part, it.b.part) } + links.map { it.to.part })
                .distinct().filter { it in document.partsById }
            val made = carried?.madeAgain(remade) ?: named.map(evaluationOf)
            val parameters = document.parts.firstOrNull()?.let { evaluationOf(it.id).parameters.ofDocument }.orEmpty()
            val placed = PartPlaceSolving.solved(
                document,
                { evaluationOf(it).bodies.laidOutView() },
                { evaluationOf(it).parameters.inScope },
                writes,
                carried?.placed?.links?.takeIf { it.of === document.snapLinks } ?: PartLinks(document),
                carried?.linksAgain(document, writes, remade),
            )
            // Read as the links leave the places, which the window writes into the document: the next run reads them so.
            val start = placed.placedIn(document)
            // The notation written with last: read so ([linksAgain]).
            val key = listOf(document.joints, links, named, parameters, writes)
            val came = previous?.cameOrWent(document, remade)
            val same = previous?.takeIf {
                it.reads(key, document.parts, made, came) && (document.joints.isEmpty() || document.sameBoardGroups(it.start))
            }
            val moved = same?.movedIn(start, came)
            if (same?.standsIn(start, moved, came) == true) return same
            val bodies = { part: PartId -> evaluationOf(part).bodies.values }
            val origins = { part: PartId, element: ElementId? -> evaluationOf(part).offsetOf(element) }
            // Parts taken away with their joints: the pieces that held them alone placed again (PERF-60).
            val gone = if (same == null) previous?.goneFrom(document, start, key, named, remade) else null
            val without = gone?.let { previous?.joined?.let { was -> Joining.placedWithout(start, bodies, parameters, was, it, origins) } }
            val joined = moved?.let { Joining.placedAgain(start, bodies, parameters, same.joined, it, origins) }
                ?: without
                ?: Joining.placed(start, bodies, parameters, origins)
            return JointPlacing(key, start, made, placed, joined, (previous?.solves ?: 0) + 1)
        }
    }
}

private val JOINT: String get() = Language.spoken.joint()
private val SLIDE: String get() = Language.spoken.slideStops()
private val TURN: String get() = Language.spoken.turnStops()

// Directions this near one way are one.
private const val SQUARE = 1e-6
