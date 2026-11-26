package dittocad.kernel.construct

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName

/** How far apart two faces' outward normals may point from opposite at a knife edge: about a degree. */
internal const val KNIFE = 0.02

/** At how many steps along an edge its faces' normals are compared. */
private const val KNIFE_SAMPLES = 4

/**
 * The edges of [face] where it meets another face in a knife edge, each with that face: the two meet smoothly but
 * fold back on each other, their outward normals opposite all along it within about a degree ([KNIFE]: a file's fit leaves them apart by some hundredths of one), so the solid between them thins to nothing
 * there, as a bottle's neck bead does where its rolled lip comes back to the neck (decision 12).
 */
internal fun Body.knifeEdgesOf(face: Face): List<Pair<Edge, Face>> = face.edges.mapNotNull { edge ->
    val other = faces.singleOrNull { it !== face && edge in it.edges } ?: return@mapNotNull null
    val opposite = { p: Vec3 ->
        runCatching { (face.normalAt(p) + other.normalAt(p)).length <= KNIFE }.getOrDefault(false)
    }
    // Most edges are told apart at their middle alone.
    val along = edge.samples(KNIFE_SAMPLES).let { if (edge.isClosed) it.dropLast(1) else it.drop(1).dropLast(1) }
    val folded = opposite(edge.midpoint) && along.all(opposite)
    if (folded) edge to other else null
}

/**
 * Why a move of [face] that could not be made is refused, where the face meets another in a knife edge ([knifeEdgesOf]):
 * that is the cause, and the edge is lit by the faces either side of it and points along it. Null where it has none.
 */
internal fun Body.knifeEdgeRefusal(face: FaceName): Failure? {
    val moved = faceNamed(face) ?: return null
    val knives = knifeEdgesOf(moved).takeIf { it.isNotEmpty() } ?: return null
    return Failure(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "moving a face that meets another in a knife edge, the two folding back on each other with no angle between " +
            "them, is not built yet",
        knives.flatMap { (edge, _) -> edge.samples(KNIFE_SAMPLES) }.distinct(),
        (listOf(face) + knives.map { it.second.name }).distinct(),
    )
}
