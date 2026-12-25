package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.geometry.hasBorder
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.abs

/** The [ends] of a fillet of [radius] called [name] of a run of edges of [body], each with the run's one edge that ends there. */
internal class RunEnds(
    private val body: Body,
    private val ends: Map<Vertex, Edge>,
    private val radius: Double,
    private val name: String,
    asked: Tolerance,
) {
    private val tolerance = asked.over(body)

    /**
     * [made], that fillet, with the ball of the edge at each end carried on past it where there is more to take or fill there, as
     * [CarriedCut.goneOn] carries that of a fillet of one edge, or on over the next face where one of its own runs on into that smoothly ([overNext]).
     * [made] as it is where a face beside such an edge ends at its borders.
     */
    fun goneOn(made: Body): Body {
        val sides = ends.values.map(body::facesOn)
        if (sides.any { it.size != 2 } || sides.flatten().any { it.surface.hasBorder }) return made
        return ends.entries.fold(made) { on, (end, edge) ->
            stillWanted()
            val rolling = Rolling(edge, usesOf(edge), setOfNotNull(edge.otherVertex(end)))
            outcomeOf { overNext(rolling, end, on) }.orNull() ?: outcomeOf { rolling.past(on, end) }.orNull() ?: on
        }
    }

    /** Whether the ball at one of the ends comes to the next face past it, and rolls on over that ([overNext]). */
    val rollsOver: Boolean get() = ends.any { (end, edge) ->
        body.facesOn(edge).let { sides -> sides.size == 2 && sides.none { it.surface.hasBorder } } && outcomeOf {
            nextPast(Rolling(edge, usesOf(edge), setOfNotNull(edge.otherVertex(end))), end)
        }.orNull() != null
    }

    private fun usesOf(edge: Edge): List<Pair<Face, Coedge>> =
        body.facesOn(edge).map { face -> face to face.loops.flatMap(Loop::coedges).first { it.edge === edge } }

    /** The ball rolled along [edge] between the two faces of [uses], where the edge need be none of the part's, and past none of its [stops]. */
    private inner class Rolling(
        val edge: Edge,
        val uses: List<Pair<Face, Coedge>>,
        private val stops: Set<Vertex>,
        private val mode: CarriedCut.Mode = CarriedCut.Mode.ONWARD,
    ) {
        private val reach = if (mode == CarriedCut.Mode.BESIDE) radius else body.bounds.size.length
        val ball by lazy { RollingBall(edge, uses, Section.Round(radius), name, tolerance, pastEnds = reach) }

        /** [on], filleted as far as [from], with this ball's fillet from there on. */
        fun past(on: Body, from: Vertex): Body = CarriedCut(body, stops, ball, name, tolerance, mode).past(on, from)

        /** The way the edge goes on past its [end]. */
        fun leaving(end: Vertex): Vec3 = if (end === edge.endVertex) edge.curve.derivative(edge.end) else -edge.curve.derivative(edge.start)

        /** This ball on the edge run on past its [end] to [corner], where it stops. */
        fun upTo(end: Vertex, corner: Vertex): Rolling {
            val at = edge.curve.parameter(corner.position)
            val longer = if (end === edge.endVertex) {
                Edge(edge.curve, edge.start, at, edge.startVertex, corner)
            } else {
                Edge(edge.curve, at, edge.end, corner, edge.endVertex)
            }
            return Rolling(longer, uses.map { (face, use) -> face to Coedge(longer, use.forward) }, stops + corner)
        }
    }

    /**
     * [on] with the ball [rolling] carried on past [end] as far as the border there of a face it rolls on, and on from there over
     * the face that one runs on into smoothly: straight on, its blend would leave that face, bending away, at a shallow angle.
     * Null where its contact comes to no such border within the ball's size, or not squarely.
     */
    private fun overNext(rolling: Rolling, end: Vertex, on: Body): Body? = nextPast(rolling, end)?.let { (face, corner, beyond) ->
        rolledOver(rolling, face, corner, beyond)?.past(rolling.upTo(end, corner).past(on, end), corner)
    }

    /** The face [rolling]'s ball rolls on whose border it comes to past [end], where, and the face beyond ([borderPast]). */
    private fun nextPast(rolling: Rolling, end: Vertex): Triple<Face, Vertex, Face>? = rolling.uses.firstNotNullOfOrNull { (face, _) ->
        face.edges.filter { it !== rolling.edge }.firstNotNullOfOrNull { border -> borderPast(rolling, end, face, border) }
            ?.let { (corner, beyond) -> Triple(face, corner, beyond) }
    }

    /** Where [rolling]'s edge, run on past [end], comes to [border] of [face], and the face beyond, which it runs on into smoothly. */
    private fun borderPast(rolling: Rolling, end: Vertex, face: Face, border: Edge): Pair<Vertex, Face>? {
        val beyond = body.facesOn(border).singleOrNull { it !== face && !it.surface.hasBorder } ?: return null
        val path = rolling.ball.path
        val at = path.parameter(border.midpoint)
        val centre = path.point(at)
        val foot = face.surface.point(face.surface.parameters(centre))
        val corner = rolling.edge.curve.point(rolling.edge.curve.parameter(centre))
        val out = corner - end.position
        val near = (out dot rolling.leaving(end)) > 0.0 && out.length > tolerance.linear && out.length <= radius
        if (!near || border.passing(foot, tolerance.linear) == null) return null
        val square = abs(border.curve.derivative(border.parameterOf(foot)).normalized() dot path.derivative(at).normalized())
        val smooth = (face.normalAt(foot) cross beyond.normalAt(foot)).length
        val meets = abs(beyond.surface.signedDistance(corner)) <= tolerance.linear
        return (Vertex(corner) to beyond).takeIf { meets && maxOf(square, smooth) <= tolerance.angular }
    }

    /** The ball that goes on from [corner] on [beyond] in place of [face], where [rolling]'s comes to it. */
    private fun rolledOver(rolling: Rolling, face: Face, corner: Vertex, beyond: Face): Rolling? {
        val other = rolling.uses.single { it.first !== face }.first
        val at = corner.position
        val curve = branchNear(other.surface, beyond.surface, at, Aabb(at, at).grown(radius * 2)) ?: return null
        val from = curve.parameter(at)
        val along = rolling.edge.curve.let { it.derivative(it.parameter(at)) }
        val same = (curve.derivative(from) dot along) > 0.0
        val ahead = (at - rolling.edge.midpoint) dot curve.derivative(from) > 0.0
        val to = from + radius / 2 / curve.derivative(from).length * (if (ahead) 1.0 else -1.0)
        val far = Vertex(curve.point(to))
        val edge = if (ahead) Edge(curve, from, to, corner, far) else Edge(curve, to, from, far, corner)
        val uses = rolling.uses.map { (on, use) -> (if (on === face) beyond else on) to Coedge(edge, use.forward == same) }
        return Rolling(edge, uses, setOf(corner), CarriedCut.Mode.BESIDE)
    }
}

/** The vertices that end one of these edges alone, each with that edge: the ends of a run of them. */
internal fun List<Edge>.runEnds(): Map<Vertex, Edge> =
    flatMap { listOf(it.startVertex to it, it.endVertex to it) }.groupBy({ it.first }, { it.second })
        .filterValues { it.size == 1 }.mapValues { (_, on) -> on.single() }
