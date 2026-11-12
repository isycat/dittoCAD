package dittocad.ui

import dittocad.constraints.Motion
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.FaceReference
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.evaluation.Joined
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.Pull
import dittocad.viewport.Annotation
import dittocad.viewport.FaceKey
import dittocad.viewport.Ray
import kotlin.math.abs

/** The document's parts placed so its joints hold, as each part is made now. */
internal fun Session.joined(): Joined = LastJoined.of(this, document)

/** How part [part] is drawn from where the part being edited is: placed where its joints put it, seen from that part. */
internal fun Session.seenFromActive(part: PartId): Transform {
    val placements = joined().placements
    val active = placements[active] ?: Transform.IDENTITY
    return active.inverse() after (placements[part] ?: Transform.IDENTITY)
}

/** The two faces picked, of two parts, while the document is looked at whole: what a joint joins. */
internal fun Session.facesToJoin(): Pair<PartFace, PartFace>? {
    if (view.inPart) return null
    val (a, b) = (view.selection as? Selection.Faces)?.faces?.takeIf { it.size == 2 } ?: return null
    val (one, other) = partFaceOf(a) to partFaceOf(b)
    return (one to other).takeIf { one.part != other.part }
}

/**
 * Two parts picked whole are held as one at their origins, their axes running the same way. Else joins the two picked faces as their shapes suggest: two flat faces mated, against each other; two round faces on
 * one axis; a round face resting on a flat one; any other two running the same way. The parts are placed so it holds at once, the first part staying put;
 * where it cannot hold, it is not kept and why is said.
 */
internal fun Session.join() {
    partsToJoin()?.let { (one, other) ->
        val origins = Joint(freeName(JOINT, document.joints.map { it.name }), PartFace.origin(one), PartFace.origin(other), JointKind.FIXED)
        setJoints(document.joints + origins, document.joints.size)?.let(::refuse) ?: view.select(Selection.Empty)
        return
    }
    val (a, b) = facesToJoin() ?: return
    val faces = (view.selection as Selection.Faces).faces
    val holds = when {
        faces.all { it.face.surface is Plane } -> JointKind.MATE
        faces.all { it.face.surface is Cylinder } -> JointKind.CONCENTRIC
        faces.any { it.face.surface is Plane } && faces.any { it.face.surface is Cylinder } -> JointKind.TANGENT
        else -> JointKind.PARALLEL
    }
    val name = freeName(JOINT, document.joints.map { it.name })
    val problem = setJoints(document.joints + Joint(name, a, b, holds), document.joints.size)
    if (problem == null) view.select(Selection.Empty) else refuse(problem)
}

/**
 * Adds stops between the two picked faces, as their shapes suggest: where the second runs square to the first, flat,
 * how far it may slide from it, from where it is to nothing; else how far apart they may turn, from where they stand to
 * a right angle or as far as they stand now. The stops are typed in the document's inspector.
 */
internal fun Session.addStops() {
    val (a, b) = facesToJoin() ?: return
    val (one, other) = (view.selection as Selection.Faces).faces
    val plane = one.face.surface as? Plane
    val along = directionOf(other)
    val slides = plane != null && along != null && (plane.frame.z cross along).length <= SQUARE
    val stops = if (slides) {
        val now = abs(checkNotNull(plane).signedDistance(faceMiddle(other)))
        Joint(freeName(SLIDE, document.joints.map { it.name }), a, b, JointKind.SLIDE_STOPS, startingSize(0.0), startingSize(now))
    } else {
        val (u, w) = directionOf(one) to along
        val now = if (u != null && w != null) kotlin.math.acos((u.normalized() dot w.normalized()).coerceIn(-1.0, 1.0)) else 0.0
        val far = Units.written.angle(maxOf(now, kotlin.math.PI / 2))
        Joint(freeName(TURN, document.joints.map { it.name }), a, b, JointKind.TURN_STOPS, Units.written.angle(0.0), far)
    }
    setJoints(document.joints + stops, document.joints.size)?.let(::refuse) ?: view.select(Selection.Empty)
}

/** The way [key] runs: a flat face's normal, a round face's axis; null for any other. */
private fun directionOf(key: FaceKey): Vec3? = when (val surface = key.face.surface) {
    is Plane -> surface.frame.z
    is Cylinder -> surface.frame.z
    else -> null
}

/**
 * Sets the document's joints to [joints] and places its parts so they hold: kept where joint [checked] holds, else left
 * as they were, its problem given back.
 */
internal fun Session.setJoints(joints: List<Joint>, checked: Int? = null): dittocad.model.evaluation.Problem? {
    val next = document.copy(joints = joints)
    val joined = LastJoined.of(this, next)
    checked?.let { joined.problems[it] }?.let { return it }
    changeDocument(Joining.placing(next, joined.placements))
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
        val at = listOf(joint.a, joint.b).mapNotNull { end ->
            view.shown.faces.firstOrNull {
                it.face.name.value == end.face.value && view.drawing.partOf(it.body) == end.part
            }?.let(::faceMiddle)
        }
        Failure(
            "${joint.name} does not hold",
            problem.message,
            at = at,
            hint = problem.remedy,
            fixes = listOfNotNull(
                Fix("Remove ${joint.name}") { setJoints(joints.filterIndexed { other, _ -> other != index }) },
                Fix("Undo") { undo() }.takeIf { canUndo },
            ),
        )
    }
}

/** [key], a face of a part drawn while the document is looked at whole, as the part and the face's name in it. */
internal fun Session.partFaceOf(key: FaceKey) = PartFace(view.drawing.partOf(key.body), FaceReference(key.face.name.value))

/**
 * The placing last found, for the drawing, the inspector and the actions to share as the view redraws: one entry, for
 * the document and the parts as made when last asked, replaced by the next. Read and written on the interface thread
 * alone.
 */
private object LastJoined {
    private var last: Pair<List<Any>, Joined>? = null

    fun of(session: Session, document: Document): Joined {
        val made = document.parts.map { session.resultOf(it.id).evaluation }
        val key = listOf(document.joints, document.places, document.parts.map { it.id }, made, session.evaluation.parameters.ofDocument)
        last?.takeIf { it.first == key }?.let { return it.second }
        val joined = Joining.placed(
            document,
            { session.resultOf(it).evaluation.bodies.values },
            session.evaluation.parameters.ofDocument,
            { part, element -> session.resultOf(part).evaluation.offsetOf(element) },
        )
        last = key to joined
        return joined
    }
}

private const val JOINT = "Joint"
private const val SLIDE = "Slide stops"
private const val TURN = "Turn stops"

// Directions this near one way are one.
private const val SQUARE = 1e-6
