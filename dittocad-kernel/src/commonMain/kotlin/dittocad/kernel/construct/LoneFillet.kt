package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

/**
 * Takes one fillet off a chain that stays. Its two sides run on until they meet, and the edge they meet in runs on
 * until it reaches the fillet beside it, which is cut back, or runs on, to end there: no wall is left where the chain
 * was cut. A fillet beside it that the edge never reaches the end of goes too, and the next is asked.
 */
internal class LoneFillet(private val body: Body, private val rounds: Map<FaceName, Round>, asked: Tolerance) {
    private val tolerance = asked.over(body)
    private val borders = RoundBorders(tolerance)
    private val edgeRuns = EdgeRuns(body, tolerance)
    private val meeting: Map<Vertex, List<Edge>> by lazy {
        val at = LinkedHashMap<Vertex, MutableList<Edge>>()
        body.faces.flatMap { it.edges }.distinct().forEach { edge ->
            setOf(edge.startVertex, edge.endVertex).forEach { at.getOrPut(it) { ArrayList() } += edge }
        }
        at
    }

    fun removed(face: Face): Body? {
        val closing = linkedMapOf(face to (rounds[face.name]?.rails ?: return null))
        while (true) {
            val hole = holeOf(closing) ?: return null
            val passed = hole.ends.filter { it.way == null }
            if (passed.isEmpty()) return hole.closed()
            passed.forEach { end ->
                if (end.face in closing) return null
                closing[end.face] = railsOf(end.face, end.over.edge) ?: return null
            }
        }
    }

    /** The edges [face] runs along its sides in, entered over [entry]. */
    private fun railsOf(face: Face, entry: Edge): Set<Edge>? {
        rounds[face.name]?.rails?.takeIf { entry !in it }?.let { return it }
        val around = face.loops.singleOrNull()?.coedges?.map { it.edge }?.takeIf { it.size == 2 * 2 } ?: return null
        val at = around.indexOf(entry)
        return setOf(around[(at + 1) % around.size], around[(at + around.lastIndex) % around.size])
    }

    private fun holeOf(closing: Map<Face, Set<Edge>>): Hole? {
        val inner = closing.keys.flatMap { it.edges }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        val uses = closing.keys.flatMap { it.loops }.flatMap { it.coedges }.filter { it.edge !in inner }
        val rim = chainedLoops(uses, emptyList())?.singleOrNull()?.coedges ?: unmet()
        val rails = closing.values.flatten().toSet()
        val first = rim.indices.firstOrNull { rim[it].edge in rails && rim[(it + rim.lastIndex) % rim.size].edge !in rails } ?: unmet()
        val runs = ArrayList<MutableList<Coedge>>()
        (rim.drop(first) + rim.take(first)).forEach { use ->
            val last = runs.lastOrNull()?.takeIf { (it.first().edge in rails) == (use.edge in rails) }
            if (last != null) last += use else runs += arrayListOf(use)
        }
        if (runs.size != 2 * 2 || runs[1].size != 1 || runs.last().size != 1) return null
        val outside = rim.associateWith { use -> body.facesOn(use.edge).singleOrNull { it !in closing } ?: unmet() }
        val constant = listOf(0, 2).firstOrNull { side -> runs[side].map(outside::getValue).distinct().size == 1 } ?: 0
        return Hole(runs.drop(constant) + runs.take(constant), outside, inner, closing.keys).takeIf { it.found() }
    }

    /**
     * The rim of the faces taken off: along the one side, over an end, along the other side's faces, and back over an
     * end. The one side is one face, or changes where the other does, as round a bend between two straights.
     */
    private inner class Hole(
        private val runs: List<List<Coedge>>,
        private val outside: Map<Coedge, Face>,
        private val inner: Set<Edge>,
        private val closing: Set<Face>,
    ) {
        private val beside = runs[2].map(outside::getValue).distinct()

        /** The face of the one side across from each of [beside]. */
        private val across = runs[0].map(outside::getValue).distinct().reversed().let { one ->
            if (one.size == 1) beside.map { one.single() } else one.takeIf { it.size == beside.size } ?: unmet()
        }
        private val rim = runs.flatten().mapTo(LinkedHashSet()) { it.edge }
        private val joints = ArrayList<Ran>()
        private val turns = ArrayList<Vertex>()
        val ends = listOf(1 to 0, runs.lastIndex to beside.lastIndex).map { (run, piece) ->
            val (a, side) = across[piece] to beside[piece]
            val over = runs[run].single()
            val (atA, atB) = if (run == 1) over.startVertex to over.endVertex else over.endVertex to over.startVertex
            End(over, outside.getValue(over), Corner(a, atA, spoke(atA, a)), Corner(side, atB, spoke(atB, side)), rim + inner)
        }

        /** The one edge that leaves the rim at [at], where one alone does and [side] lies along it. */
        private fun spoke(at: Vertex, side: Face): Edge? =
            meeting.getValue(at).filter { it !in rim && it !in inner }.singleOrNull()?.takeIf { side in body.facesOn(it) }

        fun found(): Boolean {
            val changes = changesOf(runs[2]).map { (one, next) -> one.endVertex to outside.getValue(next) }
            val opposite = changesOf(runs[0]).map { (one, next) -> one.endVertex to outside.getValue(next) }.reversed()
            return changes.withIndex().all { (i, change) -> turned(change, opposite.getOrNull(i), i) }
        }

        private fun changesOf(run: List<Coedge>) = run.zipWithNext().filter { (one, next) -> outside[one] !== outside[next] }

        /** Takes the edge between two faces of the other side on to the one side, and, where that [opposite] changes too, its own to the same point. */
        private fun turned(change: Pair<Vertex, Face>, opposite: Pair<Vertex, Face>?, piece: Int): Boolean {
            val edge = spoke(change.first, change.second)
            val at = edge?.let { edgeRuns.nearest(it.curve, across[piece].surface, change.first.position) }
            if (edge == null || at == null) return false
            val to = Vertex(at)
            turns += to
            joints += Ran(edge, change.first, to)
            if (opposite == null) return true
            val facing = spoke(opposite.first, opposite.second)
            val met = facing?.let { edgeRuns.nearest(it.curve, beside[piece].surface, opposite.first.position) }
            facing?.let { joints += Ran(it, opposite.first, to) }
            return met != null && met.distanceTo(to.position) <= tolerance.linear
        }

        fun closed(): Body {
            val ways = ends.map { it.way ?: unmet() }
            val stops = listOf(ways[0].tip) + turns + ways[1].tip
            val added = LinkedHashMap<Face, MutableList<Edge>>()
            beside.forEachIndexed { i, side ->
                val a = across[i]
                val edge = seam(a, side, stops[i], stops[i + 1]) ?: unmet()
                listOf(a, side).forEach { added.getOrPut(it) { ArrayList() } += edge }
            }
            ways.flatMap { it.cuts }.forEach { cut ->
                val curve = cut.along ?: borders.crossing(cut.face.surface, cut.side.surface, cut.from, cut.to) ?: unmet()
                val edge = borders.between(curve, cut.from, cut.to)?.edge ?: unmet()
                listOf(cut.face, cut.side).forEach { added.getOrPut(it) { ArrayList() } += edge }
            }
            return rebuilt(
                added,
                ways.flatMap {
                    it.ran
                } + joints,
                rim + ways.flatMap { it.dropped },
                closing + ways.mapNotNull { it.ball },
            )
        }

        /** The edge [a] and [side] meet in from [from] to [to], the way round that runs along the rim it stands in for. */
        private fun seam(a: Face, side: Face, from: Vertex, to: Vertex): Edge? {
            val curve = borders.crossing(a.surface, side.surface, from, to) ?: return null
            val near = borders.between(curve, from, to)?.edge ?: return null
            val period = curve.period ?: return near
            val far = if (near.startVertex === from) {
                Edge(curve, near.end, near.start + period, to, from)
            } else {
                Edge(curve, near.end, near.start + period, from, to)
            }
            val along = runs[2].filter { outside[it] === side }.map { it.edge.midpoint }
            return listOf(near, far).minBy { edge -> along.minOf { it.distanceTo(edge.midpoint) } }
        }

        private fun rebuilt(added: Map<Face, List<Edge>>, moves: List<Ran>, dropped: Set<Edge>, gone: Set<Face>): Body {
            val ran = LinkedHashMap<Edge, Edge>()
            moves.forEach { move -> ran[move.edge] = edgeRuns.ended(ran[move.edge] ?: move.edge, move.from, move.to) ?: unmet() }
            val faces = body.faces.filter { it !in gone }.map { face ->
                val (kept, changed) = face.loops.partition { loop -> loop.coedges.none { it.edge in dropped || it.edge in ran } }
                if (changed.isEmpty()) return@map face
                val spare = added[face].orEmpty().toMutableList()
                val loops = changed.map { loop ->
                    val uses = loop.coedges.filter { it.edge !in dropped }.map { Coedge(ran[it.edge] ?: it.edge, it.forward) }
                    edgeRuns.joined(uses, spare) ?: unmet()
                }
                face.withLoops(if (face.loops.first() in changed) loops + kept else kept + loops)
            }
            return Body(faces, null)
        }
    }

    private class Corner(val side: Face, val at: Vertex, val spoke: Edge?)

    /** [edge], its end [from] taken to [to] along its curve. */
    private class Ran(val edge: Edge, val from: Vertex, val to: Vertex)

    /** The edge [face], beside the faces taken off, and [side] meet in from [from] to [to], [along] the curve known for it. */
    private class Cut(val face: Face, val side: Face, val from: Vertex, val to: Vertex, val along: Curve? = null)

    /** One way the edge the sides meet in can end: at [tip], the faces round it cut or run on to close there. */
    private class Ending(val tip: Vertex) {
        val ran = ArrayList<Ran>()
        val cuts = ArrayList<Cut>()
        val dropped = LinkedHashSet<Edge>()

        /** The ball where the fillet met two others, gone with it. */
        var ball: Face? = null
    }

    /** The end on [face], entered over the edge [over] from the corner at [a] to the one at [b]. */
    private inner class End(val over: Coedge, val face: Face, private val a: Corner, private val b: Corner, private val rails: Set<Edge>) {
        /** How the edge the sides meet in ends here; null where it passes the whole of [face]. */
        val way: Ending? by lazy { grazed() ?: stopped() ?: ballOff() }

        /**
         * A fillet so shallow that the edge its sides meet in passes its own end edge no further off than the faces fit:
         * that end edge parts there, a piece of it to each side, and [face] stays as it is.
         */
        private fun grazed(): Ending? {
            val arc = over.edge
            val passing = seams().firstOrNull { seam ->
                seam.point(seam.parameter(arc.midpoint)).distanceTo(arc.midpoint) <= tolerance.linear
            } ?: return null
            val near = passing.point(passing.parameter(arc.midpoint))
            return Ending(Vertex(arc.curve.point(arc.curve.parameter(near)))).apply {
                cuts += Cut(face, a.side, a.at, tip, arc.curve)
                cuts += Cut(face, b.side, tip, b.at, arc.curve)
            }
        }

        /** The curves the two sides meet in near this end. */
        private fun seams(): List<Curve> {
            val box = Aabb.of(listOf(a.at.position, b.at.position)).grown(body.bounds.size.length)
            return (intersect(a.side.surface, b.side.surface, tolerance, box) as? SurfaceIntersection.Curves)?.curves.orEmpty()
        }

        private fun stopped(): Ending? {
            val stops = listOfNotNull(stop(a, b.side), stop(b, a.side))
            val best = stops.minByOrNull { it.point.distanceTo(it.corner.at.position) }
                ?: return if (a.spoke == null && b.spoke == null) crossed() else missed()
            val other = if (best.corner === a) b else a
            val met = stops.singleOrNull { it !== best && it.point.distanceTo(best.point) <= tolerance.linear }
            if (met == null && best.past) return walked(best.edge, best.corner, other)
            return Ending(Vertex(best.point)).apply {
                ran += Ran(best.edge, best.corner.at, tip)
                if (met != null) ran += Ran(met.edge, other.at, tip) else cuts += Cut(face, other.side, tip, other.at)
            }
        }

        /** Where the rail of [face] never comes to the other side, that side may still cut off the whole of it. */
        private fun missed(): Ending? {
            val from = listOf(a, b).singleOrNull { it.spoke != null } ?: return null
            return walked(from.spoke ?: return null, from, if (from === a) b else a)
        }

        /** The sides leave the rails of [face] at both corners: the edge they meet in ends where it crosses the face itself. */
        private fun crossed(): Ending? {
            val found = seams().flatMap { edgeRuns.contacts(it, face.surface, a.at.position) }
            val near = found.minOfOrNull { it.distanceTo(a.at.position) } ?: return null
            // Of two as near, the one along the face's own side: the face is cut back.
            val rail = face.edges.firstOrNull { it !== over.edge && (it.startVertex === a.at || it.endVertex === a.at) } ?: over.edge
            val point = found.filter { it.distanceTo(a.at.position) <= near + tolerance.linear }.minBy { it.distanceTo(rail.midpoint) }
            return Ending(Vertex(point)).apply {
                cuts += Cut(face, a.side, a.at, tip)
                cuts += Cut(face, b.side, tip, b.at)
            }
        }

        /** Past the whole [rail] of [face], the side at [other] cuts it off that rail and goes on across the faces after it. */
        private fun walked(rail: Edge, from: Corner, other: Corner): Ending? {
            val steps = ArrayList<Passed>()
            var walk = Walk(face, rail, from.at, other.at)
            var end: Reach?
            do {
                steps += passed(walk, from.side, other.side) ?: return null
                walk = steps.last().next
                end = stopOn(walk.rail, walk.at, walk.on, other.side)?.takeIf { it.ahead }
            } while (end != null && end.past && steps.size < body.faces.size)
            val last = end?.takeIf { !it.past } ?: return null
            return Ending(Vertex(last.point)).apply {
                steps.forEach {
                    cuts += it.cut
                    ran += it.ran
                    dropped += it.rail
                }
                ran += Ran(walk.rail, walk.at, tip)
                cuts += Cut(walk.on, other.side, walk.from, tip)
            }
        }

        /** [walk] taken over the edge at the far end of its rail, onto the next face along [beside]. */
        private fun passed(walk: Walk, beside: Face, onto: Face): Passed? {
            val far = if (walk.rail.startVertex === walk.at) walk.rail.endVertex else walk.rail.startVertex
            val (next, across) = meeting.getValue(far).filter { it !== walk.rail }.partition { beside in body.facesOn(it) }
            val seam = across.singleOrNull()?.takeIf { next.size == 1 } ?: return null
            val on = body.facesOn(seam).singleOrNull { it !== walk.on } ?: return null
            return stopOn(seam, far, walk.on, onto)?.takeIf { !it.past && it.ahead }?.let { through ->
                val turn = Vertex(through.point)
                Passed(Cut(walk.on, onto, walk.from, turn), Ran(seam, far, turn), walk.rail, Walk(on, next.single(), far, turn))
            }
        }

        /**
         * Where the fillet ends on the ball it met two others of its size in, the ball goes with it: the two run on to
         * the edge between them, from where the sides meet to where the edges they share with the face under both do.
         */
        private fun ballOff(): Ending? {
            val round = face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
            val foot = round.singleOrNull { it !== a.at && it !== b.at }?.takeIf { face.surface is Sphere } ?: return null
            return outcomeOf { fromBall(beside(a, b.side), beside(b, a.side), foot) }.orNull()
        }

        /** The fillet between the side at [corner] and the ball, the edge it shares with that side carried on to the side [onto]. */
        private fun beside(corner: Corner, onto: Face): Beside {
            val leaving = meeting.getValue(corner.at).filter { it !in face.edges && it !in rails }
            val rail = leaving.singleOrNull { corner.side in body.facesOn(it) } ?: unmet()
            val fillet = body.facesOn(rail).singleOrNull { it !== corner.side } ?: unmet()
            val stop = stopOn(rail, corner.at, fillet, onto) ?: unmet()
            return Beside(fillet, rail, corner, onto, stop.point)
        }

        private fun fromBall(one: Beside, two: Beside, foot: Vertex): Ending {
            val under = listOf(one, two).map { beside ->
                meeting.getValue(foot).singleOrNull { it !in face.edges && beside.fillet in body.facesOn(it) } ?: unmet()
            }
            val base = body.facesOn(under[0]).singleOrNull { it in body.facesOn(under[1]) } ?: unmet()
            val heel = Vertex(crossing(under[0].curve, under[1].curve) ?: unmet())
            // The edge the sides meet in comes down to the face under both, and ends on the fillet it comes to first.
            val (first, later) = listOf(one, two).sortedByDescending { abs(base.surface.signedDistance(it.point)) }
            return Ending(Vertex(first.point)).apply {
                // From there on to the edge between the two, on the stretch of the later one's rail towards the corner.
                val met = later.point.distanceTo(first.point) <= tolerance.linear
                val turn = if (met) tip else Vertex(edgeRuns.nearest(later.rail.curve, first.fillet.surface, later.point) ?: unmet())
                ran += Ran(first.rail, first.corner.at, tip)
                ran += Ran(later.rail, later.corner.at, turn)
                under.forEach { ran += Ran(it, foot, heel) }
                if (!met) cuts += Cut(first.fillet, first.onto, tip, turn)
                cuts += Cut(first.fillet, later.fillet, turn, heel)
                dropped += face.edges
                ball = face
            }
        }

        private fun stop(corner: Corner, onto: Face): Stop? = corner.spoke?.let { edge ->
            stopOn(edge, corner.at, face, onto)?.let { Stop(it.point, it.past, edge, corner) }
        }
    }

    /** Where the lines [one] and [two] of one plane cross; null where they run along each other or are no lines. */
    private fun crossing(one: Curve, two: Curve): Vec3? {
        val square = ((one as? Line)?.direction ?: Vec3.ZERO) cross ((two as? Line)?.direction ?: Vec3.ZERO)
        val sine = square dot square
        if (one !is Line || two !is Line || sine <= tolerance.angular) return null
        return one.origin + one.direction * ((((two.origin - one.origin) cross two.direction) dot square) / sine)
    }

    /** The [fillet] beside a ball, its [rail] on the side at [corner] carried on to [point] on the side [onto]. */
    private class Beside(val fillet: Face, val rail: Edge, val corner: Corner, val onto: Face, val point: Vec3)

    /** One face walked past: what cuts it, the edge beyond it taken back, the [rail] gone, and the walk after it. */
    private class Passed(val cut: Cut, val ran: Ran, val rail: Edge, val next: Walk)

    /** Along [rail] of [on] from its end [at], the edge cutting [on] off it begun at [from]. */
    private class Walk(val on: Face, val rail: Edge, val at: Vertex, val from: Vertex)

    private class Stop(val point: Vec3, val past: Boolean, val edge: Edge, val corner: Corner)

    private class Reach(val point: Vec3, val ahead: Boolean, val past: Boolean)

    /**
     * Where the curve of [edge], a rail of [face], comes to the surface of [onto] from its end [at]: on along the edge,
     * where [face] is cut back, or back past its end, where it runs on. The nearer is taken, and of two as near a turned
     * face runs on round its axis and any other is cut back. A B-spline has nothing past its border to run on.
     */
    private fun stopOn(edge: Edge, at: Vertex, face: Face, onto: Face): Reach? {
        val way = if (edge.startVertex === at) 1.0 else -1.0
        val start = if (edge.startVertex === at) edge.start else edge.end
        val length = edge.end - edge.start
        val found = edgeRuns.contacts(edge.curve, onto.surface, at.position).map { it to (edgeRuns.along(edge, at, it) - start) * way }
        val ahead = found.filter { it.second > 0.0 }.minByOrNull { it.second }
        val back = found.filter { it.second <= 0.0 }.maxByOrNull { it.second }
        val cut = when {
            ahead == null -> false
            back == null || face.surface is BSplineSurface -> true
            ahead.second >= length -> false
            else -> ahead.second + back.second <= if (edge.curve is Circle) -tolerance.linear else tolerance.linear
        }
        val reach = (if (cut) ahead else back) ?: return null
        return Reach(reach.first, cut, cut && reach.second >= length)
    }
}
