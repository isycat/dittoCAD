package dittocad.model.evaluation

import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceConstraintKind
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sign

/**
 * Holds faces of [part] as their constraints ask, among [bodies] as they are where each constraint stands: turns the
 * face a constraint moves parallel to the one it holds to, or moves it along its normal to the distance asked. One
 * that cannot hold is [refuse]d, saying why.
 */
internal class Constraining(private val part: Part, private val tolerance: Tolerance, private val refuse: (Problem) -> Nothing) {
    /** The bodies with [definition]'s face moved or turned to hold, [distance] millimetres away for a distance. */
    fun held(definition: FaceConstraintFeature, distance: Double, bodies: Map<BodyId, Body>): Map<BodyId, Body> {
        val held = flat(definition.held, bodies.values.firstNotNullOfOrNull { it.named(definition.held) })
        val moving = bodies.filterKeys { definition.body == null || it == definition.body }
            .mapNotNull { (id, body) -> body.named(definition.moved)?.let { id to flat(definition.moved, it) } }.toMap()
        if (moving.isEmpty()) refuse(Problem("the face it moves, ${name(definition.moved)}, is not there", remedy = RESTORE))
        return moving.mapValues { (id, face) ->
            val body = bodies.getValue(id)
            when (definition.holds) {
                FaceConstraintKind.PARALLEL -> parallel(body, face, held)
                FaceConstraintKind.DISTANCE -> apart(definition, body, face, held, distance)
                FaceConstraintKind.COINCIDENT -> apart(definition, body, face, held, 0.0)
            }
        }
    }

    /** [face] of [body] turned so its plane runs parallel to [held]'s, the nearer of its two ways. */
    private fun parallel(body: Body, face: Face, held: Face): Body {
        val (normal, target) = (face.surface as Plane).frame.z to (held.surface as Plane).frame.z
        val to = if ((normal dot target) >= 0.0) target else -target
        val across = normal cross to
        if (across.length <= tolerance.angular) return body
        val axis = across.normalized()
        // About an edge of its own that runs along the turn where it has one, else about a line through its middle.
        val edge = face.edges.firstOrNull { it.curve is Line && abs(abs(it.direction() dot axis) - 1.0) <= tolerance.angular }
        val through = edge?.startVertex?.position ?: middleOf(face)
        return kernel(face, Shells.turnFace(body, face.name, Line(through, axis), acos((normal dot to).coerceIn(-1.0, 1.0)), tolerance))
    }

    /** [face] of [body] moved along its normal to lie [distance] from [held]'s plane, on the side it lies on now. */
    private fun apart(definition: FaceConstraintFeature, body: Body, face: Face, held: Face, distance: Double): Body {
        val (plane, heldPlane) = face.surface as Plane to held.surface as Plane
        val along = plane.frame.z dot heldPlane.frame.z
        if (abs(abs(along) - 1.0) > tolerance.angular) {
            refuse(
                Problem(
                    "${name(definition.moved)} is not parallel to ${name(definition.held)}, so no one distance lies between them",
                    faces = listOf(face.name, held.name),
                    remedy = "make the faces parallel first, with a parallel constraint before this one",
                ),
            )
        }
        val now = heldPlane.signedDistance(middleOf(face))
        val wanted = (if (abs(now) <= tolerance.linear) 1.0 else sign(now)) * distance
        val step = (wanted - now) / along
        if (abs(step) <= tolerance.linear) return body
        return kernel(face, Shells.moveFace(body, face.name, step, tolerance))
    }

    private fun kernel(face: Face, outcome: Outcome<Body>): Body = when (outcome) {
        is Outcome.Done -> outcome.value
        is Outcome.Failed -> refuse(
            Problem(
                "${name(FaceReference(face.name.value))} cannot hold so: ${outcome.failure.said}",
                at = outcome.failure.at,
                faces = listOf(face.name),
                remedy = "ask for less, or change what comes before it",
            ),
        )
    }

    /** [face], the one [reference] names, where it is flat; refused where it is not there or not flat. */
    private fun flat(reference: FaceReference, face: Face?): Face = when {
        face == null -> refuse(Problem("the face it holds to, ${name(reference)}, is not there", remedy = RESTORE))
        face.surface !is Plane -> refuse(
            Problem(
                "${name(reference)} is not flat: only flat faces are held to each other yet",
                faces = listOf(face.name),
                remedy = "constrain flat faces",
            ),
        )
        else -> face
    }

    private fun name(face: FaceReference) = Names.ofFace(part, face.value)
}

private fun Body.named(reference: FaceReference): Face? =
    FaceName(reference.value).let { name -> faces.firstOrNull { face -> face.name == name || name in face.origins } }

private fun middleOf(face: Face): Vec3 {
    val corners = face.edges.map { it.startVertex.position }
    return corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } / corners.size.coerceAtLeast(1).toDouble()
}

private fun dittocad.kernel.topology.Edge.direction(): Vec3 = (endVertex.position - startVertex.position).normalized()

private const val RESTORE = "constrain faces the part has, or restore the feature that made this one"
