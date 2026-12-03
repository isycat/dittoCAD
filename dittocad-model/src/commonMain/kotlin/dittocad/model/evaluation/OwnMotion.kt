package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.PlaneReference
import dittocad.model.document.UNSCALED

/**
 * How this feature's reflection and its own location and rotation carry what it makes, its scope standing at [place],
 * its numbers read with [parameters]: from where it is made, as what comes after it acts on it, to where it stands, as
 * the run places it. A mirror plane is found among [bodies] and [datums]. Null where it is grown, which no handle's
 * length survives, or its mirror plane is not there. One motion for the handles the window shows and the links the run
 * solves, so the two place and move a feature's sizes alike.
 */
fun Feature.ownMotionIn(
    place: Transform,
    parameters: Map<String, Quantity>,
    bodies: Map<BodyId, Body>,
    datums: Map<FeatureId, DatumGeometry>,
): Transform? = if (moved && scale.trim() != UNSCALED) null else motionIn(place, parameters, bodies, datums)?.carry

/**
 * How this feature's reflection, its growth and its own location and rotation carry what it makes, its scope standing at
 * [place], its numbers read with [parameters], as the run places it: reflected in its mirror plane, found among [bodies]
 * and [datums], grown about its origin, then carried by its location and rotation. Null where its mirror plane is not
 * there or its scale is not a number above nothing.
 */
fun Feature.motionIn(
    place: Transform,
    parameters: Map<String, Quantity>,
    bodies: Map<BodyId, Body>,
    datums: Map<FeatureId, DatumGeometry>,
): OwnMotion? {
    if (!moved) return OwnMotion.NONE
    val reflection = mirroredIn?.let { plane ->
        val frame = plane.frameAmong(place, parameters, bodies, datums) ?: return null
        Transform.reflection(frame.origin, frame.z)
    } ?: Transform.IDENTITY
    val growth = evaluateExpression(scale.trim(), parameters).valueOrNull()?.takeIf { it.dimension == Dimension.NONE && it.value > 0.0 }
        ?.value ?: return null
    val pivot = place.point(Locating.vectorOf(origin, Dimension.LENGTH, parameters))
    val standing = place after Locating.transformOf(this, parameters) after place.inverse()
    return OwnMotion(
        standing after grownBy(growth, pivot) after reflection,
        reflection.inverse() after grownBy(1.0 / growth, pivot) after standing.inverse(),
        growth,
    )
}

/**
 * A feature's own motion ([motionIn]): [carry] takes what it makes from where it is made to where it stands, [back] the
 * way back, and every length it makes is [growth] times as long where it stands.
 */
data class OwnMotion(val carry: Transform, val back: Transform, val growth: Double) {
    /**
     * This motion taking what is written in the coordinates of a scope standing at [place] to where it stands, and back:
     * [Transform.inverse] undoes only a motion that does not grow, so the way back is [back]'s.
     */
    fun from(place: Transform): OwnMotion = OwnMotion(carry after place, place.inverse() after back, growth)

    companion object {
        val NONE = OwnMotion(Transform.IDENTITY, Transform.IDENTITY, 1.0)
    }
}

/** What grows everything [factor] times about [pivot]. */
private fun grownBy(factor: Double, pivot: Vec3): Transform = if (factor == 1.0) {
    Transform.IDENTITY
} else {
    Transform(Vec3.X * factor, Vec3.Y * factor, Vec3.Z * factor, pivot * (1.0 - factor))
}

/**
 * Where this plane, one a volume is reflected in, lies, as the run reflects it: a principal plane through its point, where
 * the scope, [place], stands; a construction plane where [datums] place it; a flat face among [bodies]; a fixed plane
 * where it is. Null where it is not there.
 */
private fun PlaneReference.frameAmong(
    place: Transform,
    parameters: Map<String, Quantity>,
    bodies: Map<BodyId, Body>,
    datums: Map<FeatureId, DatumGeometry>,
): Frame? = when (this) {
    is PlaneReference.Principal -> frameOn(plane, Locating.vectorOf(origin, Dimension.LENGTH, parameters)).transformed(place)
    is PlaneReference.Construction -> (datums[feature] as? DatumGeometry.Plane)?.frame
    is PlaneReference.Face -> link.firstStanding(bodies)?.let { standing ->
        (standing.face.surface as? Plane)?.frame?.let(standing.on::plane)
    }
    is PlaneReference.Fixed -> plane.frame().transformed(place)
}
