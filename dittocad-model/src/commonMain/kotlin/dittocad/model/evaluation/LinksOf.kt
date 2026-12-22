package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.DraftFeature
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.FixedPlane
import dittocad.model.document.Link
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Part
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SweepFeature
import dittocad.model.document.standsIn

/**
 * What [feature] reads from other geometry and follows: the sketch an extrusion or a revolve sweeps, each sketch and
 * face a loft runs through, the face an
 * extrusion sweeps or runs up to, the plane it runs up to, the face or plane a mirror reflects in, a cut by a plane
 * cuts with or a draft drafts about, the face or plane a sketch is drawn on. A child sketch's place in its parent is not
 * a link: it moves with it until taken out.
 */
fun Part.linksOf(feature: FeatureId): List<Link> = when (val definition = feature(feature).definition) {
    is ExtrudeFeature -> listOfNotNull(linkOf(definition.profile, null), linkOf(definition.extent))
    is RevolveFeature -> listOfNotNull(linkOf(definition.profile, definition.axis))
    is SweepFeature -> listOfNotNull(linkOf(definition.profile, null))
    is LoftFeature -> definition.profiles.mapNotNull { linkOf(it, null) }
    is MirrorFeature -> listOfNotNull(linkOf(definition.plane))
    is PlaneCutFeature -> listOfNotNull(linkOf(definition.plane))
    is DraftFeature -> listOfNotNull(linkOf(definition.plane))
    is SketchFeature -> listOfNotNull(linkOf(definition.sketch))
    is ConstructionFeature -> listOfNotNull(definition.datum.lyingOn?.let(Link::Face))
    else -> emptyList()
}

/** The link a mirror or a cut by a plane reads through [plane]; null for a plane of its own. */
internal fun linkOf(plane: PlaneReference): Link? = when (plane) {
    is PlaneReference.Construction -> Link.Plane(plane.feature)
    is PlaneReference.Face -> Link.Face(plane.link)
    is PlaneReference.Principal, is PlaneReference.Fixed -> null
}

/** The link a sweep of [profile] reads, with a revolve's [axis]; null for a profile of its own. */
internal fun linkOf(profile: ProfileDefinition, axis: RevolveAxis?): Link? = when (profile) {
    is ProfileDefinition.Sketched -> Link.Sketch(profile.sketch, profile.regions, axis)
    is ProfileDefinition.Face -> Link.Face(profile.link)
    else -> null
}

private fun linkOf(extent: Extent): Link? = when (extent) {
    is Extent.UpTo -> Link.Plane(extent.plane)
    is Extent.UpToFace -> Link.Face(extent.link)
    else -> null
}

// An older file names a sketch's face by its name alone: the body its maker made carries it.
private fun linkOf(sketch: SketchDefinition): Link? = sketch.faceLink?.let(Link::Face)
    ?: sketch.face?.let { Link.Face(legacyLink(it)) }
    ?: sketch.on?.let(Link::Plane)

private fun legacyLink(face: FaceReference): FaceLink =
    FaceLink(BodyId(makerOf(FaceName(face.value)).value), baseOf(FaceName(face.value)).value)

/** The plane [link] reads in [evaluation]: a construction plane, or the flat face's; null where it is not there. */
internal fun planeRead(link: Link, evaluation: Evaluation): Frame? = when (link) {
    is Link.Plane -> (evaluation.datums[link.plane] as? DatumGeometry.Plane)?.frame
    // Read off the solid where it stands, the plane alone carried into the part.
    is Link.Face -> evaluation.bodies[link.face.body]?.let { volume ->
        planeOf(link.face, mapOf(link.face.body to volume.solid))?.let(volume::plane)
    }
    is Link.Sketch -> null
}

/**
 * Where the plane [feature] reads lies in this evaluation, in the part: a principal plane through its point where the
 * feature's element stands, a construction plane, a flat face's, its normal pointing out of its solid, or one fixed.
 * Null for a feature that reads no plane, or whose plane is not there.
 */
fun Evaluation.planeReadBy(part: Part, feature: FeatureId): Frame? = when (val plane = part.featureOrNull(feature)?.planeRead) {
    is PlaneReference.Principal ->
        frameOn(plane.plane, Locating.vectorOf(plane.origin, Dimension.LENGTH, parameters.inScope)).transformed(placeOf(part, feature))
    is PlaneReference.Fixed -> plane.plane.frame().transformed(placeOf(part, feature))
    is PlaneReference.Construction, is PlaneReference.Face -> linkOf(plane)?.let { planeRead(it, this) }
    null -> null
}

/** Where the element [feature] stands in stands in [evaluation]: what takes its own coordinates to the part's. */
internal fun Evaluation.placeOf(part: Part, feature: FeatureId): Transform =
    frames[part.standsIn(part.feature(feature))] ?: Transform.IDENTITY

/** [frame] frozen as numbers, read through [from], in the coordinates of the element it stands in. */
internal fun fixedPlane(frame: Frame, from: Link?): FixedPlane = FixedPlane(
    listOf(frame.origin.x, frame.origin.y, frame.origin.z),
    listOf(frame.x.x, frame.x.y, frame.x.z),
    listOf(frame.z.x, frame.z.y, frame.z.z),
    from,
)

/** The frozen plane's frame: through its origin, its x axis its own, square to its normal. */
fun FixedPlane.frame(): Frame {
    val (o, x, n) = listOf(origin, this.x, normal).map { Vec3(it[0], it[1], it[2]) }
    return Frame(o, x, n cross x)
}
