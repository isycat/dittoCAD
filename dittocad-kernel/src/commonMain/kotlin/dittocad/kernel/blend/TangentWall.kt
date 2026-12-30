package dittocad.kernel.blend

import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withFaces
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal class TangentWall(private val made: Body, private val ends: Set<Face>, private val tolerance: Tolerance) {
    fun close(fold: Edge, stops: Set<Vertex>): Pair<Body, Vertex>? {
        val side = made.facesOn(fold).singleOrNull { it in ends } ?: return null
        val round = made.facesOn(fold).singleOrNull { it !in ends } ?: return null
        return made.facesBeside(side).singleOrNull { it in ends }?.let { gap(side, it, round) }?.close(round, stops)
    }

    private fun gap(side: Face, cap: Face, round: Face): Gap? {
        val both = listOf(side, cap)
        val uses = both.flatMap { it.loops.singleOrNull()?.coedges?.takeIf { loop -> loop.size == 3 } ?: return null }
        val rim = uses.filter { use -> made.facesOn(use.edge).any { it !in both } }
        val (onRound, onStock) = rim.partition { round in made.facesOn(it.edge) }
        if (onRound.size != 2 || onStock.size != 2) return null
        val base = onStock.singleOrNull { it.edge in side.edges }
        val border = onStock.singleOrNull { it.edge in cap.edges }
        return if (base == null || border == null) null else Gap(side, cap, onRound, base, border)
    }

    private inner class Gap(
        private val side: Face,
        private val cap: Face,
        private val folded: List<Coedge>,
        private val base: Coedge,
        private val border: Coedge,
    ) {
        private val wall = made.facesOn(border.edge).single { it !== cap }
        private val ledge = made.facesOn(base.edge).single { it !== side }

        fun close(round: Face, stops: Set<Vertex>): Pair<Body, Vertex>? {
            val stop = stopAtWall(stops) ?: return null
            val seam = seam(round, stop) ?: return null
            val join = if (base.endVertex === seam.startVertex) listOf(base, seam) else listOf(seam, base)
            val changes = mapOf<Face, List<Face>>(
                side to emptyList(),
                cap to emptyList(),
                round to listOf(round.replace(folded, listOf(seam.reversed()))),
                wall to listOf(wall.replace(listOf(border), join)),
            )
            return made.withFaces(changes) to stop
        }

        private fun stopAtWall(stops: Set<Vertex>): Vertex? {
            val tip = shared(base, border) ?: return null
            return stops.singleOrNull { tip.position.distanceTo(it.position) <= tolerance.linear }?.takeIf { liesOn(base, wall, ledge) }
        }

        // Where two crossings lie equally far from the stop, the fold gives the one on the ledge.
        private fun seam(round: Face, stop: Vertex): Coedge? {
            val at = shared(folded.first(), folded.last()) ?: return null
            val from = folded.single { it.endVertex === at }.startVertex
            val to = folded.single { it.startVertex === at }.endVertex
            val points = listOf(from.position, to.position)
            val curve = sectionNear(round.surface, wall.surface, from.position, from.position.distanceTo(to.position), tolerance, points)
            val edge = along(curve, from, to, stop.position)
            return Coedge(edge, edge.startVertex === from).takeIf { edge.endGap <= tolerance.linear }
        }
    }

    private fun shared(a: Coedge, b: Coedge): Vertex? =
        listOf(a.startVertex, a.endVertex).singleOrNull { it === b.startVertex || it === b.endVertex }

    private fun liesOn(base: Coedge, wall: Face, ledge: Face): Boolean =
        base.edge.curve is Line && wall.surface is Plane && smoothAlong(base.edge, wall, ledge, tolerance) &&
            listOf(base.startVertex, base.endVertex).all { abs(wall.surface.signedDistance(it.position)) <= tolerance.linear }

    private fun Face.replace(gone: List<Coedge>, added: List<Coedge>) = withLoops(
        loops.map { loop ->
            Loop(
                loop.coedges.flatMap { use ->
                    when {
                        gone.none { it.edge === use.edge } -> listOf(use)
                        use.startVertex === added.first().startVertex -> added
                        else -> emptyList()
                    }
                },
            )
        },
    )
}
