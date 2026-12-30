package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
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
import kotlin.math.abs

/**
 * [body] made ready for a fillet whose ball rolls off a face across a smooth edge part-way along an edge ([Hop]): the
 * strip of that face the ball passes over is taken off, the face it rolls onto carried on under it as its own surface,
 * the walls standing on the strip run down to that face, and where the ball crosses the smooth edge a step on the plane
 * square to its path there joins the two. All that changes lies inside what the fillet fills, so the fillet of what is
 * left is the fillet of the body. The step lies on the ball's section where its two pieces meet, and they cover it
 * whole ([OverStep]). [edges] are the edges to blend, as they are in [body].
 */
internal class UnderHop(val body: Body, val edges: List<Edge>, val step: OverStep)

/** A side of a step: the blend [edge] ending at [end] there, its ball touching the wall and [face]. */
internal class StepSide(val edge: Edge, val face: Face, val end: Vertex)

/**
 * The step where a ball rolls off a face: [face] on the plane square to the ball's path at the crossing, between the
 * [kept] blend, whose ball touches the face it leaves, and the [hopped] one, whose ball touches the face it rolls onto,
 * both beside [wall]. Both end on the ball's [arc] across the step, from the wall to the foot where it touches both
 * faces, a corner of the step. The step's edges are gone under the blend; the balls roll across those of [passed].
 */
internal class OverStep(
    val face: Face,
    private val wall: Face,
    private val kept: StepSide,
    private val hopped: StepSide,
    private val arc: Edge,
    val passed: Set<Edge>,
) {
    val gone: Set<Edge> get() = face.edges.toSet()

    /** The ends of the two blends at the step. */
    val ends: List<Vertex> get() = listOf(kept.end, hopped.end)

    private val foot: Vertex = listOf(arc.startVertex, arc.endVertex).single { v ->
        face.edges.any {
            it.startVertex === v ||
                it.endVertex === v
        }
    }
    private val onWall: Vertex = listOf(arc.startVertex, arc.endVertex).single { it !== foot }

    /** The joint at [vertex] where a blend ends at the step; null at any other. */
    fun jointAt(vertex: Vertex): Joint? = listOf(kept, hopped).firstOrNull { it.end === vertex }?.let { side ->
        Joint(
            contacts = mapOf((side.edge to wall) to onWall, (side.edge to side.face) to foot),
            blendEnds = mapOf(side.edge to listOf(arc)),
        )
    }
}

/**
 * The body ready for [hops] of [chosen] edges of [body] at [size] ([UnderHop]), where one ball crosses a smooth edge
 * part-way along its edge and its hopped part runs on, with the balls of whole edges after it that roll on the same
 * face, along the strip's own loop to an edge that runs down to the smooth one beside a face that stands there: as
 * a pocket's wall stands on a round just above where it leaves the floor, up to the pocket's corner. Refused for any
 * other arrangement.
 */
internal fun underHop(body: Body, chosen: List<Edge>, hops: List<Hop>, size: Double, tolerance: Tolerance): UnderHop =
    HopCut(body, hops, size, tolerance).let { UnderHop(it.made, it.edgesFor(chosen), it.step) }

private fun notBuilt(what: String, at: Vec3): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "a fillet whose ball rolls off a face part-way along its edge $what is not built yet",
    listOf(at),
)

/** The pieces of [underHop], in the order each needs the last. */
private class HopCut(private val body: Body, hops: List<Hop>, private val size: Double, private val tolerance: Tolerance) {
    private val hop: Hop = hops.singleOrNull { it.crossing != null }
        ?: notBuilt("onto more than one face", hops.first().edge.midpoint)
    private val crossing: Crossing = checkNotNull(hop.crossing)
    private val e: Edge = hop.edge
    private val left: Face = hop.left
    private val onto: Face = hop.onto
    private val wall: Face = hop.wall
    private val valley: Edge = hop.valley

    init {
        if (hops.any { it.left !== left || it.onto !== onto || it.valley !== valley }) notBuilt("onto more than one face", e.midpoint)
    }

    private val loop: Loop = left.loops.singleOrNull { loop -> loop.coedges.any { it.edge === e } }
        ?: notBuilt("on an edge the face it leaves passes twice", e.midpoint)

    // Worked the way round the loop that has the crossing edge's hopped part at its end, the whole edges after it;
    // faces are given back the way they run.
    private val mirrored: Boolean = loop.coedges.single { it.edge === e }.forward != crossing.ahead
    private val coedges: List<Coedge> = if (mirrored) loop.reversed().coedges else loop.coedges

    private fun flip(uses: List<Coedge>): List<Coedge> = if (mirrored) uses.asReversed().map(Coedge::reversed) else uses

    private val first: Int = coedges.indexOfFirst { it.edge === e }
    private val use: Coedge = coedges[first]
    private val run: List<Coedge> = hops.filter { it.crossing == null }.mapTo(LinkedHashSet()) { it.edge }.let { whole ->
        (1 until coedges.size).map { coedges[(first + it) % coedges.size] }.takeWhile { it.edge in whole }
            .takeIf { it.size == whole.size } ?: notBuilt("with whole edges apart from the crossing one", e.midpoint)
    }
    private val connector: Coedge = coedges[(first + run.size + 1) % coedges.size]
    private val under: Coedge = coedges[(first + run.size + 2) % coedges.size].takeIf {
        it.edge === valley && connector.endVertex === it.startVertex
    } ?: notBuilt("with no edge running down to the smooth one", connector.edge.midpoint)
    private val third: Face = body.facesOn(connector.edge).singleOrNull { it !== left }
        ?: notBuilt("where the strip's corner edge has no face beside it", connector.edge.midpoint)
    private val corner: Vertex = connector.endVertex
    private val onward: Edge = edgeAt(corner, setOf(third, onto)) { it !== valley }

    private fun edgeAt(at: Vertex, faces: Set<Face>, also: (Edge) -> Boolean = { true }): Edge =
        body.edgesEnding(at).singleOrNull { edge -> also(edge) && body.facesOn(edge).toSet() == faces }
            ?: notBuilt("where faces meet at a corner in more than one edge", at.position)

    private val plane: Plane = crossing.section
    private val q = Vertex(e.curve.point(crossing.from))
    private val split = listOf(Edge(e.curve, e.start, crossing.from, e.startVertex, q), Edge(e.curve, crossing.from, e.end, q, e.endVertex))
    private val kept: Edge = if (crossing.ahead) split[0] else split[1]
    private val hopped: Edge = split.single { it !== kept }
    private val sv = valley.curve.parameter(crossing.foot)
    private val p = Vertex(valley.curve.point(sv))
    private val valleySplit = listOf(
        Edge(valley.curve, valley.start, sv, valley.startVertex, p),
        Edge(valley.curve, sv, valley.end, p, valley.endVertex),
    )
    private val valleyUnder: Edge = if (under.forward) valleySplit[0] else valleySplit[1]
    private val valleyKept: Edge = valleySplit.single { it !== valleyUnder }
    private val low = Vertex(
        meetingOf(listOf(wall.surface, onto.surface, plane), q.position, tolerance)
            ?: notBuilt("where the wall meets the step nowhere", q.position),
    )

    // Each corner of the strip off the smooth edge goes down the edge between its two standing faces to the face rolled onto.
    private val corners: List<Vertex> = run.map { it.startVertex } + connector.startVertex
    private val upright: Map<Vertex, Edge> = corners.associateWith { w ->
        val standing = body.facesAt[w].orEmpty().filter { it !== left && it !== onto }.toSet()
        if (standing.size != 2) notBuilt("where more than two faces stand on the strip", w.position)
        edgeAt(w, standing)
    }
    private val moved: Map<Vertex, Vertex> = corners.associateWith { w ->
        Vertex(crossingOn(upright.getValue(w), w, onto.surface, size) ?: notBuilt("where a wall misses the face rolled onto", w.position))
    }
    private val swaps: Map<Edge, Edge> = corners.associate { w -> upright.getValue(w).let { it to extendedTo(it, w, moved.getValue(w)) } }
    private val chord = cut(left, q, p)
    private val side = cut(wall, q, low)
    private val bottom = cut(onto, p, low)

    private fun cut(face: Face, from: Vertex, to: Vertex): Edge =
        tried { meetingCurve(face.surface, plane, from, to, tolerance)?.let { along(it, from, to, (from.position + to.position) / 2.0) } }
            ?: notBuilt("where the step's plane misses a face", from.position)

    // The foot of each wall on the face rolled onto, in the strip's sense: the hopped part's, the whole edges', and the
    // third face's, which runs on into its edge with that face past the strip's corner.
    private val strip: List<Coedge> = listOf(Coedge(hopped, use.forward)) + run + connector
    private val walls: List<Coedge> = strip.dropLast(1)

    private fun endsOf(c: Coedge): Pair<Vertex, Vertex> =
        (if (c.edge === hopped) low else moved.getValue(c.startVertex)) to (if (c === connector) corner else moved.getValue(c.endVertex))

    private val feet: List<Edge> = walls.map { c ->
        val x = body.facesOn(if (c.edge === hopped) e else c.edge).single { it !== left }
        val (a, b) = endsOf(c)
        meetingCurve(x.surface, onto.surface, a, b, tolerance)?.let { curve -> tried { along(curve, a, b, c.edge.midpoint) } }
            ?: notBuilt("where a wall's foot on the face rolled onto is not found", c.edge.midpoint)
    }

    // The edge onward, through any corners on its line that only it passes, as a face left from an earlier fillet leaves.
    private val ways: List<Coedge> = generateSequence(Coedge(onward, onward.startVertex === corner)) { way ->
        val at = way.endVertex
        val around = body.edgesEnding(at)
        around.singleOrNull { it !== way.edge }
            ?.takeIf { next -> around.size == 2 && runsOn(way.edge, next, body, tolerance) }
            ?.let { Coedge(it, it.startVertex === at) }
    }.toList()
    private val far: Vertex = ways.last().endVertex
    private val merged: Edge = along(onward.curve, moved.getValue(connector.startVertex), far, onward.midpoint)
    private val footUses: List<Coedge> = walls.mapIndexed { i, c -> sense(feet[i], endsOf(c).first) }
    private val footOf: Map<Edge, Edge> = walls.zip(feet).associate { (c, f) -> c.edge to f }

    private fun sense(edge: Edge, from: Vertex) = Coedge(edge, edge.startVertex === from)

    private fun expanded(c: Coedge): List<Coedge> {
        val pieces = when (c.edge) {
            e -> split
            valley -> valleySplit
            else -> return listOf(swaps[c.edge]?.let { Coedge(it, c.forward) } ?: c)
        }
        return if (c.forward) pieces.map { Coedge(it, true) } else pieces.reversed().map { Coedge(it, false) }
    }

    private val stepFace = Face(
        plane,
        (plane.frame.z dot (hopped.midpoint - q.position)) > 0.0,
        listOf(Loop(flip(listOf(sense(chord, p), sense(side, q), sense(bottom, low))))),
        FaceName("${left.name.value}~step"),
    )

    private fun rebuiltLoop(face: Face, loop: List<Coedge>): List<Coedge> = when {
        face === left && loop.any { it.edge === kept } -> {
            val keptUse = Coedge(kept, use.forward)
            spliced(loop, flip(listOf(keptUse) + strip + Coedge(valleyUnder, under.forward)), flip(listOf(keptUse, sense(chord, q))))
        }
        face === onto && loop.any { it.edge === valleyUnder } -> spliced(
            loop,
            flip(listOf(Coedge(valleyUnder, !under.forward)) + ways),
            flip(listOf(sense(bottom, p)) + footUses + sense(merged, moved.getValue(connector.startVertex))),
        )
        else -> walls.zip(footUses).fold(loop) { made, (c, f) ->
            val new = if (c.edge === hopped) listOf(f.reversed(), sense(side, low)) else listOf(f.reversed())
            spliced(made, flip(listOf(Coedge(c.edge, !c.forward))), flip(new))
        }.let { made ->
            if (face ===
                third
            ) {
                spliced(made, flip(ways.asReversed().map(Coedge::reversed) + connector.reversed()), flip(listOf(sense(merged, far))))
            } else {
                made
            }
        }
    }

    private val rebuilt: Map<Face, Face> = run {
        val affected = LinkedHashSet<Face>()
        affected.add(left)
        affected.add(onto)
        affected.add(third)
        affected.add(wall)
        affected.addAll(body.facesOn(e))
        affected.addAll(body.facesOn(valley))
        affected.addAll(body.facesOn(connector.edge))
        for (edge in swaps.keys) affected.addAll(body.facesOn(edge))
        for (c in walls) affected.addAll(body.facesOn(if (c.edge === hopped) e else c.edge))
        for (c in ways) affected.addAll(body.facesOn(c.edge))
        affected.associateWith { face ->
            face.withLoops(face.loops.map { l -> Loop(rebuiltLoop(face, l.coedges.flatMap(::expanded))) })
        }
    }

    val made = carriedBody(body, rebuilt.mapValues { listOf(it.value) }, listOf(stepFace))

    /** [chosen] as they are in [made]. */
    fun edgesFor(chosen: List<Edge>): List<Edge> = chosen.flatMap { edge ->
        when (edge) {
            e -> listOf(kept, footOf.getValue(hopped))
            in footOf -> listOf(footOf.getValue(edge))
            in swaps -> listOf(swaps.getValue(edge))
            else -> listOf(edge)
        }
    }

    val step: OverStep by lazy {
        val centre = crossing.centre
        val onWall = Vertex(wall.surface.point(wall.surface.parameters(centre)))
        val across = (onWall.position - centre).normalized() + (p.position - centre).normalized()
        val arc = along(Circle(Frame.fromZ(centre, plane.frame.z), size), onWall, p, centre + across.normalized() * size)
        OverStep(
            stepFace,
            rebuilt.getValue(wall),
            StepSide(kept, rebuilt.getValue(left), q),
            StepSide(footOf.getValue(hopped), rebuilt.getValue(onto), low),
            arc,
            setOf(valleyKept),
        )
    }
}

/**
 * Where [edge]'s curve, followed on from its end [at] either way by up to [reach], crosses [surface]: the root nearest
 * that end, by bisection of a sign change; null where it crosses nowhere so near.
 */
internal fun crossingOn(edge: Edge, at: Vertex, surface: Surface, reach: Double): Vec3? {
    val t = edge.curve.parameter(at.position)
    val span = reach / maxOf(edge.curve.derivative(t).length, Double.MIN_VALUE)
    val f = { u: Double -> surface.signedDistance(edge.curve.point(u)) }
    val steps = CROSSING_STEPS
    val f0 = f(t)
    var posPrev = t
    var fPosPrev = f0
    var negPrev = t
    var fNegPrev = f0
    var a = Double.NaN
    var b = Double.NaN
    var fa = 0.0
    var i = 1
    while (i <= steps && a.isNaN()) {
        val posNext = t + span * i / steps
        val fPosNext = f(posNext)
        if (fPosPrev * fPosNext <= 0.0) {
            a = posPrev
            b = posNext
            fa = fPosPrev
        } else {
            posPrev = posNext
            fPosPrev = fPosNext
            val negNext = t - span * i / steps
            val fNegNext = f(negNext)
            if (fNegPrev * fNegNext <= 0.0) {
                a = negPrev
                b = negNext
                fa = fNegPrev
            } else {
                negPrev = negNext
                fNegPrev = fNegNext
            }
        }
        i++
    }
    if (a.isNaN()) return null
    repeat(CROSSING_BISECTIONS) {
        val m = (a + b) / 2
        val fm = f(m)
        if (fa * fm <= 0.0) {
            b = m
        } else {
            a = m
            fa = fm
        }
    }
    return edge.curve.point((a + b) / 2)
}

private const val CROSSING_STEPS = 32
private const val CROSSING_BISECTIONS = 60

/** [edge] with its end at [from] moved to [to], along its own curve. */
internal fun extendedTo(edge: Edge, from: Vertex, to: Vertex): Edge {
    val at = edge.curve.parameter(to.position)
    return if (edge.endVertex ===
        from
    ) {
        Edge(edge.curve, edge.start, at, edge.startVertex, to)
    } else {
        Edge(edge.curve, at, edge.end, to, edge.endVertex)
    }
}

/** Whether [next] carries on [edge]'s line between the same two faces. */
private fun runsOn(edge: Edge, next: Edge, body: Body, tolerance: Tolerance): Boolean {
    val one = edge.curve as? Line ?: return false
    val other = next.curve as? Line ?: return false
    return body.facesOn(edge).toSet() == body.facesOn(next).toSet() && (one.direction cross other.direction).length <= tolerance.angular
}

/** [loop] with the run of coedges [old] replaced by [new], wherever round the loop it lies. */
private fun spliced(loop: List<Coedge>, old: List<Coedge>, new: List<Coedge>): List<Coedge> {
    val n = loop.size
    val at = (0 until n).firstOrNull { i -> old.indices.all { k -> loop[(i + k) % n] == old[k] } } ?: return loop
    val rotated = loop.drop(at) + loop.take(at)
    return new + rotated.drop(old.size)
}

/** The curve [a] and [b] meet along nearest both [from] and [to]: the line through both where both are planes. */
internal fun meetingCurve(a: Surface, b: Surface, from: Vertex, to: Vertex, tolerance: Tolerance): Curve? {
    if (a is Plane && b is Plane) return segment(from, to).curve
    val reach = from.position.distanceTo(to.position) + tolerance.linear * REACH
    val region = Aabb(from.position, from.position).including(to.position).grown(reach)
    steppedArc(a, b, from.position to to.position, region, tolerance)?.let { return it }
    val curves = (intersect(a, b, tolerance, region) as? SurfaceIntersection.Curves)?.curves.orEmpty()
    return curves.minByOrNull { curve -> listOf(from, to).maxOf { curve.point(curve.parameter(it.position)).distanceTo(it.position) } }
}

private const val REACH = 1e3

/** The point the three [surfaces] share, by Newton's steps from [near]; null where they do not settle. */
internal fun meetingOf(surfaces: List<Surface>, near: Vec3, tolerance: Tolerance): Vec3? {
    val s0 = surfaces[0]
    val s1 = surfaces[1]
    val s2 = surfaces[2]
    val limit = tolerance.linear * SETTLED
    var p = near
    repeat(MEETING_STEPS) {
        val g0 = -s0.signedDistance(p)
        val g1 = -s1.signedDistance(p)
        val g2 = -s2.signedDistance(p)
        if (abs(g0) <= limit && abs(g1) <= limit && abs(g2) <= limit) return p
        val a = s0.normal(s0.parameters(p))
        val b = s1.normal(s1.parameters(p))
        val c = s2.normal(s2.parameters(p))
        val bc = b cross c
        val det = a dot bc
        if (abs(det) <= tolerance.angular) return null
        p += (bc * g0 + (c cross a) * g1 + (a cross b) * g2) / det
    }
    return p.takeIf {
        abs(s0.signedDistance(p)) <= tolerance.linear &&
            abs(s1.signedDistance(p)) <= tolerance.linear &&
            abs(s2.signedDistance(p)) <= tolerance.linear
    }
}

private const val MEETING_STEPS = 50
private const val SETTLED = 1e-3
