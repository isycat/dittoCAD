package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate

/**
 * The chains of edges that run on smoothly into each other, each holding an edge whose section changes as it goes
 * ([Wedge.varying]), or an arc that runs on smoothly into an arc of another circle, with the straight and circular
 * edges of the chain: each chain is cut by one cutter ([ChainCut]), in order from one end to the other, or round from
 * any one where it closes. Two arcs' rings cut one after the other would touch along the section they share, their
 * surfaces smooth across it.
 */
internal fun smoothChains(wedges: List<Wedge>, tolerance: Tolerance): List<List<Wedge>> {
    val linkable = wedges.filter { !it.concave && (it.varying != null || it.edge.curve is Line || it.edge.curve is Circle) }
    val byVertex = vertexIndex(linkable)
    val next = { from: Wedge, at: Vertex -> byVertex[at]?.singleOrNull { it !== from && runOnAt(from.edge, it.edge, at) } }
    val visited = LinkedHashSet<Wedge>(linkable.size)
    val made = ArrayList<List<Wedge>>()
    for (seed in linkable) {
        if (seed in visited || (seed.varying == null && !turnsOn(seed, next, tolerance))) continue
        val chain = buildChain(seed, next, linkable.size)
        visited.addAll(chain)
        made.add(chain)
    }
    return made
}

private fun buildChain(seed: Wedge, next: (Wedge, Vertex) -> Wedge?, limit: Int): List<Wedge> {
    val ahead = if (seed.edge.isClosed) emptyList() else traceChain(seed, seed.edge.endVertex, next, limit)
    val round = ahead.isNotEmpty() && runOnAt(ahead.last().edge, seed.edge, seed.edge.startVertex)
    val behind = if (round || seed.edge.isClosed) emptyList() else traceChain(seed, seed.edge.startVertex, next, limit)
    val chain = ArrayList<Wedge>(behind.size + 1 + ahead.size)
    for (i in behind.lastIndex downTo 0) chain.add(behind[i])
    chain.add(seed)
    chain.addAll(ahead)
    return chain
}

private fun vertexIndex(wedges: List<Wedge>): Map<Vertex, List<Wedge>> {
    val byVertex = LinkedHashMap<Vertex, ArrayList<Wedge>>(wedges.size * 2)
    for (w in wedges) {
        byVertex.getOrPut(w.edge.startVertex) { ArrayList(2) }.add(w)
        if (w.edge.endVertex !== w.edge.startVertex) byVertex.getOrPut(w.edge.endVertex) { ArrayList(2) }.add(w)
    }
    return byVertex
}

private fun traceChain(seed: Wedge, at: Vertex, next: (Wedge, Vertex) -> Wedge?, limit: Int): List<Wedge> {
    val out = ArrayList<Wedge>()
    var cur = next(seed, at)
    var there = if (cur != null) farVertex(cur, at) else at
    while (cur != null && cur !== seed && out.size < limit) {
        out.add(cur)
        cur = next(cur, there)
        if (cur != null) there = farVertex(cur, there)
    }
    return out
}

private fun farVertex(wedge: Wedge, at: Vertex): Vertex =
    if (wedge.edge.startVertex === at) wedge.edge.endVertex else wedge.edge.startVertex

/** Whether [arc], an arc of a circle, runs on smoothly ([next]) into an arc of another circle at either end. */
private fun turnsOn(arc: Wedge, next: (Wedge, Vertex) -> Wedge?, tolerance: Tolerance): Boolean =
    arc.edge.curve is Circle && listOf(arc.edge.startVertex, arc.edge.endVertex).any { at ->
        next(arc, at)?.edge?.curve?.let { it is Circle && !it.coincidesWith(arc.edge.curve, tolerance) } == true
    }

/** The vertex [one] and [other] share. */
internal fun shared(one: Wedge, other: Wedge): Vertex =
    listOf(one.edge.startVertex, one.edge.endVertex).first { it === other.edge.startVertex || it === other.edge.endVertex }

/** Whether [chain] closes on itself: one closed edge, or its last edge runs on into its first. */
internal fun closesOnItself(chain: List<Wedge>): Boolean = when (chain.size) {
    1 -> chain.single().edge.isClosed
    2 -> {
        val (first, last) = chain.first().edge to chain.last().edge
        first.startVertex !== first.endVertex &&
            listOf(first.startVertex, first.endVertex).all { runOnAt(last, first, it) }
    }
    else -> listOf(chain.first().edge.startVertex, chain.first().edge.endVertex).any {
        runOnAt(chain.last().edge, chain.first().edge, it)
    }
}

/**
 * Where the cut of an open [chain] ends, as the parameters of its end [pieces]' paths: past each end vertex as far as
 * [past] says the cut of the edge there runs on, along the edge's way out.
 */
internal fun endsPast(chain: List<Wedge>, pieces: List<VaryingSection>, past: (Wedge, Vertex) -> Double): Pair<Double, Double> {
    val reach = { wedge: Wedge, piece: VaryingSection, end: Vertex ->
        val edge = wedge.edge
        val last = end === edge.endVertex
        val out = edge.curve.derivative(if (last) edge.end else edge.start).normalized() * if (last) 1.0 else -1.0
        piece.at(end.position + out * past(wedge, end))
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
 * of the same kind, whose cut ends on the same plane, or [runsOut] of the body there, where its cut is carried on
 * into the open.
 */
internal fun varyingFit(wedges: List<Wedge>, endFits: (Wedge, Vertex) -> Boolean): Boolean {
    val byVertex = vertexIndex(wedges.filter { !it.concave && (it.edge.curve is Line || it.varying != null) })
    return wedges.filter { it.varying != null }.all { wedge ->
        wedge.edge.isClosed || listOf(wedge.edge.startVertex, wedge.edge.endVertex).all { end ->
            endFits(wedge, end) || byVertex[end].orEmpty().any { other -> other !== wedge && runOnAt(wedge.edge, other.edge, end) }
        }
    }
}

/** The inward-facing planar walls of [body] that [wedge]'s open edge ends against at [end], with no smooth edge continuing it. */
internal fun endWalls(body: Body, wedge: Wedge, end: Vertex, tolerance: Tolerance): List<Face> {
    val edge = wedge.edge
    if (edge.isClosed) return emptyList()
    val beside = (wedge.first.edges + wedge.second.edges).filter { it !== edge && (it.startVertex === end || it.endVertex === end) }
    if (beside.any { runOnAt(edge, it, end) }) return emptyList()
    val last = end === edge.endVertex
    val way = edge.curve.derivative(if (last) edge.end else edge.start).normalized() * if (last) 1.0 else -1.0
    return body.facesAt[end].orEmpty().filter {
        it !== wedge.first && it !== wedge.second && it.surface is Plane && (it.normalAt(end.position) dot way) < -tolerance.angular
    }
}

/**
 * Whether [wedge]'s edge runs out of [body] at [end]: carried on past there the way it goes, by the blend's size, it
 * lies outside, as a drafted slot's end does where the slot breaks out through the rim of the part, and no edge of its
 * faces runs on smoothly from it there, as a rounded corner's would. Its blend's cut is carried on with it into the
 * open, where it takes nothing, and the blend ends where the face it ran out through cuts it off.
 */
internal fun runsOut(body: Body, wedge: Wedge, end: Vertex, tolerance: Tolerance): Boolean {
    val edge = wedge.edge
    if (edge.isClosed) return false
    val beside = (wedge.first.edges + wedge.second.edges).filter { it !== edge && (it.startVertex === end || it.endVertex === end) }
    if (beside.any { runOnAt(edge, it, end) }) return false
    val last = end === edge.endVertex
    val way = edge.curve.derivative(if (last) edge.end else edge.start).normalized() * if (last) 1.0 else -1.0
    return body.locate(end.position + way * wedge.size, tolerance) == Containment.OUTSIDE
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
