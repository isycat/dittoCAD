package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.PartId
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.Pull
import dittocad.viewport.Ray

/**
 * A part being dragged with the document looked at whole: [part], held at [grabbed] in its own coordinates, which
 * follows the pointer over the plane through [through], where it was grabbed as drawn, square to [facing], the view.
 */
internal class PartDrag(val part: PartId, val grabbed: Vec3, val through: Vec3, val facing: Vec3)

/**
 * A drag of the part picked whole, begun on [pick] along [ray] in a view looking along [facing]; null where it is not on
 * that part, or the part is the first, which stays put, or the part being edited, from which the rest are drawn.
 */
internal fun Session.partDragAt(pick: Pick?, ray: Ray, facing: Vec3): PartDrag? {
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
    return PartDrag(part, grabbed, seen, facing)
}

/** [drag] on to where [ray] meets its plane: the part taken as near there as its joints let it, the others as they must. */
internal fun Session.dragPart(drag: PartDrag, ray: Ray) {
    val across = ray.direction dot drag.facing
    if (kotlin.math.abs(across) < EDGE_ON) return
    val seen = ray.origin + ray.direction * (((drag.through - ray.origin) dot drag.facing) / across)
    val target = (joined().placements[active] ?: Transform.IDENTITY).point(seen)
    val moved = Joining.dragged(
        document,
        { resultOf(it).evaluation.bodies.values },
        evaluation.parameters.ofDocument,
        Pull(drag.part, drag.grabbed, target),
        { part, element -> resultOf(part).evaluation.offsetOf(element) },
    ) ?: return
    changeDocument(Joining.placing(document, moved))
}

// A view this near edge-on to a drag's plane moves nothing.
private const val EDGE_ON = 1e-6
