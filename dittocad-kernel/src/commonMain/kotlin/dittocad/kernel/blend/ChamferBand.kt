package dittocad.kernel.blend

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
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
 * A chamfer of [distance] along a curved edge: each face is cut where its points lie at that distance from the edge in
 * the edge's normal planes, as a straight edge's and a square rim's chamfers are, and the chamfer runs straight across
 * from one cut to the other in each normal plane. Along a closed edge it is a band; along an open one it ends where the
 * faces at the edge's ends cut it.
 */
internal class ChamferBand(
    val edge: Edge,
    uses: List<Pair<Face, Coedge>>,
    val distance: Double,
    val name: String,
    private val over: ClosedFloatingPointRange<Double>? = null,
) {
    val first: Face = uses.single { it.second.forward }.first
    val second: Face = uses.single { !it.second.forward }.first

    /** The face's normal crossed with the way the face uses the edge points into the face. */
    private fun foot(face: Face): NormalFoot {
        val side = (if (face.forward) 1.0 else -1.0) * (if (face === first) 1.0 else -1.0)
        // A line runs on without end: the cut is taken about the edge, as far again past either end as the edge is long.
        val within = over ?: (edge.curve as? Line)?.let { (edge.end - edge.start).let { length -> edge.start - length..edge.end + length } }
        return NormalFoot(edge.curve, face.surface, distance, side, within)
    }

    private val onFirst = foot(first)
    private val onSecond = foot(second)

    /** Where the chamfer cuts [face], one of its two. */
    fun contactOn(face: Face): Curve = if (face === first) onFirst else onSecond

    val surface = Ruled(onFirst, onSecond)

    /** Whether the edge is convex: the second face turns away from the first's side of it. */
    val convex: Boolean by lazy {
        val at = edge.curve.point(edge.start)
        ((first.normalAt(at) cross edge.curve.derivative(edge.start)) dot second.normalAt(at)) < 0.0
    }

    /** The chamfer's outward normal points towards the edge it removes, or away from the edge it fills. */
    val forward: Boolean by lazy {
        val t = edge.start
        val middle = surface.point(Vec2(t, HALF))
        ((surface.normal(Vec2(t, HALF)) dot (edge.curve.point(t) - middle)) > 0.0) == convex
    }

    /** A closed edge's cut by [foot], all the way round. */
    private fun allRound(foot: NormalFoot): Edge {
        val vertex = Vertex(foot.point(edge.start))
        return Edge(foot, edge.start, edge.end, vertex, vertex)
    }

    private val firstRound by lazy { allRound(onFirst) }
    private val secondRound by lazy { allRound(onSecond) }

    /** The cut that replaces a closed edge on [face], used as the face used the edge; an open edge's cuts come from its ends. */
    fun contactUse(face: Face): Coedge? = when {
        !edge.isClosed -> null
        face === first -> Coedge(firstRound, true)
        face === second -> Coedge(secondRound, false)
        else -> null
    }

    /** The band along a closed edge. */
    val band: Face by lazy {
        Face(
            surface,
            forward,
            listOf(Loop(listOf(Coedge(firstRound, false))), Loop(listOf(Coedge(secondRound, true)))),
            faceName,
        )
    }

    /** The name of the chamfer's face: the chamfer's, with the two faces it lies between. */
    val faceName: FaceName get() = FaceName(listOf(first.name.value, second.name.value).sorted().joinToString("|", "$name[", "]"))

    private companion object {
        const val HALF = 0.5
    }
}
