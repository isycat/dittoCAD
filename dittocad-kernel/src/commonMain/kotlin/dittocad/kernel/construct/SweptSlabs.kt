package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asCubic
import dittocad.kernel.geometry.flatCrossings
import dittocad.kernel.geometry.sweepWay
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.abs

/**
 * A wall swept straight between two flat ends square to its sweep, as a raised mark's or a slot's walls a file writes
 * as B-splines, moved by the slab it sweeps, as [Slabs] moves a flat face: added to the body where it goes out, cut
 * from it where it goes in. The slab lies between the walls as they were and as the move leaves them, the walls it
 * carries with it among them ([moved]), and between the two ends; whatever else of the body it meets is met as it
 * stands. So a mark's wall pushed out across the gap to the mark's own wall beyond joins the two (RC buggy bearing,
 * KB-29), where the walls moved alone would run through each other.
 */
internal object SweptSlabs {
    /**
     * [body] with [face] moved by the slab between it and [passing], the body with the face moved alone, its
     * walls let run through what they meet; null where the face is no such wall, the move changes more of the body than
     * a run of walls along its ends, or no whole solid is left.
     */
    fun moved(body: Body, face: FaceName, asked: Tolerance, passing: () -> Body?): Body? {
        val tolerance = asked.over(body)
        val lobes = body.faceCalled(face)?.let { endsOf(body, it, tolerance) }
            ?.let { ends -> passing()?.let { Slab(body, it, face, ends, tolerance).made() } }
            ?.takeIf { all -> all.none { BodyCheck.findings(it.body, tolerance).isNotEmpty() } }
        // Added first, then cut: a lobe cut lies inside the body as it was, and stays so with the others added.
        val made = lobes?.sortedBy { !it.adds }?.fold<Lobe, Body?>(body) { so, lobe ->
            so?.let { (if (lobe.adds) Booleans.union(it, lobe.body, tolerance) else Booleans.subtract(it, lobe.body, tolerance)).orNull() }
        }
        return made?.takeIf { it.faces.isNotEmpty() && BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    /** The two flat ends of [wall], square to the way it is swept; null where it is not so swept or has no two such ends. */
    private fun endsOf(body: Body, wall: Face, tolerance: Tolerance): Pair<Face, Face>? {
        val along = (wall.surface as? BSplineSurface)?.sweepWay(tolerance) ?: return null
        val users = body.facesOf
        val ends = wall.edges.flatMap {
            users.getValue(it)
        }.filter { it !== wall && squareTo(it, along, wall.bounds.size.length, tolerance) }.distinct()
        return if (ends.size == 2) ends.first() to ends.last() else null
    }

    /** Whether [face] is flat and square to [along], leaning off it by less than the resolution across [extent]. */
    private fun squareTo(face: Face, along: Vec3, extent: Double, tolerance: Tolerance): Boolean =
        (face.surface as? Plane)?.let { (it.frame.z cross along).length * extent <= tolerance.linear } == true

    /** A stretch of [curve] from parameter [from] to [to], run that way. */
    private class Run(val curve: Curve, val from: Double, val to: Double) {
        fun reversed() = Run(curve, to, from)

        /** This run up to [at], and on from it. */
        fun split(at: Double) = Run(curve, from, at) to Run(curve, at, to)

        /** An edge along the run from [a] to [b], its parameters run upward. */
        fun edge(a: Vertex, b: Vertex): Edge = if (from <= to) Edge(curve, from, to, a, b) else Edge(curve, to, from, b, a)

        val middle get() = (from + to) / 2.0
    }

    /**
     * One piece of the slab's side: from corner [start] to [end] along the top on [top], below along the bottom on
     * [bottom], on [surface] of the wall [name]; [sense] how the body's own wall faces, where it is the body's.
     */
    private class Piece(
        val start: Vec3,
        val end: Vec3,
        val top: Run,
        val bottom: Run,
        val surface: Surface,
        val name: FaceName,
        val sense: Double? = null,
    ) {
        val middle: Vec3 get() = top.curve.point(top.middle)

        /** The way the piece runs at its middle. */
        val heading: Vec3 get() = top.curve.derivative(top.middle).normalized() * (if (top.to >= top.from) 1.0 else -1.0)

        /** The piece run the other way. */
        fun reversed() = Piece(end, start, top.reversed(), bottom.reversed(), surface, name, sense)

        /** The piece up to [at] on the top, [under] below it, and on from it. */
        fun split(at: Vec3, under: Vec3): Pair<Piece, Piece> {
            val (topA, topB) = top.split(top.curve.parameter(at))
            val (bottomA, bottomB) = bottom.split(bottom.curve.parameter(under))
            return Piece(start, at, topA, bottomA, surface, name, sense) to Piece(at, end, topB, bottomB, surface, name, sense)
        }
    }

    /** A piece of the slab: its side, and whether it is added to the body, where it lies outside it, or cut from it. */
    private class Lobe(val body: Body, val adds: Boolean)

    /**
     * The slab between [body]'s walls along [ends] that [moved] changes and those walls in [moved], the run of them
     * that holds [face], closed at either side along the wall beside the run where the corner there moved along it.
     * Where the walls as moved cross the walls as they were, as a wall carried along with the one moved, short of the
     * gap, crosses where it was near its far end, the slab is in lobes between the crossings, each added or cut.
     */
    private class Slab(
        private val body: Body,
        private val moved: Body,
        private val face: FaceName,
        private val caps: Pair<Face, Face>,
        private val tolerance: Tolerance,
    ) {
        /** Whether [name] lies on another surface in [moved] than on any face of [body] with that name. */
        private fun isChanged(name: FaceName): Boolean {
            val surface = moved.faceCalled(name)?.surface ?: return false
            return body.facesCalled(name).any { it.surface !== surface }
        }

        /** The run along [end] of [of] (body or moved): each coedge of the end's loop with the wall beside it, from the run's start. */
        private fun run(of: Body, end: Face): List<Pair<Coedge, Face>>? {
            val users = of.facesOf
            val endHere = of.faceCalled(end.name)
            val loop = endHere?.loops?.firstOrNull { loop -> loop.coedges.any { c -> users.getValue(c.edge).any { it.name == face } } }
            val walls = loop?.coedges?.mapNotNull { c -> users.getValue(c.edge).firstOrNull { it !== endHere }?.let { c to it } }
                ?.takeIf { it.size == loop.coedges.size }
            return walls?.let(::stretchOf)
        }

        /** The stretch of [walls], round a loop, whose walls changed, from its start; null where they are not one stretch. */
        private fun stretchOf(walls: List<Pair<Coedge, Face>>): List<Pair<Coedge, Face>>? {
            val inRun = walls.map { isChanged(it.second.name) }
            val start = inRun.indices.firstOrNull { inRun[it] && !inRun[(it - 1 + inRun.size) % inRun.size] } ?: return null
            val run = (walls.indices).map { walls[(start + it) % walls.size] }.takeWhile { isChanged(it.second.name) }
            // The run is one stretch of the loop: no changed wall is left beyond it.
            return run.takeIf { it.size == inRun.count { c -> c } }
        }

        fun made(): List<Lobe>? {
            val (top, bottom) = caps
            val wasTop = run(body, top)
            // The same walls along the top before and after the move.
            val nowTop = run(moved, top)?.takeIf { now -> now.map { it.second.name } == wasTop?.map { it.second.name } }
            val underneath = run(body, bottom)?.let { run ->
                upOf(top.surface as Plane, bottom.surface as Plane)?.takeIf { isChanged(face) }?.let { run to it }
            }
            if (wasTop == null || nowTop == null || underneath == null) return null
            val (wasBottom, up) = underneath
            val bottomByName = LinkedHashMap<FaceName, Edge>(wasBottom.size)
            wasBottom.forEach { (coedge, wall) -> if (wall.name !in bottomByName) bottomByName[wall.name] = coedge.edge }
            val now = nowChain(wasTop, nowTop, up)
            val was = wasTop.mapNotNull { (coedge, wall) -> bottomByName[wall.name]?.let { piece(coedge, it, wall, up) } }
                .takeIf { it.size == wasTop.size }
            val (nowShort, wasShort) = now?.let { n -> was?.let { w -> shorn(n, w, up) } }
                ?.let { (n, w) -> shorn(reversedChain(n), reversedChain(w), up) } ?: return null
            return lobes(reversedChain(nowShort), reversedChain(wasShort), up)?.map { lobe ->
                Lobe(built(lobe, up, top, bottom), adds(lobe, up))
            }
        }

        /** The way from the bottom end's plane to the top's, as far as the two lie apart. */
        private fun upOf(top: Plane, bottom: Plane): Vec3? {
            val z = top.frame.z
            val apart = (top.frame.origin - bottom.frame.origin) dot z
            return (z * apart).takeIf { abs(apart) > tolerance.linear }
        }

        /** Where [p] on the top lies on the bottom. */
        private fun below(p: Vec3, up: Vec3): Vec3 = (p - up).let { under ->
            bottomCorners.minByOrNull { it.distanceTo(under) }?.takeIf { it.distanceTo(under) <= tolerance.linear } ?: under
        }

        /**
         * The corners along the bottom end as the body has them: a corner of a file's loose edges lies off where its top
         * corner's line down meets the bottom, and the slab's corner is the one there.
         */
        private val bottomCorners: List<Vec3> by lazy {
            body.faceCalled(caps.second.name)?.edges.orEmpty().flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        }

        /** The corners of [coedge] as the loop runs it. */
        private fun ends(coedge: Coedge): Pair<Vec3, Vec3> = coedge.edge.let { e ->
            if (coedge.forward) e.startVertex.position to e.endVertex.position else e.endVertex.position to e.startVertex.position
        }

        private fun line(from: Vertex, to: Vertex): Edge =
            Edge(Line(from.position, (to.position - from.position).normalized()), 0.0, from.position.distanceTo(to.position), from, to)

        /**
         * The walls as moved, from the corner the run began at before the move, along the wall beside to where it begins
         * now, along the run as moved, and along the wall beside to where it ended before.
         */
        private fun nowChain(wasTop: List<Pair<Coedge, Face>>, nowTop: List<Pair<Coedge, Face>>, up: Vec3): List<Piece>? {
            val wasStart = ends(wasTop.first().first).first
            val wasEnd = ends(wasTop.last().first).second
            val nowStart = ends(nowTop.first().first).first
            val nowEnd = ends(nowTop.last().first).second
            val pieces = ArrayList<Piece>()
            fun aside(from: Vec3, to: Vec3, first: Boolean): Boolean {
                if (from.distanceTo(to) <= tolerance.linear) return true
                val wall = besideOf(wasTop, first) ?: return false
                val top = stretch(wall.name, caps.first, from, to) ?: return false
                val bottom = stretch(wall.name, caps.second, below(from, up), below(to, up)) ?: return false
                pieces += Piece(from, to, top, bottom, wall.surface, wall.name)
                return true
            }
            if (!aside(wasStart, nowStart, true)) return null
            nowTop.forEach { (coedge, wall) -> pieces += sweptPiece(coedge, wall, up) }
            if (!aside(nowEnd, wasEnd, false)) return null
            return pieces
        }

        /**
         * The stretch of [wall]'s edge along [end] between [from] and [to], on the edge as the body had it or as the move
         * left it, whichever runs from one to the other: the wall beside a run the move lengthens or shortens there.
         */
        private fun stretch(wall: FaceName, end: Face, from: Vec3, to: Vec3): Run? {
            val edges = listOf(body, moved).flatMap { of ->
                val users = of.facesOf
                of.faceCalled(end.name)?.edges.orEmpty().filter { e -> users.getValue(e).any { it.name == wall } }
            }
            // Where [p] lies along [e], within its span, and how far off it.
            val on = { e: Edge, p: Vec3 ->
                e.curve.parameter(p).coerceIn(minOf(e.start, e.end), maxOf(e.start, e.end)).let { t -> t to e.curve.point(t).distanceTo(p) }
            }
            val edge = edges.firstOrNull { e -> listOf(from, to).all { p -> on(e, p).second <= tolerance.linear } } ?: return null
            return Run(edge.curve, on(edge, from).first, on(edge, to).first)
        }

        /**
         * The wall of the body beside the run [run] along the top at its [first] corner, or at its last: the face of the
         * top's loop next to the run there.
         */
        private fun besideOf(run: List<Pair<Coedge, Face>>, first: Boolean): Face? {
            val corner = if (first) ends(run.first().first).first else ends(run.last().first).second
            val top = body.faceCalled(caps.first.name) ?: return null
            val users = body.facesOf
            val names = run.mapTo(LinkedHashSet()) { it.second.name }
            val next = top.loops.flatMap { it.coedges }.firstOrNull { c ->
                users.getValue(c.edge).none { it.name in names } &&
                    (if (first) ends(c).second else ends(c).first).distanceTo(corner) <= tolerance.linear
            } ?: return null
            return users.getValue(next.edge).firstOrNull { it !== top }
        }

        /** The piece along [coedge] of the body's [wall], the way the loop runs it, [bottom] its edge along the bottom. */
        private fun piece(coedge: Coedge, bottom: Edge, wall: Face, up: Vec3): Piece {
            val (from, to) = ends(coedge)
            val edge = coedge.edge
            val top = if (coedge.forward) Run(edge.curve, edge.start, edge.end) else Run(edge.curve, edge.end, edge.start)
            val under = below(from, up)
            val startFirst = bottom.startVertex.position.distanceTo(under) <= bottom.endVertex.position.distanceTo(under)
            val low = if (startFirst) Run(bottom.curve, bottom.start, bottom.end) else Run(bottom.curve, bottom.end, bottom.start)
            return Piece(from, to, top, low, wall.surface, wall.name, if (wall.forward) 1.0 else -1.0)
        }

        /**
         * The piece along [coedge] of [wall] as the move left it, its side swept straight down [up] from the curve along
         * the top: the wall as the move leaves it, written as the sweep it is, so that where it meets the walls it runs
         * into, themselves swept so, it meets them along lines ([sweepsMeeting]), not along curves traced.
         */
        private fun sweptPiece(coedge: Coedge, wall: Face, up: Vec3): Piece {
            val (from, to) = ends(coedge)
            val curve = spline(coedge.edge.curve, coedge.edge.start, coedge.edge.end)
            val swept = BSplineSurface(
                curve.degree,
                1,
                curve.knots,
                listOf(0.0, 0.0, 1.0, 1.0),
                curve.points.map { listOf(it - up, it) },
                curve.weights?.map { listOf(it, it) },
            )
            val down = curve.copy(points = curve.points.map { it - up })
            val (a, b) = if (coedge.forward) curve.from to curve.to else curve.to to curve.from
            return Piece(from, to, Run(curve, a, b), Run(down, a, b), swept, wall.name)
        }

        /** [curve] from [start] to [end] as a spline running just that stretch. */
        private fun spline(curve: Curve, start: Double, end: Double): BSplineCurve =
            (curve as? BSplineCurve)?.takeIf { it.from == start && it.to == end } ?: curve.asCubic(start, end, tolerance.linear)

        /** [piece]'s top as a spline running just its stretch. */
        private fun spline(piece: Piece): BSplineCurve = piece.top.let { spline(it.curve, minOf(it.from, it.to), maxOf(it.from, it.to)) }

        /**
         * The slab's side in lobes: each runs along [now] from one place it crosses [was] to the next, or from where both
         * begin or to where both end, and back along [was]. Null where the two cross in other orders along each.
         */
        private fun lobes(now: List<Piece>, was: List<Piece>, up: Vec3): List<List<Piece>>? {
            val dir = up.normalized()
            val (first, last) = was.first().start to was.last().end
            val near = { p: Vec3, q: Vec3 -> p.distanceTo(q) <= tolerance.linear }
            val wasSplines = was.map(::spline)
            // Each crossing: the place along each, as the piece and how far along it, and the point.
            val crossings = now.flatMapIndexed { i, piece ->
                val curve = spline(piece)
                wasSplines.flatMapIndexed { j, other ->
                    flatCrossings(curve, other, dir, tolerance).map { it.second }.filter { p -> !near(p, first) && !near(p, last) }
                        .map { p -> Triple(i to along(piece, p), j to along(was[j], p), p) }
                }
            }.fold(emptyList<Triple<Pair<Int, Double>, Pair<Int, Double>, Vec3>>()) { kept, c ->
                if (kept.any { near(it.third, c.third) }) kept else kept + c
            }
            val order = compareBy<Pair<Int, Double>>({ it.first }, { it.second })
            val byNow = crossings.sortedWith { x, y -> order.compare(x.first, y.first) }
            if (byNow.map { it.second } != byNow.map { it.second }.sortedWith(order)) return null
            val points = byNow.map { it.third }
            val nows = cut(now, points, up)
            val wases = cut(was, points, up)
            return nows.indices.map { k -> nows[k] + wases[k].asReversed().map { it.reversed() } }
        }

        /** [chain] run the other way. */
        private fun reversedChain(chain: List<Piece>): List<Piece> = chain.asReversed().map { it.reversed() }

        /** How far [p] lies from [piece]'s top. */
        private fun gap(p: Vec3, piece: Piece): Double = piece.top.let { run ->
            run.curve.point(run.curve.parameter(p).coerceIn(minOf(run.from, run.to), maxOf(run.from, run.to))).distanceTo(p)
        }

        /**
         * [now] and [was], which end at one corner, shorn of the stretch they share up to it: a wall carried along with
         * the one moved fades back into itself at its far end, and the slab ends where the two part. Null where they
         * share all of it.
         */
        private fun shorn(now: List<Piece>, was: List<Piece>, up: Vec3): Pair<List<Piece>, List<Piece>>? {
            val (n, w) = now.toMutableList() to was.toMutableList()
            val near = { p: Vec3, q: Vec3 -> p.distanceTo(q) <= tolerance.linear }
            while (n.isNotEmpty() && w.isNotEmpty()) {
                val (a, b) = n.last() to w.last()
                val at = parting(a, b)
                when {
                    near(at, a.end) -> break
                    // The whole of the moved piece lies on the piece as it was: on along the rest of the latter.
                    near(at, a.start) -> {
                        n.removeLast()
                        if (near(b.start, a.start)) w.removeLast() else w[w.lastIndex] = b.split(a.start, below(a.start, up)).first
                    }
                    // The whole of the piece as it was lies on the moved piece: on along the rest of the latter.
                    near(at, b.start) -> {
                        w.removeLast()
                        n[n.lastIndex] = a.split(b.start, below(b.start, up)).first
                    }
                    else -> {
                        n[n.lastIndex] = a.split(at, below(at, up)).first
                        w[w.lastIndex] = b.split(at, below(at, up)).first
                        break
                    }
                }
            }
            return (n to w).takeIf { n.isNotEmpty() && w.isNotEmpty() }
        }

        /**
         * Where [now], ending where [was] ends, parts from it running back from there: the last place back along it still
         * on [was], within the resolution, narrowed until the places either side lie within the resolution of each other,
         * and put on [was], so the slab's edge there lies on both. Its end where they part at once; its start where the
         * whole of it lies on [was].
         */
        private fun parting(now: Piece, was: Piece): Vec3 {
            val back = { k: Double -> now.top.let { it.curve.point(it.to + (it.from - it.to) * k) } }
            val on = { k: Double -> gap(back(k), was) <= tolerance.linear }
            var (shared, parted) = if (on(1.0)) 1.0 to 1.0 else 0.0 to 1.0
            while (back(shared).distanceTo(back(parted)) > tolerance.linear && shared < (shared + parted) / 2 &&
                (shared + parted) / 2 < parted
            ) {
                val k = (shared + parted) / 2.0
                if (on(k)) shared = k else parted = k
            }
            return back(shared).let { p -> was.top.curve.point(was.top.curve.parameter(p)) }
        }

        /** How far along [piece] its top runs to [p], from 0 at its start to 1 at its end. */
        private fun along(piece: Piece, p: Vec3): Double = piece.top.let { (it.curve.parameter(p) - it.from) / (it.to - it.from) }

        /** [chain] cut at [points] in turn along it, into the stretches between. */
        private fun cut(chain: List<Piece>, points: List<Vec3>, up: Vec3): List<List<Piece>> {
            val stretches = ArrayList<List<Piece>>()
            var current = ArrayList<Piece>()
            var rest = chain.toMutableList()
            points.forEach { p ->
                while (rest.isNotEmpty()) {
                    val piece = rest.removeAt(0)
                    val t = along(piece, p)
                    if (piece.start.distanceTo(p) > tolerance.linear && piece.end.distanceTo(p) > tolerance.linear && t in 0.0..1.0) {
                        val (a, b) = piece.split(p, below(p, up))
                        current += a
                        rest.add(0, b)
                        break
                    }
                    current += piece
                    if (piece.end.distanceTo(p) <= tolerance.linear) break
                }
                stretches += current
                current = ArrayList()
            }
            current += rest
            stretches += current
            return stretches
        }

        /** Signed twice the area round [pieces] seen from above [dir]: its corners and the middles of the pieces between. */
        private fun area(pieces: List<Piece>, dir: Vec3): Double {
            // Round the corners and the middles of the pieces between: the curves bulge, a straight run between corners would not tell.
            val round = pieces.flatMap { listOf(it.start, it.middle) }
            return round.indices.sumOf { (round[it] cross round[(it + 1) % round.size]) dot dir }
        }

        /**
         * Whether [lobe] lies outside the body, to be added: the side of the body's walls it lies on, which the body's
         * wall faces away from it where it is cut.
         */
        private fun adds(lobe: List<Piece>, up: Vec3): Boolean {
            val dir = up.normalized()
            val wall = lobe.first { it.sense != null }
            val into = if (area(lobe, dir) > 0.0) dir cross wall.heading else wall.heading cross dir
            val outward = wall.surface.normal(wall.surface.parameters(wall.middle)) * wall.sense!!
            return (into dot outward) > 0.0
        }

        /** The slab of [given] between [top] and [bottom], its loop round the top run anticlockwise seen from above. */
        private fun built(given: List<Piece>, up: Vec3, top: Face, bottom: Face): Body {
            val dir = up.normalized()
            val pieces = if (area(given, dir) > 0.0) given else given.asReversed().map { it.reversed() }
            val tops = pieces.map { Vertex(it.start) }
            val bottoms = tops.map { Vertex(below(it.position, up)) }
            val n = pieces.size
            val topEdges = pieces.indices.map { i -> pieces[i].top.edge(tops[i], tops[(i + 1) % n]) }
            val bottomEdges = pieces.indices.map { i -> pieces[i].bottom.edge(bottoms[i], bottoms[(i + 1) % n]) }
            val uprights = pieces.indices.map { i -> line(bottoms[i], tops[i]) }
            val use = { e: Edge, from: Vertex -> Coedge(e, e.startVertex === from) }
            val sides = pieces.indices.map { i ->
                val j = (i + 1) % n
                val loop = Loop(
                    listOf(
                        use(topEdges[i], tops[j]),
                        use(uprights[i], tops[i]),
                        use(bottomEdges[i], bottoms[i]),
                        use(uprights[j], bottoms[j]),
                    ),
                )
                val outward = pieces[i].heading cross dir
                Face(pieces[i].surface, facing(pieces[i].surface, pieces[i].middle, outward), listOf(loop), pieces[i].name)
            }
            val topLoop = Loop(pieces.indices.map { i -> use(topEdges[i], tops[i]) })
            val bottomLoop = Loop(pieces.indices.reversed().map { i -> use(bottomEdges[i], bottoms[(i + 1) % n]) })
            val topFace = Face(top.surface, facing(top.surface, tops.first().position, dir), listOf(topLoop), top.name)
            val bottomFace =
                Face(bottom.surface, facing(bottom.surface, bottoms.first().position, dir * -1.0), listOf(bottomLoop), bottom.name)
            return Body(listOf(topFace, bottomFace) + sides)
        }

        /** Whether [surface]'s normal at [at] points [outward]. */
        private fun facing(surface: Surface, at: Vec3, outward: Vec3): Boolean = (surface.normal(surface.parameters(at)) dot outward) > 0.0
    }
}
