package dittocad.kernel.blend

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The chamfer of a straight inside edge between two flat faces that both turn away smoothly past its ends, as a groove's
 * walls do into the rounds at its mouth, while the groove's bottom goes on between those as an edge not picked. From where
 * its sides come to the ends of the flat faces the bevel follows that edge and sinks towards it, narrowing as the groove
 * does, and halfway along it has narrowed to a point.
 */
internal class NarrowedEnds(private val ctx: CarriedChamferContext, private val sweep: ChamferCurveSweep) {
    private val fit = ctx.fit
    private val travel = (ctx.edge.endVertex.position - ctx.edge.startVertex.position).normalized()
    private val across = ctx.edge.midpoint.let { mid ->
        listOf(ctx.first.normalAt(mid) cross travel, travel cross ctx.second.normalAt(mid)).map(Vec3::normalized)
    }
    private val chord = (across[1] * ctx.d2 - across[0] * ctx.d1).normalized()
    private val depth = (across[0] * ctx.d1).let { it - chord * (it dot chord) }

    /** How far the wedge stands in the walls past the bevel's sides, and in the solid under the edge. */
    private val overhang = sweep.insideOverhang(depth.length)

    /** What the wedge's corners lie off the bevel's sides and the edge by. */
    private val sunk = listOf(-chord, chord, -depth.normalized()).map { it * overhang }

    fun applyTo(on: Body): Body? {
        val wedge = endAt(ctx.edge.startVertex)?.let { start -> endAt(ctx.edge.endVertex)?.let { end -> wedge(start, end) } } ?: return null
        val (made, lumps) = ctx.cut(on, wedge)
        return made.takeIf { lumps.singleOrNull()?.let(ctx::holdsEdge) == true }
    }

    private fun endAt(at: Vertex): End? {
        // As nearly smooth as the body holds its edges.
        val next = ctx.body.continuation(ctx.edge, at, max(smoothWithin(ctx.size, fit), ctx.body.fit / ctx.size)) ?: return null
        val sides = listOf(ctx.first to across[0] * ctx.d1, ctx.second to across[1] * ctx.d2).map { (face, side) ->
            sideAt(face, at, side)?.let { it - at.position } ?: return null
        }
        return End(next, at, sides + Vec3.ZERO)
    }

    /** Where the bevel's side on the flat [face], [side] from the edge, comes to the face's border at the edge's end [at]. */
    private fun sideAt(face: Face, at: Vertex, side: Vec3): Vec3? {
        val border = face.edges.singleOrNull { it !== ctx.edge && it.otherVertex(at) != null } ?: return null
        val level = Plane(Frame.fromZ(at.position + side, side.normalized()))
        return curveSurfaceContact(border.curve, min(border.start, border.end), max(border.start, border.end), level, fit).parameters
            .map(border.curve::point).minByOrNull { it.distanceTo(at.position) }
    }

    /** An end [at] of the edge, past which [next] goes on, and the [corners] of the chamfer's section there, from that end. */
    private inner class End(private val next: Edge, private val at: Vertex, private val corners: List<Vec3>) {
        private val from = if (next.startVertex === at) next.start else next.end
        private val half = (next.start + next.end) / 2 - from

        /** How long the way to halfway along [next] would be, gone all the way as fast as it is entered. */
        private val reach = (next.curve.derivative(from) * half).length

        /** How far the wedge goes on past the end: to where the bevel has sunk half its overhang under [next]. */
        val past = reach * sqrt(1 + overhang / 2 / depth.length)

        /** The wedge's corner [i] at [by] past the end, the section having shrunk by the square of the way gone. */
        fun point(by: Double, i: Int): Vec3 =
            next.curve.point(from + half * (by / reach)) + corners[i] * (1 - (by / reach) * (by / reach)) + sunk[i]

        fun slope(by: Double, i: Int): Vec3 =
            (next.curve.derivative(from + half * (by / reach)) * half - corners[i] * (2 * by / reach)) / reach
    }

    private fun wedge(start: End, end: End): Body? {
        val length = ctx.edge.startVertex.position.distanceTo(ctx.edge.endVertex.position)
        // Along a flat face a side runs dead straight, only faster where it has further to go, so that it enters both ends evenly.
        val late = { i: Int -> end.point(0.0, i) - start.point(0.0, i) - travel * length }
        val point = { t: Double, i: Int ->
            when {
                t <= 0.0 -> start.point(-t, i)
                t >= length -> end.point(t - length, i)
                else -> (t / length).let { u -> start.point(0.0, i) + travel * t + late(i) * (u * u * (3 - 2 * u)) }
            }
        }
        val slope = { t: Double, i: Int ->
            when {
                t <= 0.0 -> -start.slope(-t, i)
                t >= length -> end.slope(t - length, i)
                else -> (t / length).let { u -> travel + late(i) * (u * (1 - u) * 2 * 3 / length) }
            }
        }
        val order = if (((chord cross sunk[2]) dot travel) < 0) listOf(1, 0, 2) else listOf(0, 1, 2)
        val (low, high) = -start.past to length + end.past
        val rails = order.map { i -> { t: Double -> point(t, i) } to { t: Double -> slope(t, i) } }
        return sweep.buildRuledWedge(low, high, hermitesThrough(rails, low, high, fit.linear, listOf(0.0, length)))
    }

    companion object {
        /** Whether the edge of [ctx] is a whole straight inside edge between two flat faces that meet in a corner. */
        fun suits(ctx: CarriedChamferContext): Boolean {
            val (a, b) = listOf(ctx.first.surface, ctx.second.surface).map { (it as? Plane)?.frame?.z ?: return false }
            val inside = !ctx.convex && (a cross b).length > ctx.fit.angular
            return inside && ctx.edge.curve is Line && !ctx.isPartOfAnEdge
        }
    }
}
