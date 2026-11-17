package dittocad.model.evaluation

import dittocad.constraints.AngleLimit
import dittocad.constraints.LinearLimit
import dittocad.constraints.Reference
import dittocad.constraints.Relation
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.PartId

/**
 * What a hinge or a slider holds: its two ends' axes as one, and the parts kept from sliding along it (a hinge) or from
 * turning about it (a slider) as they stand; and the limits of the one way it leaves them free. A hinge's turn is
 * measured from where the two parts' own X axes, square to the hinge's axis, run the same way; a slider's travel along
 * the first end's axis, from the first end's axis origin to the second's.
 */
internal object Hinging {
    /**
     * The relations [joint], a hinge or a slider between [ends], holds, its parts placed as [placements] says; held [at]
     * an angle turned or a travel slid, where it is given, as its limits measure them.
     */
    fun relationsOf(
        joint: Joint,
        ends: Pair<Reference, Reference>,
        placements: Map<PartId, Transform>,
        at: Double? = null,
    ): List<Relation> {
        val (a, b) = axesOf(joint, ends)
        val (one, other) = placedOf(a, placements) to placedOf(b, placements)
        val kept = if (joint.holds == JointKind.HINGE) {
            // Kept from sliding: the second's axis origin as far along the first's axis as it is now.
            Relation.Offset(Reference.PlaneFace(a.part, a.origin, a.direction), Reference.Point(b.part, b.origin), slid(a, b, one, other))
        } else {
            // Kept from turning: a way square to the first's axis, and the way it runs now in the second, held parallel.
            val square = a.direction.anyPerpendicular()
            val world = one.direction(square)
            Relation.Parallel(Reference.Axis(a.part, a.origin, square), Reference.Axis(b.part, b.origin, other.inverse().direction(world)))
        }
        val driven = at?.let { value ->
            if (joint.holds == JointKind.HINGE) {
                val turned = Transform.rotation(a.direction, value).direction(xSquareTo(a.direction))
                Relation.Parallel(Reference.Axis(a.part, a.origin, turned), Reference.Axis(b.part, b.origin, xSquareTo(b.direction)))
            } else {
                Relation.Offset(Reference.PlaneFace(a.part, a.origin, a.direction), Reference.Point(b.part, b.origin), value)
            }
        }
        return listOfNotNull(Relation.Concentric(a, b), kept, driven)
    }

    /** How far [joint] may turn or slide, from [low] to [high] in radians or millimetres; an [AngleLimit] or a [LinearLimit]. */
    fun limitOf(joint: Joint, ends: Pair<Reference, Reference>, placements: Map<PartId, Transform>, low: Double, high: Double): Any {
        val (a, b) = axesOf(joint, ends)
        return if (joint.holds == JointKind.HINGE) {
            val about = placedOf(a, placements).direction(a.direction).normalized()
            AngleLimit(
                Reference.Axis(a.part, a.origin, xSquareTo(a.direction)),
                Reference.Axis(b.part, b.origin, xSquareTo(b.direction)),
                low,
                high,
                about,
            )
        } else {
            LinearLimit(Reference.PlaneFace(a.part, a.origin, a.direction), Reference.Point(b.part, b.origin), low, high)
        }
    }

    private fun axesOf(joint: Joint, ends: Pair<Reference, Reference>): Pair<Reference.Axis, Reference.Axis> {
        val fix = "pick two round faces, or origins"
        val a =
            Joining.axisOf(ends.first)
                ?: Joining.refused(joint, "a ${joint.holds.word} turns or slides about an axis, and a point has none", fix)
        val b =
            Joining.axisOf(ends.second)
                ?: Joining.refused(joint, "a ${joint.holds.word} turns or slides about an axis, and a point has none", fix)
        return a to b
    }

    private fun placedOf(axis: Reference.Axis, placements: Map<PartId, Transform>): Transform =
        placements[PartId(axis.part.value)] ?: Transform.IDENTITY

    /** How far along [a]'s axis, placed by [one], [b]'s axis origin, placed by [other], lies from [a]'s. */
    private fun slid(a: Reference.Axis, b: Reference.Axis, one: Transform, other: Transform): Double =
        (other.point(b.origin) - one.point(a.origin)) dot one.direction(a.direction)

    /** The part's own X, or Y where X runs along [axis], made square to [axis]. */
    private fun xSquareTo(axis: Vec3): Vec3 {
        val unit = axis.normalized()
        val x = if (kotlin.math.abs(unit dot Vec3.X) < ALONG) Vec3.X else Vec3.Y
        return (x - unit * (x dot unit)).normalized()
    }

    // An axis this near X is taken as along it.
    private const val ALONG = 0.99
}
