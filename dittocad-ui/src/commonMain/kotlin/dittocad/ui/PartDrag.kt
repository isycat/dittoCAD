package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Joint
import dittocad.model.document.PartId
import dittocad.model.evaluation.Collisions
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.Pull
import dittocad.model.evaluation.Snapping
import dittocad.viewport.Camera
import dittocad.viewport.Ray

/**
 * A part being dragged with the document looked at whole: [part], held at [grabbed] in its own coordinates, which
 * follows the pointer over the plane through [through], where it was grabbed as drawn, square to [facing], the view.
 * A face of it within [reach] millimetres of one it fits snaps there, and [snapped] is the joint that would hold it.
 */
internal class PartDrag(val part: PartId, val grabbed: Vec3, val through: Vec3, val facing: Vec3, val reach: Double) {
    var snapped: Joint? = null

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
    if (view.selection != Selection.Part(part) || part == document.parts.first().id || part == active) return null
    val direction = ray.direction.normalized()
    val seen = ray.origin + direction * ((faceMiddle(key) - ray.origin) dot direction)
    val placements = joined().placements
    val world = (placements[active] ?: Transform.IDENTITY).point(seen)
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
internal fun Session.dragPart(drag: PartDrag, ray: Ray, through: Boolean = false) {
    val across = ray.direction dot drag.facing
    if (kotlin.math.abs(across) < EDGE_ON) return
    val seen = ray.origin + ray.direction * (((drag.through - ray.origin) dot drag.facing) / across)
    val target = (joined().placements[active] ?: Transform.IDENTITY).point(seen)
    val bodies = { part: PartId -> resultOf(part).evaluation.bodies.values }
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
    view.partDragSays = partDragWords(drag, snap?.joint, hit, passing)
    if (hit != null) return
    drag.snapped = snap?.joint
    changeDocument(Joining.placing(document, next))
}

/** What the heads-up place says of [drag]: what it snaps to or the part, and how a key changes what it runs into. */
private fun Session.partDragWords(drag: PartDrag, snapped: Joint?, hit: Pair<PartId, PartId>?, passing: Boolean): Pair<String, String> {
    val said = snapped?.let { "Snaps: ${it.holds.word}" } ?: document.part(drag.part).name
    val note = when {
        passing -> PASSING
        hit != null -> "Stopped: runs into ${document.part(hit.second).name}. $HOLD_TO_PASS"
        else -> HOLD_TO_PASS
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
    val already = drag.already ?: Collisions.pairs(document, bodies, setOf(drag.part)).also { drag.already = it }
    return Collisions.first(Joining.placing(document, next), bodies, moving, already)
}

// How near, in pixels, a face of a part dragged comes to one it fits before it snaps there; and a pixel's size where
// the view does not say.
private const val SNAP_PIXELS = 12.0
private const val MILLIMETRES_PER_PIXEL = 0.25

// What a part dragged says of passing through others, which holding Alt does while it is held.
private const val HOLD_TO_PASS = "Hold Alt to pass through parts"
private const val PASSING = "Passing through parts"

// A view this near edge-on to a drag's plane moves nothing.
private const val EDGE_ON = 1e-6
