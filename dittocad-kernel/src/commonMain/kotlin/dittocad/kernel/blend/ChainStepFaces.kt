package dittocad.kernel.blend

import dittocad.kernel.blend.ChangingStep.Along
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

/**
 * The faces of [body] with the rounds a [ChainStep] lays round its [ring]: the pieces of the convex edges' round, the
 * concave edges' rounds, what is left of the step's face [between] them, and every other face with the edges of the
 * step and those that ran on from its corners given over for the rounds' own.
 */
internal class ChainStepFaces(
    private val body: Body,
    private val between: Face,
    private val ring: ChainStep.Ring,
    private val name: String,
) {
    private fun called(a: Face, b: Face): String = listOf(a.name.value, b.name.value).sorted().joinToString("|", "$name[", "]")

    /** Where [along] starts, as the ring runs. */
    private fun startOf(along: Along): Vertex = if (along.up) along.edge.startVertex else along.edge.endVertex

    /** [faces], each named with its place among them where they are more than one, as the pieces of a split edge's round are. */
    private fun numbered(faces: List<Face>): List<Face> =
        faces.singleOrNull()?.let(::listOf) ?: faces.sortedWith(compareBy({ it.bounds.minX }, { it.bounds.minY }, { it.bounds.minZ }))
            .mapIndexed { index, face -> Face(face.surface, face.forward, face.loops, FaceName("${face.name.value}#$index"), face.origins) }

    fun of(laid: ChainStep.Laying): List<Face> {
        val (roots, rims) = ring.roots to ring.rims
        val parts = ring.parts
        val before = { m: Int -> laid.joints[(m + parts.size - 1) % parts.size] }
        val heels = parts.indices.map { m -> shortWay(ring.fills[m].contact, before(m).heel, laid.joints[m].heel) }
        val swaps = mutableMapOf<Edge, List<Along>>()
        roots.forEachIndexed { m, use ->
            swaps[use.edge] = inSense(ring.partsOf(m).map { heels[it] }, use.forward)
            ring.innerSeams[m]?.let {
                swaps[it] =
                    listOf(Along(shortened(it, use.endVertex, laid.joints[ring.partsOf(m).last()].heel), true))
            }
        }
        rims.forEachIndexed { k, use ->
            swaps[use.edge] = inSense(onWall(k, laid.rounds).map { it.contact }, use.forward)
            ring.outerSeams[k]?.let { swaps[it] = listOf(Along(shortened(it, use.endVertex, laid.feet[k]), true)) }
        }
        val uses = { use: Coedge -> swaps[use.edge]?.let { made -> inSense(made, use.forward).map { use(it, true) } } ?: listOf(use) }
        val kept = body.faces.filter { it !== between }.map { face ->
            if (face.edges.none {
                    it in swaps
                }
            ) {
                face
            } else {
                Face(face.surface, face.forward, face.loops.map { Loop(it.coedges.flatMap(uses)) }, face.name, face.origins)
            }
        }
        val left = laid.floors.map { Face(between.surface, between.forward, listOf(Loop(it)), between.name, between.origins) }
        val filled = roots.indices.flatMap { root ->
            numbered(
                ring.partsOf(root).map { m ->
                    filled(m, laid.tops[m], before(m) to laid.joints[m], uses(roots[root]).filter { it.edge === heels[m].edge })
                },
            )
        }
        return kept + numbered(left) + rims.indices.flatMap { rounds(it, laid.rounds) } + filled
    }

    /** The pieces of [rounds] on the face beyond convex edge [k], in the order the ring runs through them. */
    private fun onWall(k: Int, rounds: List<ChainStep.Round>): List<ChainStep.Round> {
        val from =
            rounds.indices.firstOrNull { rounds[it].wall == k && rounds[(it + rounds.size - 1) % rounds.size].wall != k }
                ?: return emptyList()
        return generateSequence(from) {
            (it + 1) % rounds.size
        }.take(rounds.size).takeWhile { rounds[it].wall == k }.map { rounds[it] }.toList()
    }

    private fun rounds(k: Int, rounds: List<ChainStep.Round>): List<Face> = numbered(
        onWall(k, rounds).map { round ->
            val loop = listOf(use(round.contact, false), use(round.starts, true), use(round.top, true), use(round.ends, false))
            // A round of a convex edge faces away from its ball's centre.
            val on = round.contact.edge.midpoint
            val centre = round.laid.spine.point(round.laid.spine.parameter(on))
            val forward = (round.laid.surface.normal(round.laid.surface.parameters(on)) dot (on - centre)) > 0.0
            Face(round.laid.surface, forward, listOf(Loop(loop)), FaceName(called(ring.outers[k], between)))
        },
    )

    /**
     * Part [m] of the concave edges' rounds: its [tops], the join it [ends] at second, its contact beyond that edge, [back] in
     * the sense that edge ran in the step's face, and the join it ends at first.
     */
    private fun filled(m: Int, tops: List<Along>, ends: Pair<ChainStep.Joint, ChainStep.Joint>, back: List<Coedge>): Face {
        val fill = ring.fills[m]
        // From the join before: the tops were laid as the rounds were, which need not have begun there.
        val from = tops.indexOfFirst { startOf(it) === ends.first.top }.coerceAtLeast(0)
        val inOrder = tops.drop(from) + tops.take(from)
        val loop = inSense(inOrder, false).map { use(it, true) } + use(ends.first.down, true) + back + use(ends.second.down, false)
        // A round of a concave edge faces its ball's centre.
        val on = back.first().edge.midpoint
        val centre = fill.path.point(fill.path.parameter(on))
        val forward = (fill.surface.normal(fill.surface.parameters(on)) dot (centre - on)) > 0.0
        return Face(fill.surface, forward, listOf(Loop(loop)), FaceName(called(between, ring.inners[ring.parts[m].root])))
    }
}
