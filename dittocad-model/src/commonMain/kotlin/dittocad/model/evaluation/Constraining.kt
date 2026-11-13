package dittocad.model.evaluation

import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cylinder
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
 * face a constraint moves parallel to the one it holds to, moves it along its normal to the distance asked, carries a
 * round face onto another's axis or to touch a face, or makes a round face the size asked. One that cannot hold is
 * [refuse]d, saying why.
 */
internal class Constraining(private val part: Part, private val tolerance: Tolerance, private val refuse: (Problem) -> Nothing) {
    /** The bodies with [definition]'s face moved or turned to hold, to [size] millimetres where it holds to a size. */
    fun held(definition: FaceConstraintFeature, size: Double, bodies: Map<BodyId, Body>): Map<BodyId, Body> {
        val held = found(definition.held, bodies.values.firstNotNullOfOrNull { it.named(definition.held) })
        val moving = bodies.filterKeys { definition.body == null || it == definition.body }
            .mapNotNull { (id, body) -> body.named(definition.moved)?.let { id to it } }.toMap()
        if (moving.isEmpty()) refuse(Problem("the face it moves, ${name(definition.moved)}, is not there", remedy = RESTORE))
        return moving.mapValues { (id, face) ->
            val body = bodies.getValue(id)
            when (definition.holds) {
                FaceConstraintKind.PARALLEL -> parallel(body, flat(face), flat(held))
                FaceConstraintKind.DISTANCE -> apart(definition, body, flat(face), flat(held), size)
                FaceConstraintKind.COINCIDENT -> apart(definition, body, flat(face), flat(held), 0.0)
                FaceConstraintKind.CONCENTRIC -> concentric(definition, body, round(face), round(held))
                FaceConstraintKind.TANGENT -> tangent(definition, body, face, held)
                FaceConstraintKind.RADIUS -> sized(body, face, size)
                FaceConstraintKind.DIAMETER -> sized(body, face, size / 2.0)
            }
        }
    }

    /** Round [face] of [body] carried across, so its axis lies on [held]'s; refused where the two axes are not parallel. */
    private fun concentric(definition: FaceConstraintFeature, body: Body, face: Face, held: Face): Body {
        val (axis, heldAxis) = (face.surface as Cylinder).frame to (held.surface as Cylinder).frame
        if (!along(axis.z, heldAxis.z)) notParallel(definition, face, held, "so no one axis runs through both")
        // Two holes of one body on one axis, the narrower running no further along it than the wider: it would lie
        // wholly inside the other, its wall hanging in the other's space (report 385).
        val (narrow, wide) = listOf(face, held).sortedBy { (it.surface as Cylinder).radius }
        fun isHole(wall: Face) = wall.edges.first().midpoint.let { at ->
            val axisOf = (wall.surface as Cylinder).frame
            wall.normalAt(at) dot across(at - axisOf.origin, axisOf.z) < 0.0
        }
        fun reach(wall: Face) = wall.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map { it dot axis.z }
        val within = reach(narrow).let { inner ->
            reach(wide).let {
                inner.min() >= it.min() - tolerance.linear &&
                    inner.max() <= it.max() + tolerance.linear
            }
        }
        val holes = isHole(face) && isHole(held)
        if (body.faces.any { it.name == held.name } && holes && within) {
            refuse(
                Problem(
                    "${name(definition.moved)} on the axis of ${name(definition.held)} would lie wholly inside the wider hole",
                    faces = listOf(face.name, held.name),
                    remedy = "hold it on another axis, or remove the narrower hole",
                ),
            )
        }
        return shifted(body, face, across(heldAxis.origin - axis.origin, axis.z))
    }

    /**
     * [face] of [body] moved to touch [held] along a line: a flat face moved along its normal to lie the radius from a
     * round face's axis, a round face carried across to lie its radius from a flat face, or from another round face's
     * side, on the side each lies on now.
     */
    private fun tangent(definition: FaceConstraintFeature, body: Body, face: Face, held: Face): Body {
        val flat = face.surface is Plane
        val round = face.surface is Cylinder
        val heldRound = held.surface is Cylinder
        return when {
            flat && heldRound -> touchingPlane(definition, body, face, held)
            round && held.surface is Plane -> touchingRound(definition, body, face, held, (face.surface as Cylinder).radius)
            round && heldRound -> touchingSide(definition, body, face, held)
            else -> refuse(
                Problem(
                    "${name(definition.moved)} and ${name(definition.held)} cannot touch along a line: one must be round",
                    faces = listOf(face.name, held.name),
                    remedy = "make a round face tangent to a flat face or to another round face",
                ),
            )
        }
    }

    /** Flat [face] moved along its normal so the axis of round [held] lies its radius from it. */
    private fun touchingPlane(definition: FaceConstraintFeature, body: Body, face: Face, held: Face): Body {
        val cylinder = held.surface as Cylinder
        val middle = middleOf(face)
        val normal = face.normalAt(middle)
        if (abs(normal dot cylinder.frame.z) > tolerance.angular) notParallel(definition, face, held, "so it cannot touch along a line")
        val now = (cylinder.frame.origin - middle) dot normal
        return moved(body, face, now - side(now) * cylinder.radius)
    }

    /** Round [face] carried across so its axis lies [radius] from flat [held], on the side it lies on now. */
    private fun touchingRound(definition: FaceConstraintFeature, body: Body, face: Face, held: Face, radius: Double): Body {
        val axis = (face.surface as Cylinder).frame
        val middle = middleOf(held)
        val normal = held.normalAt(middle)
        if (abs(normal dot axis.z) > tolerance.angular) notParallel(definition, face, held, "so it cannot touch along a line")
        val now = (axis.origin - middle) dot normal
        return shifted(body, face, normal * (side(now) * radius - now))
    }

    /** Round [face] carried straight away from or toward round [held] till their sides touch, outside each other. */
    private fun touchingSide(definition: FaceConstraintFeature, body: Body, face: Face, held: Face): Body {
        val (cylinder, heldCylinder) = face.surface as Cylinder to held.surface as Cylinder
        if (!along(cylinder.frame.z, heldCylinder.frame.z)) notParallel(definition, face, held, "so they cannot touch along a line")
        val apart = across(cylinder.frame.origin - heldCylinder.frame.origin, cylinder.frame.z)
        if (apart.length <= tolerance.linear) {
            refuse(
                Problem(
                    "${name(definition.moved)} shares its axis with ${name(definition.held)}, so no one way leads to touching",
                    faces = listOf(face.name, held.name),
                    remedy = "move one off the other's axis first",
                ),
            )
        }
        return shifted(body, face, apart.normalized() * (cylinder.radius + heldCylinder.radius - apart.length))
    }

    /**
     * Round [face] of [body] made [radius]: a fillet, found as one on any solid, made anew at it with the chain it runs on
     * into; any other round face, a hole's or a boss's wall, moved out or in from its axis, the way that takes.
     */
    private fun sized(body: Body, face: Face, radius: Double): Body {
        if (radius <= tolerance.linear) {
            refuse(Problem("a round face needs a size above nothing", faces = listOf(face.name), remedy = "ask for a size above 0"))
        }
        Rounds.roundOf(body, face.name, tolerance)?.let { fillet ->
            return if (abs(radius - fillet.radius) <=
                tolerance.linear
            ) {
                body
            } else {
                kernel(face, Rounds.resize(body, face.name, radius, tolerance))
            }
        }
        val cylinder = round(face).surface as Cylinder
        val on = face.edges.first().midpoint
        val outward = across(on - cylinder.frame.origin, cylinder.frame.z).normalized()
        // A hole's wall faces its axis, a boss's away from it: moved out, the one grows and the other narrows.
        return moved(body, face, (radius - cylinder.radius) * side(face.normalAt(on) dot outward))
    }

    private fun moved(body: Body, face: Face, step: Double): Body =
        if (abs(step) <= tolerance.linear) body else kernel(face, Shells.moveFace(body, face.name, step, tolerance))

    private fun shifted(body: Body, face: Face, by: Vec3): Body =
        if (by.length <= tolerance.linear) body else kernel(face, Shells.shiftFace(body, face.name, by, tolerance))

    private fun along(a: Vec3, b: Vec3): Boolean = (a cross b).length <= tolerance.angular

    private fun notParallel(definition: FaceConstraintFeature, face: Face, held: Face, so: String): Nothing = refuse(
        Problem(
            "${name(definition.moved)} does not run along ${name(definition.held)}, $so",
            faces = listOf(face.name, held.name),
            remedy = "turn one to run along the other first",
        ),
    )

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

    /** [face], the one [reference] names; refused where it is not there. */
    private fun found(reference: FaceReference, face: Face?): Face =
        face ?: refuse(Problem("the face it holds to, ${name(reference)}, is not there", remedy = RESTORE))

    /** [face] where it is flat; refused where it is not. */
    private fun flat(face: Face): Face = face.takeIf { it.surface is Plane } ?: refuse(
        Problem(
            "${name(FaceReference(face.name.value))} is not flat: this holds flat faces",
            faces = listOf(face.name),
            remedy = "constrain flat faces, or round faces as concentric, tangent or by their size",
        ),
    )

    /** [face] where it is round, a cylinder; refused where it is not. */
    private fun round(face: Face): Face = face.takeIf { it.surface is Cylinder } ?: refuse(
        Problem(
            "${name(FaceReference(face.name.value))} is not round: this holds round faces",
            faces = listOf(face.name),
            remedy = "pick a round face: a hole, a boss or a fillet",
        ),
    )

    private fun name(face: FaceReference) = Names.ofFace(part, face.value)
}

private fun Body.named(reference: FaceReference): Face? =
    FaceName(reference.value).let { name -> faces.firstOrNull { face -> face.name == name || name in face.origins } }

private fun middleOf(face: Face): Vec3 {
    val corners = face.edges.map { it.startVertex.position }
    return corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } / corners.size.coerceAtLeast(1).toDouble()
}

/** [v] without its part along [axis]: how far across the axis it goes. */
private fun across(v: Vec3, axis: Vec3): Vec3 = v - axis * (v dot axis)

private fun side(value: Double): Double = if (value < 0.0) -1.0 else 1.0

private fun dittocad.kernel.topology.Edge.direction(): Vec3 = (endVertex.position - startVertex.position).normalized()

private const val RESTORE = "constrain faces the part has, or restore the element that made this one"
