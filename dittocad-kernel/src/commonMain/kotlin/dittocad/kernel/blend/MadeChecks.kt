package dittocad.kernel.blend

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.geometry.BALL_DOES_NOT_FIT
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.numbers.Message
import kotlin.math.acos
import kotlin.math.tan

/**
 * Those of [edges] of [body] that [made], a blend of them, still has as they were, between the same two faces: no blend
 * was made along them.
 */
internal fun leftSharp(body: Body, edges: List<Edge>, made: Body, tolerance: Tolerance): List<Edge> {
    val between = edges.filter { body.facesOn(it).size == 2 }.groupBy { edge -> body.facesOn(edge).map { it.name }.toSet() }
    return between.flatMap { (faces, asked) ->
        val beside = made.facesAnswering(faces.last()).flatMapTo(LinkedHashSet()) { it.edges }
        val standing = made.facesAnswering(faces.first()).flatMap { it.edges }.filter { it in beside }
        asked.filter { edge -> standing.any { it === edge || it.liesOn(edge, tolerance) } }
    }
}

/** Whether this edge runs from the same corner to the same corner as [other], through its middle. */
private fun Edge.liesOn(other: Edge, tolerance: Tolerance): Boolean = midpoint.distanceTo(other.midpoint) <= tolerance.linear &&
    listOf(startVertex, endVertex).all { end ->
        listOf(other.startVertex, other.endVertex).any { it.position.distanceTo(end.position) <= tolerance.linear }
    }

internal fun staysInside(body: Body, result: Body, tolerance: Tolerance): Boolean {
    if (result.isEmpty) return false
    val was = body.extent
    val margin = tolerance.linear + body.strayMost
    val added = result.descent?.takeIf { it.from === body.answers }?.added
    val edgesAsked = added?.flatMap { it.edges }?.distinct() ?: result.edges
    val verticesAsked = added?.let { edgesAsked.flatMap { listOf(it.startVertex, it.endVertex) }.distinct() } ?: result.vertices
    return verticesAsked.all { was.contains(it.position, margin) } && edgesAsked.all { was.contains(it.midpoint, margin) }
}

/**
 * Whether the faces [result] made, a blend past the whole of a face of [body], meet only faces about the two faces
 * [first] and [second] beside its edge: those at their corners. Split pieces of [body]'s own faces carry their
 * original face names in [Face.origins] and are not treated as new blend faces.
 */
internal fun staysBy(body: Body, result: Body, first: Face, second: Face): Boolean {
    val about = listOf(first, second).flatMapTo(LinkedHashSet()) { face ->
        val corners = face.edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
        face.edges.flatMap { body.facesOn(it) }.flatMap { it.edges }
            .filter { it.startVertex in corners || it.endVertex in corners }
            .flatMap { body.facesOn(it) }
            .map { it.name }
    }
    val fromBody = { other: Face -> body.faceNamed(other.name) != null || other.origins.any { body.faceNamed(it) != null } }
    val near = { other: Face -> other.name in about || other.origins.any(about::contains) }
    val added = result.descent?.takeIf { it.from === body.answers }?.added ?: result.faces.filterNot(fromBody)
    return added.all { blend -> blend.edges.flatMap { result.facesOn(it) }.all { !fromBody(it) || near(it) } }
}

/**
 * Whether a blend whose edge on [face] would lie [setback] from [edge], past the whole face, may run on onto a face
 * beyond it instead: one across an edge of [face] that does not touch [edge] (or any other edge of [face] on a two-
 * or three-edge face), at least that wide, as a blend passes a strip narrower than its size.
 */
internal fun restsBeyond(body: Body, edge: Edge, face: Face, setback: Double): Boolean {
    val ends = setOf(edge.startVertex, edge.endVertex)
    val across = face.edges.filter { it.startVertex !in ends && it.endVertex !in ends }.ifEmpty {
        face.edges.filter { it !== edge }
    }
    return across.flatMap { body.facesOn(it) }.any { it !== face && it.bounds.size.length >= setback }
}

/**
 * Whether [edges] are straight and every face at them and round their ends is a plane: there the sweep meets a
 * chamfer of two distances by the planes of the chamfers at each corner, each face cut back by its own distance.
 */
internal fun amongPlanes(body: Body, edges: List<Edge>): Boolean {
    if (edges.any { it.curve !is Line }) return false
    val ends = edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
    return edges.all { edge -> body.facesOn(edge).all { it.surface is Plane } } &&
        ends.all { vertex -> body.facesAt[vertex].orEmpty().all { it.surface is Plane } }
}

/** What a blend is refused with whose edge runs on smoothly into one that is not blended. */
internal const val RUNS_ON_UNBLENDED = "a blend ending where its edge runs on smoothly into an edge not blended is not built yet"

/** How the refusal of a blend ends whose cutter runs on past the edge's end into the solid. */
internal const val NOTCHES = "runs on past the edge's end into the solid there, and would cut a notch into it"

/** How the refusal of a blend ends whose faces turn so far towards each other that no section can be carried along them. */
internal const val CANNOT_CARRY_SECTION = "section cannot be carried along them"

/** What a refusal says when a blend's section cannot turn round an arc between its two faces. */
internal const val CANNOT_TURN_ARC = "cannot be carried round the arc between"

/** Phrase inside a [pastItsFaces] refusal. */
internal const val PAST_ITS_FACES = "past the whole face, which is "

/** Phrase inside a refusal where a blend reaches past the part's bounding box. */
internal const val OUTSIDE_PART = "outside the part"

/** Suffix of a refusal where a blend removes the entire solid. */
internal const val LEAVES_NOTHING = "leaves nothing of the volume"

private val SHAPE_REFUSALS = setOf(RUNS_ON_UNBLENDED, UNEQUAL_CORNER, MORE_THAN_ONE_RIM, CUTTER_FOLD_MESSAGE)
private val SHAPE_SUFFIXES = listOf(NOTCHES, CANNOT_CARRY_SECTION)

/**
 * Whether this refusal of a blend may come of edges a file keeps loosely, as where faces meant to meet at a corner miss
 * each other there: not one of a size no solid has room for, nor one of the way the solid runs on past the edge's ends,
 * nor one whose section cannot turn along its faces.
 */
internal fun Failure.isOfLooseEdges(): Boolean = kind != FailureKind.INVALID_INPUT && !isShapeRefusal(message)

private fun isShapeRefusal(message: String): Boolean =
    message in SHAPE_REFUSALS || SHAPE_SUFFIXES.any(message::endsWith) || CANNOT_TURN_ARC in message

/**
 * Why the blend of [edges] is too large, where one of them is convex with a face its blend's edge would lie past the
 * whole of: the contact on a face lies the [section]'s setback from the edge across it, and a face no wider than that
 * holds none of it. Null where every contact may lie on its face.
 */
internal fun pastItsFaces(
    body: Body,
    edges: List<Edge>,
    section: Section,
    made: Body? = null,
    beyond: Beyond = Beyond.WIDE_FACE_STAYING,
): Failure? = edges.firstNotNullOfOrNull { pastEdge(body, it, section, made, beyond) }

/** Where a blend's edge past the whole of a face may lie instead ([pastItsFaces]). */
internal enum class Beyond {
    /** On a face beyond it at least as wide ([restsBeyond]). */
    WIDE_FACE,

    /** On a face beyond it at least as wide, the blend made staying by the edge's two faces ([staysBy]). */
    WIDE_FACE_STAYING,

    /** On any face beyond it, the blend made staying by the edge's two faces. */
    ANY_FACE_STAYING,
}

private fun pastEdge(body: Body, edge: Edge, section: Section, made: Body?, beyond: Beyond): Failure? {
    val uses = body.usesOf[edge].orEmpty()
    val first = uses.singleOrNull { it.second.forward }?.first
    val second = uses.singleOrNull { !it.second.forward }?.first
    val at = edge.midpoint
    val tangent = edge.curve.derivative(edge.curve.parameter(at))
    if (first == null || second == null || ((first.normalAt(at) cross tangent) dot second.normalAt(at)) >= 0.0) return null
    val turn = acos((first.normalAt(at) dot second.normalAt(at)).coerceIn(-1.0, 1.0))
    val setback = when (section) {
        is Section.Round -> section.radius * tan(turn / 2)
        is Section.Flat -> minOf(section.distance, section.second)
    }
    val passes = { face: Face ->
        (beyond == Beyond.ANY_FACE_STAYING || restsBeyond(body, edge, face, setback)) &&
            (beyond == Beyond.WIDE_FACE || (made != null && staysBy(body, made, first, second)))
    }
    return listOf(first, second).firstOrNull { setback > it.bounds.size.length && !passes(it) }?.let { face ->
        Failure(
            FailureKind.INVALID_INPUT,
            Message.say(
                "the ${section.noun} of {} is too large for the edge between ${first.name} and ${second.name}: its edge on " +
                    "${face.name} would lie {} from it, past the whole face, which is {} across",
                Message.Size.Length(section.size),
                Message.Size.Length(setback),
                Message.Size.Length(face.bounds.size.length),
            ),
            at = listOf(at),
            faces = listOf(first.name, second.name),
            fix = Message.of("use a smaller ${section.noun}"),
        )
    }
}

/**
 * Whether joining split edges outside the picked ones ([Body.withSidesJoined]) can lift this refusal: not where a ball
 * cannot fit inside a curved face's radius, the requested size is non-positive or exceeds the face or part bounds, or
 * the picked edge's ends or section already rule out the blend.
 */
internal fun Failure.isLiftableBySideJoin(): Boolean = message !in UNLIFTABLE_BY_SIDE_JOIN &&
    UNLIFTABLE_SIDE_JOIN_SUFFIXES.none(message::endsWith) &&
    UNLIFTABLE_SIDE_JOIN_PARTS.none(message::contains)

/** Whether joining split pieces of a picked edge ([Body.withPiecesJoined]) leaves this refusal invariant. */
internal fun Failure.isUnliftableByPieceSplit(): Boolean = message == BALL_DOES_NOT_FIT || PAST_ITS_FACES in message

private val UNLIFTABLE_BY_SIDE_JOIN = setOf(
    BALL_DOES_NOT_FIT,
    RUNS_ON_UNBLENDED,
    UNEQUAL_CORNER,
    MORE_THAN_ONE_RIM,
    ZERO_FILLET,
    ZERO_CHAMFER,
)

private val UNLIFTABLE_SIDE_JOIN_SUFFIXES = listOf(
    LEAVES_NOTHING_INSIDE,
    TIGHT_CORNER,
    CANNOT_CARRY_SECTION,
    LEAVES_NOTHING,
)

private val UNLIFTABLE_SIDE_JOIN_PARTS = listOf(PAST_ITS_FACES, OUTSIDE_PART, CANNOT_TURN_ARC)

internal const val LEAVES_NOTHING_INSIDE = ": it leaves nothing of the face inside that edge"

internal const val TIGHT_CORNER = "turns round, and the blend could not be carried past that corner"

internal const val ZERO_FILLET = "a fillet of no radius removes nothing"

internal const val ZERO_CHAMFER = "a chamfer of no distance removes nothing"
