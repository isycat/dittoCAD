package dittocad.kernel.construct

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetClearance
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Piece
import dittocad.kernel.geometry.Piecing
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.spans
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.withFaces

// A pull can run through the walls on its way out, leaving only the panels at smooth seams.
internal class ConvergingWalls private constructor(
    private val source: Face,
    val caps: List<Face>,
    val laid: Map<Edge, Face>,
    private val ends: Map<FaceName, Face>,
    private val supports: Map<FaceName, Face>,
    private val fit: Tolerance,
) {
    fun past(tool: Body): Boolean {
        val landing = tool.faceNamed(source.name)?.surface as? OffsetSurface ?: return false
        val proof = PastCaps(caps, landing, fit)
        val pieces = Piecing(fit.linear, 1.0 / landing.base.hull.size.length)
        return landing.base.spans.all { proof.past(pieces.root(it)) }
    }

    fun joined(made: Body): Boolean {
        if (made.faceNamed(source.name) != null) return false
        val kept = supports.all { (name, wall) ->
            made.facesAnswering(name).all { it.continues(wall) }
        }
        return kept && ends.all { (name, beside) ->
            val panel = made.facesAnswering(name).singleOrNull() ?: return@all false
            val joined = made.facesBeside(panel)
            val wanted = supports.values + beside
            joined.size == wanted.size && wanted.all { wall -> joined.any { it.continues(wall) } }
        }
    }

    // A cap can sort before the wall it extends when the union chooses one name for both.
    fun named(made: Body): Body {
        val changes = (supports.values + ends.values).mapNotNull { wall ->
            val same = made.facesAnswering(wall.name).singleOrNull() ?: return@mapNotNull null
            if (made.faceCalled(wall.name) != null || !same.continues(wall)) return@mapNotNull null
            same to listOf(Face(same.surface, same.forward, same.loops, wall.name, same.origins + wall.origins))
        }
        return made.withFaces(changes.toMap())
    }

    private fun Face.continues(wall: Face): Boolean {
        val at = edges.first().midpoint
        return wall.name in origins && surface.coincidesWith(wall.surface, fit, at) && (normalAt(at) dot wall.normalAt(at)) > 0.0
    }

    companion object {
        fun of(body: Body, face: Face, edges: List<Edge>, angled: Map<Edge, Face>, fit: Tolerance): ConvergingWalls? {
            val caps = angled.filter { (edge, wall) ->
                (face.normalAtMiddleOf(edge) dot wall.normalAtMiddleOf(edge)) > fit.angular
            }
            val supported = angled.values.all { it.surface is Plane || it.surface is Cylinder }
            val distinct = angled.values.distinct().size == angled.size
            val closes = caps.isNotEmpty() && caps.all { (edge, wall) -> inward(face, edge, wall, fit) }
            val supportedOnce = supported && distinct
            if (!supportedOnce || !closes || edges.size == angled.size) return null
            val panels = edges.mapIndexed { i, edge -> edge to FaceName("${face.name.value}~bsw$i") }.toMap()
            val supports = angled.mapKeys { (edge, _) -> panels.getValue(edge) }
            val ends = (panels - angled.keys).map { (edge, name) ->
                name to (body.facesOn(edge).singleOrNull { it !== face } ?: return null)
            }.toMap()
            return ConvergingWalls(face, caps.values.toList(), angled - caps.keys, ends, supports, fit)
        }

        // A wall that runs over the face has the inside of the face on its material side.
        private fun inward(face: Face, edge: Edge, wall: Face, fit: Tolerance): Boolean {
            val use = face.loops.single().coedges.single { it.edge === edge }
            val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
            val along = if (use.endParameter > use.startParameter) tangent else -tangent
            val left = face.normalAtMiddleOf(edge) cross along
            return (left dot wall.normalAtMiddleOf(edge)) < -fit.angular * left.length
        }
    }
}

private class PastCaps(caps: List<Face>, private val surface: OffsetSurface, private val fit: Tolerance) {
    private val clearance = caps.associateWith { OffsetClearance(it.surface, surface.distance, fit.linear) }

    // Each piece must lie strictly outside at least one of the half spaces retained by the cut.
    fun past(piece: Piece): Boolean {
        val normal = piece.curvatures?.normal
        if (normal != null) {
            val centre = piece.box.center + normal * surface.distance
            val outside = clearance.any { (cap, proof) ->
                val gap = cap.surface.signedDistance(centre)
                (if (cap.forward) gap else -gap) > fit.linear && proof.clear(piece)
            }
            if (outside) return true
        }
        return !piece.fixed && piece.size > fit.linear && piece.halves().all(::past)
    }
}
