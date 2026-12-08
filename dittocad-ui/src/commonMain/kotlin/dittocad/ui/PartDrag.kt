package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.AssemblyId
import dittocad.model.document.Joint
import dittocad.model.document.PartId
import dittocad.model.evaluation.Collider
import dittocad.model.evaluation.Collisions
import dittocad.model.evaluation.Dragging
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.PlacedPartBoxes
import dittocad.model.evaluation.Pull
import dittocad.model.evaluation.SnapScope
import dittocad.model.evaluation.Snapping
import dittocad.model.evaluation.assembliesHolding
import dittocad.model.evaluation.assembly
import dittocad.model.evaluation.partsWithin
import dittocad.model.evaluation.patternHolding
import dittocad.viewport.Annotation
import dittocad.viewport.Camera
import dittocad.viewport.Ray

/**
 * A part being dragged with the document looked at whole: [part], held at [grabbed] in its own coordinates, which
 * follows the pointer over the plane through [through], where it was grabbed as drawn, square to [facing], the view.
 * A face of it within [reach] millimetres of one it fits snaps there, and [snapped] is the joint that would hold it.
 */
internal class PartDrag(
    val part: PartId,
    var grabbed: Vec3,
    val through: Vec3,
    val facing: Vec3,
    val reach: Double,
    /** The assembly dragged whole, every part in it with [part], where [part] lies in one inside the level open. */
    val assembly: AssemblyId? = null,
) {
    var snapped: Joint? = null

    /** What it may snap to, worked out at its first step and kept for the drag ([SnapScope]). */
    var snapScope: SnapScope? = null

    /** Its joints' solve, made at its first step and kept for the drag: each step solves the part's piece alone ([Dragging]). */
    var dragging: Dragging? = null

    /** Where the pointer last met the drag's plane while the part was turned, as drawn; null while it is not turned. */
    var turnedFrom: Vec3? = null

    /** The pairs of parts, this one among them, already in each other's space as the drag began: left to pass. */
    var already: Set<Set<PartId>>? = null

    /** What runs into what, found from the parts as the drag began: made at its first step, let go with it. */
    var collider: Collider? = null

    /** Whether the last step was held back, the part running into another. */
    var blocked = false

    /** Whether it has moved yet: a press let go where it went down is a click, and begins no drag. */
    var begun = false
}

/**
 * A drag of the part picked whole whose face [pick] is, the face under the pointer, or of the assembly picked whole that
 * holds it (report 578), begun along [ray] in a view looking along [facing], where a pixel is [perPixel]
 * millimetres at a point as drawn; null within a part, on anything not picked (the view orbits), or on a pattern's copy.
 */
internal fun Session.partDragAt(pick: Pick?, ray: Ray, facing: Vec3, perPixel: (Vec3) -> Double? = { null }): PartDrag? {
    if (view.inPart) return null
    val key = (pick as? Pick.OnFace)?.key ?: return null
    val part = view.drawing.partOf(key.body)
    // Only what is picked is dragged: a press on anything else is the view's, which orbits as it always has. The part
    // picked whole is dragged alone; an assembly picked whole holding it, whole (report 578).
    val assembly = (view.selection as? Selection.Assembly)?.id?.takeIf { it in document.assembliesHolding(part) }
    // A pattern's copy is placed from its source; every other part moves, the first and the one opened too (report 654).
    val picked = assembly != null || view.selection == Selection.Part(part)
    if (!picked || document.patternHolding(part) != null) return null
    val direction = ray.direction.normalized()
    val seen = ray.origin + direction * ((drawnMiddle(key) - ray.origin) dot direction)
    val placements = joined().placements
    val world = viewFrame().point(seen)
    val grabbed = (placements[part] ?: Transform.IDENTITY).inverse().point(world)
    // The drag begins as it first moves (dragPart): a click on a part picked makes nothing anew, as a drag's steps are
    // drawn apart from the model at rest.
    return PartDrag(part, grabbed, seen, facing, (perPixel(seen) ?: MILLIMETRES_PER_PIXEL) * SNAP_PIXELS, assembly)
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
    if (!drag.begun) {
        drag.begun = true
        beginGesture()
    }
    // What is dragged is picked, as it would be clicked.
    val picked = drag.assembly?.let(Selection::Assembly) ?: Selection.Part(drag.part)
    if (view.selection != picked) view.select(picked)
    val seen = ray.origin + ray.direction * (((drag.through - ray.origin) dot drag.facing) / across)
    val target = viewFrame().point(seen)
    if (drag.assembly !=
        null
    ) {
        dragAssembly(drag, seen, view.dragThrough || through, turning)
    } else {
        dragAlone(drag, seen, target, through, turning)
    }
}

/** [drag]'s joints' solve, made at its first step from whether the joints held as the last drag began ([Dragging]). */
private fun Session.draggingOf(
    drag: PartDrag,
    bodies: (PartId) -> Collection<dittocad.model.evaluation.Volume>,
    parameters: Map<String, dittocad.code.units.Quantity>,
    origins: (PartId, dittocad.model.document.ElementId?) -> Vec3,
): Dragging =
    drag.dragging ?: Dragging(document, bodies, parameters, drag.part, origins, evaluated.parts, keptPieces).also { drag.dragging = it }

/** [drag]'s part alone, to [target], where the pointer is [seen] on the drag's plane, or turned while [turning]. */
private fun Session.dragAlone(drag: PartDrag, seen: Vec3, target: Vec3, through: Boolean, turning: Boolean) {
    val bodies = { part: PartId -> resultOf(part).evaluation.bodies.values }
    if (turning && turnPart(drag, seen, through, bodies)) return
    drag.turnedFrom = null
    val origins = { part: PartId, element: dittocad.model.document.ElementId? -> resultOf(part).evaluation.offsetOf(element) }
    val pull = Pull(drag.part, drag.grabbed, target)
    val parameters = evaluation.parameters.ofDocument
    val dragging = draggingOf(drag, bodies, parameters, origins)
    val scope = drag.snapScope ?: SnapScope(document, bodies, drag.part, placedBoxes()).also { drag.snapScope = it }
    val moved = dragging.step(document, pull)
    val snap = moved?.let {
        Snapping.snapped(Joining.placing(document, it), bodies, parameters, pull, drag.reach, origins, scope, dragging)
    }
    // What the joints' pieces answered as the drag began, for the next drag to start from.
    keptPieces = dragging.heldPieces ?: keptPieces
    val next = snap?.placements ?: moved ?: return
    // Unless parts are let pass through each other, a step that runs the part into another is not taken.
    val passing = view.dragThrough || through
    val hit = if (passing) null else runsInto(drag, next, bodies)
    drag.blocked = hit != null
    val within = if (passing) passedThrough(drag, next, bodies) else emptyList()
    view.partDragSays = partDragWords(drag, snap?.joint, hit, passing, within)
    if (hit == null) {
        drag.snapped = snap?.joint
        view.partDragSnap = snap?.joint
        placeDragged(drag, next)
    }
}

/**
 * [drag]'s [assembly] carried whole, every part in it as one, the part grabbed held under the pointer at [target]: its
 * parts' places moved together, as a part's are, so what holds them to each other holds as it did. A step that runs one
 * of them into a part outside it is not taken, unless they [pass]. Held by a joint to a part outside it, it stays.
 */
private fun Session.dragAssembly(drag: PartDrag, seen: Vec3, pass: Boolean, turning: Boolean) {
    val assembly = checkNotNull(drag.assembly)
    val bodies = { part: PartId -> resultOf(part).evaluation.bodies.values }
    val inside = document.partsWithin(assembly).map { it.id }.toSet()
    val name = document.assembly(assembly).name
    val holder = document.joints.firstOrNull { !it.holds.stops && ((it.a.part in inside) != (it.b.part in inside)) }
    if (holder != null) {
        view.partDragSays = name to Language.spoken.joinedToAPartOutsideIt()
        return
    }
    // Moved where the pointer is, or, with Ctrl held, turned about the view's direction through its middle as a part is.
    val motion = if (turning) turnOf(drag, inside, seen, bodies) else movedTo(drag, seen)
    val next = inside.associateWith { motion after Joining.placementOf(document, it) }
    val hit = if (pass) null else runsIntoOutside(drag, inside, next, bodies)
    drag.blocked = hit != null
    view.partDragSays = name to (hit?.let { Language.spoken.stoppedRunsInto(document.part(it.second).name, HOLD_TO_PASS) } ?: HOLD_TO_PASS)
    if (hit == null) {
        placeDragged(drag, next)
        // Held where the pointer is, however it turned.
        drag.grabbed = Joining.placementOf(document, drag.part).inverse().point(viewFrame().point(seen))
    }
}

/** The shift taking the point [drag] holds to where the pointer is, [seen]; it stops turning. */
private fun Session.movedTo(drag: PartDrag, seen: Vec3): Transform {
    drag.turnedFrom = null
    return Transform.translation(viewFrame().point(seen) - Joining.placementOf(document, drag.part).point(drag.grabbed))
}

/** The turn about the view's direction through the middle of [inside] that goes round with the pointer from where it was to [seen]. */
private fun Session.turnOf(
    drag: PartDrag,
    inside: Set<PartId>,
    seen: Vec3,
    bodies: (PartId) -> Collection<dittocad.model.evaluation.Volume>,
): Transform {
    // The middle of its volumes' middles, where they stand.
    val middles = inside.flatMap { part -> bodies(part).map { Joining.placementOf(document, part).point(it.bounds.center) } }
    if (middles.isEmpty()) return Transform.IDENTITY
    val middle = middles.reduce { sum, next -> sum + next } / middles.size.toDouble()
    val from = drag.turnedFrom ?: seen
    drag.turnedFrom = seen
    val seenFrom = viewFrame()
    val axis = seenFrom.direction(drag.facing).normalized()
    val (a, b) = listOf(from, seen).map { seenFrom.point(it) - middle }.map { it - axis * (it dot axis) }
    val angle = if (a.length < EDGE_ON || b.length < EDGE_ON) 0.0 else kotlin.math.atan2((a cross b) dot axis, a dot b)
    return Transform.rotation(axis, angle, middle)
}

/**
 * The first pair, a part of [inside] and one outside it, that the step to [next] runs into each other, of those not
 * already in each other's space as the drag began; null for none. Parts moving together never run into each other, so
 * their own pairs are never looked at: an assembly of hundreds of parts starts its drag at once.
 */
private fun Session.runsIntoOutside(
    drag: PartDrag,
    inside: Set<PartId>,
    next: Map<PartId, Transform>,
    bodies: (PartId) -> Collection<dittocad.model.evaluation.Volume>,
): Pair<PartId, PartId>? {
    val collider = colliderOf(drag, bodies)
    val already = drag.already ?: run {
        val together = inside.flatMap { one -> inside.filter { it != one }.map { setOf(one, it) } }.toSet()
        together + collider.pairs(document, inside)
    }.also { drag.already = it }
    return collider.first(Joining.placing(document, next), inside, already)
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
    bodies: (PartId) -> Collection<dittocad.model.evaluation.Volume>,
): Boolean {
    val held = document.joints.any { !it.holds.stops && (it.a.part == drag.part || it.b.part == drag.part) }
    val own = bodies(drag.part).takeUnless { held || it.isEmpty() } ?: return false
    val seenFrom = viewFrame()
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
        (hit?.let { Language.spoken.stoppedRunsInto(document.part(it.second).name, HOLD_TO_PASS) } ?: HOLD_TO_PASS)
    if (hit == null) {
        drag.grabbed = turned.inverse().point(seenFrom.point(seen))
        placeDragged(drag, next)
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
        hit != null -> Language.spoken.stoppedRunsInto2(document.part(hit.second).name, HOLD_TO_PASS)
        else -> Language.spoken.ctrlToTurn(HOLD_TO_PASS)
    }
    return said to note
}

/** The parts [drag]'s step to [next] runs into each other, one it moves into another it was not already in; null for none. */
private fun Session.runsInto(
    drag: PartDrag,
    next: Map<PartId, Transform>,
    bodies: (PartId) -> Collection<dittocad.model.evaluation.Volume>,
): Pair<PartId, PartId>? {
    val moving = next.filter { (part, at) -> at != Joining.placementOf(document, part) }.keys
    if (moving.isEmpty()) return null
    val collider = colliderOf(drag, bodies)
    val already = drag.already ?: collider.pairs(document, setOf(drag.part)).also { drag.already = it }
    return collider.first(Joining.placing(document, next), moving, already)
}

/** The parts [drag]'s part, passing through parts, is in at [next] and was not as the drag began, in the document's order. */
private fun Session.passedThrough(
    drag: PartDrag,
    next: Map<PartId, Transform>,
    bodies: (PartId) -> Collection<dittocad.model.evaluation.Volume>,
): List<PartId> {
    val collider = colliderOf(drag, bodies)
    val already = drag.already ?: collider.pairs(document, setOf(drag.part)).also { drag.already = it }
    val found = collider.pairs(Joining.placing(document, next), setOf(drag.part)) - already
    return collider.inOrder(found.flatMap { it - drag.part })
}

/** [drag]'s [Collider], made from the document as it is at the drag's first step. */
private fun Session.colliderOf(drag: PartDrag, bodies: (PartId) -> Collection<dittocad.model.evaluation.Volume>): Collider =
    drag.collider ?: Collider(document, bodies, collisionMeshes(), placedBoxes()).also { drag.collider = it }

/** The parts of [next] placed there, a step of [drag]: its collider told which have moved from where it found them. */
private fun Session.placeDragged(drag: PartDrag, next: Map<PartId, Transform>) {
    drag.collider?.placing(next.keys)
    changeDocument(Joining.placing(document, next))
}

/**
 * The parts' boxes where the document places them, round their volumes as last evaluated: found again only for the
 * parts placed otherwise or made anew since they were last asked for ([PlacedPartBoxes]), so a drag begins for the
 * cost of what changed since the last.
 */
internal fun Session.placedBoxes(): PlacedPartBoxes =
    PlacedPartBoxes.of(document, { resultOf(it).evaluation.bodies.values }, { resultOf(it).evaluation }, evaluated.parts, keptBoxes)
        .also { keptBoxes = it }

/** The meshes the view draws each part's bodies with, for [Collisions] to find where they cross. */
internal fun Session.collisionMeshes() =
    Collisions.Meshes(Session.CHORD_TOLERANCE) { part, body -> resultOf(part).meshes.byBody[body]?.first }

// How near, in pixels, a face of a part dragged comes to one it fits before it snaps there; and a pixel's size where
// the view does not say.
private const val SNAP_PIXELS = 12.0
private const val MILLIMETRES_PER_PIXEL = 0.25

// What a part dragged says of passing through others, which holding Alt does while it is held.
private val HOLD_TO_PASS: String get() = Language.spoken.holdAltToPassThroughParts()
private val PASSING: String get() = Language.spoken.passingThroughParts()

// A view this near edge-on to a drag's plane moves nothing.
private const val EDGE_ON = 1e-6
