package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

/**
 * [given] made ready for the fillets [asked] to change size where a file closes the corner between one of them and the
 * next with patches of its own, drawn for the size it had: the patches that reach a corner of such a fillet are made one
 * face, filled between the faces round them ([SmoothFill]), which the resize then fills anew ([RefilledPatch]).
 */
internal class CornerRefill(private val given: Body, private val asked: Set<FaceName>, private val tolerance: Tolerance) {
    /** The body with its corners so closed, and the faces that close them. */
    class Refilled(val body: Body, val patches: List<Face>)

    /** Null where no such patch ends a fillet of [asked]. */
    fun result(): Refilled? {
        val whole = asked.fold(given) { body, name -> generateSequence(body) { slivered(it, name) }.last() }
        val (body, names) = generateSequence(whole to emptySet<FaceName>()) { (body, done) ->
            patches(body, done)?.let { found -> filled(body, found)?.let { it to done + found.first().name } }
        }.last()
        return if (names.isEmpty()) null else Refilled(body, body.facesCalledAny(names))
    }

    /** The next patches of [body] that close one corner of an [asked] fillet, none of them called as one of [done]. */
    private fun patches(body: Body, done: Set<FaceName>): List<Face>? {
        val fillets = body.facesCalledAny(asked)
        val across = { face: Face -> face.edges.flatMap(body::facesOn).filter { it !== face }.distinct() }
        val closes = { face: Face ->
            face.surface is BSplineSurface && face.name !in asked && face.name !in done && face.loops.size == 1 &&
                BallAnew.sphereOf(face) == null &&
                face.edges.all { edge ->
                    body.facesOn(edge).singleOrNull { it !== face }?.let { smoothAlong(edge, face, it, tolerance) } ==
                        true
                }
        }
        val ends = fillets.flatMapTo(LinkedHashSet()) { face -> face.edges.flatMap { listOf(it.startVertex, it.endVertex) } }
        val first = fillets.flatMap(across).firstOrNull { closes(it) && it.edges.size >= BallAnew.SIDES } ?: return null
        val patches = generateSequence(listOf(first)) { found ->
            val more = found.flatMap(across).distinct().filter { face ->
                face !in found && face.edges.any { it.startVertex in ends || it.endVertex in ends } && closes(face)
            }
            (found + more).takeIf { more.isNotEmpty() }
        }.last()
        return patches.takeIf { cornered(body, it) }
    }

    /** Whether [patches] close a corner, three rounds or more ending on them: a fillet a file draws freely has one at each end at most. */
    private fun cornered(body: Body, patches: List<Face>): Boolean = patches.flatMap { patch ->
        patch.edges.mapNotNull { edge ->
            body.facesOn(edge).singleOrNull { it !in patches }?.takeIf { round ->
                round.surface !is Plane && Rounds.roundOf(body, round.name, tolerance) != null && !lengthwise(edge, round, patch, tolerance)
            }
        }
    }.distinct().size >= BallAnew.SIDES

    /** [body] with [patches], which lie side by side, made one face; null where they leave no one hole of four corners. */
    private fun filled(body: Body, patches: List<Face>): Body? {
        val rim = patches.flatMap { it.loops.single().coedges }.filter { use -> body.facesOn(use.edge).any { it !in patches } }
        val loop = generateSequence(rim.firstOrNull()) { use -> rim.firstOrNull { it.startVertex === use.endVertex && it !== rim.first() } }
            .take(rim.size).toList()
        if (loop.size != rim.size || loop.size < BallAnew.SIDES || loop.last().endVertex !== loop.first().startVertex) return null
        val rims = loop.map { use ->
            val beyond = body.facesOn(use.edge).first { it !in patches }
            val span = use.edge.start to use.edge.end
            FillRim(use.edge.curve, if (use.forward) span else span.second to span.first, normal = beyond::normalAt)
        }
        // No nearer to its edges than the file's own patches are.
        val fit = patches.maxOf { patch -> patch.strays.values.maxOrNull() ?: 0.0 }
        val surface = SmoothFill(rims, maxOf(tolerance.linear, fit)).surface ?: return null
        val face = Face(surface, true, listOf(Loop(loop)), patches.first().name, patches.flatMapTo(LinkedHashSet()) { it.origins })
        return carriedBody(body, patches.associateWith { if (it === patches.first()) listOf(face) else emptyList() }, emptyList())
    }

    /**
     * [body] with a sliver beside the fillet [name] made one with the round it is the end of: where a round ends on the
     * fillet, a file cuts the last of it off from where the fillet begins to curve. Null where there is none.
     */
    private fun slivered(body: Body, name: FaceName): Body? = body.facesCalled(name).lastOrNull()?.let { fillet ->
        fillet.edges.firstNotNullOfOrNull { short ->
            val sliver = body.facesOn(short).singleOrNull { it !== fillet }
            val uses = sliver?.loops?.singleOrNull()?.coedges?.takeIf { it.size == BallAnew.SIDES + 1 } ?: return@firstNotNullOfOrNull null
            val at = uses.indexOfFirst { it.edge === short }
            val (next, across, before) = (1..BallAnew.SIDES).map { uses[(at + it) % uses.size] }
            Sliver(body, sliver, short, next.edge, before, across.edge).joined()
                ?: Sliver(body, sliver, short, before.edge, next, across.edge).joined()
        }
    }

    /**
     * A [sliver] of four edges: [short] along the fillet, [arc] where the file cut it off its round, [far] its other end, and
     * [side] along the wall it runs beside.
     */
    private inner class Sliver(
        private val body: Body,
        private val sliver: Face,
        private val short: Edge,
        private val arc: Edge,
        private val far: Coedge,
        private val side: Edge,
    ) {
        fun joined(): Body? {
            val round = body.facesOn(arc).singleOrNull { it !== sliver }?.takeIf(::holds)
            val wall = body.facesOn(side).singleOrNull { it !== sliver }
            val (corner, joint) = shared(short, arc) to shared(side, arc)
            val along = round?.edges?.singleOrNull {
                it !== arc && wall in body.facesOn(it) && joint in listOf(it.startVertex, it.endVertex)
            }
            if (along == null || corner == null || joint == null) return null
            val changed = LinkedHashMap<Edge, Edge>()
            changed[along] = longer(along, joint, other(side, joint))
            val gone = other(short, corner)
            body.edgesEnding(gone).filter { it !== short }.forEach { edge ->
                val (start, end) = listOf(edge.startVertex, edge.endVertex).map { if (it === gone) corner else it }
                changed[edge] = Edge(edge.curve, edge.start, edge.end, start, end)
            }
            val out = setOf(short, side)
            val faces = (changed.keys + out).flatMap(body::facesOn).distinct().filter { it !== sliver }
            val made = faces.associateWith { face ->
                listOf(
                    face.withLoops(
                        face.loops.map { loop ->
                            Loop(
                                loop.coedges.filter { it.edge !in out }.map { use -> if (use.edge === arc) far else use }
                                    .map { use -> Coedge(changed[use.edge] ?: use.edge, use.forward) },
                            )
                        },
                    ),
                )
            }
            return carriedBody(body, made + (sliver to emptyList()), emptyList())
        }

        private fun longer(edge: Edge, joint: Vertex, end: Vertex): Edge {
            val to = edge.curve.parameter(end.position)
            return if (edge.endVertex === joint) {
                Edge(edge.curve, edge.start, to, edge.startVertex, end)
            } else {
                Edge(edge.curve, to, edge.end, end, edge.endVertex)
            }
        }

        /** Whether the sliver lies on [round] as nearly as a file fits its edges. */
        private fun holds(round: Face): Boolean = sliver.edges.all { edge ->
            listOf(edge.start, (edge.start + edge.end) / 2, edge.end).map(edge.curve::point).all { p: Vec3 ->
                abs(round.surface.signedDistance(p)) <= maxOf(LOOSEST_FIT, tolerance.linear)
            }
        }

        private fun shared(one: Edge, two: Edge): Vertex? =
            listOf(one.startVertex, one.endVertex).firstOrNull { it === two.startVertex || it === two.endVertex }

        private fun other(edge: Edge, end: Vertex): Vertex = if (edge.startVertex === end) edge.endVertex else edge.startVertex
    }
}
