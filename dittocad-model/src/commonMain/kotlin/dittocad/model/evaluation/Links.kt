package dittocad.model.evaluation

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.FrozenLoop
import dittocad.model.document.FrozenSegment
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition

/** The lasting link to [face] of body [body]: by the name it took from the feature face that made it, whatever split it since. */
fun linkTo(body: BodyId, face: FaceName): FaceLink = FaceLink(body, baseOf(face).value)

/** The faces of the link's body made by the feature face it names, whole or in the pieces later features split it into. */
internal fun FaceLink.faces(bodies: Map<BodyId, Body>): List<Face> {
    val name = FaceName(made)
    return bodies[body]?.faces?.filter { baseOf(it.name).value == made || name in it.origins }.orEmpty()
}

/** A new extrusion of the face [link] finds, by [distance] along its outward normal, acting by [operation]. */
fun Part.extrudingFace(
    link: FaceLink,
    distance: String,
    operation: Operation = Operation.NewBody,
    element: ElementId? = null,
): Pair<Part, FeatureId> =
    adding("extrude", FeatureDefinition.Extrude(ProfileDefinition.Face(link), distance, operation = operation), element = element)

/** Whether [feature] is an extrusion linked to a face. */
fun Part.isLinked(feature: FeatureId): Boolean =
    ((feature(feature).definition as? FeatureDefinition.Extrude)?.profile is ProfileDefinition.Face)

/**
 * The part with [feature]'s link cut: its extrusion keeps the outline it swept in [evaluation], frozen there, and no
 * longer follows the face. Null where it swept none there: it is not linked, or its face was not there.
 */
fun Part.unlinked(feature: FeatureId, evaluation: Evaluation): Part? {
    val definition = feature(feature).definition as? FeatureDefinition.Extrude ?: return null
    if (definition.profile !is ProfileDefinition.Face) return null
    val swept = (evaluation.outcomes[feature] as? FeatureOutcome.Done)?.swept ?: return null
    return updating(feature) { it.copy(definition = definition.copy(profile = swept)) }
}

/** Every linked extrusion in [element] and the elements inside it unlinked; one whose face was not there stays linked. */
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
                }
            },
        )
    }
    return frame to regions.map { loops -> Profile(loopOf(loops.first()), loops.drop(1).map(::loopOf)) }
}

private fun Vec3.list() = listOf(x, y, z)
