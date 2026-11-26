package dittocad.kernel.check

import dittocad.kernel.boolean.overlapping
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * Where an edge of a shell passes through one of the same shell's faces, from one side of it to the other, at a point
 * inside the face: a shell passing through itself. Its faces' boundaries need not cross for that ([EdgeCrossings]): a
 * face folded down through the floor of the solid crosses it along a ring inside the floor, and its own edges pass
 * through the floor where the ring turns, with every face a region of its surface, every edge used rightly once each
 * way and the shell facing out. Every curve where two faces of a shell pass through each other ends on an edge passing
 * through one of them or runs round inside both; a ring inside both is not found here.
 *
 * Shells are asked of their own faces alone: two lumps of a file may overlap ([BodyCheck]'s orientation), as a
 * bearing's shield pressed into its ring. Faces on a searched surface, a B-spline's, are not asked, as [EdgeCrossings]
 * asks none. Where [fresh] faces are given, a pair is asked only where the face or one beside the edge is one of them:
 * a pair of faces kept as they were passed through each other before, or not.
 */
internal class Piercings(private val tolerance: Tolerance) {
    /** An edge, [edge], passing through [face] at [at], and the faces beside the edge. */
    class Piercing(val at: Vec3, val edge: Edge, val face: Face, val beside: List<Face>)

    /**
     * The first edge of [body] passing through a face of its own shell; null where none does. [before], the solids the
     * body was made from, carry such a pass over where one of them passes through itself there on the same surfaces.
     */
    fun of(body: Body, fresh: Set<Face>? = null, before: List<Body> = emptyList()): Piercing? {
        val shellOf = HashMap<Face, Int>().also { of -> body.shells.forEachIndexed { index, shell -> shell.forEach { of[it] = index } } }
        val across = body.facesOf
        val faces = body.faces.filterNot { it.surface.isSearched }
        val edges = across.keys.toList()
        return pairs(edges, faces, across, fresh).asSequence()
            .onEach { CheckWork.piercingPairs++ }
            .filter { (edge, face) ->
                val beside = across.getValue(edge)
                face !in beside && beside.all { shellOf[it] == shellOf[face] } &&
                    !misses(face.surface, edge.bounds, face.bounds, tolerance.linear)
            }
            .firstNotNullOfOrNull { (edge, face) ->
                CheckWork.pierced++
                outcomeOf { through(edge, face) }.orNull()?.let { Piercing(it, edge, face, across.getValue(edge)) }
                    ?.takeUnless { before.any { solid -> passedThroughIn(solid, it) } }
            }
    }

    /**
     * The pairs of [edges] and [faces] whose boxes meet, in the order testing every pair gives, of those holding a face
     * of [fresh] or an edge beside one ([across]), or all where none is given: the edges beside a fresh face are boxed
     * against every face, and every edge against the fresh faces, so only the boxes near what is fresh are swept.
     */
    private fun pairs(edges: List<Edge>, faces: List<Face>, across: Map<Edge, List<Face>>, fresh: Set<Face>?): List<Pair<Edge, Face>> {
        if (fresh == null) return overlapping(edges, faces, tolerance.linear, Edge::bounds, Face::bounds)
        val edgeAt = edges.withIndex().associate { (index, edge) -> edge to index }
        val faceAt = faces.withIndex().associate { (index, face) -> face to index }
        val besideFresh = edges.filter { edge -> across.getValue(edge).any { it in fresh } }
        val near = overlapping(besideFresh, faces, tolerance.linear, Edge::bounds, Face::bounds) +
            overlapping(edges, faces.filter { it in fresh }, tolerance.linear, Edge::bounds, Face::bounds)
        return near.distinct().sortedWith(compareBy({ edgeAt.getValue(it.first) }, { faceAt.getValue(it.second) }))
    }

    /**
     * A point inside [face] where [edge] passes through its surface between its ends, from one side to the other: where
     * the surface's signed distance changes sign between two of [SAMPLES] points along the edge, each side clear of the
     * surface by more than the tolerance, found by halving. An edge that touches the surface, as a run-out does the
     * round it runs on into, never changes side and is never sought along: a touch costs a search of its own and says
     * nothing here. An end of the edge on a corner of the face lies on it, however far off the surface the corner
     * stands: a file's corners lie within its fit of their faces, and an edge reaching the face's surface just short of
     * a corner it ends on past it meets the face at the corner, as it does one on it. An edge passing through and back
     * between two points is not found.
     */
    private fun through(edge: Edge, face: Face): Vec3? {
        val surface = face.surface
        val at = { t: Double -> edge.curve.point(t) }
        val side = { t: Double -> surface.signedDistance(at(t)) }
        val clear = tolerance.linear
        val ts = DoubleArray(SAMPLES + 1) { edge.start + (edge.end - edge.start) * it / SAMPLES }
        val corner = { end: Vertex -> face.edges.any { it.startVertex === end || it.endVertex === end } }
        val sides = DoubleArray(SAMPLES + 1) { i ->
            when {
                i == 0 && corner(edge.startVertex) -> 0.0
                i == SAMPLES && corner(edge.endVertex) -> 0.0
                else -> side(ts[i])
            }
        }
        return (1..SAMPLES).firstNotNullOfOrNull { i ->
            val (low, high) = sides[i - 1] to sides[i]
            if (abs(low) <= clear || abs(high) <= clear || (low < 0.0) == (high < 0.0)) return@firstNotNullOfOrNull null
            var (from, to) = ts[i - 1] to ts[i]
            repeat(HALVINGS) {
                val middle = (from + to) / 2
                if ((side(middle) < 0.0) == (low < 0.0)) from = middle else to = middle
            }
            at((from + to) / 2).takeIf { face.locate(it, tolerance) == Containment.INSIDE }
        }
    }

    /**
     * Whether [solid] passed through itself where [piercing] lies: it holds a face on the pierced face's surface and one
     * on the surface of a face beside the edge, both reaching the point, as a file's wall run on through another does.
     */
    private fun passedThroughIn(solid: Body, piercing: Piercing): Boolean {
        val reaching = { face: Face -> face.locate(piercing.at, tolerance) != Containment.OUTSIDE }
        val surfaces = piercing.beside.map { it.surface }
        return solid.faces.any { it.surface === piercing.face.surface && reaching(it) } &&
            solid.faces.any { face -> surfaces.any { it === face.surface } && reaching(face) }
    }

    private companion object {
        /** How many pieces an edge is looked along in for a change of side. */
        const val SAMPLES = 32

        /** How many times the piece a change of side lies in is halved: to well under a micron on a metre's edge. */
        const val HALVINGS = 40
    }
}
