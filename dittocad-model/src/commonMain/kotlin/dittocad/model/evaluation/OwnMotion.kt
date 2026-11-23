package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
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
): Transform? {
    if (!moved) return Transform.IDENTITY
    if (scale.trim() != UNSCALED) return null
    val reflection = mirroredIn?.let { plane ->
        val frame = plane.frameAmong(place, parameters, bodies, datums) ?: return null
        Transform.reflection(frame.origin, frame.z)
    } ?: Transform.IDENTITY
    return place after Locating.transformOf(this, parameters) after place.inverse() after reflection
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
    is PlaneReference.Face -> (link.faces(bodies).firstOrNull()?.surface as? Plane)?.frame
    is PlaneReference.Fixed -> plane.frame()
}
