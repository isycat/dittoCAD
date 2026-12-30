package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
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
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.concurrent.Volatile
import kotlin.math.abs

internal object LoneFilletWork {
    @Volatile
    var facesRebuilt = 0L
        internal set
}

/**
 * Takes one fillet off a chain that stays. Its two sides run on until they meet, and the edge they meet in runs on
 * until it reaches the faces beside it, which are cut back, or run on, to end there: no wall is left where the chain
 * was cut. A fillet beside it that the edge never reaches the end of goes too, and the next is asked. Where [runsOver]
 * is asked, a side also runs on over the faces that stand at a corner between the fillet's end and the other side. At
 * the ends of [walled], by their number, the face beside stays as it is instead, and a flat wall stands across the chain.
 */
internal class LoneFillet(
    private val body: Body,
    private val rounds: Map<FaceName, Round>,
    asked: Tolerance,
    private val runsOver: Boolean = false,
    private val walled: Set<Int> = emptySet(),
) {
    private val tolerance = asked.over(body)
    private val borders = RoundBorders(tolerance)
    private val edgeRuns = EdgeRuns(body, tolerance)

    fun removed(face: Face): Body? {
        val closing = linkedMapOf(face to (rounds[face.name]?.rails ?: sidesOf(face) ?: return null))
        while (true) {
            val hole = holeOf(closing) ?: return null
            val passed = hole.passed()
            if (passed.isEmpty()) return hole.closed()
            passed.forEach { end ->
                val on = end.faces.singleOrNull() ?: return null
                if (on in closing) return offWhole(closing.keys)
                closing[on] = railsOf(on, end.over.edge) ?: return null
            }
        }
    }

    /** The two edges that run along the cylinder [face], where it has two and one across each of its ends; null for any other face. */
    private fun sidesOf(face: Face): Set<Edge>? {
        val axis = (face.surface as? Cylinder)?.frame?.z ?: return null
        val around = face.loops.singleOrNull()?.coedges?.map { it.edge }?.takeIf { it.size == 2 * 2 } ?: return null
        val along = { edge: Edge -> abs((edge.endVertex.position - edge.startVertex.position) dot axis) }
        return listOf(0, 1).map { setOf(around[it], around[it + 2]) }.maxBy { pair -> pair.minOf(along) }
    }

    /** The [rim] taken off whole, the edge its sides meet in having passed every fillet of it, both ways to the same last one. */
    private fun offWhole(rim: Set<Face>): Body? {
        val chain = rim.map { rounds[it.name] ?: return null }
        return Rounds.takenOffAlone(body, chain, rounds.values.toList(), tolerance)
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
        if (runs.size != 2 * 2) return null
        // A fillet beside goes too only where the edge then ends on one face.
        if (closing.size > 1 && (runs[1].size != 1 || runs.last().size != 1)) return null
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
        val ends = listOf(1 to 0, runs.lastIndex to beside.lastIndex).mapIndexed { number, (run, piece) ->
            val (a, side) = across[piece] to beside[piece]
            val (from, to) = runs[run].first().startVertex to runs[run].last().endVertex
            val (atA, atB) = if (run == 1) from to to else to to from
            val overs = if (run == 1) runs[run] else runs[run].asReversed()
            val corners = Corner(a, atA, spoke(atA, a)) to Corner(side, atB, spoke(atB, side))
            End(overs, overs.map(outside::getValue), corners.first, corners.second, rim + inner, number in walled)
        }

        /** The one edge that leaves the rim at [at], where one alone does and [side] lies along it. */
        private fun spoke(at: Vertex, side: Face): Edge? =
            body.edgesEnding(at).filter { it !in rim && it !in inner }.singleOrNull()?.takeIf { side in body.facesOn(it) }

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

        /** The edges the sides meet in from each stop to the next, null where none joins the two. */
        private val seams: List<Edge?> by lazy {
            val stops = listOf(ends[0].way?.tip) + turns + ends[1].way?.tip
            beside.mapIndexed { i, side -> stops[i]?.let { from -> stops[i + 1]?.let { to -> seam(across[i], side, from, to) } } }
        }

        /** The ends the edge the sides meet in goes past: those it never comes to, else those it does not join. */
        fun passed(): List<End> = ends.filter { it.way == null }.ifEmpty {
            ends.zip(listOf(seams.first(), seams.last())).filter { (_, seam) -> seam == null }.map { (end, _) -> end }
        }

        fun closed(): Body {
            val ways = ends.map { it.way ?: unmet() }
            val added = LinkedHashMap<Face, MutableList<Edge>>()
            beside.forEachIndexed { i, side ->
                val edge = seams[i] ?: unmet()
                listOf(across[i], side).forEach { added.getOrPut(it) { ArrayList() } += edge }
            }
            ways.flatMap { it.cuts }.forEach { cut ->
                val curve = cut.along ?: borders.crossing(cut.face.surface, cut.side.surface, cut.from, cut.to) ?: unmet()
                val edge = borders.between(curve, cut.from, cut.to)?.edge ?: unmet()
                listOf(cut.face, cut.side).forEach { added.getOrPut(it) { ArrayList() } += edge }
            }
            val walls = ways.mapNotNull { it.wall }
            val standing = walls.map { wall ->
                val loop = edgeRuns.joined(listOf(wall.over), added.getValue(wall.face)) ?: unmet()
                wall.face.withLoops(listOf(loop))
            }
            return rebuilt(
                added,
                ways.flatMap { it.ran } + joints,
                rim - walls.mapTo(LinkedHashSet()) { it.over.edge } + ways.flatMap { it.dropped },
                closing + ways.mapNotNull { it.ball },
                standing,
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

        private fun rebuilt(
            added: Map<Face, List<Edge>>,
            moves: List<Ran>,
            dropped: Set<Edge>,
            gone: Set<Face>,
            standing: List<Face>,
        ): Body {
            val ran = LinkedHashMap<Edge, Edge>()
            moves.forEach { move -> ran[move.edge] = edgeRuns.ended(ran[move.edge] ?: move.edge, move.from, move.to) ?: unmet() }
            val touched = LinkedHashSet<Face>()
            (dropped.asSequence() + ran.keys.asSequence()).forEach { edge ->
                body.facesOn(edge).forEach { if (it !in gone) touched += it }
            }
            val replaced = LinkedHashMap<Face, List<Face>>(gone.size + touched.size)
            gone.forEach { replaced[it] = emptyList() }
            touched.forEach { face ->
                LoneFilletWork.facesRebuilt += 1L
                rebuildFace(face, added[face].orEmpty(), dropped, ran)?.let { replaced[face] = listOf(it) }
            }
            return carriedBody(body, replaced, standing)
        }

        private fun rebuildFace(face: Face, added: List<Edge>, dropped: Set<Edge>, ran: Map<Edge, Edge>): Face? {
            val (kept, changed) = face.loops.partition { loop -> loop.coedges.none { it.edge in dropped || it.edge in ran } }
            if (changed.isEmpty()) return null
            val spare = added.toMutableList()
            val loops = changed.map { loop ->
                val uses = loop.coedges.filter { it.edge !in dropped }.map { Coedge(ran[it.edge] ?: it.edge, it.forward) }
                edgeRuns.joined(uses, spare) ?: unmet()
            }
            return face.withLoops(if (face.loops.first() in changed) loops + kept else kept + loops)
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

        /** The wall across the chain, where the face beside stays as it is. */
        var wall: Wall? = null
    }

    /** The flat [face] across the chain, bounded by the end edge [over] the faces taken off left and the two sides. */
    private class Wall(val face: Face, val over: Coedge)

    /** The end on [faces], entered over the edges [overs] from the corner at [a] to the one at [b]. */
    private inner class End(
        private val overs: List<Coedge>,
        val faces: List<Face>,
        private val a: Corner,
        private val b: Corner,
        private val rails: Set<Edge>,
        private val walled: Boolean,
    ) {
        val over = overs.first()
        private val face = faces.first()

        /** How the edge the sides meet in ends here; null where it passes the whole of [faces]. */
        val way: Ending? by lazy {
            when {
                faces.size > 1 -> if (walled) unmet() else crossed()
                walled -> wall()
                // However shallow the fillet, the ball it met two others in rounds nothing once it is gone.
                else -> grazed()?.let { ballOff() ?: it } ?: stopped() ?: ballOff()
            }
        }

        /** [face] left as it is, a wall in the plane of the end edge between the two sides; that edge is flat. */
        private fun wall(): Ending {
            val (from, middle, to) = listOf(over.startVertex.position, over.edge.midpoint, over.endVertex.position)
            val plane = Plane(Frame.fromZ(from, ((middle - from) cross (to - from)).takeIf { it.length > 0.0 }?.normalized() ?: unmet()))
            if (!flat(over.edge.curve, plane)) unmet()
            val near = { point: Vec3 -> point.distanceTo(a.at.position) + point.distanceTo(b.at.position) }
            val at = seams().flatMap { edgeRuns.contacts(it, plane, a.at.position) }.minByOrNull(near) ?: unmet()
            // The end edge as the faces taken off run along it, then back by way of the tip, turns about the wall's outer side.
            val outer = (middle - from) cross (at - from)
            val turned = if (outer dot plane.frame.z < 0.0) plane.frame.z * -1.0 else plane.frame.z
            val name = FaceName("${face.name.value}~wall")
            val standing = Face(Plane(Frame.fromZ(from, turned)), true, emptyList(), name, setOf(face.name))
            return Ending(Vertex(at)).apply {
                wall = Wall(standing, over)
                cuts += Cut(standing, a.side, a.at, tip)
                cuts += Cut(standing, b.side, tip, b.at)
            }
        }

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
                ?: return if (a.spoke == null && b.spoke == null) fanned() ?: crossed() else missed()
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

        /**
         * Where other faces stand at a corner between [face] and the side there, the other side runs on over them: it cuts
         * off [face] first, then each of them in turn, and comes to the side where the last of them meets it.
         */
        private fun fanned(): Ending? = if (runsOver) {
            listOf(b to a, a to b).sortedBy { (_, onto) -> onto.side.surface is BSplineSurface }
                .firstNotNullOfOrNull { (corner, onto) -> fanned(corner, onto) }
        } else {
            null
        }

        private fun fanned(corner: Corner, other: Corner): Ending? {
            val fan = fan(corner) ?: return null
            var from = other.at
            val turns = fan.map { (edge, before) ->
                val reach = stopOn(edge, corner.at, before, other.side)?.takeIf { !it.past } ?: return null
                val turn = Vertex(reach.point)
                Turn(Cut(before, other.side, from, turn), Ran(edge, corner.at, turn)).also { from = turn }
            }
            // Run on across [face] and back, the last edge would leave a piece of it between, with no edge here to bound it.
            if (crossesBack(fan.last().first, corner.at, from)) return null
            return Ending(from).apply {
                turns.forEach {
                    cuts += it.cut
                    ran += it.ran
                }
            }
        }

        /** Whether the curve of [edge] comes to [face] again between its end [at] and [to]. */
        private fun crossesBack(edge: Edge, at: Vertex, to: Vertex): Boolean {
            val (start, end) = edgeRuns.along(edge, at, at.position) to edgeRuns.along(edge, at, to.position)
            return edgeRuns.contacts(edge.curve, face.surface, at.position).any { point ->
                val within = edgeRuns.along(edge, at, point).let { it > minOf(start, end) && it < maxOf(start, end) }
                within && listOf(at, to).all { it.position.distanceTo(point) > tolerance.linear }
            }
        }

        /** The edges at [corner] from [face] round to the side there, each with the face before it; null where [face] meets the side in one. */
        private fun fan(corner: Corner): List<Pair<Edge, Face>>? {
            val left = body.edgesEnding(corner.at).filterTo(LinkedHashSet()) { it !in rails }
            val fan = ArrayList<Pair<Edge, Face>>()
            var before = face
            while (before !== corner.side) {
                val edge = left.singleOrNull { before in body.facesOn(it) } ?: return null
                left -= edge
                fan += edge to before
                before = body.facesOn(edge).singleOrNull { it !== before } ?: return null
            }
            return fan.takeIf { it.size > 1 && left.isEmpty() }
        }

        /** The edge the sides meet in ends on the face of [faces] where the side that cuts them, or that they run on to, changes. */
        private fun crossed(): Ending? {
            val turns = faces.zipWithNext().zip(overs.zipWithNext()) { (one, next), (over, after) ->
                turn(if (over.endVertex === after.startVertex) over.endVertex else over.startVertex, one, next) ?: return null
            }
            val passed = turns.takeWhile { it.side === a.side }.size
            if (turns.drop(passed).any { it.side === a.side }) return null
            val (on, edge) = faces[passed] to overs[passed].edge
            val from = turns.getOrNull(passed - 1)?.ran?.from ?: a.at
            val found = seams().flatMap { edgeRuns.contacts(it, on.surface, from.position) }
            val near = found.minOfOrNull { it.distanceTo(from.position) } ?: return null
            // Of two as near, the one along the face's own side: the face is cut back.
            val rail = on.edges.firstOrNull { it !== edge && (it.startVertex === from || it.endVertex === from) } ?: edge
            val point = found.filter { it.distanceTo(from.position) <= near + tolerance.linear }.minBy { it.distanceTo(rail.midpoint) }
            val tos = turns.map { it.ran.to }
            return Ending(tos.firstOrNull { it.position.distanceTo(point) <= tolerance.linear } ?: Vertex(point)).apply {
                ran += turns.map { it.ran }
                bounded(a, faces.take(passed + 1), tos.take(passed) + tip)
                bounded(b, faces.drop(passed).asReversed(), tos.drop(passed).asReversed() + tip)
            }
        }

        /** Each of [on], from the one at [corner] on, bounded by the side there as far as its vertex of [to]. */
        private fun Ending.bounded(corner: Corner, on: List<Face>, to: List<Vertex>) {
            corner.spoke?.let { ran += Ran(it, corner.at, to.first()) }
            val along = on.zip((listOf(corner.at) + to).zipWithNext()) { face, (from, end) -> Cut(face, corner.side, from, end) }
            cuts += (if (corner.spoke == null) along else along.drop(1)).filter { it.from !== it.to }
        }

        /** The edge from [at] between [one] and [next], ended on the side it comes to first. */
        private fun turn(at: Vertex, one: Face, next: Face): SeamEnd? {
            val seam = body.edgesEnding(at).singleOrNull { it !in rails }?.takeIf { next in body.facesOn(it) } ?: return null
            val spline = listOf(one, next).firstOrNull { it.surface is BSplineSurface }
            val reached = listOf(a.side, b.side).mapNotNull { side ->
                stopOn(seam, at, spline ?: one, side)?.takeIf { !it.past && (it.ahead || spline == null) }?.let { side to it }
            }
            return reached.minByOrNull { (_, reach) -> reach.by }
                ?.let { (side, reach) -> SeamEnd(Ran(seam, at, Vertex(reach.point)), side) }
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
            val (next, across) = body.edgesEnding(far).filter { it !== walk.rail }.partition { beside in body.facesOn(it) }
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
            val leaving = body.edgesEnding(corner.at).filter { it !in face.edges && it !in rails }
            val rail = leaving.singleOrNull { corner.side in body.facesOn(it) } ?: unmet()
            val fillet = body.facesOn(rail).singleOrNull { it !== corner.side } ?: unmet()
            val stop = stopOn(rail, corner.at, fillet, onto) ?: unmet()
            return Beside(fillet, rail, corner, onto, stop.point)
        }

        private fun fromBall(one: Beside, two: Beside, foot: Vertex): Ending {
            val under = listOf(one, two).map { beside ->
                body.edgesEnding(foot).singleOrNull { it !in face.edges && beside.fillet in body.facesOn(it) } ?: unmet()
            }
            val base = body.facesOn(under[0]).singleOrNull { it in body.facesOn(under[1]) } ?: unmet()
            val heel = Vertex(linesCrossing(under[0].curve, under[1].curve) ?: unmet())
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

    /** Whether [curve], three points of which lie in [plane], lies in it all along: a circle or an ellipse, or a B-spline whose points all do. */
    private fun flat(curve: Curve, plane: Plane): Boolean = when (curve) {
        is Circle, is Ellipse -> true
        is BSplineCurve -> curve.points.all { abs(plane.signedDistance(it)) <= tolerance.linear }
        else -> false
    }

    /** Where the lines [one] and [two] of one plane cross; null where they run along each other or are no lines. */
    private fun linesCrossing(one: Curve, two: Curve): Vec3? = if (one is Line && two is Line) crossing(one, two, tolerance) else null

    /** The [fillet] beside a ball, its [rail] on the side at [corner] carried on to [point] on the side [onto]. */
    private class Beside(val fillet: Face, val rail: Edge, val corner: Corner, val onto: Face, val point: Vec3)

    /** One face a side runs on over at a corner: what cuts it, and the edge beyond it taken to there. */
    private class Turn(val cut: Cut, val ran: Ran)

    /** One face walked past: what cuts it, the edge beyond it taken back, the [rail] gone, and the walk after it. */
    private class Passed(val cut: Cut, val ran: Ran, val rail: Edge, val next: Walk)

    /** Along [rail] of [on] from its end [at], the edge cutting [on] off it begun at [from]. */
    private class Walk(val on: Face, val rail: Edge, val at: Vertex, val from: Vertex)

    private class Stop(val point: Vec3, val past: Boolean, val edge: Edge, val corner: Corner)

    /** An edge between two faces of an end, [ran] to the [side] it comes to first. */
    private class SeamEnd(val ran: Ran, val side: Face)

    /** The [point] a rail comes to, [by] its parameter's distance from the rail's end. */
    private class Reach(val point: Vec3, val ahead: Boolean, val past: Boolean, val by: Double)

    /**
     * Where the curve of [edge], a rail of [face], comes to the surface of [onto] from its end [at]: on along the edge,
     * where [face] is cut back, or back past its end, where it runs on. The nearer is taken, and of two as near a turned
     * face runs on round its axis and any other is cut back. A B-spline has nothing past its border to run on.
     */
    private fun stopOn(edge: Edge, at: Vertex, face: Face, onto: Face): Reach? {
        val way = if (edge.startVertex === at) 1.0 else -1.0
        val start = if (edge.startVertex === at) edge.start else edge.end
        val length = edge.end - edge.start
        val found = edgeRuns.contacts(edge.curve, onto.surface, at.position)
            .filter { onto.surface.beyond(it) <= tolerance.linear }
            .map { it to (edgeRuns.along(edge, at, it) - start) * way }
        val ahead = found.filter { it.second > 0.0 }.minByOrNull { it.second }
        val back = found.filter { it.second <= 0.0 }.maxByOrNull { it.second }
        val cut = when {
            ahead == null -> false
            back == null || face.surface is BSplineSurface -> true
            ahead.second >= length -> false
            else -> ahead.second + back.second <= if (edge.curve is Circle) -tolerance.linear else tolerance.linear
        }
        val reach = (if (cut) ahead else back?.takeIf { abs(face.surface.signedDistance(it.first)) <= tolerance.linear }) ?: return null
        return Reach(reach.first, cut, cut && reach.second >= length, abs(reach.second))
    }
}

/** The point of [one] nearest [two], where they cross if they lie in one plane; null where they run along each other. */
internal fun crossing(one: Line, two: Line, tolerance: Tolerance): Vec3? {
    val square = one.direction cross two.direction
    val sine = square dot square
    if (sine <= tolerance.angular) return null
    return one.origin + one.direction * ((((two.origin - one.origin) cross two.direction) dot square) / sine)
}
