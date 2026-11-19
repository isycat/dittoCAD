package dittocad.model.evaluation

import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.Prisms
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceLink
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.ProfileDefinition
import kotlin.math.abs

/** The path [along] names: the part's edges among [bodies] ([edgePathOf]), or a sketch's curves, as [curves] finds them. */
internal fun sweptPath(
    along: PathReference,
    profile: Frame,
    bodies: Map<BodyId, Body>,
    linear: Double,
    curves: (PathReference.Curves) -> SweepPath,
) = when (along) {
    is PathReference.Edges -> edgePathOf(along, profile, bodies, linear)
    is PathReference.Curves -> curves(along)
}

/**
 * The path [along]'s edges make among [bodies], for a profile drawn in [profile] to be carried along: from the end of
 * them on that plane, or, for edges closed round, from a corner of them on it. Each edge is followed as it lies now,
 * a straight one as a line and a round one round its centre; within [linear], ends meet and a point is on the plane.
 */
private fun edgePathOf(along: PathReference.Edges, profile: Frame, bodies: Map<BodyId, Body>, linear: Double): SweepPath {
    val edges = along.edges.flatMap { reference -> edgesOf(reference, bodies).ifEmpty { refused(missing(reference)) } }
        .distinct()
    if (edges.isEmpty()) refused(Problem("it runs along no edges", remedy = "pick the edges it runs along"))
    edges.firstOrNull { it.curve !is Line && it.curve !is Circle }?.let { refused(notStraightOrRound()) }
    val same = { a: Vec3, b: Vec3 -> a.distanceTo(b) <= linear }
    val corners = edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
    // The path's two ends: corners only one edge reaches. Edges closed round have none, and start at any corner.
    val ends = corners.filter { corner -> corners.count { same(it, corner) } == 1 }
    val onPlane = { at: Vec3 -> abs((at - profile.origin) dot profile.z) <= linear }
    var at = (if (ends.isEmpty()) corners else ends).firstOrNull(onPlane) ?: refused(offPlane())
    val start = at
    val left = edges.toMutableList()
    val pieces = ArrayList<PathPiece>()
    while (left.isNotEmpty()) {
        val next = left.firstOrNull { same(it.startVertex.position, at) || same(it.endVertex.position, at) }
            ?: refused(unchained())
        left.remove(next)
        val forward = same(next.startVertex.position, at)
        at = if (forward) next.endVertex.position else next.startVertex.position
        pieces += pieceOf(next, at, forward)
    }
    return SweepPath(start, pieces)
}

/** [edge] as a piece of a path, run to [end], from its start where [forward], else from its end. */
private fun pieceOf(edge: Edge, end: Vec3, forward: Boolean): PathPiece = when (val curve = edge.curve) {
    is Circle -> {
        // A round edge turns right-handed about its circle's normal as its parameter grows.
        val turning = if ((edge.end > edge.start) == forward) 1.0 else -1.0
        PathPiece.ArcTo(end, curve.frame.origin, curve.frame.z * turning)
    }
    else -> PathPiece.LineTo(end)
}

/** The edges between the two faces [reference] names, in whichever of [bodies] has them both. */
private fun edgesOf(reference: EdgeReference, bodies: Map<BodyId, Body>): List<Edge> = bodies.values.firstNotNullOfOrNull { body ->
    val first = body.named(reference.first.value)
    val second = body.named(reference.second.value)
    if (first == null || second == null) null else first.edges.filter { it in second.edges }.ifEmpty { null }
}.orEmpty()

private fun Body.named(name: String) = faces.firstOrNull { it.name == FaceName(name) || FaceName(name) in it.origins }

private fun missing(edge: EdgeReference) = Problem(
    "the edge between ${edge.first.value} and ${edge.second.value} it runs along is not there any more",
    remedy = "pick the edges it runs along again",
)

private fun notStraightOrRound() = Problem(
    "it runs along an edge that is neither straight nor round",
    remedy = "run it along straight and round edges",
)

private fun offPlane() = Problem(
    "the edges it runs along do not reach the plane its profile is drawn on at an end",
    remedy = "draw the profile on a plane through an end of the edges, square to them",
)

private fun unchained() = Problem(
    "the edges it runs along do not meet end to end in one path",
    remedy = "run it along edges that meet end to end",
)

/** The outline [profile] is where it is one of its own, frozen, or a face's ([faceOutline]); null for a sketch's regions. */
internal fun outlineOf(profile: ProfileDefinition, does: String, bodies: Map<BodyId, Body>, part: Part): ProfileDefinition.Frozen? =
    when (profile) {
        is ProfileDefinition.Frozen -> profile
        is ProfileDefinition.Face -> faceOutline(profile.link, does, bodies, part)
        else -> null
    }

/**
 * The outline of the flat face [link] names among [bodies], as it lies now: what a sweep of a face carries, following the
 * face as edits move it. [does] says what the feature does with it, as "a sweep carries"; [part] names the face.
 */
private fun faceOutline(link: FaceLink, does: String, bodies: Map<BodyId, Body>, part: Part): ProfileDefinition.Frozen {
    val faces = link.faces(bodies).ifEmpty {
        refused(
            Problem(
                "the face it ${does.substringAfterLast(' ')}, ${Names.onLink(part, link)}, is not there now",
                remedy = "bring the face back, or pick another",
            ),
        )
    }
    return frozen(
        faces.map { face ->
            when (val outline = Prisms.outline(face)) {
                is Outcome.Done -> outline.value
                is Outcome.Failed -> refused(problemOf(outline.failure))
            }
        },
    )
}

private fun refused(problem: Problem): Nothing = throw FeatureFailure(problem)
