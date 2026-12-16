package dittocad.kernel.construct

import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.geometry.meetingThrough
import dittocad.kernel.geometry.nearest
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
import kotlin.math.abs

/**
 * The wall a shell keeps at an edge where two kept faces meet hollow-side in, for an edge across which no plane cuts
 * the faces in lines or circles: the wedge between the uprights of the two faces' slabs at the edge and the faces'
 * surfaces moved in, which meet along a traced curve. Across the edge's ends it is bounded by the planes its uprights
 * span there, each cut from the moved-in surfaces along a curve of its own.
 */
internal class CornerFills(private val thickness: Double, private val tolerance: Tolerance) {
    /**
     * One side of the wedge: [surface], [face]'s own moved [depth] along its outward normal, and the edge moved square
     * onto it, or null where the surface is the face's own and runs through the edge. The wedge lies across the surface
     * from its outward normal times [facing].
     */
    class Side(val face: Face, val surface: Surface, val bottom: Curve?, val depth: Double, val facing: Double)

    /** The wedge at [e] between [a] and [b], or null where their surfaces do not meet beside it. */
    fun fill(e: Edge, a: Side, b: Side, name: String): Body? {
        val reach = reachOf(e, a, b) ?: return null
        val meet = curveThrough(a.surface, b.surface, reach.region, listOf(reach.through)) ?: return null
        val at = reach.ends.map { e.curve.point(it) }
        val caps = reach.ends.indices.mapNotNull { k -> across(at[k], toward(e, a, k), toward(e, b, k), e.curve.derivative(reach.ends[k])) }
        val meetAt = caps.indices.mapNotNull { k -> crossing(meet, caps[k], reach.guesses[k])?.let(::Vertex) }
        val meeting = meetAt.takeIf { it.size == 2 && caps.size == 2 }?.let { between(meet, it[0], it[1]) } ?: return null
        return built(e, Corner(a, b, reach, caps, meetAt, meeting), name)
    }

    /** Where a wedge's corner is guessed and searched for, and the plane at each end of the edge it is cut off by. */
    private class Reach(
        val ends: List<Double>,
        val half: Double,
        val middle: Vec3,
        val guesses: List<Vec3>,
        val region: Aabb,
        val through: Vec3,
    )

    /** The two sides of a wedge, where it is reached, its end planes and where the sides' surfaces meet between them. */
    private class Corner(val a: Side, val b: Side, val reach: Reach, val caps: List<Plane>, val meetAt: List<Vertex>, val meeting: Edge)

    private fun reachOf(e: Edge, a: Side, b: Side): Reach? {
        val ends = listOf(e.start, e.end)
        val half = (e.start + e.end) / 2
        val middle = guess(e, a, b, half) ?: return null
        val guesses = ends.map { guess(e, a, b, it) ?: middle }
        val reach = (guesses + middle).maxOf { g -> ends.minOf { e.curve.point(it).distanceTo(g) } } + thickness
        val region = e.bounds.let { box ->
            Aabb(box.minX - reach, box.minY - reach, box.minZ - reach, box.maxX + reach, box.maxY + reach, box.maxZ + reach)
        }
        return Meeting(a.surface, b.surface).nearest(middle)?.let { Reach(ends, half, middle, guesses, region, it) }
    }

    /** Where [side] reaches at the [k]th end of [e]: its bottom there, or the edge's own end where it has none. */
    private fun toward(e: Edge, side: Side, k: Int): Vec3 = listOf(e.start, e.end)[k].let { t -> (side.bottom ?: e.curve).point(t) }

    private fun built(e: Edge, corner: Corner, name: String): Body? {
        val (ends, half) = corner.reach.ends to corner.reach.half
        val edgeAt = ends.map { Vertex(e.curve.point(it)) }
        val kept = Edge(e.curve, e.start, e.end, edgeAt[0], edgeAt[1])
        val ahead = corner.reach.middle - e.curve.point(half)
        val tangent = ends.map { e.curve.derivative(it).normalized() }
        val sides = listOf(corner.a, corner.b).map { side ->
            val near = side.bottom?.let { c -> ends.map { Vertex(c.point(it)) } } ?: edgeAt
            val bottom = side.bottom?.let { Edge(it, e.start, e.end, near[0], near[1]) } ?: kept
            val ups = side.bottom?.let { ends.indices.map { k -> upright(edgeAt[k], near[k]) } }
            val cap = ends.indices.mapNotNull { k -> spanned(corner.caps[k], side.surface, corner.reach.region, near[k], corner.meetAt[k]) }
            Wall(side, near, bottom, ups, cap)
        }
        if (sides.any { it.cap.size != ends.size }) return null
        val meetAt = corner.meetAt
        val faces = sides.flatMap { w ->
            val normal = w.side.face.normalAt(e.curve.point(half)) * w.side.facing
            val floor = face(
                w.side.surface,
                normal,
                listOf(w.bottom to w.near[0], w.cap[1] to w.near[1], corner.meeting to meetAt[1], w.cap[0] to meetAt[0]),
                name,
            )
            val upright = w.ups?.let { ups ->
                val run = w.bottom.curve.point(half) - e.curve.point(half)
                face(
                    Ruled(e.curve, w.bottom.curve),
                    -(ahead - run * ((ahead dot run) / (run dot run))),
                    listOf(kept to edgeAt[0], ups[1] to edgeAt[1], w.bottom to w.near[1], ups[0] to w.near[0]),
                    name,
                )
            }
            listOfNotNull(upright, floor)
        } + ends.indices.map { k ->
            val (wa, wb) = sides
            face(
                corner.caps[k],
                if (k == 0) -tangent[0] else tangent[1],
                listOfNotNull(
                    wa.ups?.let { it[k] to edgeAt[k] },
                    wa.cap[k] to wa.near[k],
                    wb.cap[k] to meetAt[k],
                    wb.ups?.let {
                        it[k] to
                            wb.near[k]
                    },
                ),
                name,
            )
        }
        val named = faces.mapIndexed { k, f -> Face(f.surface, f.forward, f.loops, FaceName("$name.$k")) }
        return Body(outward(oriented(named), named.size - 1))
    }

    /** One side's part of the wedge: its corners, its edge under the kept edge, its uprights where it has them and its ends. */
    private class Wall(val side: Side, val near: List<Vertex>, val bottom: Edge, val ups: List<Edge>?, val cap: List<Edge>)

    /**
     * Where the two sides' surfaces would meet at [t] if the faces ran on flat: the point in the plane of their normals
     * there that lies each side's depth along its normal.
     */
    fun guess(e: Edge, a: Side, b: Side, t: Double): Vec3? {
        val p = e.curve.point(t)
        val na = a.face.normalAt(p)
        val nb = b.face.normalAt(p)
        val c = na dot nb
        val determinant = 1.0 - c * c
        return if (determinant <= tolerance.angular) {
            null
        } else {
            p + na * ((a.depth - c * b.depth) / determinant) + nb * ((b.depth - c * a.depth) / determinant)
        }
    }

    /**
     * The plane at [at] across the edge, whose [tangent] runs there, through the points [one] and [other] its uprights
     * reach, or through the one upright and across the edge where the other side runs through the edge itself.
     */
    private fun across(at: Vec3, one: Vec3, other: Vec3, tangent: Vec3): Plane? {
        val (first, second) = if (one.distanceTo(at) >= other.distanceTo(at)) one to other else other to one
        val x = (first - at).normalized()
        val toward = if (second.distanceTo(at) > tolerance.linear) second - at else tangent.normalized() cross x
        val y = toward - x * (toward dot x)
        return if (y.length <= tolerance.linear) null else Plane(Frame(at, x, y.normalized()))
    }

    /** The curve where [first] and [second] meet through every point of [through]: in closed form, or followed from the first. */
    private fun curveThrough(first: Surface, second: Surface, region: Aabb, through: List<Vec3>): Curve? {
        val passes = { c: Curve -> through.all { p -> c.point(c.parameter(p)).distanceTo(p) <= tolerance.linear } }
        val closed = (meetingThrough(first, second, tolerance, region, through) as? SurfaceIntersection.Curves)?.curves.orEmpty()
        return closed.filter(passes).minByOrNull { c -> through.sumOf { p -> c.point(c.parameter(p)).distanceTo(p) } }
            ?: branchNear(first, second, through.first(), region)?.takeIf(passes)
    }

    /** The parameter of [curve] where it crosses [plane] nearest [near]. */
    private fun crossing(curve: Curve, plane: Plane, near: Vec3): Vec3? {
        if (curve is Line) {
            // Distance from a plane runs linearly along a line: zero one step on at the share of the change it takes.
            val here = plane.signedDistance(curve.origin)
            val change = plane.signedDistance(curve.origin + curve.direction) - here
            return if (abs(change) <= tolerance.angular) null else curve.point(-here / change)
        }
        val from = curve.parameter(near)
        val span = curve.period ?: (curve as? IntersectionCurve)?.knots?.let { it.last() - it.first() } ?: return null
        val low = curve.period?.let { from - it / 2 } ?: (curve as IntersectionCurve).knots.first()
        val probe = Edge(curve, low, low + span, Vertex(curve.point(low)), Vertex(curve.point(low + span)))
        return crossingsAlong(probe, plane, tolerance).map(curve::point).minByOrNull { it.distanceTo(near) }
    }

    /** An edge of [curve] from [from] to [to], along the shorter way round where it closes. */
    private fun between(curve: Curve, from: Vertex, to: Vertex): Edge? {
        val s = curve.parameter(from.position)
        var t = curve.parameter(to.position)
        if (curve.point(s).distanceTo(from.position) > tolerance.linear ||
            curve.point(t).distanceTo(to.position) > tolerance.linear
        ) {
            return null
        }
        curve.period?.let { period ->
            while (t < s - period / 2) t += period
            while (t > s + period / 2) t -= period
        }
        return if (s <= t) Edge(curve, s, t, from, to) else Edge(curve, t, s, to, from)
    }

    /** The edge where [plane] cuts [surface] from [from] to [to]. */
    private fun spanned(plane: Plane, surface: Surface, region: Aabb, from: Vertex, to: Vertex): Edge? =
        curveThrough(plane, surface, region, listOf(from.position, to.position))?.let { between(it, from, to) }

    private fun upright(top: Vertex, bottom: Vertex): Edge {
        val run = bottom.position - top.position
        return Edge(Line(top.position, run.normalized()), 0.0, run.length, top, bottom)
    }

    /** A face of [surface] facing [out] at its first vertex's side, its loop the edges each left from the vertex paired with it. */
    private fun face(surface: Surface, out: Vec3, uses: List<Pair<Edge, Vertex>>, name: String): Face {
        val loop = Loop(uses.map { (edge, from) -> Coedge(edge, edge.startVertex === from) })
        val p = uses.first().first.let { it.curve.point((it.start + it.end) / 2) }
        return Face(surface, (surface.normal(surface.parameters(p)) dot out) > 0.0, listOf(loop), FaceName(name))
    }

    /**
     * The faces with every loop turned to run about its face's outward normal, as the flat end at [end] shows they do
     * or do not: the area its loop's points span faces out with it.
     */
    private fun outward(faces: List<Face>, end: Int): List<Face> {
        val f = faces[end]
        val points = f.loops.single().coedges.flatMap { c ->
            List(OffsetMove.EDGE_SAMPLES) { i ->
                val share = (if (c.forward) i else OffsetMove.EDGE_SAMPLES - i).toDouble() / OffsetMove.EDGE_SAMPLES
                c.edge.curve.point(c.edge.start + (c.edge.end - c.edge.start) * share)
            }
        }
        val area = points.indices.fold(Vec3.ZERO) { sum, i -> sum + (points[i] cross points[(i + 1) % points.size]) }
        val out = f.surface.normal(f.surface.parameters(points.first())) * (if (f.forward) 1.0 else -1.0)
        return if ((area dot out) > 0.0) faces else faces.map { g -> Face(g.surface, g.forward, g.loops.map(Loop::reversed), g.name) }
    }

    /**
     * The faces with their loops turned so each edge is run one way by one face and the other way by the other, from
     * the first face's: a loop runs about its face's outward normal one way, as the first face's upright's does.
     */
    private fun oriented(faces: List<Face>): List<Face> {
        val turned = faces.toMutableList()
        val done = mutableSetOf(0)
        while (done.size < faces.size) {
            val (k, flip) = faces.indices.filter { it !in done }.firstNotNullOf { k ->
                val runs = turned[k].loops.single().coedges
                done.firstNotNullOfOrNull { d ->
                    turned[d].loops.single().coedges.firstNotNullOfOrNull { use ->
                        runs.firstOrNull { it.edge === use.edge }?.let { k to (it.forward == use.forward) }
                    }
                }
            }
            if (flip) turned[k] = turned[k].let { f -> Face(f.surface, f.forward, f.loops.map(Loop::reversed), f.name) }
            done += k
        }
        return turned
    }
}
