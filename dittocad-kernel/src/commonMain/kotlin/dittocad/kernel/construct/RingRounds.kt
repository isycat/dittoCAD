package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny

/**
 * Fillets taken off by the faces round them meeting again. Each face beside the fillets runs on along its own surface:
 * across each fillet it is a side of, to where it meets the fillet's other side; past each end of its stretch along
 * them, to where it meets the face beyond. A corner stands where it meets two of those in turn, the same corner for all
 * three faces, and each new edge is the one the two faces either side of it share. A ring of fillets closes on the curve
 * its two sides meet in; a run with ends, or fillets meeting fillets at a junction, close at their corners.
 */
internal object RingRounds {
    /**
     * [body] with the fillets [closing] taken off, each of [rounds] naming the faces either side of one; null where
     * a face cannot be carried to where its neighbours meet, or what is left is not sound.
     */
    fun removed(body: Body, closing: Set<FaceName>, rounds: List<Round>, tolerance: Tolerance): Body? =
        ordinary(body, closing, rounds, tolerance) ?: BetweenRings(body, tolerance).removed(body.facesCalledAny(closing).toSet())

    private fun ordinary(body: Body, closing: Set<FaceName>, rounds: List<Round>, tolerance: Tolerance): Body? {
        val fillets = body.facesCalledAny(closing).toSet()
        if (fillets.isEmpty()) return null
        return removeRolledRim(body, closing, rounds, tolerance) ?: removedNetwork(body, fillets, rounds, tolerance)
    }

    private fun removedNetwork(body: Body, fillets: Set<Face>, rounds: List<Round>, tolerance: Tolerance): Body? {
        val network = Network(body, fillets, rounds.associate { it.face to it.sides }, tolerance)
        val made = network.faces() ?: network.touched() ?: return null
        val taken = carriedBody(body, made + fillets.associateWith { emptyList() }, emptyList())
        return taken.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    /** A stretch of uses of one loop of [face], each along the fillets, in the loop's order. */
    private class Run(val face: Face, val loop: Loop, val uses: List<Coedge>) {
        val whole: Boolean get() = uses.size == loop.coedges.size
        val before: Coedge get() = loop.coedges[(loop.coedges.indexOf(uses.first()) - 1 + loop.coedges.size) % loop.coedges.size]
        val after: Coedge get() = loop.coedges[(loop.coedges.indexOf(uses.last()) + 1) % loop.coedges.size]
    }

    private class Network(
        private val body: Body,
        private val fillets: Set<Face>,
        private val sides: Map<FaceName, Pair<Set<FaceName>, Set<FaceName>>>,
        private val tolerance: Tolerance,
    ) {
        private val beside = fillets.flatMap(body::facesBeside).filter { it !in fillets }.distinct()
        private val owners = (fillets + beside).flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        private val box: Aabb = fillets.map { it.bounds }.reduce { a, b -> a.union(b) }

        // A corner lies within the box the fillets fill, run on as far again: no further than they reach across.
        private val reach = box.size.length
        private val corners = mutableMapOf<Set<Face>, Vertex?>()
        private val edges = mutableMapOf<Pair<Set<Face>, Set<Vertex>>, Edge>()
        private val met = mutableMapOf<Set<Face>, List<Curve>>()

        // A corner that falls where the fillets already end, as one running out at a vertex, is that vertex.
        private val known = fillets.flatMap { it.edges }.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()

        private fun along(edge: Edge) = owners.getValue(edge).any { it in fillets }

        private val runs: List<Run> = beside.flatMap { face ->
            face.loops.flatMap { loop ->
                val uses = loop.coedges
                val starts = uses.indices.filter { along(uses[it].edge) && !along(uses[(it - 1 + uses.size) % uses.size].edge) }
                when {
                    starts.isNotEmpty() -> starts.map { start ->
                        val length = uses.indices.first { !along(uses[(start + it) % uses.size].edge) }
                        Run(face, loop, (0 until length).map { uses[(start + it) % uses.size] })
                    }
                    uses.all { along(it.edge) } -> listOf(Run(face, loop, uses))
                    else -> emptyList()
                }
            }
        }

        /** Each face beside the fillets with its stretches along them carried to where its neighbours meet. */
        fun faces(): Map<Face, List<Face>>? {
            if (!plain()) return null
            return runs.groupBy { it.face }.mapValues { (face, its) ->
                val paths = its.associateWith { run -> (if (run.whole) ringPath(run) else openPath(run)) ?: return null }
                val loops = face.loops.map { loop ->
                    val stretches = its.filter { it.loop === loop }
                    if (stretches.isEmpty()) loop else Loop(spliced(loop, stretches, paths))
                }
                listOf(Face(face.surface, face.forward, loops, face.name, face.origins))
            }
        }

        /**
         * The faces beside a ring of fillets that cuts in the one side of it only touch, as a groove that runs out where the
         * ring begins: its other side meets it all the way round. That one side then runs on under the ends of the cuts to
         * the edge the two sides share, a whole ring, and each cut closes on it in an outline of its own. Null where the
         * ring is no such one.
         */
        fun touched(): Map<Face, List<Face>>? {
            val ring = touchedRing() ?: return null
            val cuts = whole(ring.open.map { cutFrom(it, ring) }) ?: return null
            return closed(ring, cuts).takeIf { it.size == beside.size }
        }

        /** A ring of fillets met all round by [far], and by the [side] it is cut in along the stretches [open]. */
        private class TouchedRing(val far: Run, val side: Face, val open: List<Run>)

        private fun touchedRing(): TouchedRing? {
            if (!plain()) return null
            val (whole, open) = runs.filter { isSide(it.face) }.partition { it.whole }
            val far = whole.singleOrNull() ?: return null
            val ring = open.firstOrNull()?.let { TouchedRing(far, it.face, open) }
            val meetsFar = { run: Run -> run.uses.all { otherSide(it, run.face) === far.face } }
            return ring?.takeIf { open.all { it.loop === open.first().loop && meetsFar(it) } }
        }

        /** The two sides of [ring] closed on the whole edge they share, with [cuts] ended on the one they are cut in; none where they share none. */
        private fun closed(ring: TouchedRing, cuts: List<TouchingCut>): Map<Face, List<Face>> {
            val rim = ring.far.uses.first().edge.midpoint
            val inner = ring(ring.side, ring.far.face, rim) ?: return emptyMap()
            val outer = ring(ring.far.face, ring.side, rim) ?: return emptyMap()
            val sides = mapOf(
                ring.side to ring.side.outlined(ring.open.first().loop, listOf(Loop(inner)) + cuts.map { it.outline }),
                ring.far.face to ring.far.face.outlined(ring.far.loop, listOf(Loop(outer))),
            )
            return cuts.fold(sides) { made, cut -> made + cut.walls }.mapValues { listOf(it.value) }
        }

        /** A cut in a side the fillets only touch: its [outline] on that side, and its [walls] ended there. */
        private class TouchingCut(val outline: Loop, val walls: Map<Face, Face>)

        /** The cut from the end of its stretch [run] to the start of the next one round, closed on the side of [ring] it is in. */
        private fun cutFrom(run: Run, ring: TouchedRing): TouchingCut? {
            val uses = run.loop.coedges
            val starts = ring.open.mapTo(LinkedHashSet()) { it.uses.first() }
            val kept = ArrayList<Coedge>()
            var idx = uses.indexOf(run.after)
            while (idx >= 0 && uses[idx] !in starts && kept.size < uses.size) {
                kept += uses[idx]
                idx = (idx + 1) % uses.size
            }
            val walls = wallsBetween(across(kept.last(), ring.side), across(kept.first(), ring.side)) ?: return null
            val ends = endsOf(walls, ring.side, kept.last().endVertex to kept.first().startVertex) ?: return null
            val made = walls.withIndex().associate { (at, wall) -> wall to ended(runs.single { it.face === wall }, ends, at) }
            return TouchingCut(Loop(kept + ends.along.mapIndexed { at, edge -> use(edge, ends.points[at]) }), made)
        }

        /**
         * Where the walls of a cut end on the side it is in: at [points] in turn, along the edges [along] between them. Each
         * edge two walls share that ran to the fillets ends there too: [shared] has it with the end it keeps.
         */
        private class CutEnds(val points: List<Vertex>, val along: List<Edge>, val shared: Map<Edge, Pair<Edge, Vertex>>)

        private fun endsOf(walls: List<Face>, side: Face, outline: Pair<Vertex, Vertex>): CutEnds? {
            val pairs = walls.zipWithNext()
            val ending = { edge: Edge -> (edge.startVertex in known) != (edge.endVertex in known) }
            val between = whole(pairs.map { (a, b) -> a.edges.singleOrNull { it in b.edges && ending(it) } }) ?: return null
            val kept = between.map { if (it.startVertex in known) it.endVertex to it.startVertex else it.startVertex to it.endVertex }
            val inner = whole(pairs.zip(kept) { (a, b), (_, reached) -> corner(a, b, side, reached.position) }) ?: return null
            val points = listOf(outline.first) + inner + outline.second
            val along = whole(walls.indices.map { edge(side, walls[it], points[it], points[it + 1]) })
            val shared = whole(pairs.indices.map { edge(pairs[it].first, pairs[it].second, kept[it].first, inner[it]) })
            return if (along == null || shared == null) {
                null
            } else {
                CutEnds(points, along, between.indices.associate { between[it] to (shared[it] to kept[it].first) })
            }
        }

        /** The wall [run] is of, the one [at] in turn, ended at [ends] instead of along the fillets. */
        private fun ended(run: Run, ends: CutEnds, at: Int): Face {
            val path = run.loop.coedges.mapNotNull { was ->
                val shared = ends.shared[was.edge]
                when {
                    was === run.uses.first() -> use(ends.along[at], ends.points[at + 1])
                    was in run.uses -> null
                    shared == null -> was
                    else -> shared.let { (edge, kept) -> Coedge(edge, (edge.startVertex === kept) == (was.startVertex === kept)) }
                }
            }
            return run.face.outlined(run.loop, listOf(Loop(path)))
        }

        /** The walls of a cut along the fillets in turn, from [first] to [last]; null where they do not lead there. */
        private fun wallsBetween(first: Face?, last: Face?): List<Face>? {
            val walls = generateSequence(listOfNotNull(first)) { walls ->
                val run = runs.singleOrNull { it.face === walls.lastOrNull() }?.takeIf { it.face !== last && !it.whole }
                val next = run?.let { listOf(across(it.before, it.face), across(it.after, it.face)) }.orEmpty()
                next.singleOrNull { it != null && it !in walls && !isSide(it) }?.let { walls + it }
            }.last()
            return walls.takeIf { it.isNotEmpty() && it.last() === last && it.all { wall -> runs.count { run -> run.face === wall } == 1 } }
        }

        private fun isSide(face: Face?): Boolean = sides.values.any { (a, b) -> face?.name in a || face?.name in b }

        /**
         * Whether every face the network closes between is a plane, a cylinder or a cone, read from the outline alone
         * before any surfaces are met: a torus or a spline beside it is a blend of its own, whose corner lies only where
         * it comes off too.
         */
        private fun plain(): Boolean = runs.all { run ->
            val crossed = run.uses.mapNotNull { otherSide(it, run.face) }
            val ends = if (run.whole) emptyList() else listOf(across(run.before, run.face), across(run.after, run.face))
            (crossed + ends + run.face).all { it != null && (it.surface is Plane || it.surface is Cylinder || it.surface is Cone) }
        }

        /** [loop] with each of [stretches] given its path anew, in the loop's order, the uses between kept. */
        private fun spliced(loop: Loop, stretches: List<Run>, paths: Map<Run, List<Coedge>>): List<Coedge> {
            val first = stretches.singleOrNull()?.takeIf { it.whole }
            if (first != null) return paths.getValue(first)
            val starts = stretches.associateBy { it.uses.first() }
            val skipped = stretches.flatMapTo(LinkedHashSet()) { it.uses }
            return loop.coedges.flatMap { use -> starts[use]?.let(paths::getValue) ?: if (use in skipped) emptyList() else listOf(use) }
        }

        /** The face across [use] from [face]. */
        private fun across(use: Coedge, face: Face): Face? = body.facesOf[use.edge].orEmpty().singleOrNull { it !== face }

        /** The face beyond the fillet along [use] that [face] meets across it: the fillet's other side, if [face] is one. */
        private fun otherSide(use: Coedge, face: Face): Face? {
            val fillet = across(use, face) ?: return null
            val (first, second) = sides[fillet.name] ?: return null
            val other = when (face.name) {
                in first -> second
                in second -> first
                else -> return null
            }
            val near = use.edge.midpoint
            val filletEdges = fillet.edges.toSet()
            return fillet.edges.flatMap { owners.getValue(it) }.filter { it.name in other && it !in fillets }.distinct()
                .minByOrNull { candidate -> candidate.edges.filter { it in filletEdges }.minOf { it.midpoint.distanceTo(near) } }
        }

        /** The faces [run] crosses fillets to, each with where along the run it does. */
        private fun crossed(run: Run) = run.uses.mapNotNull { use -> otherSide(use, run.face)?.let { it to use.edge.midpoint } }

        /** A whole loop's run anew: along each face it meets in turn, from corner to corner round the loop. */
        private fun ringPath(run: Run): List<Coedge>? {
            val face = run.face
            val turn = collapsed(crossed(run)).let { if (it.size > 1 && it.first().first === it.last().first) it.dropLast(1) else it }
            if (turn.size <= 1) return turn.singleOrNull()?.let { ring(face, it.first, it.second) }
            val points = whole(
                turn.indices.map { index -> corner(face, turn[index].first, turn[(index + 1) % turn.size].first, turn[index].second) },
            ) ?: return null
            return whole(
                turn.indices.map { index ->
                    val from = points[(index - 1 + turn.size) % turn.size]
                    edge(face, turn[index].first, from, points[index])?.let { use(it, from) }
                },
            )
        }

        /** A stretch with ends anew: from the face before it, along each face it meets in turn, to the face after it. */
        private fun openPath(run: Run): List<Coedge>? {
            val face = run.face
            val crossed = crossed(run)
            val (first, last) = whole(listOf(across(run.before, face), across(run.after, face))) ?: return null
            val start = run.uses.first().startVertex
            val end = run.uses.last().endVertex
            val turn = collapsed(listOf(first to start.position) + crossed + listOf(last to end.position))
            val inner = whole((0 until turn.size - 1).map { corner(face, turn[it].first, turn[it + 1].first, turn[it + 1].second) })
                ?: return null
            val points = listOf(start) + inner + listOf(end)
            return whole(
                turn.indices.filter { points[it] !== points[it + 1] }.map { index ->
                    edge(face, turn[index].first, points[index], points[index + 1])?.let { use(it, points[index]) }
                },
            )
        }

        private fun collapsed(faces: List<Pair<Face, Vec3>>): List<Pair<Face, Vec3>> =
            faces.filterIndexed { index, (face, _) -> index == 0 || faces[index - 1].first !== face }

        /** Where [face], [first] and [second] meet, nearest [near]: the same corner whichever of the three asks. */
        private fun corner(face: Face, first: Face, second: Face, near: Vec3): Vertex? = corners.getOrPut(setOf(face, first, second)) {
            meeting(face, first).mapNotNull { curve -> rootNear(curve, near, second) }.minByOrNull { it.distanceTo(near) }
                ?.takeIf { point -> meeting(face, second).any { off(it, point) <= tolerance.linear } }
                ?.let { point -> known.firstOrNull { it.position.distanceTo(point) <= tolerance.linear } ?: Vertex(point) }
        }

        /** The edge [face] and [other] share from [from] to [to], the same edge for both. */
        private fun edge(face: Face, other: Face, from: Vertex, to: Vertex): Edge? {
            val key = setOf(face, other) to setOf(from, to)
            edges[key]?.let { return it }
            val ends = setOf(from, to)
            val shared = face.edges.firstOrNull { it in other.edges && (it.startVertex in ends || it.endVertex in ends) }
            val curve = shared?.curve?.takeIf { off(it, from.position) <= tolerance.linear && off(it, to.position) <= tolerance.linear }
                ?: meeting(face, other).filter { off(it, from.position) <= tolerance.linear && off(it, to.position) <= tolerance.linear }
                    .minByOrNull { off(it, from.position) + off(it, to.position) }
                ?: return null
            return piece(curve, from, to).also { edges[key] = it }
        }

        private fun ring(face: Face, other: Face, near: Vec3): List<Coedge>? {
            val key = setOf(face, other) to emptySet<Vertex>()
            val edge = edges[key] ?: run {
                val curve = meeting(face, other).filter { it.period != null }.minByOrNull { off(it, near) } ?: return null
                if (!box.contains(nearest(curve, near), tolerance.linear)) return null
                val start = Vertex(curve.point(0.0))
                Edge(curve, 0.0, checkNotNull(curve.period), start, start).also { edges[key] = it }
            }
            val use = runs.first { it.face === face }.uses.first()
            return listOf(Coedge(edge, runsAlong(use, edge.curve)))
        }

        /** The point nearest [near] where [curve] crosses [face]'s surface, within the fillets' reach. */
        private fun rootNear(curve: Curve, near: Vec3, face: Face): Vec3? {
            val t = curve.parameter(near)
            val span = reach / curve.derivative(t).length
            return curveSurfaceContact(curve, t - span, t + span, face.surface, tolerance).parameters
                .map(curve::point).minByOrNull { it.distanceTo(near) }
        }

        private fun meeting(first: Face, second: Face): List<Curve> = met.getOrPut(setOf(first, second)) {
            val secondEdges = second.edges.toSet()
            val shared = first.edges.filter { it in secondEdges }.map { it.curve }
            val crossing = intersect(first.surface, second.surface, tolerance, box.grown(reach)) as? SurfaceIntersection.Curves
            shared + crossing?.curves.orEmpty()
        }
    }

    /** [items], or null where any of them is missing. */
    private fun <T : Any> whole(items: List<T?>): List<T>? = items.takeIf { it.all { item -> item != null } }?.filterNotNull()

    private fun use(edge: Edge, from: Vertex) = Coedge(edge, edge.startVertex === from)

    /** The piece of [curve] between [from] and [to], its parameters rising; on a closed curve the shorter way round. */
    private fun piece(curve: Curve, from: Vertex, to: Vertex): Edge {
        val s = curve.parameter(from.position)
        val e = curve.parameter(to.position)
        val period = curve.period ?: return if (s <= e) Edge(curve, s, e, from, to) else Edge(curve, e, s, to, from)
        val ahead = ((e - s) % period + period) % period
        return if (ahead <= period / 2) Edge(curve, s, s + ahead, from, to) else Edge(curve, e, e + period - ahead, to, from)
    }

    /** This face with [made] in the place of its outline [loop]. */
    private fun Face.outlined(loop: Loop, made: List<Loop>): Face =
        Face(surface, forward, loops.flatMap { if (it === loop) made else listOf(it) }, name, origins)

    private fun off(curve: Curve, p: Vec3) = nearest(curve, p).distanceTo(p)

    private fun nearest(curve: Curve, p: Vec3) = curve.point(curve.parameter(p))

    /** Whether [curve] runs the way [use] does, at the use's middle. */
    private fun runsAlong(use: Coedge, curve: Curve): Boolean {
        val t = (use.edge.start + use.edge.end) / 2
        val way = use.edge.curve.derivative(t) * (if (use.forward) 1.0 else -1.0)
        return (curve.derivative(curve.parameter(use.edge.curve.point(t))) dot way) > 0.0
    }
}
