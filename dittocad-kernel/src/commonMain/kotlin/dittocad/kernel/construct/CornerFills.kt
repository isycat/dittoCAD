package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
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
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.meetingThrough
import dittocad.kernel.geometry.nearest
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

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
        val exact = reachOf(e, a, b)?.let { reach ->
            val meet = curveThrough(a.surface, b.surface, reach.region, listOf(reach.through)) ?: return@let null
            val at = reach.ends.map { e.curve.point(it) }
            val caps = reach.ends.indices.mapNotNull { k ->
                across(at[k], toward(e, a, k), toward(e, b, k), e.curve.derivative(reach.ends[k]))
            }
            val meetAt = caps.indices.mapNotNull { k -> crossing(meet, caps[k], reach.guesses[k])?.let(::Vertex) }
            val meeting = meetAt.takeIf { it.size == 2 && caps.size == 2 }?.let { between(meet, it[0], it[1]) } ?: return@let null
            built(e, Corner(a, b, reach, caps, meetAt, meeting), name)
        }
        return exact ?: sweptFill(e, a, b, name)
    }

    /** Direct 3- or 4-rail ruled [BSplineSurface] corner wedge marched along [e] by 3x3 Newton when tracing fails. */
    fun sweptFill(e: Edge, a: Side, b: Side, name: String): Body? {
        if (e.isClosed || (a.bottom == null && b.bottom == null)) return null
        val from = min(e.start, e.end)
        val to = max(e.start, e.end)
        if (to - from <= tolerance.linear) return null
        return SweptFill(e, a, b, from..to, name).build()
    }

    private inner class SweptFill(
        private val e: Edge,
        private val a: Side,
        private val b: Side,
        spanRange: ClosedFloatingPointRange<Double>,
        private val name: String,
    ) {
        private val from = spanRange.start
        private val to = spanRange.endInclusive
        private val span = to - from
        private val midU = (from + to) * 0.5
        private val stepH = span * sqrt(tolerance.linear / max(span, 1.0)).coerceIn(1e-6, 1e-3)

        fun build(): Body? {
            val s0 = sectionAt(from) ?: return null
            val sMid = sectionAt(midU) ?: return null
            val checkShares = listOf(0.25, 0.75, 1.0)
            if (checkShares.any { sectionAt(from + span * it) == null }) return null
            val midT = e.curve.derivative(midU)
            val flip = ((sMid[1] - sMid[0]) cross (sMid.last() - sMid[0])) dot midT < 0.0
            val rails = fitRails(s0, flip)
            return assembleBody(rails)
        }

        private fun sectionAt(t: Double): List<Vec3>? {
            val p = e.curve.point(t)
            val along = e.curve.derivative(t).takeIf { it.length > tolerance.linear }?.normalized()
            val q = along?.let { dir -> guess(e, a, b, t)?.let { convergeMeeting(p, dir, it) } } ?: return null
            val pts = buildList {
                add(p)
                a.bottom?.let { add(it.point(t)) }
                add(q)
                b.bottom?.let { add(it.point(t)) }
            }
            return pts.takeUnless { list -> list.indices.any { i -> list[i].distanceTo(list[(i + 1) % list.size]) <= tolerance.linear } }
        }

        private fun convergeMeeting(p: Vec3, along: Vec3, seed: Vec3): Vec3? {
            val surfA = a.surface
            val surfB = b.surface
            var q = seed
            val maxSteps = 10
            var step = 0
            while (step < maxSteps) {
                val f1 = surfA.signedDistance(q)
                val f2 = surfB.signedDistance(q)
                val f3 = (q - p) dot along
                if (abs(f1) <= tolerance.linear && abs(f2) <= tolerance.linear && abs(f3) <= tolerance.linear) break
                val na = surfA.normal(surfA.parameters(q))
                val nb = surfB.normal(surfB.parameters(q))
                val c1 = nb cross along
                val det = na dot c1
                if (abs(det) <= tolerance.angular) return null
                q -= (c1 * f1 + (along cross na) * f2 + (na cross nb) * f3) / det
                step++
            }
            val maxErr = tolerance.linear * 4.0
            return q.takeIf { abs(surfA.signedDistance(it)) <= maxErr && abs(surfB.signedDistance(it)) <= maxErr }
        }

        private fun fitRails(s0: List<Vec3>, flip: Boolean) = hermitesThrough(
            (0 until s0.size).map { idx ->
                val eval = { t: Double ->
                    val raw = sectionAt(t) ?: s0
                    val ordered = if (!flip) raw else listOf(raw[0]) + raw.drop(1).asReversed()
                    ordered[idx]
                }
                val deriv = { t: Double ->
                    val lo = max(from, t - stepH)
                    val hi = min(to, t + stepH)
                    (eval(hi) - eval(lo)) / (hi - lo)
                }
                eval to deriv
            },
            from,
            to,
            tolerance.linear,
        )

        private fun assembleBody(rails: List<BSplineCurve>): Body? {
            val kCount = rails.size
            val vStart = rails.map { Vertex(it.point(from)) }
            val vEnd = rails.map { Vertex(it.point(to)) }
            val longEdges = (0 until kCount).map { i -> Edge(rails[i], from, to, vStart[i], vEnd[i]) }
            val startCaps = (0 until kCount).map { i -> segment(vStart[i], vStart[(i + 1) % kCount]) }
            val endCaps = (0 until kCount).map { i -> segment(vEnd[i], vEnd[(i + 1) % kCount]) }
            val center = rails.fold(Vec3.ZERO) { acc, r -> acc + r.point(midU) } / kCount.toDouble()
            val sides = (0 until kCount).map { i ->
                val j = (i + 1) % kCount
                val net = rails[i].points.zip(rails[j].points) { u, v -> listOf(u, v) }
                val cubicDegree = 3
                val surf = BSplineSurface(cubicDegree, 1, rails[i].knots, listOf(0.0, 0.0, 1.0, 1.0), net)
                val mp = surf.point(Vec2(midU, 0.5))
                val fwd = (surf.normal(Vec2(midU, 0.5)) dot (mp - center)) > 0.0
                val coedges = listOf(
                    Coedge(longEdges[i], true),
                    Coedge(endCaps[i], true),
                    Coedge(longEdges[j], false),
                    Coedge(startCaps[i], false),
                )
                val loop = Loop(coedges)
                Face(surf, fwd, listOf(if (fwd) loop else loop.reversed()), FaceName("$name.s$i"))
            }
            val nLow = ((vStart[1].position - vStart[0].position) cross (vStart.last().position - vStart[0].position)).normalized()
            val lowCap = Face(
                Plane(Frame.fromZ(vStart[0].position, -nLow)),
                true,
                listOf(Loop(startCaps.map { Coedge(it, true) }).reversed()),
                FaceName("$name.low"),
            )
            val nHigh = ((vEnd[1].position - vEnd[0].position) cross (vEnd.last().position - vEnd[0].position)).normalized()
            val highCap = Face(
                Plane(Frame.fromZ(vEnd[0].position, nHigh)),
                true,
                listOf(Loop(endCaps.map { Coedge(it, true) })),
                FaceName("$name.high"),
            )
            val made = Body(listOf(lowCap, highCap) + sides)
            return made.takeIf { BodyCheck.findings(it, tolerance).isEmpty() }
        }

        private fun segment(u: Vertex, v: Vertex): Edge {
            val d = v.position - u.position
            return Edge(Line(u.position, d.normalized()), 0.0, d.length, u, v)
        }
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
                    Ruled(e.curve, w.bottom.curve, e.start..e.end),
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
