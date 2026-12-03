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
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PlaneReference
import dittocad.model.document.RotationAxis
import kotlin.math.abs

/**
 * Turns faces of [part] as their turn features ask, about lines found on the bodies, among [datums] or, for a line along
 * X, Y or Z, through its point, its coordinates as [measures] reads them where the scope stands, [place]; and stands
 * volumes whole where their feature's location and rotation put them. What cannot be made is refused, saying why.
 */
internal class Turning(
    private val part: Part,
    private val datums: Map<FeatureId, DatumGeometry>,
    private val place: Transform,
    private val measures: Measures,
) {
    private fun length(expression: String, what: String) = measures.length(expression, what)

    private fun refuse(problem: Problem): Nothing = measures.refuse(problem)

    /** [made] with the turns of faces folded into [feature] applied, one after another, as it is made (owner report 616). */
    fun folded(feature: Feature, made: Map<BodyId, Body>, tolerance: Tolerance): Map<BodyId, Body> =
        rotated(feature.faceRotations, located(feature.faceLocations, made, tolerance), tolerance)

    /**
     * [made] with the face each of [locations] names carried whole by it, read in the scope's own coordinates, one after
     * another: the faces round it stretch or shrink to meet it.
     */
    fun located(locations: List<FaceLocation>, made: Map<BodyId, Body>, tolerance: Tolerance): Map<BodyId, Body> =
        locations.fold(made) { so, location ->
            val (x, y, z) = location.location.zip(AXES) { expression, axis -> length(expression, "face location $axis") }
            val by = place.direction(Vec3(x, y, z))
            val name = FaceName(location.face.value)
            val moving = so.filterKeys { location.body == null || it == location.body }.filterValues { it.named(name) != null }
            if (moving.isEmpty()) {
                refuse(Problem("the face it moves${FaceLetters.gone(part, location.face.value)} is not there", remedy = RESTORE_FACE))
            }
            if (by.length <= tolerance.linear) return@fold so
            so + moving.mapValues { (_, body) ->
                val face = checkNotNull(body.named(name))
                when (val moved = Shells.shiftFace(body, face.name, by, tolerance)) {
                    is Outcome.Done -> moved.value
                    is Outcome.Failed -> refuse(
                        Problem(
                            "${faceName(location.face)} cannot move so: ${moved.failure.said}",
                            at = moved.failure.at,
                            faces = listOf(face.name),
                            remedy = "move it less far",
                        ),
                    )
                }
            }
        }

    /** [made] with each of [rotations] applied, one after another. */
    fun rotated(rotations: List<FaceRotation>, made: Map<BodyId, Body>, tolerance: Tolerance): Map<BodyId, Body> =
        rotations.fold(made) { so, turn -> so + turned(turn, measures.angle(turn.angle, "angle"), so, tolerance) }

    /**
     * The bodies among [bodies] with the face [definition] names turned by [angle] radians about its line, on each body
     * that has the face: its plane turns, the faces round it stretching or shrinking to meet it.
     */
    fun turned(definition: FaceRotation, angle: Double, bodies: Map<BodyId, Body>, tolerance: Tolerance): Map<BodyId, Body> {
        val name = FaceName(definition.face.value)
        val turning = bodies.filterKeys { definition.body == null || it == definition.body }.mapNotNull { (id, body) ->
            body.named(name)?.let { face -> id to (face to lineOf(definition, body, face)) }
        }.toMap()
        if (turning.isEmpty()) {
            refuse(
                Problem(
                    "the face it turns${FaceLetters.gone(part, definition.face.value)} is not there",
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
     * [made], the volumes [feature] made, standing where it puts them ([Located]): reflected in its mirror plane, found
     * among [linkable] or [made] as they were made, where it names one; grown by its scale about its origin; then its
     * origin taken to its location and turned by its rotation through it, all read where its scope stands. Refused where
     * one is grown that lies on a surface or a curve not yet grown in closed form.
     */
    fun placed(feature: Feature, made: Map<BodyId, Body>, linkable: Map<BodyId, Body>): Map<BodyId, Body> {
        fun lengths(written: List<String>, what: String) = written.zip(AXES) { expression, axis -> length(expression, "$what $axis") }
            .let { (x, y, z) -> Vec3(x, y, z) }
        val location = lengths(feature.location, "location")
        val origin = lengths(feature.origin, "origin")
        val rotation = feature.rotation.zip(AXES) { expression, axis -> measures.angle(expression, "rotation $axis") }
            .let { (a, b, c) -> Vec3(a, b, c) }
        val motion = place after Locating.transformOf(location, rotation, origin) after place.inverse()
        val reflected = feature.mirroredIn?.let { plane ->
            val frame = frameOf(plane, linkable + made)
            val reflection = Transform.reflection(frame.origin, frame.z)
            made.mapValues { (_, body) -> body.transformed(reflection) }
        } ?: made
        return scaled(feature.scale, place.point(origin), reflected).mapValues { (_, body) -> body.transformed(motion) }
    }

    /** [made] with [feature]'s face turns folded in, then standing where its location and rotation put it. */
    fun made(feature: Feature, made: Map<BodyId, Body>, tolerance: Tolerance, linkable: Map<BodyId, Body>): Map<BodyId, Body> =
        standing(feature, folded(feature, made, tolerance), linkable)

    /**
     * [made] with the volumes [feature] makes standing where its location and rotation put them, at its own step: what
     * follows adds to them or cuts from them where they stand, and a cutter left where it is cuts them only where they
     * meet it there (owner report 662).
     */
    private fun standing(feature: Feature, made: Map<BodyId, Body>, linkable: Map<BodyId, Body>): Map<BodyId, Body> {
        if (!feature.moved) return made
        val own = made.filterKeys { it.creator == feature.id }.takeIf { it.isNotEmpty() } ?: return made
        return made + placed(feature, own, linkable)
    }

    /** [tool], the volume [feature] cuts, adds or intersects with, standing where its own location and rotation put it. */
    fun acting(feature: Feature, tool: Body, linkable: Map<BodyId, Body>): Body =
        if (feature.moved) placed(feature, mapOf(BodyId.of(feature.id) to tool), linkable).values.single() else tool

    /** Where [plane] lies among [bodies]: a principal plane through its point, a construction plane, a flat face's, or one fixed. */
    private fun frameOf(plane: PlaneReference, bodies: Map<BodyId, Body>): Frame = when (plane) {
        is PlaneReference.Principal -> plane.origin.zip(AXES) { expression, axis -> length(expression, "mirror origin $axis") }
            .let { (x, y, z) -> frameOn(plane.plane, Vec3(x, y, z)).transformed(place) }
        is PlaneReference.Construction -> (datums[plane.feature] as? DatumGeometry.Plane)?.frame
            ?: refuse(Problem("the construction plane it reflects in is not there", remedy = "reflect in a plane the part has"))
        is PlaneReference.Face -> (plane.link.faces(bodies).firstOrNull()?.surface as? Plane)?.frame
            ?: refuse(Problem("the face it reflects in is not there now, or is not flat", remedy = "bring the face back, or pick another"))
        is PlaneReference.Fixed -> plane.plane.frame().transformed(place)
    }

    /** [moving] grown [scale] times about [pivot]; as they are where it is one. */
    private fun scaled(scale: String, pivot: Vec3, moving: Map<BodyId, Body>): Map<BodyId, Body> {
        val factor = measures.number(scale, "scale")
        if (factor <= 0.0) {
            refuse(Problem("a scale of $scale turns the volumes inside out or to nothing", remedy = "scale by more than 0"))
        }
        if (factor == 1.0) return moving
        return moving.mapValues { (id, body) ->
            body.scaled(factor, pivot) ?: refuse(
                Problem(
                    "${Names.ofBody(part, id)} has a face ruled between two curves that do not scale alike yet",
                    remedy = "scale the volumes before they are blended, or scale what they are made from",
                ),
            )
        }
    }

    private fun principalLine(about: RotationAxis.Principal): Line = about.origin.zip(AXES) { expression, axis ->
        length(expression, "origin $axis")
    }
        .let { (x, y, z) -> Line(place.point(Vec3(x, y, z)), place.direction(unitAlong(about.axis))) }

    /** The line [definition] turns [face] of [body] about, run the way it names. */
    private fun lineOf(definition: FaceRotation, body: Body, face: Face): Line = when (val about = definition.about) {
        is RotationAxis.Edge -> edgeLine(about, body, face)
        is RotationAxis.OfFace -> body.named(FaceName(about.face.value))?.surface.let { round ->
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
        is RotationAxis.Construction -> (datums[about.feature] as? DatumGeometry.Line)?.let { Line(it.origin, it.direction) } ?: refuse(
            Problem(
                "the construction line ${face.name.value} turns about is not there",
                faces = listOf(face.name),
                remedy = "turn it about a construction line the part has",
            ),
        )
        is RotationAxis.Principal -> principalLine(about)
        is RotationAxis.OwnAxis -> ownAxisLine(about, body, face)
        // Written in the scope's own coordinates, so it goes where the element it is made in goes (owner report 653).
        is RotationAxis.Fixed -> Line(
            place.point(Vec3(about.origin[0], about.origin[1], about.origin[2])),
            place.direction(Vec3(about.direction[0], about.direction[1], about.direction[2])),
        )
    }

    /** The axis of the flat face [about] names, in its plane, through the middle of its corners. */
    private fun ownAxisLine(about: RotationAxis.OwnAxis, body: Body, face: Face): Line {
        val own = body.named(FaceName(about.face.value))
        val plane = own?.surface as? Plane ?: refuse(
            Problem(
                "${faceName(about.face)} is not flat, so it has no axes of its own",
                faces = listOf(face.name),
                remedy = "rotate it about an edge",
            ),
        )
        return Line(middleOf(own), (if (about.which == 0) plane.frame.x else plane.frame.y).normalized())
    }

    /** The straight edge [about] names; one of [face]'s own run the way its loop runs it, so a positive turn goes out. */
    private fun edgeLine(about: RotationAxis.Edge, body: Body, face: Face): Line {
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

    // A face there as a failure names it: by its name in the model, named as a user calls it as the evaluation says it.
    private fun faceName(face: FaceReference) = face.value
}

private fun Body.named(name: FaceName): Face? = faceNamed(name)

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

/** The middle of [face]'s corners, as its rings stand. */
fun middleOf(face: Face): Vec3 {
    val corners = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.distinct()
    return corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } * (1.0 / corners.size.coerceAtLeast(1))
}

/** The axis of its own [about] names, among [bodies]: in the flat face's plane, through the middle of its corners. */
fun ownAxisOf(about: RotationAxis.OwnAxis, bodies: Map<BodyId, Body>): Line? = bodies.values.firstNotNullOfOrNull { body ->
    body.named(FaceName(about.face.value))?.let { face ->
        (face.surface as? Plane)?.frame?.let { frame -> Line(middleOf(face), (if (about.which == 0) frame.x else frame.y).normalized()) }
    }
}

private const val RESTORE_FACE = "move a face the part has, or restore the element that made this one"
