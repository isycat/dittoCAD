package dittocad.ui

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.PartId
import dittocad.viewport.FaceKey
import dittocad.viewport.placementOf
import kotlin.math.abs

/**
 * After part [part] is let go, the joint its faces suggest with another part's, as drawn: [snapped], the joint the drag
 * took it onto, where it was; else a flat face lying against another, facing it, where they overlap, or a round face on
 * another's axis. The nearest is offered, not made. The search runs aside, off the window's thread ([JointSearch]),
 * and its offer is shown unless another part was let go or something was picked since (owner, 2026-11-26: it froze the
 * window up to 11.8 s on the RC buggy).
 */
internal fun Session.offerJoint(part: PartId, snapped: Joint? = null) {
    if (view.inPart) return
    val asked = ++view.jointAsked
    snapped?.let {
        view.jointOffer = inferredOnAxis(it.copy(name = freeName(JOINT, document.joints.map { joint -> joint.name })))
        return
    }
    val faces = view.shown.faces.filterNot { it.body.startsWith(COLLISION) }
    val drawing = view.drawing
    val picked = view.selection
    val (mine, theirs) = faces.partition { drawing.partOf(it.body) == part }
    val joined = document.joints.flatMap { listOf(it.a, it.b) }.toSet()
    val shown = view.shown
    evaluations.runAside({ JointSearch(mine, theirs, shown::placementOf) { partFaceOf(it, drawing) !in joined } }) { search ->
        if (view.jointAsked != asked || view.selection !== picked || view.inPart) return@runAside
        val (other, one, kind) = search.best ?: return@runAside
        view.jointOffer = inferredOnAxis(Joint(freeName(JOINT, document.joints.map { it.name }), partFaceOf(other), partFaceOf(one), kind))
    }
}

/**
 * The nearest fit of a face of [mine] with a face of [theirs], one of the two [free] (not yet held by a joint), as
 * (theirs, mine, kind): the first of the nearest, in the order of [mine] then of [theirs], as weighing every pair finds
 * it. Each face's middle and reach are found once, not once a pair; flat faces are paired only where their middles are
 * near enough to lie against each other (found by where they stand along x), round faces only with round faces.
 */
internal class JointSearch(
    mine: List<FaceKey>,
    theirs: List<FaceKey>,
    /** Where each body's faces are drawn from where its volume stands ([dittocad.viewport.placementOf]). */
    placementOf: (String) -> Transform? = { null },
    free: (FaceKey) -> Boolean,
) {
    /**
     * A face with its middle and how far it reaches from it, and its place in its list: its middle and its surface's
     * axis where it is drawn, its volume read through its [placement], never copied.
     */
    private class Measured(val key: FaceKey, val at: Int, val placement: Transform?) {
        private val own = faceMiddle(key)
        val middle = placement?.point(own) ?: own
        val reach =
            key.face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.maxOfOrNull { it.distanceTo(own) } ?: 0.0
        private val frame = when (val surface = key.face.surface) {
            is Plane -> surface.frame
            is Cylinder -> surface.frame
            else -> null
        }

        /** Its flat face's normal or its round face's axis, where drawn. */
        val axis: Vec3 = frame?.z?.let { placement?.direction(it) ?: it } ?: Vec3.ZERO

        /** Its surface's origin, where drawn. */
        val origin: Vec3 = frame?.origin?.let { placement?.point(it) ?: it } ?: Vec3.ZERO

        /** [point], where drawn, in its volume's own frame. */
        fun own(point: Vec3): Vec3 = placement?.inverse()?.point(point) ?: point
    }

    /** How many pairs were weighed: what the search cost, for tests. */
    var pairsWeighed = 0
        private set

    val best: Triple<FaceKey, FaceKey, JointKind>?

    init {
        val flat = { faces: List<FaceKey> ->
            faces.withIndex().filter { it.value.face.surface is Plane }.map { Measured(it.value, it.index, placementOf(it.value.body)) }
        }
        val round = { faces: List<FaceKey> ->
            faces.withIndex().filter { it.value.face.surface is Cylinder }.map { Measured(it.value, it.index, placementOf(it.value.body)) }
        }
        var found: Triple<Measured, Measured, Pair<JointKind, Double>>? = null
        val offer = { other: Measured, one: Measured ->
            pairsWeighed++
            val fit = fitOf(other, one)
            if (fit != null && (free(other.key) || free(one.key))) {
                val was = found
                if (was == null || before(fit.second, one.at, other.at, was)) found = Triple(other, one, fit)
            }
        }
        val theirFlat = flat(theirs).sortedBy { it.middle.x }
        val widest = theirFlat.maxOfOrNull { it.reach } ?: 0.0
        for (one in flat(mine)) {
            // Flat faces lie against each other only where their middles are within reach of both and NEAR across.
            val half = NEAR + one.reach + widest
            val from = theirFlat.binarySearchBy(one.middle.x - half) { it.middle.x }.let { if (it < 0) -it - 1 else it }
            var at = from
            while (at > 0 && theirFlat[at - 1].middle.x >= one.middle.x - half) at--
            while (at < theirFlat.size && theirFlat[at].middle.x <= one.middle.x + half) {
                val other = theirFlat[at++]
                if (other.middle.distanceTo(one.middle) <= NEAR + one.reach + other.reach) offer(other, one)
            }
        }
        val theirRound = round(theirs)
        for (one in round(mine)) for (other in theirRound) offer(other, one)
        best = found?.let { (other, one, fit) -> Triple(other.key, one.key, fit.first) }
    }

    /**
     * Whether a fit [far] off, of my face [mine] and their face [their], comes before [was]: the nearer; where as near,
     * the first in the order every pair was once weighed in, mine then theirs.
     */
    private fun before(far: Double, mine: Int, their: Int, was: Triple<Measured, Measured, Pair<JointKind, Double>>): Boolean = when {
        far != was.third.second -> far < was.third.second
        mine != was.second.at -> mine < was.second.at
        else -> their < was.first.at
    }

    /** How [a] and [b] could be joined where they are, and how far they are from it; null where they are not near. */
    private fun fitOf(a: Measured, b: Measured): Pair<JointKind, Double>? {
        val (one, other) = a.key.face.surface to b.key.face.surface
        return when {
            one is Plane && other is Plane -> {
                val facing = (a.axis dot b.axis) * (if (a.key.face.forward == b.key.face.forward) 1.0 else -1.0)
                val gap = abs(one.signedDistance(a.own(b.middle)))
                val across = (b.middle - a.middle).let { it - a.axis * (it dot a.axis) }.length
                (JointKind.MATE to gap).takeIf { facing <= -ALIGNED && gap <= NEAR && across <= a.reach + b.reach }
            }
            one is Cylinder && other is Cylinder -> {
                val along = abs(a.axis dot b.axis)
                val off = (b.origin - a.origin).let { it - a.axis * (it dot a.axis) }.length
                (JointKind.CONCENTRIC to off).takeIf { along >= ALIGNED && off <= minOf(one.radius, other.radius) }
            }
            else -> null
        }
    }
}

/**
 * The joint faces [a] and [b] of two parts suggest, offered, not made: what two parts picked by their faces may be
 * joined by (owner report 625), as two faces picked would be ([join]).
 */
internal fun Session.offerJointOf(a: FaceKey, b: FaceKey) {
    if (view.inPart) return
    val (one, other) = partFaceOf(a) to partFaceOf(b)
    if (one.part == other.part) return
    view.jointOffer = inferredOnAxis(Joint(freeName(JOINT, document.joints.map { it.name }), one, other, kindOf(listOf(a, b))))
}

/** Makes the joint offered, placing the parts so it holds, or says why it cannot. */
internal fun Session.acceptJointOffer() {
    val offer = view.jointOffer ?: return
    view.jointOffer = null
    setJoints(document.joints + inferredOnAxis(offer), document.joints.size)?.let(::refuse)
}

/** The two parts picked whole while the document is looked at whole, as rows: what a joint at their origins holds. */
internal fun Session.partsToJoin(): Pair<PartId, PartId>? {
    if (view.inPart) return null
    val parts = (view.selection as? Selection.Rows)?.rows?.map { (it as? Selection.Part)?.id ?: return null } ?: return null
    return parts.takeIf { it.size == 2 && it[0] != it[1] }?.let { it[0] to it[1] }
}

private const val JOINT = "Joint"

// Faces within 3 degrees of facing one way, and this near, are near enough to be offered a joint.
private val ALIGNED = kotlin.math.cos(3.0 * kotlin.math.PI / 180.0)
private const val NEAR = 2.0

/** How two [faces] are held as their shapes suggest: flat mated, round on one axis, balls at one centre, else parallel. */
internal fun kindOf(faces: List<FaceKey>): JointKind = when {
    faces.all { it.face.surface is Plane } -> JointKind.MATE
    faces.all { it.face.surface is Cylinder } -> JointKind.CONCENTRIC
    faces.all { it.face.surface is Sphere } -> JointKind.BALL
    faces.any { it.face.surface is Plane } && faces.any { it.face.surface is Cylinder } -> JointKind.TANGENT
    else -> JointKind.PARALLEL
}

/** The parts [selection] picks whole, one or several; null where it picks anything else. */
internal fun partsIn(selection: Selection): List<PartId>? = when (selection) {
    is Selection.Part -> listOf(selection.id)
    is Selection.Rows -> selection.rows.map { (it as? Selection.Part)?.id ?: return null }
    else -> null
}

/**
 * The two faces of two parts a joint would join, the document looked at whole: two faces picked, or the faces two parts
 * picked whole were picked by (owner report 625: picking parts by their faces keeps them parts, and loses no joint).
 */
internal fun Session.facesPickedToJoin(): Pair<FaceKey, FaceKey>? {
    if (view.inPart) return null
    val faces = when (val picked = view.selection) {
        is Selection.Faces -> picked.faces
        else -> partsIn(picked)?.mapNotNull(view.wholeFacesPicked::get)?.takeIf { it.size == partsIn(picked)?.size }
    }?.takeIf { it.size == 2 } ?: return null
    return (faces[0] to faces[1]).takeIf { (a, b) -> partFaceOf(a).part != partFaceOf(b).part }
}
