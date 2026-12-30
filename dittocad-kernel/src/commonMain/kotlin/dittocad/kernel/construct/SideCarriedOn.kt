package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.rolledOnTo
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops

/**
 * A fillet's side that a file wrote as a B-spline ending where the fillet took it over, rolled on to where
 * the fillet's other side comes to it, with the edges it shares there with the faces at the fillet's ends: it covers
 * then what the fillet leaves when it comes off. Everything else of [body] stays as it is.
 */
internal class SideCarriedOn(private val body: Body, asked: Tolerance) {
    private val tolerance = asked.over(body)
    private val borders = RoundBorders(tolerance)

    /** [body] with the B-spline [side] of [fillet] carried on to [other]; null where it is none, or an edge does not follow it. */
    fun towards(fillet: Face, side: Face, other: Face): Body? {
        val surface = side.surface as? BSplineSurface ?: return null
        val rail = side.edges.singleOrNull { fillet in body.facesOn(it) } ?: return null
        val spokes = listOf(rail.startVertex, rail.endVertex).associateWith { at ->
            side.edges.singleOrNull { it !== rail && (it.startVertex === at || it.endVertex === at) } ?: return null
        }
        val carried = surface.rolledOnTo(listOf(rail.startVertex.position, rail.endVertex.position), other.surface, tolerance)
            ?: return null
        val anew = LinkedHashMap<Edge, Coedge>()
        spokes.values.forEach { edge ->
            // A circle or a line runs on by itself; a B-spline ends with the file's edge, and is found on the side anew.
            if (edge.curve is BSplineCurve) anew[edge] = followed(edge, side, carried) ?: return null
        }
        val affected = LinkedHashSet<Face>()
        affected += side
        anew.keys.forEach { affected += body.facesOn(it) }
        val replaced = affected.associateWith { face -> listOf(updatedFace(face, side, carried, anew)) }
        return carriedBody(body, replaced, emptyList())
    }

    private fun updatedFace(face: Face, side: Face, carried: BSplineSurface, anew: Map<Edge, Coedge>): Face {
        val on = if (face === side) Face(carried, face.forward, face.loops, face.name, face.origins) else face
        return if (on.edges.none { it in anew }) {
            on
        } else {
            on.withLoops(on.loops.map { loop -> Loop(loop.coedges.map { use -> anew[use.edge]?.usedAs(use) ?: use }) })
        }
    }

    /** [edge] on the curve where [carried] and the face across it meet, which goes on past its ends, and whether it runs the way [edge] did. */
    private fun followed(edge: Edge, side: Face, carried: BSplineSurface): Coedge? {
        val across = body.facesOn(edge).singleOrNull { it !== side } ?: return null
        val curve = borders.crossing(carried, across.surface, edge.startVertex, edge.endVertex) ?: return null
        return borders.between(curve, edge.startVertex, edge.endVertex)
    }

    /** This use of an edge made anew, taken the way [use] took the one it stands in for. */
    private fun Coedge.usedAs(use: Coedge) = Coedge(edge, forward == use.forward)
}
