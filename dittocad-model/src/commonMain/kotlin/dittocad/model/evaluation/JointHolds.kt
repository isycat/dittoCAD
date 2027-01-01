package dittocad.model.evaluation

import dittocad.code.Checked
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.constraints.AngleLimit
import dittocad.constraints.LinearLimit
import dittocad.constraints.Reference
import dittocad.constraints.Relation
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Document
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.evaluation.Joining.Refused
import dittocad.model.evaluation.Joining.axisOf
import dittocad.model.evaluation.Joining.refused
import dittocad.constraints.PartId as Placed

/**
 * What joints hold, made from the parts as [made] has them: the relations each holds and the stops each sets, as the
 * parts stand; why each that holds or sets nothing does not, by its place among the document's joints, into [problems].
 */
internal class JointHolds(private val made: Made, val problems: MutableMap<Int, Problem> = LinkedHashMap()) {
    /** The relations [document]'s joints hold, by their place among them, its parts placed by [placements]. */
    fun relationsOf(document: Document, placements: Map<PartId, Transform>): List<Pair<Int, Relation>> =
        document.joints.flatMapIndexed { index, joint -> relationsOf(index, joint, placements) }

    /** The relations [joint], the [index]-th, holds, its parts placed by [placements]. */
    fun relationsOf(index: Int, joint: Joint, placements: Map<PartId, Transform>): List<Pair<Int, Relation>> {
        if (joint.holds.stops && joint.at == null) return emptyList()
        return told(index, emptyList()) {
            requireParts(joint, placements)
            if (joint.holds.limits) {
                val at = joint.at?.let { valueOf(joint, it, made.parameters) }
                Hinging.relationsOf(joint, endsOf(joint, made), placements, at).map { index to it }
            } else {
                listOf(index to relationOf(joint, made, placements))
            }
        }
    }

    /**
     * The stops [document]'s joints set, its parts placed by [placements]: how far apart two faces may turn, and how far
     * a face may lie from a flat face.
     */
    fun stopsOf(document: Document, placements: Map<PartId, Transform>): Stops =
        Stops().also { stops -> document.joints.forEachIndexed { index, joint -> stopsOf(index, joint, placements, stops) } }

    /** The stops [joint], the [index]-th, sets, its parts placed by [placements], into [stops]. */
    fun stopsOf(index: Int, joint: Joint, placements: Map<PartId, Transform>, stops: Stops) {
        if (joint.holds.limits && joint.value != joint.upTo && joint.at == null) {
            told(index, Unit) {
                requireParts(joint, placements)
                val (low, high) = listOf(joint.value, joint.upTo).map { valueOf(joint, it, made.parameters) }.sorted()
                Hinging.limitOf(joint, endsOf(joint, made), placements, low, high)?.let {
                    if (it is AngleLimit) stops.turns += it else stops.slides += it as LinearLimit
                }
            }
        }
        if (joint.holds.stops && joint.at == null) {
            told(index, Unit) {
                requireParts(joint, placements)
                stopOf(joint, placements, stops)
            }
        }
    }

    private fun requireParts(joint: Joint, placements: Map<PartId, Transform>) {
        val missing = when {
            joint.a.part !in placements -> joint.a.part
            joint.b.part !in placements -> joint.b.part
            else -> return
        }
        refused(joint, "part $missing is no longer there", "choose another part for this joint")
    }

    /** The stop [joint], slide or turn stops, sets between its two ends, into [stops]. */
    private fun stopOf(joint: Joint, placements: Map<PartId, Transform>, stops: Stops) {
        val (a, b) = endsOf(joint, made)
        val near = valueOf(joint, joint.value, made.parameters)
        val far = valueOf(joint, joint.upTo, made.parameters)
        val (low, high) = minOf(near, far) to maxOf(near, far)
        if (joint.holds == JointKind.SLIDE_STOPS) {
            val plane = a as? Reference.PlaneFace ?: refused(joint, "its first face is not flat, to measure from", FLAT)
            stops.slides += LinearLimit(plane, pointOf(b), low, high)
        } else {
            val one = axisOf(a) ?: refused(joint, NO_AXIS, FLAT)
            val other = axisOf(b) ?: refused(joint, NO_AXIS, FLAT)
            stops.turns += AngleLimit(one, other, low, high, aboutOf(one, other, placements))
        }
    }

    /** What [making] makes; [otherwise] where it is refused, the reason told into [problems] for the [index]-th joint. */
    private inline fun <T> told(index: Int, otherwise: T, making: () -> T): T = try {
        making()
    } catch (refusal: Refused) {
        problems[index] = refusal.problem
        otherwise
    }

    /** The way [one] and [other] turn apart as the parts stand at [placements]: square to both. */
    private fun aboutOf(one: Reference.Axis, other: Reference.Axis, placements: Map<PartId, Transform>): Vec3 {
        val a = one.placed(placements[PartId(one.part.value)] ?: Transform.IDENTITY).direction
        val b = other.placed(placements[PartId(other.part.value)] ?: Transform.IDENTITY).direction
        return (a cross b).takeIf { it.length > ALONG }?.normalized() ?: a.anyPerpendicular()
    }

    private fun pointOf(reference: Reference): Reference.Point = when (reference) {
        is Reference.Point -> reference
        is Reference.PlaneFace -> Reference.Point(reference.part, reference.origin)
        is Reference.Axis -> Reference.Point(reference.part, reference.origin)
    }

    /** What [joint] holds, as a relation between its parts' faces; [Refused] where it cannot be made. */
    private fun relationOf(joint: Joint, made: Made, placements: Map<PartId, Transform>): Relation {
        val (a, b) = endsOf(joint, made)
        return when (joint.holds) {
            JointKind.TANGENT -> tangent(joint, a, b, made)
            JointKind.SLIDE_STOPS, JointKind.TURN_STOPS -> driven(joint, a, b, valueOf(joint, checkNotNull(joint.at), made.parameters))
            // Held as they stand: the second where it is from the first.
            JointKind.FIXED -> {
                val (one, other) = listOf(joint.a.part, joint.b.part).map { placements[it] ?: Transform.IDENTITY }
                // Two origins held as one, their axes running the same way; else held as they stand.
                val relative = if (a is Reference.Point && b is Reference.Point && listOf(joint.a, joint.b).all { it.isOrigin }) {
                    Transform.translation(a.position - b.position)
                } else {
                    one.inverse() after other
                }
                Relation.Fixed(Reference.Point(a.part, Vec3.ZERO), Reference.Point(b.part, Vec3.ZERO), relative)
            }
            else -> heldBy(joint, a, b, if (joint.holds.sized) valueOf(joint, joint.value, made.parameters) else 0.0)
        }
    }

    /** Stops [joint] held at [value]: the second end that far from the first's plane, or turned that far from it. */
    private fun driven(joint: Joint, a: Reference, b: Reference, value: Double): Relation = if (joint.holds == JointKind.SLIDE_STOPS) {
        val plane = a as? Reference.PlaneFace ?: refused(joint, "its first face is not flat, to measure from", FLAT)
        Relation.Offset(plane, pointOf(b), value)
    } else {
        Relation.Angle(axisOf(a) ?: refused(joint, NO_AXIS, FLAT), axisOf(b) ?: refused(joint, NO_AXIS, FLAT), value)
    }

    /** A round face of one end resting on the flat face of the other, either way round. */
    private fun tangent(joint: Joint, a: Reference, b: Reference, made: Made): Relation {
        val (flat, round, end) = when {
            a is Reference.PlaneFace && b is Reference.Axis -> Triple(a, b, joint.b)
            b is Reference.PlaneFace && a is Reference.Axis -> Triple(b, a, joint.a)
            else -> refused(
                joint,
                "it rests a round face on a flat one, and its faces are not one of each",
                "pick a flat face and a round one",
            )
        }
        val radius = (faceOf(end, made)?.surface as? Cylinder)?.radius ?: refused(joint, NOT_ROUND, ROUND)
        return Relation.Tangent(flat, round, radius)
    }

    /** The references [joint]'s two faces offer, each on its own part; [Refused] where they are of one part or not there. */
    private fun endsOf(joint: Joint, made: Made): Pair<Reference, Reference> {
        if (joint.a.part == joint.b.part) refused(joint, "its two faces are of one part", "join faces of two parts")
        val (a, b) = listOf(joint.a, joint.b).mapIndexed { index, end ->
            if (end.isOrigin) return@mapIndexed originReference(joint, end, made, index == 1)
            placedFaceOf(end, made)?.let { (face, own) -> Reference.of(Placed(end.part.value), face)?.carriedBy(own) }
                ?: refused(joint, "its ${if (index == 0) "first" else "second"} face is not there", "join faces the parts have")
        }
        return a to b
    }

    /**
     * The origin [end] names as [joint] holds it: its plane, square to the part's Z, for a mate, the second end's facing
     * down so the two lie as one; its Z axis for joints that hold axes; the point itself for a stop's far end.
     */
    private fun originReference(joint: Joint, end: PartFace, made: Made, second: Boolean): Reference {
        val part = Placed(end.part.value)
        val at = made.originOf(end.part, end.originOf)
        return when (joint.holds) {
            JointKind.MATE, JointKind.DISTANCE -> Reference.PlaneFace(part, at, if (second) -Vec3.Z else Vec3.Z)
            JointKind.SLIDE_STOPS -> if (second) Reference.Point(part, at) else Reference.PlaneFace(part, at, Vec3.Z)
            JointKind.FIXED, JointKind.BALL -> Reference.Point(part, at)
            JointKind.TANGENT -> refused(joint, "an origin has no round face to rest", "rest a round face on a flat one")
            else -> Reference.Axis(part, at, Vec3.Z)
        }
    }

    /** The relation [joint] holds between references [a] and [b], at [value] where it holds to one. */
    private fun heldBy(joint: Joint, a: Reference, b: Reference, value: Double): Relation = when (joint.holds) {
        JointKind.MATE, JointKind.DISTANCE ->
            if (a is Reference.PlaneFace && b is Reference.PlaneFace) Relation.Mate(a, b, value) else refused(joint, NOT_FLAT, FLAT)
        JointKind.CONCENTRIC ->
            if (a is Reference.Axis && b is Reference.Axis) Relation.Concentric(a, b) else refused(joint, NOT_ROUND, ROUND)
        JointKind.BALL -> if (a is Reference.Point && b is Reference.Point) {
            Relation.Coincident(a, b)
        } else {
            refused(joint, "it holds two balls at one centre, and a face of it is not a ball", "join ball faces, or origins")
        }
        JointKind.SLIDE_STOPS, JointKind.TURN_STOPS, JointKind.TANGENT, JointKind.FIXED, JointKind.HINGE, JointKind.SLIDER ->
            error("${joint.holds.word} is held apart, not here")
        JointKind.PERPENDICULAR -> {
            val one = axisOf(a) ?: refused(joint, NO_AXIS, FLAT)
            val other = axisOf(b) ?: refused(joint, NO_AXIS, FLAT)
            Relation.Angle(one, other, kotlin.math.PI / 2)
        }
        JointKind.PARALLEL, JointKind.ANGLE -> {
            val one = axisOf(a) ?: refused(joint, NO_AXIS, FLAT)
            val other = axisOf(b) ?: refused(joint, NO_AXIS, FLAT)
            if (joint.holds == JointKind.PARALLEL) Relation.Parallel(one, other) else Relation.Angle(one, other, value)
        }
    }

    // The face [end] names, of the solid it stands on, read where that solid stands.
    private fun faceOf(end: PartFace, made: Made): Face? = placedFaceOf(end, made)?.first

    /** The face [end] names where its solid stands, and the motion carrying that solid into its part; nothing laid out. */
    @OptIn(RawPlacing::class)
    private fun placedFaceOf(end: PartFace, made: Made): Pair<Face, Transform?>? {
        val name = FaceName(end.face.value)
        return made.bodiesOf(end.part).firstNotNullOfOrNull { volume -> volume.solid.faceNamed(name)?.let { it to volume.own } }
    }

    // This reference carried into its part by [own], where its solid stands apart from the part's frame.
    private fun Reference.carriedBy(own: Transform?): Reference = if (own == null) {
        this
    } else {
        when (this) {
            is Reference.Point -> placed(own)
            is Reference.Axis -> placed(own)
            is Reference.PlaneFace -> placed(own)
        }
    }

    /** The size [written] gives [joint], in millimetres or radians; [Refused] where it gives none of its kind. */
    private fun valueOf(joint: Joint, written: String, parameters: Map<String, Quantity>): Double =
        (evaluateExpression(written, parameters) as? Checked.Accepted)?.value
            ?.takeIf { it.dimension == dimensionOf(joint.holds) && it.value.isFinite() }?.value
            ?: refused(joint, "'$written' is no ${dimensionOf(joint.holds)}", "write a size")

    private fun dimensionOf(kind: JointKind) = if (kind.length) Dimension.LENGTH else Dimension.ANGLE

    private companion object {
        const val NOT_FLAT = "it holds flat faces against each other, and a face of it is not flat"
        const val FLAT = "join flat faces"
        const val NOT_ROUND = "it holds round faces on one axis, and a face of it is not round"
        const val ROUND = "join round faces"
        const val ALONG = 1e-9
        const val NO_AXIS = "a face of it has no plane or axis to run along"
    }
}
