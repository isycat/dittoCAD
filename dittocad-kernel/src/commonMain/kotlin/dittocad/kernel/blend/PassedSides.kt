package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.concurrent.Volatile
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The chamfer of an inside edge whose side passes over a face narrower than it onto those that one runs on into smoothly. */
internal class PassedSides(private val ctx: CarriedChamferContext) {
    private val edge = ctx.edge
    private val setback = Setback(ctx.fit)

    /** For each of the two faces beside the edge those its side of the bevel lies on past that one, anywhere along the edge. */
    private val onward: Map<Face, List<Face>> by lazy {
        listOf(ctx.first to ctx.d1, ctx.second to ctx.d2).associate { (face, distance) -> face to passedFrom(face, distance) }
    }

    /** The sides of a wedge that lie on other faces, and how much wider it gets there for each length it goes on past the edge. */
    inner class Wedge(private val spread: Double) {
        val onward: Map<Face, List<Face>> get() = this@PassedSides.onward

        /** [section] of the wedge [gone] past the edge's end: its bevel the same but wider on the sides that pass over. */
        fun widened(section: Triple<Vec3, Vec3, Vec3>, gone: Double): Triple<Vec3, Vec3, Vec3> {
            val (one, other) = section
            val fixed = listOf(ctx.first to one, ctx.second to other).singleOrNull { (face, _) -> onward.getValue(face).isEmpty() }?.second
                ?: ((one + other) / 2.0)
            return section.mapEach { fixed + (it - fixed) * (1.0 + gone * spread / one.distanceTo(other)) }
        }
    }

    /** The chamfer of [on], by a wedge gone straight on into the solid past both ends, wider there until no side of it is left bare. */
    fun applyTo(on: Body): Body? {
        if (ctx.convex || edge.isClosed) return null
        val reaches = listOf(edge.startVertex, edge.endVertex).associateWith { reachPast(it) ?: return null }
        if (onward.values.all { it.isEmpty() }) return null
        return generateSequence(1.0) { it * 2 }.takeWhile { it * ctx.size < ctx.body.bounds.size.length }
            .mapNotNull { ChamferCurveSweep(ctx, Wedge(it)).straightWedge(reaches::getValue) }
            .firstNotNullOfOrNull { outcomeOf { filled(on, it) }.orNull() }
    }

    private fun filled(on: Body, wedge: Body): Body? {
        val tool = ctx.ended(wedge)
        val (made, lumps) = ctx.cut(on, tool)
        val mine = ctx.atEdge(lumps)
        return (if (mine.size == lumps.size) made else ctx.isolatedCut(on, tool, mine, lumps))
            ?.takeIf { ctx.leavesNoWall(it) && BodyCheck.wholeSince(it, listOf(on), ctx.fit) }
    }

    /** How far past [end] the bevel goes straight on into the solid: into the faces the edge ends on, or the one it bends along. */
    private fun reachPast(end: Vertex): Double? = ctx.pastFaces(edge, end) ?: bentAway(end)

    /** How far the edge's tangent at [end], moved into its bend by the chamfer's size, runs before it leaves that, and its size over. */
    private fun bentAway(end: Vertex): Double? {
        val at = if (end === edge.startVertex) edge.start else edge.end
        val curvature = EdgeTurns(ctx).at(edge.curve, at, min(edge.start, edge.end), max(edge.start, edge.end)).curvature
        val open = ctx.first.normalAt(end.position) + ctx.second.normalAt(end.position)
        val across = 2 / curvature.length - ctx.size
        return if ((curvature dot open) > 0.0 && across > 0.0) ctx.size + sqrt(ctx.size * across) else null
    }

    private fun passedFrom(face: Face, distance: Double): List<Face> {
        val smooth = face.edges.filter { it !== edge }.flatMap { border ->
            ctx.body.facesOn(border).filter { it !== face && smoothAlong(border, face, it, ctx.fit) }
        }.distinct()
        if (smooth.isEmpty()) return emptyList()
        val past = listOf(edge.start, (edge.start + edge.end) / 2, edge.end).map { footAt(it, face, distance, smooth) }
            .filter { face.locate(it, ctx.fit) == Containment.OUTSIDE }
        return smooth.filter { next -> past.any { next.locate(it, ctx.fit) != Containment.OUTSIDE } }
    }

    private fun footAt(t: Double, face: Face, distance: Double, smooth: List<Face>): Vec3 {
        PassedSidesWork.footChecks++
        val (at, travel) = edge.curve.point(t) to edge.curve.derivative(t).normalized()
        val into = face.normalAt(at) cross travel
        return setback.at(face, at, travel, (if (face === ctx.first) into else -into).normalized(), distance, smooth)
    }
}

/** Counted setback evaluations in [PassedSides], deterministic on every machine. */
internal object PassedSidesWork {
    @Volatile
    var footChecks = 0L
}
