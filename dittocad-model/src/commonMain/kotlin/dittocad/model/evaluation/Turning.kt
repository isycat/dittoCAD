package dittocad.model.evaluation

import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.scaled
import dittocad.kernel.topology.transformed
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceTurnFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PlaneReference
import dittocad.model.document.TurnAxis
import dittocad.model.document.VolumePlacement
import kotlin.math.abs

/**
 * Turns faces of [part] as their turn features ask, and volumes whole where their placement puts them, about lines found on the bodies,
 * among [datums] or, for a line along X, Y or Z, through its point, its coordinates as [measures] reads them from
 * [offset]; a turn that cannot be made is refused, saying why.
 */
internal class Turning(
    private val part: Part,
    private val datums: Map<FeatureId, DatumGeometry>,
    private val offset: Vec3,
    private val measures: Measures,
) {
    private fun length(expression: String, what: String) = measures.length(expression, what)

    private fun refuse(problem: Problem): Nothing = measures.refuse(problem)

    /**
     * The bodies among [bodies] with the face [definition] names turned by [angle] radians about its line, on each body
     * that has the face: its plane turns, the faces round it stretching or shrinking to meet it.
     */
    fun turned(definition: FaceTurnFeature, angle: Double, bodies: Map<BodyId, Body>, tolerance: Tolerance): Map<BodyId, Body> {
        val name = FaceName(definition.face.value)
        val turning = bodies.filterKeys { definition.body == null || it == definition.body }.mapNotNull { (id, body) ->
            body.named(name)?.let { face -> id to (face to lineOf(definition, body, face)) }
        }.toMap()
        if (turning.isEmpty()) {
            refuse(
                Problem(
                    "the face it turns, ${faceName(definition.face)}, is not there",
                    remedy = "turn a face the part has, or restore the element that made this one",
                ),
            )
        }
        if (abs(angle) <= tolerance.angular) return turning.mapValues { (id, _) -> bodies.getValue(id) }
        return turning.mapValues { (id, turned) ->
            val (face, line) = turned
            when (val moved = Shells.turnFace(bodies.getValue(id), face.name, line, angle, tolerance)) {
                is Outcome.Done -> moved.value
                is Outcome.Failed -> refuse(
                    Problem(
                        "${faceName(definition.face)} cannot turn ${definition.angle}: ${moved.failure.said}",
                        at = moved.failure.at,
                        faces = listOf(face.name),
                        remedy = "turn it by less",
                    ),
                )
            }
        }
    }

    /**
     * [made], the volumes one feature made, standing where [placement] puts them: each grown by its scale about its
     * pivot, turned by its angle about its line, found among [made] as they were made or among [linkable], and then
     * carried by its lengths; refused where one is grown that lies on a surface or a curve not yet grown in closed form.
     */
    fun placed(placement: VolumePlacement, made: Map<BodyId, Body>, linkable: Map<BodyId, Body>): Map<BodyId, Body> {
        val angle = measures.angle(placement.angle, "angle")
        val (x, y, z) = placement.by.zip(listOf("x", "y", "z")) { expression, axis -> length(expression, "move $axis") }
        val turn = if (angle == 0.0) {
            Transform.IDENTITY
        } else {
            lineAbout(placement.about, linkable + made).let { line -> Transform.rotation(line.direction, angle, line.origin) }
        }
        val motion = Transform.translation(Vec3(x, y, z)) after turn
        val reflected = placement.mirror?.let { plane ->
            val frame = frameOf(plane, linkable + made)
            val reflection = Transform.reflection(frame.origin, frame.z)
            made.mapValues { (_, body) -> body.transformed(reflection) }
        } ?: made
        return scaled(placement, reflected).mapValues { (_, body) -> body.transformed(motion) }
    }

    /** Where [plane] lies among [bodies]: a principal plane through its point, a construction plane, a flat face's, or one fixed. */
    private fun frameOf(plane: PlaneReference, bodies: Map<BodyId, Body>): Frame = when (plane) {
        is PlaneReference.Principal -> plane.origin.zip(AXES) { expression, axis -> length(expression, "mirror origin $axis") }
            .let { (x, y, z) -> frameOn(plane.plane, offset + Vec3(x, y, z)) }
        is PlaneReference.Construction -> (datums[plane.feature] as? DatumGeometry.Plane)?.frame
            ?: refuse(Problem("the construction plane it reflects in is not there", remedy = "reflect in a plane the part has"))
        is PlaneReference.Face -> (plane.link.faces(bodies).firstOrNull()?.surface as? Plane)?.frame
            ?: refuse(Problem("the face it reflects in is not there now, or is not flat", remedy = "bring the face back, or pick another"))
        is PlaneReference.Fixed -> plane.plane.frame()
    }

    /** [moving] grown by [placement]'s scale about its pivot; as they are where it is one. */
    private fun scaled(placement: VolumePlacement, moving: Map<BodyId, Body>): Map<BodyId, Body> {
        val factor = measures.number(placement.scale, "scale")
        if (factor <= 0.0) {
            refuse(Problem("a scale of ${placement.scale} turns the volumes inside out or to nothing", remedy = "scale by more than 0"))
        }
        if (factor == 1.0) return moving
        val pivot = placement.pivot.zip(AXES) { expression, axis -> length(expression, "pivot $axis") }
            .let { (x, y, z) -> offset + Vec3(x, y, z) }
        return moving.mapValues { (id, body) ->
            body.scaled(factor, pivot) ?: refuse(
                Problem(
                    "${Names.ofBody(part, id)} has blended or traced faces, which do not scale yet",
                    remedy = "scale the volumes before they are blended, or scale what they are made from",
                ),
            )
        }
    }

    /**
     * The line [about] names among [bodies], for a move that turns volumes whole: an edge run from its first vertex to
     * its last, a round face's axis, a construction line, or X, Y or Z through its point.
     */
    private fun lineAbout(about: TurnAxis, bodies: Map<BodyId, Body>): Line = when (about) {
        is TurnAxis.Edge -> lineOfEdge(about.edge, bodies) ?: refuse(
            Problem(
                "${faceName(about.edge.first)} and ${faceName(about.edge.second)} meet along no straight edge to rotate about",
                remedy = "rotate about a straight edge the part has",
            ),
        )
        is TurnAxis.OfFace -> axisOfFace(about.face, bodies) ?: refuse(
            Problem(
                "${faceName(about.face)} has no axis to rotate about",
                remedy = "rotate about the axis of a cylinder or a cone",
            ),
        )
        is TurnAxis.Construction -> (datums[about.feature] as? DatumGeometry.Line)?.let { Line(it.origin, it.direction) } ?: refuse(
            Problem("the construction line it rotates about is not there", remedy = "rotate about a construction line the part has"),
        )
        is TurnAxis.Principal -> principalLine(about)
        is TurnAxis.Fixed -> Line(
            Vec3(about.origin[0], about.origin[1], about.origin[2]),
            Vec3(about.direction[0], about.direction[1], about.direction[2]),
        )
    }

    private fun principalLine(about: TurnAxis.Principal): Line = about.origin.zip(AXES) { expression, axis ->
        length(expression, "origin $axis")
    }
        .let { (x, y, z) -> Line(offset + Vec3(x, y, z), unitAlong(about.axis)) }

    /** The line [definition] turns [face] of [body] about, run the way it names. */
    private fun lineOf(definition: FaceTurnFeature, body: Body, face: Face): Line = when (val about = definition.about) {
        is TurnAxis.Edge -> edgeLine(about, body, face)
        is TurnAxis.OfFace -> body.named(FaceName(about.face.value))?.surface.let { round ->
            when (round) {
                is Cylinder -> Line(round.frame.origin, round.frame.z)
                is Cone -> Line(round.frame.origin, round.frame.z)
                else -> refuse(
                    Problem(
                        "${faceName(about.face)} has no axis to turn about",
                        faces = listOf(face.name),
                        remedy = "turn the face about the axis of a cylinder or a cone",
                    ),
                )
            }
        }
        is TurnAxis.Construction -> (datums[about.feature] as? DatumGeometry.Line)?.let { Line(it.origin, it.direction) } ?: refuse(
            Problem(
                "the construction line ${face.name.value} turns about is not there",
                faces = listOf(face.name),
                remedy = "turn it about a construction line the part has",
            ),
        )
        is TurnAxis.Principal -> principalLine(about)
        is TurnAxis.Fixed -> Line(
            Vec3(about.origin[0], about.origin[1], about.origin[2]),
            Vec3(about.direction[0], about.direction[1], about.direction[2]),
        )
    }

    /** The straight edge [about] names; one of [face]'s own run the way its loop runs it, so a positive turn goes out. */
    private fun edgeLine(about: TurnAxis.Edge, body: Body, face: Face): Line {
        val (first, second) = body.named(FaceName(about.edge.first.value)) to body.named(FaceName(about.edge.second.value))
        val edge = first?.edges?.firstOrNull { edge -> edge.curve is Line && second?.edges?.contains(edge) == true } ?: refuse(
            Problem(
                "${faceName(about.edge.first)} and ${faceName(about.edge.second)} meet along no straight edge to turn about",
                faces = listOf(face.name),
                remedy = "turn the face about a straight edge the part has",
            ),
        )
        val (start, end) = edge.startVertex.position to edge.endVertex.position
        val forward = face.loops.flatMap { it.coedges }.firstOrNull { it.edge == edge }?.forward ?: true
        return if (forward) Line(start, (end - start).normalized()) else Line(end, (start - end).normalized())
    }

    private fun faceName(face: FaceReference) = Names.ofFace(part, face.value)
}

private fun Body.named(name: FaceName): Face? = faces.firstOrNull { face -> face.name == name || name in face.origins }

private fun unitAlong(axis: Axis): Vec3 = when (axis) {
    Axis.X -> Vec3.X
    Axis.Y -> Vec3.Y
    Axis.Z -> Vec3.Z
}

private val AXES = listOf("x", "y", "z")

/** The straight edge along which the faces [edge] names meet, among [bodies], run from its first vertex to its last. */
fun lineOfEdge(edge: EdgeReference, bodies: Map<BodyId, Body>): Line? = bodies.values.firstNotNullOfOrNull { body ->
    val second = body.named(FaceName(edge.second.value))
    body.named(FaceName(edge.first.value))?.edges?.firstOrNull { it.curve is Line && second?.edges?.contains(it) == true }
}?.let { found -> Line(found.startVertex.position, (found.endVertex.position - found.startVertex.position).normalized()) }

/** The axis of the round face [face] names, among [bodies]: a cylinder's or a cone's. */
fun axisOfFace(face: FaceReference, bodies: Map<BodyId, Body>): Line? =
    bodies.values.firstNotNullOfOrNull { body -> axisOf(body.named(FaceName(face.value))) }

/** The axis of round [face], a cylinder's or a cone's; null for any other face. */
internal fun axisOf(face: Face?): Line? = when (val round = face?.surface) {
    is Cylinder -> Line(round.frame.origin, round.frame.z)
    is Cone -> Line(round.frame.origin, round.frame.z)
    else -> null
}
