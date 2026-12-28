package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex

/** The upright's section shrinks to one point. Past it the cuts either side meet each other. */
internal class CutterCorner(private val corners: Corners, private val arc: Rim) {
    private val tip = checkNotNull(arc.apex)
    private val tolerance = corners.tolerance

    private inner class End(val vertex: Vertex, val rail: Edge, val beside: Edge, val wall: Face) {
        val foot = Vertex(arc.wallContactAt(rail, vertex.position))
        val generator = arc.sectionAt(tip, foot, vertex.position)
        val top: Curve = corners.sweeps[beside]?.contact(arc.plane) ?: corners.arcs[beside]?.planeCircle ?: beside.curve
        val cut: Surface? = corners.sweeps[beside]?.surface ?: corners.arcs[beside]?.surface

        fun met(at: Vertex, seam: List<Edge>) = Joint(
            ends = mapOf(rail to foot),
            contacts = mapOf(
                (arc.edge to arc.plane) to tip,
                (arc.edge to arc.wall) to foot,
                (beside to arc.plane) to at,
                (beside to wall) to foot,
            ),
            blendEnds = mapOf(arc.edge to listOf(generator), beside to (listOf(generator) + seam)),
        )

        fun stopped(at: Vertex, side: Surface): Pair<Joint, List<Edge>> {
            val point = crossingNear(rail.curve, side, vertex.position, arc.size, tolerance)
            val end = if (point.distanceTo(at.position) <= tolerance.linear) at else Vertex(point)
            val lower = segment(foot, end)
            val upper = if (end === at) null else seam(wall.surface, side, end, at)
            val start = vertex === beside.startVertex
            val tangent = beside.curve.derivative(if (start) beside.start else beside.end).normalized()
            val normal = tangent * if (start == arc.convex) -1.0 else 1.0
            val stop = Plane(Frame.fromZ(foot.position, normal))
            val back = seam(stop, side, tip, end)
            val name = FaceName("${corners.name}[${arc.plane.name}|${arc.wall.name}|${wall.name}]")
            val face = Face(stop, true, listOf(closedLoop(listOf(lower, generator, back), stop, true)), name)
            val joint = Joint(
                ends = mapOf(rail to foot, beside to at),
                contacts = mapOf((arc.edge to arc.plane) to tip, (arc.edge to arc.wall) to foot),
                links = mapOf(wall to listOfNotNull(lower, upper)),
                blendEnds = mapOf(arc.edge to listOf(generator)),
                corners = listOf(face),
            )
            return joint to listOfNotNull(back, upper)
        }
    }

    private fun end(vertex: Vertex): End? {
        val turns = corners.turnsAt(vertex)
        val side = turns.singleOrNull { it.face !== arc.wall && it.face !== arc.plane } ?: return null
        val round = turns.singleOrNull { it.face === arc.wall } ?: return null
        val (rail, beside) = listOf(side.arriving.edge, side.leaving.edge).partition {
            it === round.arriving.edge || it === round.leaving.edge
        }
        return beside.singleOrNull()?.takeIf { runOnAt(arc.edge, it, vertex) }?.let { on ->
            rail.singleOrNull()?.let { End(vertex, it, on, side.face) }
        }
    }

    fun joints(): Map<Vertex, Joint> {
        val ends = listOf(arc.edge.startVertex, arc.edge.endVertex).mapNotNull(::end)
        val (cuts, walls) = ends.partition { it.cut != null }
        if (ends.size != 2 || cuts.isEmpty()) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, "the arc has no pair of tangent edges to meet past its tip", listOf(arc.edge.midpoint))
        }
        val (a, b) = ends
        val at = Vertex(crossingNear(a.top, b.top, tip.position, tolerance))
        if (walls.isEmpty()) {
            val seam = seam(checkNotNull(a.cut), checkNotNull(b.cut), tip, at)
            return ends.associate { it.vertex to it.met(at, listOf(seam)) }
        }
        val wall = walls.single()
        if (wall.rail.curve !is Line) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, "the end of the cut meets a curved rail", listOf(wall.vertex.position))
        }
        val kept = cuts.single()
        val (stop, seam) = wall.stopped(at, checkNotNull(kept.cut))
        return mapOf(wall.vertex to stop, kept.vertex to kept.met(at, seam))
    }

    private fun seam(a: Surface, b: Surface, from: Vertex, at: Vertex): Edge {
        if (a is Plane && b is Plane) return segment(from, at)
        val round = arc.surface is Torus && (a is Torus || b is Torus)
        val curve = if (from === tip && round) {
            filletSeam(a, b, at.position, from.position, tolerance)
        } else {
            between(a, b, from.position, at.position, tolerance)
        }
        return along(curve, from, at, (from.position + at.position) / 2.0)
    }
}
