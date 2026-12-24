package dittocad.kernel.blend

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.max

/** The edge not picked that this one runs on into along the same line past [end] where the faces on both its sides change there, if one does. */
internal fun CarriedChamferContext.nextPastTurn(end: Vertex): Edge? {
    if (end in joints) return null
    val out = -edge.awayFrom(end)
    return body.edges.filter { it !== edge && !it.isClosed && (it.startVertex === end || it.endVertex === end) }
        .singleOrNull { (it.awayFrom(end) - out).length <= max(smoothWithin(size, fit), body.fit / size) }
        ?.takeIf { next -> body.facesOn(next).none { it === first || it === second } }
}

/**
 * The plane a wedge that runs out at its other end stops at past [end]: where a side beside it goes on smoothly into
 * another face along a straight line there, square to that side through the line.
 */
internal fun CarriedChamferContext.rimPast(end: Vertex): Face? = if (end in joints) {
    null
} else {
    listOf(first, second).firstNotNullOfOrNull { side ->
        val normal = side.normalAt(end.position)
        side.edges.singleOrNull { rim ->
            rim !== edge && rim.curve is Line && (rim.startVertex === end || rim.endVertex === end) &&
                body.facesOn(rim).all { (it.normalAt(end.position) - normal).length <= smoothWithin(size, fit) }
        }?.let { rim ->
            val square = (normal cross rim.awayFrom(end)).normalized()
            val back = if ((square dot edge.awayFrom(end)) < 0.0) -square else square
            Face(Plane(Frame.fromZ(end.position, back)), convex, emptyList(), FaceName("$name.rim"))
        }
    }
}

/** Whether [made] keeps nothing of where a wedge was cut off past a side's rim ([rimPast]). */
internal fun CarriedChamferContext.leavesNoRim(made: Body): Boolean =
    made.faces.none { face -> face.origins.all { it.value.startsWith("$name.past.") } }
