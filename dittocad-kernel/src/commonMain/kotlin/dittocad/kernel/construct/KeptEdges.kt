package dittocad.kernel.construct

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * The edges a move leaves between two faces that stay, each still on the curve it had between those two faces in
 * [whole], the body the move began on, and the corners on them. Such an edge is not met anew: where the two faces touch
 * along it, as a file's side running on smoothly into a round, a search for where they meet finds a curve as far off
 * the file's as the square root of how far apart the file left them, and the corners at its ends no point at all. A
 * corner on such an edge is where the third face there crosses the edge's own curve, and is held to the two faces as
 * loosely as the edge itself lies on them.
 */
internal class KeptEdges(
    private val whole: Body,
    private val facesOf: Map<Edge, List<Face>>,
    private val facesAt: Map<Vertex, List<Face>>,
    private val edgesAt: Map<Vertex, List<Edge>>,
    private val made: MadeAnew,
    private val tolerance: Tolerance,
    private val fileLoose: (Curve) -> Double = { 0.0 },
) {
    private val wasBetweenKept = LinkedHashMap<Edge, Boolean>()

    /**
     * Whether [edge] lies on the curve an edge of [whole] lay on, between the same two faces: one a face closed up beside
     * left between them, only its ends to be found again.
     */
    private fun wasBetween(edge: Edge): Boolean = wasBetweenKept.getOrPut(edge) {
        val names = facesOf.getValue(edge).mapTo(LinkedHashSet()) { it.name }
        val anchor = names.minByOrNull { whole.facesCalled(it).size } ?: return@getOrPut false
        val users = whole.facesOf
        whole.facesCalled(anchor).any { face ->
            face.edges.any { original ->
                KeptEdgesWork.edgesChecked++
                original.curve == edge.curve && users[original]?.mapTo(LinkedHashSet()) { it.name } == names
            }
        }
    }

    /** Whether [edge] is one the move keeps on its curve between the faces it lay between. */
    private fun kept(edge: Edge): Boolean = edge !in made.rejoined || wasBetween(edge)

    /** How far [edge]'s own curve lies off its two faces, at its ends and middle: a file's edge as loosely as it was written. */
    fun strayOf(edge: Edge): Double {
        val at = listOf(edge.start, (edge.start + edge.end) / 2, edge.end).map(edge.curve::point)
        return facesOf.getValue(edge).maxOf { face -> at.maxOf { abs(face.surface.signedDistance(it)) } }
    }

    /**
     * Whether [vertex], a corner whose faces all stay, is where it was: each of its edges kept on its curve and reaching
     * it, and the corner on every face as near as the edges there lie on it.
     */
    fun whereItWas(vertex: Vertex): Boolean {
        val faces = facesAt.getValue(vertex)
        val edges = edgesAt.getValue(vertex)
        if (faces.size < CORNER_FACES || !faces.all(stays) || !edges.all(::kept)) return false
        // An edge lies off its faces as loosely as the file wrote its curve, and no more: a curve that lay between other
        // faces, as a fillet's rail left between the faces it rounded once it closed up, lies off them by the fillet's
        // depth, which places no corner.
        val reach = { edge: Edge -> maxOf(tolerance.linear, minOf(strayOf(edge), looseReach(fileLoose(edge.curve)))) }
        // Each edge's curve reaches the corner at its own end there: one whose corner the closing moved has to be met anew.
        val reached = edges.all { edge ->
            listOf(edge.startVertex to edge.start, edge.endVertex to edge.end).filter { it.first === vertex }
                .all { (_, t) -> edge.curve.point(t).distanceTo(vertex.position) <= reach(edge) }
        }
        return reached && faces.all { face ->
            val near = edges.filter { face in facesOf.getValue(it) }.maxOfOrNull(reach) ?: tolerance.linear
            abs(face.surface.signedDistance(vertex.position)) <= near
        }
    }

    /**
     * At [vertex], a corner of three faces: the edges between two that stay, and the third face, which crosses them. One
     * face moves and two stay; or all three stay at a corner a face closed up beside left to be met anew ([metAnew]), the
     * edge between the two whose own edge it was still theirs, kept, and the third met anew along the faces closed. Null
     * at any other corner.
     */
    fun crossedAt(vertex: Vertex, metAnew: Boolean): Pair<List<Edge>, Face>? {
        val faces = facesAt.getValue(vertex)
        val staying = faces.count(stays)
        val between = { edge: Edge -> facesOf.getValue(edge).let { pair -> pair.size == 2 && pair.all(stays) } }
        return when {
            staying == CORNER_FACES - 1 -> edgesAt.getValue(vertex).filter(between) to faces.single { !stays(it) }
            staying == CORNER_FACES && metAnew -> {
                val kept = edgesAt.getValue(vertex).filter { between(it) && kept(it) && it !in made.anew }
                kept.singleOrNull()?.let { edge -> faces.singleOrNull { it !in facesOf.getValue(edge) } }?.let { kept to it }
            }
            else -> null
        }
    }

    /**
     * Whether a point lies on each of [faces], those of a corner on [kept] edges: within the tolerance, or as loosely as
     * the kept edges along a face lie on it.
     */
    fun holding(faces: List<Face>, kept: List<Edge>, surfaceOf: (Face) -> Surface): (Vec3) -> Boolean {
        val reaches = faces.associateWith { face ->
            maxOf(tolerance.linear, kept.filter { face in facesOf.getValue(it) }.maxOfOrNull(::strayOf) ?: 0.0)
        }
        return { at -> faces.all { face -> abs(surfaceOf(face).signedDistance(at)) <= reaches.getValue(face) } }
    }

    /**
     * What a move changes: whether it leaves a face on its surface ([stays]), the edges it meets anew where faces closed
     * up beside them ([rejoined]), and those a change made on no curve yet ([anew]).
     */
    class MadeAnew(val stays: (Face) -> Boolean, val rejoined: Set<Edge>, val anew: Set<Edge>)

    private val stays = made.stays
}

/** How many original edges [KeptEdges] inspects when checking rejoined edges: stays constant as unrelated faces grow. */
internal object KeptEdgesWork {
    var edgesChecked: Long = 0L
}
