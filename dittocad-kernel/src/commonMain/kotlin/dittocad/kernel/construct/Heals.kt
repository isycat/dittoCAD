package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.over

/**
 * Faces taken out of a solid and the gap they leave closed by the faces round them, as Delete on a face of any solid does:
 * a fillet, with the chain it runs on into, gives back the sharp edges it rounded; a hole or a pocket whose rims are
 * openings in the faces round it is filled, those faces whole again; any other face closes to a point where the faces
 * round it meet, as a corner's small face does.
 */
object Heals {
    fun deleteFaces(body: Body, faces: Set<FaceName>, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> = outcomeOf {
        val missing = faces - body.faces.mapTo(HashSet()) { it.name }
        if (faces.isEmpty() || missing.isNotEmpty()) {
            val named = missing.joinToString { it.value }
            fail(FailureKind.INVALID_INPUT, "the faces $named to delete are not faces of the solid", faces = missing.toList())
        }
        val worked = tolerance.over(body)
        val rounds = Rounds.of(body, worked).mapTo(HashSet()) { it.face }
        when {
            faces.all { it in rounds } -> Rounds.remove(body, faces, tolerance).orFail()
            else -> filled(body, faces, worked) ?: Resurfacing(body, Unrounding(faces, emptySet()), tolerance).result()
        }
    }

    /**
     * [body] without [faces] where each edge between them and the rest is on a loop of another face that holds nothing
     * else, an opening that face is whole without: a hole filled, a pocket or a boss's walls gone. Null where they are not.
     */
    private fun filled(body: Body, faces: Set<FaceName>, tolerance: Tolerance): Body? {
        val taken = body.faces.filterTo(HashSet()) { it.name in faces }
        val edges = taken.flatMapTo(HashSet()) { it.edges }
        val kept = body.faces.filterNot { it in taken }
        val openings = kept.flatMap { face -> openingsOf(face, edges).map { face to it } }
        val closed = openings.flatMapTo(HashSet()) { (_, loop) -> loop.coedges.map { it.edge } }
        val bordering = kept.flatMap { face -> face.edges.filter { it in edges } }
        if (openings.isEmpty() || bordering.any { it !in closed }) return null
        val gone: Map<Face, Set<Loop>> = openings.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
        val whole = Body(
            kept.map { face ->
                gone[face]?.let { loops -> Face(face.surface, face.forward, face.loops.filterNot { it in loops }, face.name, face.origins) }
                    ?: face
            },
        )
        return whole.takeIf { BodyCheck.findings(it, tolerance).isEmpty() }
    }

    /** The loops of [face] made of [edges] alone, where it keeps another: the openings it is whole without. */
    private fun openingsOf(face: Face, edges: Set<Edge>): List<Loop> =
        face.loops.filter { loop -> loop.coedges.all { it.edge in edges } }.takeIf { it.size < face.loops.size }.orEmpty()
}
