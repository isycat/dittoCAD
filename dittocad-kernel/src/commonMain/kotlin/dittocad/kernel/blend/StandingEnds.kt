package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Plane
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.max

/**
 * The flat ends a chamfer's wedge would leave standing as walls in the solid, seen before it is cut: the solid goes on past
 * such an end beside the bevel, or beside an inside edge it does not, and no flat face of it lies in the end's plane for the
 * end to be a part of.
 */
internal class StandingEnds(private val ctx: CarriedChamferContext) {
    /** How far across the bevel, and from it towards the wedge's third rail, the solid is asked for. */
    private val across = listOf(0.25, 0.5, 0.75)
    private val above = 0.1
    private val stations = 4
    private val rails = 3
    private val fit = ctx.fit.copy(linear = max(ctx.fit.linear, ctx.body.fit))
    private val taken = if (ctx.convex) Containment.INSIDE else Containment.OUTSIDE

    /**
     * Which of the ends "low" and "high" of [tool], a wedge ruled between three rails, [on] is left with. One cut off at a
     * wall is none, nor is one the chamfer stops flat at.
     */
    fun of(on: Body, tool: Body, names: WedgeNames = WedgeNames.RULED): List<String> = if (ctx.joints.isNotEmpty()) {
        emptyList()
    } else {
        listOf(names.low, names.high).zip(ends)
            .filter { (tag, end) -> end !in ctx.ask.splits && outcomeOf { stands(on, tool, tag, names.bevel) }.orNull() == true }
            .map { it.first }
    }

    private val ends: List<Vertex> = ctx.edge.let { edge ->
        listOf(edge.start to edge.startVertex, edge.end to edge.endVertex).sortedBy { it.first }.map { it.second }
    }

    private fun stands(on: Body, tool: Body, tag: String, bevelTag: String): Boolean {
        val named = { side: String -> tool.faces.singleOrNull { it.name.value == "${ctx.name}.chamfer.$side" } }
        val end = named(tag) ?: return false
        val bevel = named(bevelTag)?.edges.orEmpty()
        val corners = end.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
        val along = corners.mapNotNull { corner -> tool.edges.singleOrNull { it !in end.edges && it.endsAt(corner) } }
        val (sides, third) = along.partition { it in bevel }
        // The rails share their parameter, so a corner at another than the rest is one a wall cut off.
        val at = along.map { if (it.startVertex in corners) it.start else it.end }.distinct().singleOrNull()
        val whole = listOf(corners, along).all { it.size == rails } && third.size == 1
        if (at == null || !whole) return false
        val middle = (sides.first().start + sides.first().end) / 2
        // A lump of the wedge that is no part of the edge's own is left out of the chamfer, end and all: only what the solid
        // fills all the way from the middle of the wedge to its end is the edge's.
        return !isInAFaceOf(on, corners) && across.any { share ->
            (0..stations).all { step ->
                val t = at + (middle - at) * step / stations
                val foot = sides.map { it.curve.point(t) }.let { (a, b) -> a + (b - a) * share }
                on.locate(foot + (third.single().curve.point(t) - foot) * above, fit) == taken
            }
        }
    }

    private fun Edge.endsAt(corner: Vertex): Boolean = startVertex === corner || endVertex === corner

    private fun isInAFaceOf(on: Body, corners: List<Vertex>): Boolean = on.faces.any { face ->
        (face.surface as? Plane)?.let { plane -> corners.all { abs(plane.signedDistance(it.position)) <= fit.linear } } == true
    }
}

/** What the ends and the bevel of a wedge are called: one ruled between three rails, or a flat one, extruded. */
internal enum class WedgeNames(val low: String, val high: String, val bevel: String) {
    RULED("low", "high", "face"),
    EXTRUDED("bottom", "top", "side0"),
}
