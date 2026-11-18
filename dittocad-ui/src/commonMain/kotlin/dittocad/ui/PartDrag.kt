package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Joint
import dittocad.model.document.PartId
import dittocad.model.evaluation.Collisions
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.Pull
import dittocad.model.evaluation.Snapping
import dittocad.model.evaluation.patternHolding
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.Ray

/**
 * A part being dragged with the document looked at whole: [part], held at [grabbed] in its own coordinates, which
 * follows the pointer over the plane through [through], where it was grabbed as drawn, square to [facing], the view.
 * A face of it within [reach] millimetres of one it fits snaps there, and [snapped] is the joint that would hold it.
 */
internal class PartDrag(val part: PartId, var grabbed: Vec3, val through: Vec3, val facing: Vec3, val reach: Double) {
    var snapped: Joint? = null

    /** Where the pointer last met the drag's plane while the part was turned, as drawn; null while it is not turned. */
    var turnedFrom: Vec3? = null

    /** The pairs of parts, this one among them, already in each other's space as the drag began: left to pass. */
    var already: Set<Set<PartId>>? = null

    /** Whether the last step was held back, the part running into another. */
    var blocked = false
}

/**
 * A drag of the part picked whole, begun on [pick] along [ray] in a view looking along [facing], where a pixel is
 * [perPixel] millimetres at a point as drawn; null where it is not on that part, or the part is the first, which stays
 * put, or the part being edited, from which the rest are drawn.
 */
internal fun Session.partDragAt(pick: Pick?, ray: Ray, facing: Vec3, perPixel: (Vec3) -> Double? = { null }): PartDrag? {
    if (view.inPart) return null
    val key = (pick as? Pick.OnFace)?.key ?: return null
    val part = view.drawing.partOf(key.body)
    // The first part, the one being edited and a pattern's copy (placed from its source) stay where they are.
    val fixed = part == document.parts.first().id || part == seenAs || document.patternHolding(part) != null
    if (view.selection != Selection.Part(part) || fixed) return null
    val direction = ray.direction.normalized()
    val seen = ray.origin + direction * ((faceMiddle(key) - ray.origin) dot direction)
    val placements = joined().placements
    val world = (placements[seenAs] ?: Transform.IDENTITY).point(seen)
    val grabbed = (placements[part] ?: Transform.IDENTITY).inverse().point(world)
    beginGesture()
    return PartDrag(part, grabbed, seen, facing, (perPixel(seen) ?: MILLIMETRES_PER_PIXEL) * SNAP_PIXELS)
}

/** How many millimetres a pixel is at [at], as [camera] shows it in a [width] by [height] view; null where it is not seen. */
internal fun millimetresPerPixel(camera: Camera, width: Int, height: Int, at: Vec3): Double? {
    val foot = camera.project(at, width, height)?.pixel ?: return null
    val aside = camera.project(at + camera.right, width, height)?.pixel ?: return null
    return (aside - foot).length.takeIf { it > 0.0 }?.let { 1.0 / it }
}

/**
 * [drag] on to where [ray] meets its plane: the part taken as near there as its joints let it, the others as they must;
 * then, where a face of it comes within its reach of a face of another part it fits, taken onto that face (a joint
 * inferred from geometry, [Snapping]), which letting go offers.
 */
internal fun Session.dragPart(drag: PartDrag, ray: Ray, through: Boolean = false, turning: Boolean = false) {
    val across = ray.direction dot drag.facing
    if (kotlin.math.abs(across) < EDGE_ON) return
    val seen = ray.origin + ray.direction * (((drag.through - ray.origin) dot drag.facing) / across)
    val target = (joined().placements[seenAs] ?: Transform.IDENTITY).point(seen)
    val bodies = { part: PartId -> resultOf(part).evaluation.bodies.values }
    if (turning && turnPart(drag, seen, through, bodies)) return
    drag.turnedFrom = null
    val origins = { part: PartId, element: dittocad.model.document.ElementId? -> resultOf(part).evaluation.offsetOf(element) }
    val pull = Pull(drag.part, drag.grabbed, target)
    val parameters = evaluation.parameters.ofDocument
    val moved = Joining.dragged(document, bodies, parameters, pull, origins) ?: return
    val snap = Snapping.snapped(Joining.placing(document, moved), bodies, parameters, pull, drag.reach, origins)
    val next = snap?.placements ?: moved
    // Unless parts are let pass through each other, a step that runs the part into another is not taken.
    val passing = view.dragThrough || through
    val hit = if (passing) null else runsInto(drag, next, bodies)
    drag.blocked = hit != null
    val within = if (passing) passedThrough(drag, next, bodies) else emptyList()
    view.partDragSays = partDragWords(drag, snap?.joint, hit, passing, within)
    if (hit == null) {
        drag.snapped = snap?.joint
        view.partDragSnap = snap?.joint
        changeDocument(Joining.placing(document, next))
    }
}

/** The joint a part being dragged snaps to, said at the face it came to, as the drag goes on. */
internal fun Session.partDragSnapShown(): List<Annotation> = view.partDragSnap?.let { joint ->
    jointFacesAt(joint).firstOrNull()?.let { listOf(Annotation.Note(it, "Snaps: ${joint.holds.word}")) }
}.orEmpty()

/**
 * [drag]'s part, free of joints, turned about the view's direction through its middle as the pointer goes round it,
 * from where it last was to [seen]; returns whether it was one to turn. Afterwards it is held where the pointer is.
 */
private fun Session.turnPart(
    drag: PartDrag,
    seen: Vec3,
    through: Boolean,
    bodies: (PartId) -> Collection<dittocad.kernel.topology.Body>,
): Boolean {
    val held = document.joints.any { !it.holds.stops && (it.a.part == drag.part || it.b.part == drag.part) }
    val own = bodies(drag.part).takeUnless { held || it.isEmpty() } ?: return false
    val seenFrom = (joined().placements[seenAs] ?: Transform.IDENTITY)
    val at = Joining.placementOf(document, drag.part)
    val middle = own.map { it.bounds }.reduce { all, next -> all.union(next) }.center.let(at::point)
    val from = drag.turnedFrom ?: seen
    drag.turnedFrom = seen
    val axis = seenFrom.direction(drag.facing).normalized()
    val (a, b) = listOf(from, seen).map { seenFrom.point(it) - middle }.map { it - axis * (it dot axis) }
    val angle = if (a.length < EDGE_ON || b.length < EDGE_ON) 0.0 else kotlin.math.atan2((a cross b) dot axis, a dot b)
    val turned = Transform.rotation(axis, angle, middle) after at
    val next = mapOf(drag.part to turned)
    val hit = if (view.dragThrough || through) null else runsInto(drag, next, bodies)
    drag.blocked = hit != null
    view.partDragSays =
        "Turning ${document.part(drag.part).name}" to
        (hit?.let { "Stopped: runs into ${document.part(it.second).name}. $HOLD_TO_PASS" } ?: HOLD_TO_PASS)
    if (hit == null) {
        drag.grabbed = turned.inverse().point(seenFrom.point(seen))
        changeDocument(Joining.placing(document, next))
    }
    return true
}

/**
 * What the heads-up place says of [drag]: what it snaps to or the part, how a key changes what it runs into, and, passing
 * through parts, the parts it is [within].
 */
private fun Session.partDragWords(
    drag: PartDrag,
    snapped: Joint?,
    hit: Pair<PartId, PartId>?,
    passing: Boolean,
    within: List<PartId>,
): Pair<String, String> {
    val said = snapped?.let { "Snaps: ${it.holds.word}" } ?: document.part(drag.part).name
    val note = when {
        passing && within.isNotEmpty() -> "$PASSING: in ${within.joinToString(", ") { document.part(it).name }}"
        passing -> PASSING
        hit != null -> "Stopped: runs into ${document.part(hit.second).name}. $HOLD_TO_PASS"
        else -> "$HOLD_TO_PASS, Ctrl to turn"
    }
    return said to note
}

/** The parts [drag]'s step to [next] runs into each other, one it moves into another it was not already in; null for none. */
private fun Session.runsInto(
    drag: PartDrag,
    next: Map<PartId, Transform>,
    bodies: (PartId) -> Collection<dittocad.kernel.topology.Body>,
): Pair<PartId, PartId>? {
    val moving = next.filter { (part, at) -> at != Joining.placementOf(document, part) }.keys
    if (moving.isEmpty()) return null
    val meshes = collisionMeshes()
    val already = drag.already ?: Collisions.pairs(document, bodies, setOf(drag.part), meshes).also { drag.already = it }
    return Collisions.first(Joining.placing(document, next), bodies, moving, already, meshes)
}

/** The parts [drag]'s part, passing through parts, is in at [next] and was not as the drag began, in the document's order. */
private fun Session.passedThrough(
    drag: PartDrag,
    next: Map<PartId, Transform>,
    bodies: (PartId) -> Collection<dittocad.kernel.topology.Body>,
): List<PartId> {
    val meshes = collisionMeshes()
    val already = drag.already ?: Collisions.pairs(document, bodies, setOf(drag.part), meshes).also { drag.already = it }
    val found = Collisions.pairs(Joining.placing(document, next), bodies, setOf(drag.part), meshes) - already
    val others = found.flatMap { it - drag.part }.toSet()
    return document.parts.map { it.id }.filter { it in others }
}

/** The meshes the view draws each part's bodies with, for [Collisions] to find a sliver crossing between its points. */
internal fun Session.collisionMeshes() =
    Collisions.Meshes(Session.CHORD_TOLERANCE) { part, body -> resultOf(part).meshes.byBody[body]?.first }

// How near, in pixels, a face of a part dragged comes to one it fits before it snaps there; and a pixel's size where
// the view does not say.
private const val SNAP_PIXELS = 12.0
private const val MILLIMETRES_PER_PIXEL = 0.25

// What a part dragged says of passing through others, which holding Alt does while it is held.
private const val HOLD_TO_PASS = "Hold Alt to pass through parts"
private const val PASSING = "Passing through parts"

// A view this near edge-on to a drag's plane moves nothing.
private const val EDGE_ON = 1e-6
