package dittocad.model.evaluation

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.FixedPlane
import dittocad.model.document.FrozenLoop
import dittocad.model.document.FrozenSegment
import dittocad.model.document.Link
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveAxis
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition

/**
 * The lasting link to [face] of body [body], by its name: a face by the name its feature gave it, whatever trims or
 * splits it later; one piece of a face a cut split in several by that piece's own name, so what links to it acts on it
 * alone (report 313).
 */
fun linkTo(body: BodyId, face: FaceName): FaceLink = FaceLink(body, if (isPiece(face)) face.value else baseOf(face).value)

/**
 * The faces of the link's body it names: the face itself, or the pieces later features split it into; where it names a
 * piece no longer there, as when the cut that split it is gone, the whole face the piece was of.
 */
fun FaceLink.faces(bodies: Map<BodyId, Body>): List<Face> {
    val name = FaceName(made)
    val faces = bodies[body]?.faces.orEmpty()
    return faces.filter { it.name == name || baseOf(it.name).value == made || name in it.origins }
        .ifEmpty { faces.filter { baseOf(it.name) == baseOf(name) } }
}

/** A new extrusion of the face [link] finds, by [distance] along its outward normal, acting by [operation]. */
fun Part.extrudingFace(
    link: FaceLink,
    distance: String,
    operation: Operation = Operation.NewBody,
    element: ElementId? = null,
): Pair<Part, FeatureId> =
    adding("extrude", ExtrudeFeature(ProfileDefinition.Face(link), distance, operation = operation), element = element)

/** Whether [feature] is an extrusion linked to a face. */
fun Part.isLinked(feature: FeatureId): Boolean = ((feature(feature).definition as? ExtrudeFeature)?.profile is ProfileDefinition.Face)

/**
 * The part with every link of [feature] cut, each freezing what it read in [evaluation]. Null where none could be cut:
 * it has none, or what each links to was not there.
 */
fun Part.unlinked(feature: FeatureId, evaluation: Evaluation): Part? =
    linksOf(feature).fold(null as Part?) { part, link -> (part ?: this).unlinking(feature, link, evaluation) ?: part }

/**
 * The plane of the flat face [link] finds among [bodies], as a sketch drawn on it sees it: the face's own axes, its
 * normal pointing out of the body. Null where no such face is there, or the face is not flat.
 */
internal fun planeOf(link: FaceLink, bodies: Map<BodyId, Body>): Frame? =
    link.firstStanding(bodies)?.let { standing -> planeOf(standing.face)?.let(standing.on::plane) }

/** The plane of the flat [face], its normal pointing out of the body; null where the face is not flat. */
internal fun planeOf(face: dittocad.kernel.topology.Face): Frame? {
    val frame = (face.surface as? dittocad.kernel.geometry.Plane)?.frame ?: return null
    return if (face.forward) frame else Frame(frame.origin, frame.x, -frame.y)
}

/** Every link in [element] and the elements inside it cut; one whose geometry was not there stays linked. */
fun Part.unlinked(element: ElementId, evaluation: Evaluation): Part {
    val inside = within(element)
    return features.filter { it.element in inside }.fold(this) { part, feature -> part.unlinked(feature.id, evaluation) ?: part }
}

/** [regions], each drawn in its own frame, frozen as numbers in the plane of the first. */
internal fun frozen(regions: List<Pair<Frame, Profile>>): ProfileDefinition.Frozen {
    val frame = regions.first().first
    val into = { from: Frame, p: Vec2 -> frame.toLocal(from.toWorld(Vec3(p.x, p.y, 0.0))).let { listOf(it.x, it.y) } }
    fun loopOf(from: Frame, loop: ProfileLoop): FrozenLoop = when (loop) {
        is ProfileLoop.Round -> FrozenLoop.Round(into(from, loop.centre), loop.radius, loop.counterclockwise)
        is ProfileLoop.Path -> FrozenLoop.Path(
            into(from, loop.start),
            loop.segments.map { segment ->
                when (segment) {
                    is Segment.LineTo -> FrozenSegment.Line(into(from, segment.end))
                    is Segment.ArcTo -> FrozenSegment.Arc(into(from, segment.end), into(from, segment.centre), segment.counterclockwise)
                    is Segment.CurveTo -> segment.curve.let { curve ->
                        FrozenSegment.Curve(
                            into(from, segment.end),
                            curve.degree,
                            curve.knots,
                            curve.points.map {
                                into(from, Vec2(it.x, it.y))
                            },
                            curve.weights,
                        )
                    }
                }
            },
        )
    }
    return ProfileDefinition.Frozen(
        frame.origin.list(),
        frame.x.list(),
        frame.z.list(),
        regions.map { (from, profile) -> (listOf(profile.outer) + profile.holes).map { loopOf(from, it) } },
    )
}

/** The frozen outline's plane, and its regions as profiles drawn in it. */
internal fun ProfileDefinition.Frozen.profiles(): Pair<Frame, List<Profile>> {
    val (o, x, n) = listOf(origin, this.x, normal).map { Vec3(it[0], it[1], it[2]) }
    val frame = Frame(o, x, n cross x)
    val point = { p: List<Double> -> Vec2(p[0], p[1]) }
    fun loopOf(loop: FrozenLoop): ProfileLoop = when (loop) {
        is FrozenLoop.Round -> ProfileLoop.Round(point(loop.centre), loop.radius, loop.counterclockwise)
        is FrozenLoop.Path -> ProfileLoop.Path(
            point(loop.start),
            loop.segments.map { segment ->
                when (segment) {
                    is FrozenSegment.Line -> Segment.LineTo(point(segment.to))
                    is FrozenSegment.Arc -> Segment.ArcTo(point(segment.to), point(segment.centre), segment.counterclockwise)
                    is FrozenSegment.Curve -> Segment.CurveTo(
                        point(segment.to),
                        BSplineCurve(segment.degree, segment.knots, segment.points.map { Vec3(it[0], it[1], 0.0) }, segment.weights),
                    )
                }
            },
        )
    }
    return frame to regions.map { loops -> Profile(loopOf(loops.first()), loops.drop(1).map(::loopOf)) }
}

private fun Vec3.list() = listOf(x, y, z)
