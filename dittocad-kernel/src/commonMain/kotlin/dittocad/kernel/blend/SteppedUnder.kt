package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops

/**
 * A body made ready for the fillet of the chosen edges, [edgesFor] as they are in [body], where a ball rolls off a face
 * and back onto it at [steps].
 */
internal class SteppedUnder(val body: Body, val steps: List<OverStep>, val edgesFor: (List<Edge>) -> List<Edge>)

/**
 * [body] ready for the fillet of [hops], where one run of balls rolls off a face onto the next across a smooth edge, along
 * whole edges on it, and back across the same edge further on, as round a post standing near a rounded rim; null where
 * the hops are no such run. ([underHop] is a ball that crosses once and rolls on to a corner of the face it leaves.)
 */
internal fun underHopAndBack(body: Body, hops: List<Hop>, size: Double, tolerance: Tolerance): SteppedUnder? {
    val run = runOf(hops) ?: return null
    val cut = HopAndBackCut(body, run, size, tolerance)
    return SteppedUnder(cut.made, cut.steps) { chosen -> chosen.flatMap { cut.blended[it] ?: listOf(it) } }
}

/** [hops] in turn from the one whose ball rolls off to the one whose ball rolls back, each from where the last ends; null where not so. */
private fun runOf(hops: List<Hop>): List<Hop>? {
    val ends = hops.filter { it.crossing != null }
    // A ball that rolls off and back along one edge is a run of that edge, told by its two crossings.
    val alone = hops.size == 2 && ends.size == 2 && ends[0].edge === ends[1].edge
    if (alone) return ends.sortedBy { if (it.crossing?.ahead == true) 0 else 1 }
    if (ends.size != 2 || hops.distinctBy { Triple(it.left, it.onto, it.valley) }.size > 1) return null
    val left = hops.toMutableList()
    val run = generateSequence(ends[0].also(left::remove) to over(ends[0])) { (_, at) ->
        left.firstOrNull { it.edge.startVertex === at || it.edge.endVertex === at }?.let { next ->
            left.remove(next)
            next to if (next.edge.startVertex === at) next.edge.endVertex else next.edge.startVertex
        }
    }.toList()
    return run.map { it.first }.takeIf { it.size == hops.size && it.last() === ends[1] && over(ends[1]) === run[run.size - 2].second }
}

/** The end of [hop]'s edge its ball comes to on the face it rolls onto. */
private fun over(hop: Hop): Vertex = if (checkNotNull(hop.crossing).ahead) hop.edge.endVertex else hop.edge.startVertex

private fun notBuilt(what: String, at: Vec3): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "a fillet whose ball rolls off a face and back onto it $what is not built yet",
    listOf(at),
)

/**
 * [body] made ready for the fillet of a [run]: between the two crossings the strip of the face the balls pass over is
 * taken off, the face they roll onto carried on to the walls, and at each crossing a step on the plane square to the
 * ball's path joins the two, covered whole by the fillet.
 */
private class HopAndBackCut(
    private val body: Body,
    private val run: List<Hop>,
    private val size: Double,
    private val tolerance: Tolerance,
) {
    private val left = run[0].left
    private val onto = run[0].onto
    private val valley = run[0].valley

    /** The run's edges in turn, each once: one alone where the ball rolls off and back along it. */
    private val along: List<Hop> = run.distinctBy { it.edge }

    /** A crossing's step: [q] on the edge, [p] on the valley, [low] where the wall and the face rolled onto meet on its plane. */
    private inner class Step(val hop: Hop, index: Int) {
        val crossing = checkNotNull(hop.crossing)
        val plane = crossing.section
        val at = valley.curve.parameter(crossing.foot)
        val q = Vertex(hop.edge.curve.point(crossing.from))
        val p = Vertex(valley.curve.point(at))
        val low = Vertex(
            meetingOf(listOf(hop.wall.surface, onto.surface, plane), q.position, tolerance)
                ?: notBuilt("where the wall meets the step nowhere", q.position),
        )
        val chord = cut(left, q, p)
        val side = cut(hop.wall, q, low)
        val bottom = cut(onto, p, low)
        val name = FaceName("${left.name.value}~step$index")

        private fun cut(face: Face, from: Vertex, to: Vertex): Edge = joined(face.surface, plane, from, to)
            ?: notBuilt("where the step's plane misses a face", from.position)
    }

    private val ends = listOf(Step(run.first(), 0), Step(run.last(), 1))

    /** The edge between two points along the curve two surfaces share there; null where there is none. */
    private fun joined(a: Surface, b: Surface, from: Vertex, to: Vertex): Edge? = tried {
        meetingCurve(a, b, from, to, tolerance)?.let { along(it, from, to, (from.position + to.position) / 2.0) }
    }

    /** Each corner between two edges of the run, with the edge between their walls and the corner's place on the face rolled onto. */
    private val corners: List<Triple<Vertex, Edge, Vertex>> = along.zipWithNext { a, b ->
        val at = listOf(a.edge.startVertex, a.edge.endVertex).first { it === b.edge.startVertex || it === b.edge.endVertex }
        val upright = body.edgesEnding(at).singleOrNull { it !== a.edge && it !== b.edge }
            ?: notBuilt("where more than two walls stand at a corner", at.position)
        val low = crossingOn(upright, at, onto.surface, size) ?: notBuilt("where a wall misses the face rolled onto", at.position)
        Triple(at, upright, Vertex(low))
    }

    private val split: Map<Edge, List<Edge>> = ends.groupBy { it.hop.edge }
        .mapValues { (edge, cut) -> parted(edge, cut.map { it.crossing.from to it.q }.sortedBy { it.first }) }
    private val valleyPieces: List<Edge> = parted(valley, ends.map { it.at to it.p }.sortedBy { it.first })
    private val pieces: Map<Edge, List<Edge>> =
        split + (valley to valleyPieces) + corners.associate { (at, upright, low) -> upright to listOf(extendedTo(upright, at, low)) }

    /** The part of each end's edge whose ball stays on the face it leaves further on. */
    private val kept: List<Edge> = ends.map { end ->
        split.getValue(end.hop.edge).single { if (end.crossing.ahead) it.endVertex === end.q else it.startVertex === end.q }
    }

    /** Where the balls roll on the next face along one edge alone: the piece of it there, or the first of two about its seam. */
    private val rolledFrom: Edge get() = split.values.first().first { it !in kept }

    /** The valley's pieces the balls roll over whole: between the crossings, or round the other way of a valley that closes. */
    private val valleyGone: List<Edge> = valleyPieces.let { (before, between, after) ->
        val middle = corners.getOrNull(corners.size / 2)?.first?.position ?: rolledFrom.midpoint
        val near = { piece: Edge -> piece.distanceTo(middle) }
        val round = valley.isClosed && minOf(near(before), near(after)) < near(between)
        if (round) listOf(before, after) else listOf(between)
    }
    private val gone: Set<Edge> = (valleyGone + along.map { it.edge } + split.values.flatten()).toSet() - kept.toSet()

    /** The corners along the face rolled onto, from step to step. */
    private fun lows(): List<Vertex> = listOf(ends[0].low) + corners.map { it.third } + ends[1].low

    /** The foot of each wall on the face rolled onto. */
    private val feet: List<Edge> = lows().zipWithNext().mapIndexed { i, (from, to) ->
        joined(along[i].wall.surface, onto.surface, from, to)
            ?: notBuilt("where a wall's foot on the face rolled onto is not found", from.position)
    }

    private val outlined: Map<Face, List<List<Coedge>>> = run {
        val fresh = LinkedHashMap<Face, List<Edge>>()
        val add = { face: Face, edges: List<Edge> -> fresh[face] = fresh[face].orEmpty() + edges }
        add(left, ends.map { it.chord })
        add(onto, ends.map { it.bottom } + feet)
        along.zip(feet).forEach { (hop, foot) -> add(hop.wall, listOf(foot)) }
        ends.forEach { add(it.hop.wall, listOf(it.side)) }
        fresh.mapValues { (face, edges) -> outlines(face, edges) }
    }

    private val rebuilt: Map<Face, Face> = outlined.mapValues { (face, loops) -> face.withLoops(loops.map(::Loop)) }

    private val stepFaces: List<Face> = ends.map { end ->
        val sides = setOf(end.chord, end.side, end.bottom)
        val uses = outlined.values.flatten().flatten().filter { it.edge in sides }.map { it.reversed() }
        val round = chained(uses).singleOrNull() ?: notBuilt("where a step's outline does not close", end.q.position)
        val (a, b, c) = round.map { it.startVertex.position }
        Face(end.plane, (end.plane.frame.z dot ((b - a) cross (c - a))) > 0.0, listOf(Loop(round)), end.name)
    }

    val made = carriedBody(body, rebuilt.mapValues { listOf(it.value) }, stepFaces)

    /** Each of the run's edges as it is in [made]: an end's kept part and its wall's foot, or the foot alone. */
    val blended: Map<Edge, List<Edge>> = along.indices.associate { i ->
        along[i].edge to kept.filter { it in split[along[i].edge].orEmpty() }.distinct() + feet[i]
    }

    val steps: List<OverStep> = ends.mapIndexed { index, end ->
        val centre = end.crossing.centre
        val wall = end.hop.wall.surface
        val onWall = Vertex(wall.point(wall.parameters(centre)))
        val across = (onWall.position - centre).normalized() + (end.p.position - centre).normalized()
        OverStep(
            stepFaces[index],
            rebuilt.getValue(end.hop.wall),
            StepSide(kept[index], rebuilt.getValue(left), end.q),
            StepSide(if (index == 0) feet.first() else feet.last(), rebuilt.getValue(onto), end.low),
            along(Circle(Frame.fromZ(centre, end.plane.frame.z), size), onWall, end.p, centre + across.normalized() * size),
            valleyPieces.filterTo(LinkedHashSet()) { it !in gone },
        )
    }

    /** [whole] in pieces, cut at each of the parameters [cuts], in order, at its vertex. */
    private fun parted(whole: Edge, cuts: List<Pair<Double, Vertex>>): List<Edge> {
        val stops = listOf(whole.start to whole.startVertex) + cuts + (whole.end to whole.endVertex)
        return stops.zipWithNext { (s, from), (t, to) -> Edge(whole.curve, s, t, from, to) }
    }

    /** [face]'s outlines without what is gone, closed again by the edges [fresh]; those that lose nothing as they are. */
    private fun outlines(face: Face, fresh: List<Edge>): List<List<Coedge>> {
        val (changed, same) = face.loops.map { it.coedges }.partition { uses -> uses.any { it.edge in pieces } }
        val left = changed.flatten().flatMap { use ->
            val parts = pieces[use.edge]?.map { Coedge(it, use.forward) } ?: listOf(use)
            if (use.forward) parts else parts.reversed()
        }.filter { it.edge !in gone }
        val leaving = left.mapTo(LinkedHashSet()) { it.startVertex }
        val unused = fresh.toMutableList()
        val joins = left.map { it.endVertex }.filter { it !in leaving }.flatMap { from ->
            generateSequence(nextOf(unused, from)) { use -> if (use.endVertex in leaving) null else nextOf(unused, use.endVertex) }.toList()
        }
        return chained(left + joins) + same
    }

    private fun nextOf(unused: MutableList<Edge>, from: Vertex): Coedge? =
        unused.firstOrNull { it.startVertex === from || it.endVertex === from }?.let { edge ->
            unused.remove(edge)
            Coedge(edge, edge.startVertex === from)
        }

    /** [uses] laid end to end in loops. */
    private fun chained(uses: List<Coedge>): List<List<Coedge>> {
        val from = uses.associateBy { it.startVertex }
        if (from.size != uses.size) notBuilt("where an outline passes a point twice", run[0].edge.midpoint)
        val left = LinkedHashSet(uses)
        return generateSequence { left.firstOrNull() }.map { first ->
            val loop = generateSequence(first) { use -> from[use.endVertex]?.takeIf { it !== first } }.takeWhile(left::remove).toList()
            loop.takeIf { it.last().endVertex === first.startVertex } ?: notBuilt("where an outline does not close", run[0].edge.midpoint)
        }.toList()
    }
}
