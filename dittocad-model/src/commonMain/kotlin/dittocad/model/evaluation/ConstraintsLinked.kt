package dittocad.model.evaluation

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceConstraintKind
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceRotation
import dittocad.model.document.Feature
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.RotationAxis
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.document.standsIn
import kotlin.math.abs
import kotlin.math.acos

/**
 * Faces constrained to faces, kept as elements of their own before format 126, as they are now (Model: links): each an
 * extension or cut of its face holding what the constraint did to it, by as far as it moved it or as much as it turned it,
 * and a link, made as snapping makes one, that goes on doing so. In another's plane or at a distance from it: the arrow
 * of the extension or cut linked to the other face, standing the distance off it (format 124). Parallel: the face's
 * rotation linked to the other face's. Concentric and tangent: the face's location linked so a point of it lies on a
 * place of the other. A radius or diameter, which is no link: the extension or cut of the wall by as far as it moved it,
 * or a fillet's own radius. The part is made as it was.
 */
internal class ConstraintsLinked(private val part: Part, private val evaluation: Evaluation, private val from: Int) {
    /** The part with each such constraint made so, and the links that keep them. */
    fun linked(): Pair<Part, List<SnapLink>> {
        val links = mutableListOf<SnapLink>()
        var next = part
        part.features.forEach { feature ->
            val constraint = feature.definition as? FaceConstraintFeature ?: return@forEach
            if (from >= LINKS_AT_DISTANCE && constraint.holds in AT_DISTANCE) return@forEach
            val made = if (feature.suppressed || feature.link != null) null else madeOf(feature, constraint)
            next = when (made) {
                // One that did nothing, suppressed or failing, leaves the face as it was: it goes.
                null -> next.copy(features = next.features.filter { it.id != feature.id })
                is Made.Row -> next.updating(feature.id) { it.copy(definition = made.move) }.also { links += made.links }
                is Made.Fillet -> next.copy(features = next.features.filter { it.id != feature.id })
                    .updating(made.blend) { it.copy(definition = (it.definition as BlendFeature).copy(size = made.size)) }
            }
        }
        return next to links
    }

    private sealed interface Made {
        data class Row(val move: FaceMoveFeature, val links: List<SnapLink>) : Made

        data class Fillet(val blend: dittocad.model.document.FeatureId, val size: String) : Made
    }

    /**
     * What [constraint], of [feature], did: it took [was] to [now], constrained to [held], in a scope whose
     * coordinates [own] carries the part's into.
     */
    private class Case(
        val feature: Feature,
        val constraint: FaceConstraintFeature,
        val was: Seen,
        val now: Seen,
        val held: Pair<BodyId, Seen>?,
        val own: Transform,
    ) {
        /** The handle of the face's own place named [names], held from [from] off its origin. */
        fun handle(partId: dittocad.model.document.PartId, names: List<String>, from: List<Double> = emptyList()) =
            SnappedHandle(partId, HandleOwner.Face(constraint.moved, constraint.body), names, from)
    }

    private fun madeOf(feature: Feature, constraint: FaceConstraintFeature): Made? {
        val (_, was, now) = facesOf(feature, constraint) ?: return null
        val held = evaluation.bodies.entries.firstNotNullOfOrNull { (id, volume) ->
            volume.solid.named(FaceName(constraint.held.value))?.let { id to Seen(it, volume) }
        }
        val place = evaluation.frames[part.standsIn(feature)] ?: Transform.IDENTITY
        val case = Case(feature, constraint, was, now, held, place.inverse())
        return when (constraint.holds) {
            FaceConstraintKind.DISTANCE, FaceConstraintKind.COINCIDENT -> held?.let { atDistance(case, it) }
            FaceConstraintKind.PARALLEL -> held?.let { parallel(case, it) }
            FaceConstraintKind.CONCENTRIC -> held?.let { concentric(case, it) }
            FaceConstraintKind.TANGENT -> held?.let { if (now.face.surface is Plane) flatTangent(case, it) else roundTangent(case, it) }
            FaceConstraintKind.RADIUS, FaceConstraintKind.DIAMETER -> wallSized(case) ?: filletSized(case)
        }
    }

    /** A flat face in another's plane or at a distance from it: the extension or cut by as far, its arrow linked so. */
    private fun atDistance(case: Case, held: Pair<BodyId, Seen>): Made? {
        val out = case.now.out
        val middle = case.now.middle
        val onHeld = middle - out * ((middle - held.second.middle) dot out)
        val anchor = facePointAt(part.id, held.first, held.second.face, onHeld, evaluation.bodies.laidOutView()) ?: return null
        // How far the face stands off the one it is constrained to, along its arrow, its outward normal: its own distance.
        val offset = when {
            case.constraint.holds == FaceConstraintKind.COINCIDENT -> ""
            ((middle - onHeld) dot out) < 0.0 -> "-(${case.constraint.distance})"
            else -> case.constraint.distance
        }
        return arrowLinked(case, (middle - case.was.middle) dot out, anchor, offset)
    }

    private fun arrowLinked(case: Case, by: Double, anchor: Anchor, offset: String): Made {
        val move = FaceMoveFeature(case.constraint.moved, lengthWritten(round(by)), case.constraint.body)
        return Made.Row(move, listOf(SnapLink(SnappedHandle(part.id, HandleOwner.Feature(case.feature.id), listOf(ARROW)), anchor, offset)))
    }

    /** A flat face turned parallel to another: the face's rotation, as the constraint turned it, linked to the other's. */
    private fun parallel(case: Case, held: Pair<BodyId, Seen>): Made? {
        val normal = (case.was.surface as? Plane)?.frame?.z ?: return null
        val target = (case.now.surface as? Plane)?.frame?.z ?: return null
        val anchor = facePointAt(part.id, held.first, held.second.face, held.second.middle, evaluation.bodies.laidOutView()) ?: return null
        val across = normal cross target
        val rotations = if (across.length <= ALIGNED) {
            emptyList()
        } else {
            val axis = across.normalized()
            // About an edge of its own that runs along the turn where it has one, else about a line through its middle.
            val start = case.was.face.edges.firstOrNull {
                val run = case.was.point(it.endVertex.position) - case.was.point(it.startVertex.position)
                it.curve is Line && abs(abs(run.normalized() dot axis) - 1.0) <= ALIGNED
            }?.let { case.was.point(it.startVertex.position) }
            val through = case.own.point(start ?: case.was.middle)
            val along = case.own.direction(axis).normalized()
            val angle = acos((normal dot target).coerceIn(-1.0, 1.0)) * DEGREES
            listOf(
                FaceRotation(
                    case.constraint.moved,
                    RotationAxis.Fixed(through.list(), along.list()),
                    angleWritten(round(angle)),
                    case.constraint.body,
                ),
            )
        }
        val move = FaceMoveFeature(case.constraint.moved, UNMOVED, case.constraint.body, rotations = rotations)
        return Made.Row(move, listOf(SnapLink(case.handle(part.id, listOf(FACING)), anchor)))
    }

    /** A round face carried onto another's axis: the face's location, linked so its axis runs through the other's rim's centre. */
    private fun concentric(case: Case, held: Pair<BodyId, Seen>): Made? {
        val axis = (case.now.surface as? Cylinder)?.frame ?: return null
        val centre =
            held.second.face.edges.firstNotNullOfOrNull { it.curve as? Circle }?.let { held.second.point(it.frame.origin) } ?: return null
        val anchor = centreAt(part.id, held.first, centre, evaluation.bodies.laidOutView()) ?: return null
        val onAxis = axis.origin + axis.z * ((centre - axis.origin) dot axis.z)
        return located(case, SnapLink(case.handle(part.id, LOCATION, (onAxis - originOf(case.now)).list()), anchor))
    }

    /** A flat face moved to touch a round one along a line: its extension or cut, its arrow linked to the round's nearest line. */
    private fun flatTangent(case: Case, held: Pair<BodyId, Seen>): Made? {
        val round = held.second.surface as? Cylinder ?: return null
        val middle = case.now.middle
        val out = case.now.out
        val onAxis = round.frame.origin + round.frame.z * ((middle - round.frame.origin) dot round.frame.z)
        val touch = onAxis + out * ((middle - onAxis) dot out).let { if (it < 0.0) round.radius else -round.radius }
        val anchor = facePointAt(part.id, held.first, held.second.face, touch, evaluation.bodies.laidOutView()) ?: return null
        return arrowLinked(case, (middle - case.was.middle) dot out, anchor, "")
    }

    /** A round face carried to touch another along a line: its location, linked so its nearest line lies on the other. */
    private fun roundTangent(case: Case, held: Pair<BodyId, Seen>): Made? {
        val round = case.now.surface as? Cylinder ?: return null
        val touch = touchOf(round, held.second) ?: return null
        val anchor = facePointAt(part.id, held.first, held.second.face, touch, evaluation.bodies.laidOutView()) ?: return null
        return located(case, SnapLink(case.handle(part.id, LOCATION, (touch - originOf(case.now)).list()), anchor))
    }

    /** Where [round] touches [other], a flat face or a round one it lies outside of; null where it cannot. */
    private fun touchOf(round: Cylinder, other: Seen): Vec3? {
        val axis = round.frame
        return when (val surface = other.surface) {
            is Plane -> {
                val foot = other.middle
                val onAxis = axis.origin + axis.z * ((foot - axis.origin) dot axis.z)
                val away = surface.frame.z.let { if (((onAxis - foot) dot it) < 0.0) -it else it }
                onAxis - away * round.radius
            }
            is Cylinder -> {
                val onAxis = axis.origin + axis.z * ((surface.frame.origin - axis.origin) dot axis.z)
                val apart = (surface.frame.origin - onAxis).let { it - axis.z * (it dot axis.z) }
                apart.takeIf { it.length > ALIGNED }?.let { onAxis + it.normalized() * round.radius }
            }
            else -> null
        }
    }

    /** The extension or cut of a round face carried across, holding its location, and [link] that keeps it so. */
    private fun located(case: Case, link: SnapLink): Made {
        val (before, after) = (case.was.surface as Cylinder).frame to (case.now.surface as Cylinder).frame
        val shift = (after.origin - before.origin).let { it - after.z * (it dot after.z) }
        val by = case.own.direction(shift).list().map { lengthWritten(round(it)) }
        val location = FaceLocation(case.constraint.moved, by, case.constraint.body)
        return Made.Row(FaceMoveFeature(case.constraint.moved, UNMOVED, case.constraint.body, locations = listOf(location)), listOf(link))
    }

    /** A wall made a size: its extension or cut by as far as that moved it out; null where it is not a wall. */
    private fun wallSized(case: Case): Made? {
        val before = case.was.surface as? Cylinder ?: return null
        val after = case.now.surface as? Cylinder ?: return null
        val standing = case.was.face.edges.first().midpoint
        val on = case.was.point(standing)
        val outward = (on - before.frame.origin).let { it - before.frame.z * (it dot before.frame.z) }.normalized()
        val side = if ((case.was.normalAt(standing) dot outward) < 0.0) -1.0 else 1.0
        val by = lengthWritten(round((after.radius - before.radius) * side))
        return Made.Row(FaceMoveFeature(case.constraint.moved, by, case.constraint.body), emptyList())
    }

    /** A fillet made a size, made by a fillet of its own: that fillet's radius; null for any other face. */
    private fun filletSized(case: Case): Made? {
        val maker = featuresIn(case.constraint.moved).singleOrNull()?.let(part::featureOrNull)
        val blend = (maker?.definition as? BlendFeature)?.takeIf { it.shape == BlendShape.FILLET && it.size.isNotBlank() }
        if (maker == null || blend == null) return null
        val distance = case.constraint.distance
        return Made.Fillet(maker.id, if (case.constraint.holds == FaceConstraintKind.DIAMETER) "($distance) / 2" else distance)
    }

    /** The body [constraint] moved a face of, the face before it and after; null where one is not there. */
    private fun facesOf(feature: Feature, constraint: FaceConstraintFeature): Triple<BodyId, Seen, Seen>? {
        val (id, volume) = evaluation.featureBodies[feature.id].orEmpty().entries.firstOrNull { (_, body) ->
            body.solid.named(FaceName(constraint.moved.value)) != null
        } ?: return null
        val moved = FaceName(constraint.moved.value)
        val was = before(feature, id)?.let { it.solid.named(moved)?.let { face -> Seen(face, it) } }
        val now = volume.solid.named(moved)?.let { Seen(it, volume) }
        return if (was == null || now == null) null else Triple(id, was, now)
    }

    private fun before(feature: Feature, id: BodyId): Volume? {
        val at = evaluation.order.indexOf(feature.id).takeIf { it > 0 } ?: return null
        return evaluation.order.subList(0, at).asReversed().firstNotNullOfOrNull { evaluation.featureBodies[it]?.get(id) }
    }

    /** Where a link of a face's location holds it from, as the view has it: its middle, a round face's on its axis. */
    private fun originOf(face: Seen): Vec3 {
        val middle = face.middle
        val axis = (face.surface as? Cylinder)?.frame ?: return middle
        return axis.origin + axis.z * ((middle - axis.origin) dot axis.z)
    }

    private fun Body.named(name: FaceName): Face? = faceNamed(name)

    /**
     * [face] read where its solid stands, answered in the part's frame through [volume]'s motion (Model: placed solids
     * stand): nothing laid out, right under a mirror.
     */
    private class Seen(val face: Face, val volume: Volume) {
        val surface: Surface get() = volume.surface(face.surface)
        val middle: Vec3 get() = volume.point(middleOf(face))
        val out: Vec3 get() = normalAt(middleOf(face))

        /** [standing], a point of the face where its solid stands, carried into the part. */
        fun point(standing: Vec3): Vec3 = volume.point(standing)

        /** The face's outward normal at [standing], where its solid stands, carried into the part. */
        fun normalAt(standing: Vec3): Vec3 = volume.direction(face.normalAt(standing)).normalized()
    }

    // Written to the micrometre, as a snap writes a length, and an angle to the thousandth of a degree.
    private fun round(value: Double): Double = kotlin.math.round(value * MICRONS) / MICRONS

    private fun Vec3.list() = listOf(x, y, z)

    private companion object {
        val AT_DISTANCE = setOf(FaceConstraintKind.DISTANCE, FaceConstraintKind.COINCIDENT)

        // Before 124 a face in another's plane or at a distance from it was a constraint too.
        const val LINKS_AT_DISTANCE = 124

        // The handles the view names: a face move's arrow, a face's rotation, a face's location.
        const val ARROW = "Distance"
        const val FACING = "Facing"
        val LOCATION = listOf("Location x", "Location y", "Location z")
        const val UNMOVED = "0 mm"
        const val MICRONS = 1000.0
        const val ALIGNED = 1e-9
        const val DEGREES = 180.0 / kotlin.math.PI
    }
}
