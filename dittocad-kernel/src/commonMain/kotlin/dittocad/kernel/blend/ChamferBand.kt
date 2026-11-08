package dittocad.kernel.blend

import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/**
 * A chamfer of [distance] along a closed curved edge: each face is cut where its points lie at that distance from the
 * edge in the edge's normal planes, as a straight edge's and a square rim's chamfers are, and the chamfer runs straight
 * across from one cut to the other in each normal plane.
 */
internal class ChamferBand(val edge: Edge, uses: List<Pair<Face, Coedge>>, private val distance: Double, private val name: String) {
    private val first: Face = uses.single { it.second.forward }.first
    private val second: Face = uses.single { !it.second.forward }.first

    /** The face's normal crossed with the way the face uses the edge points into the face. */
    private fun cut(face: Face): Edge {
        val side = (if (face.forward) 1.0 else -1.0) * (if (face === first) 1.0 else -1.0)
        val foot = NormalFoot(edge.curve, face.surface, distance, side)
        val vertex = Vertex(foot.point(edge.start))
        return Edge(foot, edge.start, edge.end, vertex, vertex)
    }

    private val onFirst = cut(first)
    private val onSecond = cut(second)

    private val surface = Ruled(onFirst.curve, onSecond.curve)

    /** Whether the edge is convex: the second face turns away from the first's side of it. */
    private val convex: Boolean = run {
        val at = edge.curve.point(edge.start)
        ((first.normalAt(at) cross edge.curve.derivative(edge.start)) dot second.normalAt(at)) < 0.0
    }

    /** The chamfer's outward normal points towards the edge it removes, or away from the edge it fills. */
    private val forward: Boolean = run {
        val t = edge.start
        val middle = surface.point(Vec2(t, HALF))
        ((surface.normal(Vec2(t, HALF)) dot (edge.curve.point(t) - middle)) > 0.0) == convex
    }

    /** The cut that replaces the edge on [face], used as the face used the edge. */
    fun contactUse(face: Face): Coedge? = when {
        face === first -> Coedge(onFirst, true)
        face === second -> Coedge(onSecond, false)
        else -> null
    }

    val band: Face by lazy {
        Face(
            surface,
            forward,
            listOf(Loop(listOf(Coedge(onFirst, false))), Loop(listOf(Coedge(onSecond, true)))),
            FaceName(listOf(first.name.value, second.name.value).sorted().joinToString("|", "$name[", "]")),
        )
    }

    private companion object {
        const val HALF = 0.5
    }
}
