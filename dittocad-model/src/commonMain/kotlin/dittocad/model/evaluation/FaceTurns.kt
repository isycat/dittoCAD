package dittocad.model.evaluation

import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.Part
import kotlin.math.abs

/**
 * The bodies among [bodies] with the face [definition] names turned by [angle] radians about the straight edge it
 * shares with the face it names to turn about, on each body that has both: its surface leans, the faces round it
 * stretching or shrinking to meet it. A positive angle turns it the right-handed way about its edge run as its own loop
 * runs it. [refuse]d where it is not there, shares no straight edge with the other, or cannot lean so far.
 */
internal fun Part.turnedFaces(
    definition: FaceTurnFeature,
    angle: Double,
    bodies: Map<BodyId, Body>,
    tolerance: Tolerance,
    refuse: (Problem) -> Nothing,
): Map<BodyId, Body> {
    val name = FaceName(definition.face.value)
    val turning = bodies.filterKeys { definition.body == null || it == definition.body }.mapNotNull { (id, body) ->
        body.named(name)?.let { face -> id to (face to hingeOf(body, face, definition, refuse)) }
    }.toMap()
    if (turning.isEmpty()) {
        refuse(
            Problem(
                "the face it turns, ${Names.ofFace(this, definition.face.value)}, is not there",
                remedy = "turn a face the part has, or restore the feature that made this one",
            ),
        )
    }
    if (abs(angle) <= tolerance.angular) return turning.mapValues { (id, _) -> bodies.getValue(id) }
    return turning.mapValues { (id, turned) ->
        val (face, hinge) = turned
        // Run the way the face's own loop runs it, so a positive angle turns every face the same way out.
        val forward = face.loops.flatMap { it.coedges }.first { it.edge == hinge }.forward
        val (start, end) = hinge.startVertex.position to hinge.endVertex.position
        val line = if (forward) Line(start, (end - start).normalized()) else Line(end, (start - end).normalized())
        when (val moved = Shells.turnFace(bodies.getValue(id), face.name, line, angle, tolerance)) {
            is Outcome.Done -> moved.value
            is Outcome.Failed -> refuse(
                Problem(
                    "${Names.ofFace(this, face.name.value)} cannot turn ${definition.angle}: ${moved.failure.said}",
                    at = moved.failure.at,
                    faces = listOf(face.name),
                    remedy = "turn it by less",
                ),
            )
        }
    }
}

private fun Body.named(name: FaceName): Face? = faces.firstOrNull { face -> face.name == name || name in face.origins }

/** The straight edge [face] of [body] shares with the face [definition] turns it about; [refuse]d where there is none. */
private fun Part.hingeOf(body: Body, face: Face, definition: FaceTurnFeature, refuse: (Problem) -> Nothing): Edge =
    body.named(FaceName(definition.about.value))?.let { other -> face.edges.firstOrNull { it in other.edges && it.curve is Line } }
        ?: refuse(
            Problem(
                "${Names.ofFace(this, definition.face.value)} shares no straight edge with " +
                    "${Names.ofFace(this, definition.about.value)} to turn about",
                faces = listOf(face.name),
                remedy = "turn the face about a face it meets along a straight edge",
            ),
        )
