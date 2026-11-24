package dittocad.kernel.blend

import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

/**
 * The chains of edges that run on smoothly into each other, each holding an edge whose section changes as it goes
 * ([Wedge.varying]), with the straight edges of the chain: each chain is cut by one cutter ([ChainCut]), in order
 * from one end to the other, or round from any one where it closes.
 */
internal fun smoothChains(wedges: List<Wedge>): List<List<Wedge>> {
    val linkable = wedges.filter { !it.concave && (it.varying != null || it.edge.curve is Line) }
    val next = { from: Wedge, at: Vertex -> linkable.singleOrNull { it !== from && runOnAt(from.edge, it.edge, at) } }
    val far = { wedge: Wedge, at: Vertex -> if (wedge.edge.startVertex === at) wedge.edge.endVertex else wedge.edge.startVertex }
    // The edges from [seed] on past [at], each into the next, as far as the chain goes or until it comes back round.
    val walk = { seed: Wedge, at: Vertex ->
        generateSequence(next(seed, at)?.let { it to far(it, at) }) { (wedge, there) -> next(wedge, there)?.let { it to far(it, there) } }
            .map { it.first }.takeWhile { it !== seed }.take(linkable.size).toList()
    }
    return linkable.filter { it.varying != null }.fold(emptyList()) { made, seed ->
        if (made.any { seed in it }) return@fold made
        val ahead = if (seed.edge.isClosed) emptyList() else walk(seed, seed.edge.endVertex)
        val round = ahead.isNotEmpty() && listOf(seed.edge.startVertex).any { at -> runOnAt(ahead.last().edge, seed.edge, at) }
        val behind = if (round || seed.edge.isClosed) emptyList() else walk(seed, seed.edge.startVertex)
        made + listOf(behind.reversed() + seed + ahead)
    }
}

/** The vertex [one] and [other] share. */
internal fun shared(one: Wedge, other: Wedge): Vertex =
    listOf(one.edge.startVertex, one.edge.endVertex).first { it === other.edge.startVertex || it === other.edge.endVertex }

/** Whether [chain] closes on itself: one closed edge, or its last edge runs on into its first. */
internal fun closesOnItself(chain: List<Wedge>): Boolean = if (chain.size == 1) {
    chain.single().edge.isClosed
} else {
    listOf(chain.first().edge.startVertex, chain.first().edge.endVertex).any { runOnAt(chain.last().edge, chain.first().edge, it) }
}

/**
 * Where the cut of an open [chain] ends, as the parameters of its end [pieces]' paths: past each end vertex as far as
 * [past] says the cut of the edge there runs on, along the edge's way out.
 */
internal fun endsPast(chain: List<Wedge>, pieces: List<VaryingSection>, past: (Wedge, Vertex) -> Double): Pair<Double, Double> {
    val reach = { wedge: Wedge, piece: VaryingSection, end: Vertex ->
        val other = if (wedge.edge.startVertex === end) wedge.edge.endVertex else wedge.edge.startVertex
        piece.at(end.position + (end.position - other.position).normalized() * past(wedge, end))
    }
    if (chain.size == 1) {
        val (wedge, piece) = chain.single() to pieces.single()
        return reach(wedge, piece, wedge.edge.startVertex) to reach(wedge, piece, wedge.edge.endVertex)
    }
    val free = { wedge: Wedge, beside: Wedge ->
        listOf(wedge.edge.startVertex, wedge.edge.endVertex).first { it !== shared(wedge, beside) }
    }
    return reach(chain.first(), pieces.first(), free(chain.first(), chain[1])) to
        reach(chain.last(), pieces.last(), free(chain.last(), chain[chain.size - 2]))
}

/**
 * Where [on], a contact of [wedge] whose section changes along its edge, is looked at: at the sections near the edge's
 * ends, a tenth of the way in, and its middle, each with the edge's point there; null for any other wedge. Over a
 * slanted face the section through an end vertex lies past where the blend runs on into the next edge's, its contacts
 * off their faces.
 */
internal fun varyingStations(wedge: Wedge, on: Vec3): List<Pair<Vec3, Vec3>>? = wedge.varying?.let { varying ->
    val edge = wedge.edge
    val contact = if (on == wedge.onFirst) varying.onFirst else varying.onSecond
    val inset = (edge.end - edge.start) * STATION_INSET
    listOf(edge.start + inset, (edge.start + edge.end) / 2, edge.end - inset).map(edge.curve::point).map {
        it to
            contact.point(varying.at(it))
    }
}

/**
 * Whether each blend along a curved edge whose section changes ([Wedge.varying]) has its cut end where another's
 * takes over: its edge is closed, or runs on smoothly at each end into another chosen edge that is straight or
 * of the same kind, whose cut ends on the same plane. A free end would need the section carried on past the
 * edge into whatever lies there, which is not built.
 */
internal fun varyingFit(wedges: List<Wedge>): Boolean = wedges.filter { it.varying != null }.all { wedge ->
    wedge.edge.isClosed || listOf(wedge.edge.startVertex, wedge.edge.endVertex).all { end ->
        wedges.any { other ->
            other !== wedge && !other.concave && (other.edge.curve is Line || other.varying != null) &&
                runOnAt(wedge.edge, other.edge, end)
        }
    }
}

/** Whether [one] and [other] meet at [end] and run on smoothly into each other there. */
internal fun runOnAt(one: Edge, other: Edge, end: Vertex): Boolean {
    val meets = listOf(one, other).all { it.startVertex === end || it.endVertex === end }
    val way = { edge: Edge -> edge.curve.derivative(if (edge.startVertex === end) edge.start else edge.end).normalized() }
    return meets && (way(one) cross way(other)).length <= RUNS_ON
}

/** The wedge of a blend whose section changes along [edge] ([VaryingSection]), placed at the edge's start. */
internal fun varyingWedge(edge: Edge, first: Face, second: Face, section: VaryingSection): Wedge {
    val at = section.at(edge.startVertex.position)
    val contacts = section.onFirst.point(at) to section.onSecond.point(at)
    return Wedge(edge, first, second, contacts, section.size, section.centreAt(at), varying = section)
}

/** How nearly two edges' directions agree where they meet, as the sine between them, to run on into each other. */
private const val RUNS_ON = 1e-6

/** How far in from each end of a curved edge, as a share of it, its first and last sections are looked at. */
private const val STATION_INSET = 0.1
