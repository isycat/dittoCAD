package dittocad.ui

import dittocad.code.units.Quantity
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.SolvedSketch
import dittocad.viewport.Camera

/** How the view stands, for the handles placed by it: the screen's [right] and [up], and the way the eye [facing] looks. */
class HandleSight internal constructor(val right: Vec3, val up: Vec3, val facing: Vec3) {
    internal constructor(camera: Camera) : this(camera.right, camera.up, camera.facing)

    companion object {
        /** A view of none in particular, where a handle placed by the view stands until one is asked. */
        val NONE = HandleSight(Vec3.X, Vec3.Z, Vec3.ZERO)
    }
}

/**
 * How a handle the view places stands for each view, found once with all else of it: [reach] out from [pivot] the way
 * [way] gives for the screen's right and up, beyond that by what [beyond] gives for the way the eye looks; then where
 * [motion] carries it, its way turned to a unit one where [unit].
 */
class Turning internal constructor(
    private val pivot: Vec3,
    private val reach: Double,
    private val way: (right: Vec3, up: Vec3) -> Vec3,
    private val beyond: (facing: Vec3) -> Vec3 = { Vec3.ZERO },
    private val motion: Transform? = null,
    private val unit: Boolean = false,
) {
    /** The same, then carried by [by]. */
    fun carried(by: Transform, unit: Boolean = this.unit) = Turning(pivot, reach, way, beyond, motion?.let { by after it } ?: by, unit)

    /** Where it stands for [sight], and the way it points out. */
    fun placed(sight: HandleSight): Pair<Vec3, Vec3> {
        val out = way(sight.right, sight.up)
        val at = pivot + out * reach + beyond(sight.facing)
        val motion = motion ?: return at to out
        val turned = motion.direction(out)
        return motion.point(at) to if (unit) turned.normalized() else turned
    }
}

/** The handles of [feature]'s faces ([handlesOf]) as a view whose screen's [right] and eye's [facing] are these sees them. */
fun handlesOf(
    feature: Feature,
    parameters: Map<String, Quantity>,
    sketches: Map<FeatureId, SolvedSketch>,
    right: Vec3,
    swept: ProfileDefinition.Frozen? = null,
    scope: Transform = Transform.IDENTITY,
    facing: Vec3 = Vec3.ZERO,
    locked: Set<String> = emptySet(),
    drawn: (FeatureId) -> SketchDefinition? = { null },
): List<Handle> = HandleSight(right, Vec3.Z, facing).let { sight ->
    handlesOf(feature, parameters, sketches, swept, scope, locked, drawn).map { it.seenBy(sight) }
}
