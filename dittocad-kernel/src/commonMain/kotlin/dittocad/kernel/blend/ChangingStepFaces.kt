package dittocad.kernel.blend

import dittocad.kernel.blend.ChangingStep.Along
import dittocad.kernel.blend.ChangingStep.Open
import dittocad.kernel.blend.ChangingStep.Stop
import dittocad.kernel.blend.ChangingStep.Stretch
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/**
 * The faces of [body] with the rounds a [ChangingStep] lays along its step: the stretches of the convex edge's round,
 * the concave edge's round [fill], what is left of the step's face between them, and every other face with the edges
 * of the step and at its ends given over for the rounds' own.
 */
internal class ChangingStepFaces(
    private val body: Body,
    private val sides: ChangingStep.Sides,
    private val fill: ChangingStep.Fill,
    private val name: String,
    private val tolerance: Tolerance,
    private val refuse: () -> Nothing,
) {
    /**
     * An end of the step at a face across it: the [heel] the concave edge's round leaves its face at, the edge
     * [beyond] that round ends on, the piece of the step's own end left as [floor] between the rounds, and the edges
     * there given over, each for the edges that stand in for it, in its own sense.
     */
    private class End(val stop: Stop, val heel: Vertex, val beyond: Along, val floor: Along?, val swaps: Map<Edge, List<Along>>)

    fun of(rim: Edge, root: Edge, stretches: List<Stretch>): List<Face> = Build(rim, root, stretches).faces()

    private fun useOf(face: Face, edge: Edge): Coedge = body.usesOf.getValue(edge).single { it.first === face }.second

    private fun called(a: Face, b: Face): String = listOf(a.name.value, b.name.value).sorted().joinToString("|", "$name[", "]")

    private fun end(stop: Stop, open: Open): End {
        val at = crossing(fill.contact, fill.contact.parameter(open.root.vertex.position), open.face.surface, tolerance) ?: refuse()
        val heel = Vertex(fill.contact.point(at))
        val beyond = ending(fill.surface, open.face.surface, stop.rest, heel, tolerance) ?: refuse()
        val floor = if (stop.rest !== stop.touch) shortWay(open.edge.curve, stop.touch, stop.rest) else null
        val swaps = mapOf(
            open.rim.edge to listOf(Along(shortened(open.rim.edge, open.rim.vertex, stop.foot), true)),
            open.root.edge to listOf(Along(shortened(open.root.edge, open.root.vertex, heel), true)),
            open.edge to inSense(listOfNotNull(stop.across, floor, beyond), open.edge.startVertex === open.rim.vertex),
        )
        return End(stop, heel, beyond, floor, swaps)
    }

    private inner class Build(private val rim: Edge, private val root: Edge, private val stretches: List<Stretch>) {
        private val at = stretches.first().let { (it.low.mark.at + it.high.mark.at) / 2 }

        /** Whether [edge], one of the step's own, runs the way the first ball's path does. */
        private fun up(edge: Edge): Boolean =
            (fill.path.derivative(at) dot edge.curve.derivative(edge.curve.parameter(fill.path.point(at)))) > 0.0

        // The step's face ran along its convex edge the way each round's piece runs along its contact beyond that edge.
        private val asRim = useOf(sides.between, rim).forward == up(rim)

        private val ends: List<End> =
            listOf(stretches.first().low, stretches.last().high).mapNotNull { stop -> (stop.mark as? Open)?.let { end(stop, it) } }

        /** The concave edge's round's contact beyond that edge: from end to end, or closed on itself. */
        private val heels: Along = if (ends.isEmpty()) {
            val closing = closedLike(fill.contact, root) ?: refuse()
            val runs = closing.curve.derivative(closing.start) dot fill.path.derivative(fill.path.parameter(closing.startVertex.position))
            Along(closing, runs > 0.0)
        } else {
            shortWay(fill.contact, ends.first().heel, ends.last().heel)
        }

        private val swaps: Map<Edge, List<Along>> =
            mapOf(rim to inSense(stretches.map { it.contact }, up(rim)), root to inSense(listOf(heels), up(root))) +
                ends.flatMap { it.swaps.entries }
                    .associate { it.key to it.value }

        private fun uses(use: Coedge): List<Coedge> =
            swaps[use.edge]?.let { made -> inSense(made, use.forward).map { use(it, true) } } ?: listOf(use)

        fun faces(): List<Face> {
            val kept = body.faces.filter { it !== sides.between }.map { face ->
                if (face.edges.none {
                        it in swaps
                    }
                ) {
                    face
                } else {
                    Face(face.surface, face.forward, face.loops.map { Loop(it.coedges.flatMap(::uses)) }, face.name, face.origins)
                }
            }
            return kept + left() + rounds() + filled()
        }

        private fun rounds(): List<Face> {
            val rounds = stretches.map { stretch ->
                val loop = if (asRim) {
                    listOf(
                        use(stretch.contact, true),
                        use(stretch.high.across, true),
                        use(stretch.top, false),
                        use(stretch.low.across, false),
                    )
                } else {
                    listOf(
                        use(stretch.contact, false),
                        use(stretch.low.across, true),
                        use(stretch.top, true),
                        use(stretch.high.across, false),
                    )
                }
                // A round of a convex edge faces away from its ball's centre.
                val on = stretch.contact.edge.midpoint
                val centre = stretch.round.spine.point(stretch.round.spine.parameter(on))
                val forward = (stretch.round.surface.normal(stretch.round.surface.parameters(on)) dot (on - centre)) > 0.0
                Face(stretch.round.surface, forward, listOf(Loop(loop)), FaceName(called(sides.outer, sides.between)))
            }
            // The pieces of one round are each named with its place among them, as the pieces of a split edge's round are.
            return rounds.singleOrNull()?.let(::listOf)
                ?: rounds.sortedWith(compareBy({ it.bounds.minX }, { it.bounds.minY }, { it.bounds.minZ }))
                    .mapIndexed { index, face -> Face(face.surface, face.forward, face.loops, FaceName("${face.name.value}#$index")) }
        }

        /** The concave edge's round: between its contact beyond that edge and, stretch by stretch, the other round or the step's face. */
        private fun filled(): Face {
            val tops = inSense(stretches.map { it.rest ?: it.top }, asRim).map { use(it, true) }
            val back = uses(useOf(sides.between, root))
            val loops = if (ends.isEmpty()) {
                listOf(Loop(tops), Loop(back))
            } else {
                val (first, last) = if (asRim) ends.last() to ends.first() else ends.first() to ends.last()
                listOf(Loop(tops + use(first.beyond, true) + back + use(last.beyond, false)))
            }
            // A round of a concave edge faces its ball's centre.
            val on = heels.edge.midpoint
            val centre = fill.path.point(fill.path.parameter(on))
            val forward = (fill.surface.normal(fill.surface.parameters(on)) dot (centre - on)) > 0.0
            return Face(fill.surface, forward, loops, FaceName(called(sides.between, sides.inner)))
        }

        /** What is left of the step's face: between the two rounds' contacts on it, along each stretch they have room side by side. */
        private fun left(): List<Face> = stretches.mapNotNull { stretch ->
            val rest = stretch.rest ?: return@mapNotNull null
            val across = { stop: Stop, sense: Boolean ->
                listOfNotNull(ends.firstOrNull { it.stop === stop }?.floor).map { use(it, sense) }
            }
            val loop = if (asRim) {
                listOf(use(stretch.top, true)) + across(stretch.high, true) + use(rest, false) + across(stretch.low, false)
            } else {
                listOf(use(stretch.top, false)) + across(stretch.low, true) + use(rest, true) + across(stretch.high, false)
            }
            sides.between.let { Face(it.surface, it.forward, listOf(Loop(loop)), it.name, it.origins) }
        }
    }
}

/** [edges], said in one sense, in [sense]: as they are, or each turned and the last first. */
internal fun inSense(edges: List<Along>, sense: Boolean): List<Along> =
    if (sense) edges else edges.reversed().map { Along(it.edge, !it.up) }

/** [along] as a face's loop uses it running [up] its sense, or against it. */
internal fun use(along: Along, up: Boolean): Coedge = Coedge(along.edge, along.up == up)

/** [old] with its end [from] moved to [to], a point of it. */
internal fun shortened(old: Edge, from: Vertex, to: Vertex): Edge {
    val at = old.parameterOf(to.position)
    return if (old.startVertex ===
        from
    ) {
        Edge(old.curve, at, old.end, to, old.endVertex)
    } else {
        Edge(old.curve, old.start, at, old.startVertex, to)
    }
}
