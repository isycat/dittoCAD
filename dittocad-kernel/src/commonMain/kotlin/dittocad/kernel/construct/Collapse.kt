package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

/**
 * [body] without the faces a move closes up, [closing], and with the faces round each brought together where it was:
 * how the faces meet once those are gone, not yet where. Every edge and vertex left stands near where the faces it lies
 * between now meet, which is all a [Resurfacing] asks of them before it places them on the moved surfaces.
 *
 * A face that closes up is curved, and the move has taken its radius to nothing or past it: a fillet no larger than
 * the walls of a shell are thick, a hole an offset fills, a pin it eats. Where such a face runs smoothly into a face
 * that stays, along a rail, that face goes on past the rail; every other edge of it shrinks to a point. So a fillet,
 * with a rail either side, closes to one edge between the two faces it rounded, as sharp as before it was rounded; a
 * corner's ball, a hole or a pin, with no rail, closes to a point, and a loop or a face left with no edge goes with it.
 * A flat face closes the same way, its rails given by [railOf]: the edges whose ends have not passed each other. Where
 * [railOf] says null of a face's edge, it is a rail where the face runs smoothly into one that stays.
 */
internal class Collapse(
    given: Body,
    shutting: Set<Face>,
    private val within: Double,
    private val railOf: ((Face, Edge) -> Boolean?)? = null,
) {
    // Pieces of one closing face a file parted along a line of it close as the one face they are.
    private val joined: Pair<Body, Set<Face>> = joinedPieces(given, shutting)

    // A face that stays touching a closing round at a corner alone meets it there along an edge of no length.
    private val parted: Parted = partedAtTouches(joined.first, joined.second) { face, edge, facesOf ->
        railOf?.invoke(face, edge) ?: smoothInto(facesOf, joined.second, face, edge)
    }

    private val body: Body = parted.body

    /** The edges of no length [partedAtTouches] put where a face that stays touched a closing round at a corner. */
    private val touches: Set<Edge> = parted.made

    private val closing: Set<Face> = parted.closing

    // A seam can have two uses on one face.
    private val facesOf: Map<Edge, List<Face>> = closing.flatMap { it.edges }.distinct().associateWith { edge ->
        body.usesOf.getValue(edge).map { it.first }
    }

    /** Vertices brought to one point: each to the one that stands for it. */
    private val standIn = LinkedHashMap<Vertex, Vertex>()

    /** Edges shrunk to a point. */
    private val shrunk = LinkedHashSet<Edge>()

    /**
     * A fillet's second rail, given up for its first: the rail kept, in the pieces it runs in along the faces beside
     * it, as the closing face's loop runs them, and the given one as that loop runs it. A face that ran the given rail
     * the other way, as the face across it does, runs the kept pieces as the loop does, in its order: taken the other
     * way round, the bore of a turntable parted along a seam under its rim's round had its two pieces run end to start
     * in the top's loop, which then did not close (Wabeco).
     */
    private val rails = LinkedHashMap<Edge, Pair<List<Coedge>, Coedge>>()

    /**
     * The further pieces of a rail a face beside the closing one cuts into from one side, as a pocket does that breaks
     * through a wall into the fillet above it: given up with the rail's first piece.
     */
    private val spared = LinkedHashSet<Edge>()

    /**
     * What such a face cut into the closing one, by the piece of the rail before each cut: the closing face's edges
     * with it, which the face that goes on past the rail takes over, a loop of its own with the edges it already had
     * between the two pieces, the pocket's whole rim.
     */
    private val cuts = LinkedHashMap<Edge, List<Coedge>>()

    /**
     * The rails given up of each face that closes as two fillets in one ([closeDouble]): those on its side between
     * the two, by the face that closes.
     */
    private val between = LinkedHashMap<Edge, Face>()

    /**
     * The ends a face that closes as a full round shares with the next full round of its run along a rib, as a file
     * writes a rib's round in pieces: the side put back over the rib runs on across them.
     */
    private val crossings = LinkedHashSet<Edge>()

    /** Coplanar or coincident faces of one wall that a cut parted, joined back into one face once the closing face goes. */
    private val mergedWalls = LinkedHashMap<Face, Face>()

    /**
     * The edges a corner's ball ran smoothly into its rounds along, each given up for the two the round then ends on:
     * from the corner of the wall at either end, which stays, to the point where all those rounds meet ([closeBall]).
     */
    private val spokes = LinkedHashMap<Edge, List<Coedge>>()

    fun result(): Body {
        if (closing.isEmpty()) return body
        closing.forEach(::close)
        val placed = LinkedHashMap<Edge, Edge>()
        val standing = { edge: Edge -> placed.getOrPut(edge) { between(edge) } }
        val kept = besideClosing()
        val byWall = kept.groupBy(::wallOf)
        val made = kept.filter { wallOf(it) === it }.associateWith { wall ->
            rebuiltWall(wall, byWall.getValue(wall), standing)
        }
        val sides = if (between.isEmpty() && crossings.isEmpty()) {
            null
        } else {
            val crossed = closing.filter { face -> face.edges.any { it in crossings } }
            SidesBetween(made.values.filterNotNull(), between, RibRun(crossings, crossed), shrunk, standing).result()
        }
        val changed = (closing + kept).associateWith { face ->
            val wall = made[face]
            listOfNotNull(if (sides == null) wall else wall?.let(sides::get))
        }
        return carriedBody(body, changed, emptyList())
    }

    // Rails, cuts and joined walls all touch a closing edge. A replaced vertex also changes edges outside those walls.
    private fun besideClosing(): List<Face> {
        val beside = facesOf.values.flatten()
        val corners = standIn.keys.flatMap { body.facesAt.getValue(it) }
        return (beside + corners).distinct().filterNot { it in closing }.sortedWith(body.inBodyOrder)
    }

    private fun rebuiltWall(wall: Face, group: List<Face>, standing: (Edge) -> Edge): Face? {
        val loops = if (group.size == 1) {
            rebuiltLoops(wall, standing).flatMap { (split, left) -> if (split) cycles(left) else listOf(Loop(left)) }
        } else {
            stitched(group.flatMap { rebuiltLoops(it, standing).map(Pair<Boolean, List<Coedge>>::second) })
        }.filter { it.coedges.isNotEmpty() }
        return when {
            loops.isEmpty() -> null
            group.size == 1 -> wall.withLoops(loops)
            else -> Face(wall.surface, wall.forward, loops, wall.name, group.flatMapTo(LinkedHashSet()) { it.origins })
        }
    }

    private fun rebuiltLoops(face: Face, standing: (Edge) -> Edge): List<Pair<Boolean, List<Coedge>>> = face.loops.map { loop ->
        val left = loop.coedges.filterNot { it.edge in shrunk }.flatMap { coedge ->
            val rail = rails[coedge.edge]
            val cut = cuts[coedge.edge].orEmpty().map { Coedge(standing(it.edge), it.forward) }
            when {
                coedge.edge in spokes -> spokes.getValue(coedge.edge).let { ends ->
                    if (coedge.forward) ends else ends.reversed().map { Coedge(it.edge, !it.forward) }
                }.map { Coedge(standing(it.edge), it.forward) }
                coedge.edge in spared -> cut
                // Kept as it was until the side it lies on is put back ([SidesBetween]).
                coedge.edge in between -> cut + coedge
                rail == null -> cut + Coedge(standing(coedge.edge), coedge.forward)
                else -> cut + rail.let { (kept, given) ->
                    if (coedge.forward != given.forward) kept else kept.reversed().map { Coedge(it.edge, !it.forward) }
                }.map { Coedge(standing(it.edge), it.forward) }
            }
        }
        loop.coedges.any { it.edge in spared || it.edge in cuts } to left
    }

    private fun stitched(lists: List<List<Coedge>>): List<Loop> {
        val chains = lists.filter { it.isNotEmpty() }.flatMap(::splitChains)
        val (closed, open) = chains.partition { it.first().startVertex === it.last().endVertex }
        val pool = open.toMutableList()
        val combined = closed.toMutableList()
        while (pool.isNotEmpty()) {
            var current = pool.removeAt(0)
            while (current.first().startVertex !== current.last().endVertex) {
                val next = pool.indexOfFirst { it.first().startVertex === current.last().endVertex }
                if (next < 0) break
                current = current + pool.removeAt(next)
            }
            combined += current
        }
        return combined.flatMap(::cycles)
    }

    private fun splitChains(coedges: List<Coedge>): List<List<Coedge>> {
        val n = coedges.size
        val firstBreak = (0 until n).firstOrNull { coedges[it].endVertex !== coedges[(it + 1) % n].startVertex } ?: return listOf(coedges)
        val rotated = coedges.drop(firstBreak + 1) + coedges.take(firstBreak + 1)
        val result = ArrayList<List<Coedge>>()
        var start = 0
        for (i in 0 until n) {
            if (i == n - 1 || rotated[i].endVertex !== rotated[i + 1].startVertex) {
                result += rotated.subList(start, i + 1)
                start = i + 1
            }
        }
        return result
    }

    private fun wallOf(face: Face): Face = generateSequence(face) { mergedWalls[it] }.last()

    private fun joinWalls(a: Face, b: Face) {
        val (first, second) = wallOf(a) to wallOf(b)
        if (first !== second) mergedWalls[second] = first
    }

    /** [coedges] as the loops they close into: each stretch that comes back to the corner it left is cut out as its own. */
    private fun cycles(coedges: List<Coedge>): List<Loop> {
        val (loops, rest) = coedges.fold(emptyList<Loop>() to emptyList<Coedge>()) { (loops, path), coedge ->
            val from = path.indexOfFirst { it.startVertex === coedge.endVertex }
            when {
                coedge.startVertex === coedge.endVertex -> loops.plusElement(Loop(listOf(coedge))) to path
                from < 0 -> loops to path + coedge
                else -> loops.plusElement(Loop(path.drop(from) + coedge)) to path.take(from)
            }
        }
        return loops + listOfNotNull(rest.takeIf { it.isNotEmpty() }?.let(::Loop))
    }

    private fun standingFor(vertex: Vertex): Vertex = generateSequence(vertex) { standIn[it] }.last()

    private fun join(a: Vertex, b: Vertex) {
        val (first, second) = standingFor(a) to standingFor(b)
        if (first !== second) standIn[second] = first
    }

    /** [edge] between the vertices that now stand for its ends. */
    private fun between(edge: Edge): Edge {
        val (start, end) = standingFor(edge.startVertex) to standingFor(edge.endVertex)
        if (start === end && !edge.isClosed) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a move that closes a face up and brings both ends of an edge beside it together is not built yet",
                listOf(edge.midpoint),
                body.facesOn(edge).map { it.name }.distinct(),
                remedy = "use a smaller distance",
            )
        }
        return if (start === edge.startVertex && end === edge.endVertex) edge else Edge(edge.curve, edge.start, edge.end, start, end)
    }

    /** Whether [edge] is a rail of [face]: one [railOf] or [isRail] says is, or an edge of no length where a face touched it. */
    private fun alongRail(face: Face, edge: Edge): Boolean =
        edge in touches || (!amongClosing(edge) && (railOf?.invoke(face, parted.was[edge] ?: edge) ?: isRail(face, edge)))

    /** Whether [edge] lies between faces that all close: a fillet laid across another, both coming off, meet on no rail. */
    private fun amongClosing(edge: Edge): Boolean = facesOf.getValue(edge).all { it in closing }

    /** Whether [face], closing up, runs smoothly along [edge] into a face that stays. */
    private fun isRail(face: Face, edge: Edge): Boolean = smoothInto(facesOf, closing, face, edge)

    private fun close(face: Face) {
        val coedges = face.loops.flatMap { it.coedges }
        // With one rail alone the face closes to a point on it, and the rail with it: a fillet's corner piece between a
        // face that stays and fillets that close.
        val along = coedges.filter { coedge -> alongRail(face, coedge.edge) }.let { rails -> if (rails.size == 1) emptyList() else rails }
        if (closeDouble(face, along) || closePiece(face) || closeBall(face, along)) return
        val sides = if (along.isEmpty()) null else sides(face, along)?.let { handedOver(face, it) } ?: refuse(face, along.size)
        val staying = sides?.let { it.cuts.values.flatten() + it.before + it.after + it.kept }.orEmpty().toSet()
        coedges.filterNot { it in along || it in staying }.forEach { coedge ->
            shrunk += coedge.edge
            join(coedge.startVertex, coedge.endVertex)
        }
        sides?.let(::closeAlong)
    }

    /**
     * Closes [face] where it is a corner's ball between rounds that stay, each two of them running into a wall at one of
     * its corners: those corners stay, and the rounds run on from them to where they all meet, looked for from between
     * the ball's corners, as at a corner itself two of the rounds touch and say nothing of the way to the third. False
     * where it is no such ball, or the rounds do not meet.
     */
    private fun closeBall(face: Face, along: List<Coedge>): Boolean {
        val loop = face.loops.singleOrNull()?.coedges.orEmpty()
        val rounds = loop.mapNotNull { use -> facesOf.getValue(use.edge).firstOrNull { it !== face } }
        val apex = if (along.isEmpty() && isBallBetween(rounds, face, loop)) apexOf(rounds, loop) else null
        if (apex == null) return false
        val runs = loop.associate { use -> use.startVertex to spoke(use.startVertex, apex) }
        loop.forEach { use ->
            spokes[use.edge] = listOf(Coedge(runs.getValue(use.edge.startVertex), true), Coedge(runs.getValue(use.edge.endVertex), false))
        }
        return true
    }

    /** Whether [face] is a ball running smoothly into curved [rounds] that stay, all along its [loop], a wall at each of its corners. */
    private fun isBallBetween(rounds: List<Face>, face: Face, loop: List<Coedge>): Boolean =
        face.surface is Sphere && loop.size > 2 && rounds.size == loop.size && rounds.none { it.surface is Plane } &&
            loop.all { use ->
                smoothInto(facesOf, closing, face, use.edge) &&
                    body.facesAt.getValue(use.startVertex).any { it !== face && it !in rounds }
            }

    /** Where [rounds] all meet, looked for from between the corners of [loop]; null where they do not. */
    private fun apexOf(rounds: List<Face>, loop: List<Coedge>): Vertex? {
        val between = loop.fold(Vec3.ZERO) { sum, use -> sum + use.startVertex.position } / loop.size.toDouble()
        val at = meetingSteps(rounds.map { it.surface }, between, MEETING_STEPS)
        return at.takeIf { rounds.all { round -> abs(round.surface.signedDistance(it)) <= within } }?.let(::Vertex)
    }

    /** The edge from [corner] to [apex], straight until the faces either side place it. */
    private fun spoke(corner: Vertex, apex: Vertex): Edge {
        val way = apex.position - corner.position
        return Edge(Line(corner.position, way.normalized()), 0.0, way.length, corner, apex)
    }

    /** Closes a face along its [sides]: the face across the given rail goes on along the kept one, the ends between them shrunk. */
    private fun closeAlong(sides: Sides) {
        val (kept, given) = sides.kept to sides.given
        rails[given.first().edge] = sides.after + kept + sides.before to given.first()
        spared += given.drop(1).map { it.edge }
        sides.cuts.forEach { (piece, stretch) -> cuts[piece.edge] = stretch }
        if (sides.cuts.isNotEmpty()) {
            val acrossGiven = given.mapNotNull { rail -> facesOf.getValue(rail.edge).firstOrNull { it !in closing } }.distinct()
            acrossGiven.drop(1).forEach { joinWalls(acrossGiven.first(), it) }
        }
        // Rails in one loop are joined end to end by what closes between them; a rail in a loop of its own, where the other's pieces meet.
        if (sides.apart) {
            (given + given.first()).zipWithNext().filter { (piece, _) -> piece !in sides.cuts }.forEach { (piece, _) ->
                join(kept.first().startVertex, piece.endVertex)
            }
        } else {
            join(kept.first().startVertex, (sides.after.lastOrNull() ?: given.last()).endVertex)
            join(kept.last().endVertex, (sides.before.firstOrNull() ?: given.first()).startVertex)
        }
    }

    /**
     * [sides] with the edges of [face] that run on from a rail along the surface of the face across it handed over to
     * that face, which goes on past the rail and takes them over, the given side being that one: a round that takes a
     * wall's whole height where a ledge comes up to the wall's edge meets the ledge on the wall's own surface, and the
     * wall stands there again once it closes, its edge with the ledge where the round's was. Only a fillet's two rails,
     * one each side, hand over so, and only on one side.
     */
    private fun handedOver(face: Face, sides: Sides): Sides {
        if (sides.apart || sides.cuts.isNotEmpty() || (sides.kept + sides.given).size != 2) return sides
        val (kept, given) = sides.kept.single() to sides.given.single()
        val (keptOn, givenOn) = runOn(face, kept, given) to runOn(face, given, kept)
        val (keeps, gives) = (keptOn.first + keptOn.second).isNotEmpty() to (givenOn.first + givenOn.second).isNotEmpty()
        return when {
            gives && !keeps -> Sides(listOf(kept), listOf(given), sides.cuts, false, givenOn.first, givenOn.second)
            keeps && !gives -> Sides(listOf(given), listOf(kept), sides.cuts, false, keptOn.first, keptOn.second)
            else -> sides
        }
    }

    /**
     * The edges of [face]'s loop either side of [rail], before it and after it as the loop runs, that lie on the surface
     * of the face across it, up to the next rail, [other], or an edge that does not: none where they reach [other].
     */
    private fun runOn(face: Face, rail: Coedge, other: Coedge): Pair<List<Coedge>, List<Coedge>> {
        val loop = face.loops.single { rail in it.coedges }.coedges
        val across = facesOf.getValue(rail.edge).firstOrNull { it !== face } ?: return emptyList<Coedge>() to emptyList()
        val on = { use: Coedge ->
            use != other && facesOf.getValue(use.edge).none { it === across || (it in closing && it !== face) } &&
                listOf(use.edge.startVertex.position, use.edge.midpoint, use.edge.endVertex.position)
                    .all { abs(across.surface.signedDistance(it)) <= within }
        }
        val at = loop.indexOf(rail)
        val after = (1 until loop.size).map { loop[(at + it) % loop.size] }.takeWhile(on)
        val before = (1 until loop.size).map { loop[(at - it + loop.size) % loop.size] }.takeWhile(on).asReversed()
        return if (after.size + before.size >= loop.size - 1) emptyList<Coedge>() to emptyList() else before to after
    }

    /**
     * Closes [face] where it is two fillets in one, its rails [along] at three places of its section: either end and the
     * middle, where the side the two fillets shared has no width. Each fillet closes to its rail at the end, which
     * stays; the rails at the middle are given up, and the side's faces go on to the two that stay, the side there
     * again between them ([SidesBetween]). An end of the face that crosses both fillets, a face that stays cutting
     * them off, stays as the side's end against that face. False where the face is no such one.
     */
    private fun closeDouble(face: Face, along: List<Coedge>): Boolean {
        val loop = face.loops.singleOrNull()?.coedges ?: return false
        val (middle, reach) = middleOf(face, along) ?: return false
        val inMiddle = { rail: Coedge ->
            middle != null &&
                (rail.edge in touches || face.normalAtMiddleOf(rail.edge).distanceTo(middle) <= reach)
        }
        val stretches = stretchesOf(loop, along)
        // A full round with no side of its own closes only as a piece of a run that has one.
        if (middle == null && stretches.any { !crossesOn(face, it.ends) }) return false
        stretches.forEach { stretch ->
            when {
                inMiddle(stretch.before) || inMiddle(stretch.after) -> stretch.ends.forEach { end ->
                    shrunk += end.edge
                    join(end.startVertex, end.endVertex)
                }
                crossesOn(face, stretch.ends) -> crossings += stretch.ends.map { it.edge }
                stretch.ends.any { end -> facesOf.getValue(end.edge).any { it !== face && it in closing } } -> refuse(face, along.size)
            }
        }
        along.filter(inMiddle).forEach { between[it.edge] = face }
        return true
    }

    /**
     * The middle place of [face]'s section, where the side between its two fillets lies, with how far a rail's normal
     * may lie from it and be there: a full round's read as nearly as a file lays its rails, a corner the side touched
     * alone among them, and none where its side is elsewhere along its rib; null where it is not two fillets in one.
     */
    private fun middleOf(face: Face, along: List<Coedge>): Pair<Vec3?, Double>? {
        val loose = grouped(along.map { face.normalAtMiddleOf(it.edge) })
        if (fullRound(loose)) return loose.singleOrNull { place -> loose.none { (it dot place) < OPPOSITE - 1.0 } } to LOOSE
        val places = placesOf(face, along)
        if (places.size != DOUBLE || face.surface !is Cylinder) return null
        return places.minBy { place -> places.maxOf { it.distanceTo(place) } } to SIDE
    }

    /** The places of its section [face]'s rails [along] lie at: their normals, one for each place. */
    private fun placesOf(face: Face, along: List<Coedge>): List<Vec3> = along.fold(emptyList()) { found, rail ->
        face.normalAtMiddleOf(rail.edge).let { at -> if (found.any { it.distanceTo(at) <= SIDE }) found else found + at }
    }

    /**
     * Closes [face] where it is a piece of a round over a rib ([ribPieces]) with no side of its own: every edge of it
     * but its rails runs along further pieces, and the side put back over the rib runs on across them. False where it
     * is no such piece.
     */
    private fun closePiece(face: Face): Boolean {
        val ends = face.edges.filterNot { alongRail(face, it) }
        if (face !in ribPieces || ends.isEmpty() || !crossesOn(face, ends.map { Coedge(it, true) })) return false
        crossings += ends
        return true
    }

    /** Whether [ends], between two rails of [face], run all along further pieces of the round over its rib ([ribPieces]). */
    private fun crossesOn(face: Face, ends: List<Coedge>): Boolean = ends.all { end ->
        facesOf.getValue(end.edge).filter { it !== face }.let { across ->
            across.isNotEmpty() &&
                across.all { it in ribPieces }
        }
    }

    /** The rails of [face], each an edge [alongRail]. */
    private fun railsOf(face: Face): List<Coedge> = face.loops.flatMap { it.coedges }.filter { alongRail(face, it.edge) }

    /**
     * The closing faces that are pieces of a round over a rib exactly as wide as it: each full round with a side across
     * the rib's top where it closes ([fullRound]), and every closing face that runs on from one across an end whose
     * rails all run into that rib's walls, as a file writes such a round in pieces along the rib, or parted along its
     * crest.
     */
    private val ribPieces: Set<Face> by lazy {
        val seeds = closing.filter { face ->
            val places = grouped(railsOf(face).map { face.normalAtMiddleOf(it.edge) })
            face.loops.size == 1 && places.size == DOUBLE && fullRound(places)
        }
        seeds.flatMapTo(LinkedHashSet()) { seed ->
            val normals = railsOf(seed).filter { it.edge !in touches }.associateWith { seed.normalAtMiddleOf(it.edge) }
            val walls = normals.filter { (_, n) -> normals.values.any { (it dot n) < OPPOSITE - 1.0 } }.keys
                .flatMapTo(LinkedHashSet()) { rail -> facesOf.getValue(rail.edge).filter { it !== seed } }
            generateSequence(setOf(seed)) { found ->
                val more = found.flatMap { piece ->
                    piece.edges.filterNot { alongRail(piece, it) }.flatMap { edge -> facesOf.getValue(edge) }
                }.filter { next ->
                    next !in found && next in closing && next.loops.size == 1 &&
                        railsOf(next).let { rails ->
                            rails.isNotEmpty() &&
                                rails.all { rail -> facesOf.getValue(rail.edge).any { it in walls || it in found } }
                        }
                }
                (found + more).takeIf { more.isNotEmpty() }
            }.last()
        }
    }

    private fun refuse(face: Face, rails: Int): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a move that closes up a face running smoothly into the faces beside it along $rails edges is not built yet",
        listOf(face.bounds.center),
        listOf(face.name),
        remedy = "use a distance smaller than the face's radius",
    )

    /**
     * The rails of a closing face: the one [kept], and the one [given] up for it, in pieces, in the order their loop
     * runs them, where a face beside the closing one [cuts] into it across that rail alone: what it cut, by the piece
     * before each cut. The two are [apart] where each runs a loop of its own. The edges [before] and [after] the given
     * rail as their loop runs it are those the face across it takes over ([handedOver]).
     */
    private class Sides(
        val kept: List<Coedge>,
        val given: List<Coedge>,
        val cuts: Map<Coedge, List<Coedge>>,
        val apart: Boolean,
        val before: List<Coedge> = emptyList(),
        val after: List<Coedge> = emptyList(),
    )

    /** The [Sides] of [face], whose rails are [along]: the two of a fillet, or one and the pieces of the other. Null where they are neither. */
    private fun sides(face: Face, along: List<Coedge>): Sides? {
        val across = { rail: Coedge -> facesOf.getValue(rail.edge).firstOrNull { it !== face } }
        val cuts = face.loops.flatMap { loop -> cutsOf(face, loop, along, across) }.toMap()
        if (cuts.isEmpty()) return Sides(along.take(1), along.drop(1), cuts, false).takeIf { along.size == 2 } ?: inPieces(face, along)
        val bySide = along.fold(emptyList<List<Coedge>>()) { found, rail ->
            val hit = found.indexOfFirst { sameSide(it.first(), rail, across) }
            if (hit < 0) found + listOf(listOf(rail)) else found.mapIndexed { i, group -> if (i == hit) group + rail else group }
        }
        val uncut = bySide.singleOrNull { side -> side.none { it in cuts } }
        val kept = uncut?.singleOrNull()?.takeIf { bySide.size == 2 } ?: return null
        val loop = face.loops.single { loop -> cuts.keys.first() in loop.coedges }.coedges
        val from = loop.indexOf(kept)
        val given = (loop.drop(from + 1) + loop.take(from + 1)).filter { it in along && it != kept }
        return Sides(listOf(kept), given, cuts, from < 0).takeIf { given.size == along.size - 1 }
            ?.let { takenOver(face, it, loop, across) }
    }

    /**
     * The [sides] of [face], or, where they are apart and the gaps cut into the given one all end past where the two will
     * meet, those that are no cuts into it: the kept one's face takes the whole [loop] over, gaps and all, and each piece
     * of the given side stays the edge of its own face.
     */
    private fun takenOver(face: Face, sides: Sides, loop: List<Coedge>, across: (Coedge) -> Face?): Sides {
        val kept = sides.kept.single()
        val past = sides.apart && sides.cuts.values.all { pastTheEdge(face, it, sides.given.first(), kept, across) }
        return if (past) Sides(loop, listOf(kept), emptyMap(), true) else sides
    }

    /**
     * Whether a [cut] into [face] across its rail [given] runs on past the edge the faces either side of [face] meet in
     * once it closes: a corner within the cut has no place on the face across [given], on that rail's side of the face
     * across [kept]. Teeth cut through a rim into the round under it, down to where the round ends, do so: the gaps
     * between them end on the face under the round, which then goes on up to the rim, round every gap.
     */
    private fun pastTheEdge(face: Face, cut: List<Coedge>, given: Coedge, kept: Coedge, across: (Coedge) -> Face?): Boolean {
        val (wall, under) = (across(given) ?: return false) to (across(kept) ?: return false)
        val side = under.surface.signedDistance(given.edge.midpoint)
        return cut.zipWithNext().any { (before, _) ->
            val corner = before.endVertex
            val others = body.facesAt.getValue(corner).filter { it !== face }.map { it.surface }
            val at = meetingSteps(others + wall.surface, corner.position, MEETING_STEPS)
            val there = at.isFinite && (others + wall.surface).all { abs(it.signedDistance(at)) <= within }
            !there || under.surface.signedDistance(at) * side < 0.0
        }
    }

    /**
     * The [Sides] of [face] whose one rail runs on one side and whose other runs in pieces, end to end, on the other,
     * as a fillet a file laid along an edge it had parted. Only a change of wall or a branching vertex needs each of
     * the pieces. A split within one wall would leave a corner the new end can pass.
     */
    private fun inPieces(face: Face, along: List<Coedge>): Sides? {
        val loop = face.loops.singleOrNull()?.coedges.orEmpty()
        val first = loop.indexOfFirst { it !in along }
        val turned = if (first < 0) emptyList() else loop.drop(first) + loop.take(first)
        val runs = turned.fold(listOf(emptyList<Coedge>())) { runs, coedge ->
            when {
                coedge in along -> runs.dropLast(1) + listOf(runs.last() + coedge)
                runs.last().isEmpty() -> runs
                else -> runs + listOf(emptyList())
            }
        }.filter { it.isNotEmpty() }
        val (one, pieces) = runs.partition { it.size == 1 }
        if (runs.size != 2 || one.size != 1 || pieces.size != 1) return null
        val split = pieces.single()
        val plain = one.single()
        val side = facesOf.getValue(split.first().edge).singleOrNull { it !== face }
        val continuous = side != null && side !in closing &&
            split.all { facesOf.getValue(it.edge).singleOrNull { other -> other !== face } === side } &&
            split.dropLast(1).all { body.edgesEnding(it.endVertex).size == 2 }
        return if (continuous) Sides(plain, split, emptyMap(), false) else Sides(split, plain, emptyMap(), false)
    }

    private fun sameSide(a: Coedge, b: Coedge, across: (Coedge) -> Face?): Boolean {
        val (first, second) = (across(a) ?: return false) to (across(b) ?: return false)
        if (first === second) return true
        return coincident(first, second, Tolerance(within, SMOOTH)) &&
            (first.normalAt(b.edge.midpoint) dot second.normalAt(b.edge.midpoint)) > 0.0
    }

    /**
     * What a face beside cut into the closing one in [loop], by the rail before each cut: a stretch of the loop that is
     * no rail, between two rails on the one face (or two coincident pieces of one wall separated by a staying cut), or
     * from a rail round to itself. What lies between rails on two faces is the closing face's end.
     */
    private fun cutsOf(face: Face, loop: Loop, along: List<Coedge>, across: (Coedge) -> Face?): List<Pair<Coedge, List<Coedge>>> {
        val uses = loop.coedges
        val rails = uses.indices.filter { uses[it] in along }
        return (rails + rails.take(1).map { it + uses.size }).zipWithNext().mapNotNull { (before, after) ->
            val stretch = (before + 1 until after).map { uses[it % uses.size] }
            val (first, second) = uses[before] to uses[after % uses.size]
            val sameFace = across(first) === across(second)
            val mergedCut = !sameFace && sameSide(first, second, across) &&
                stretch.all { coedge -> facesOf.getValue(coedge.edge).none { it !== face && it in closing } }
            (first to stretch).takeIf { stretch.isNotEmpty() && (sameFace || mergedCut) }
        }
    }

    companion object {
        /** How far apart two unit normals may be along an edge for its faces to run smoothly into each other. */
        const val SMOOTH = 1e-4

        /** How far apart the normals at two rails on one side of a face's section may be. */
        const val SIDE = 1e-6

        /** The places of its section a face that is two fillets in one has rails at. */
        const val DOUBLE = 3
    }
}

/**
 * [faces] with the side between the two fillets of each face that closed as two in one put back: each face on that side
 * had a rail of the closed face, kept in its loops as it was, one of [between]; it goes on from there round the closed
 * face's own loop, along the rails and ends of it that stay, and by any further rail of the side on round the loop of
 * the face that had that one. Faces of the side so joined are one face, under the first's name and answering to all
 * of theirs. An edge of the closed face that is [shrunk] is no part of it; one that stays is [standing] between its
 * corners now.
 */
private class SidesBetween(
    private val faces: List<Face>,
    private val between: Map<Edge, Face>,
    private val crossed: RibRun,
    private val shrunk: Set<Edge>,
    private val standing: (Edge) -> Edge,
) {
    /** A place in a loop: of a face that stays, one of [loops], or of the face that closed, one of [closed]. */
    private data class At(val loop: Int, val index: Int, val closed: Boolean)

    private val loops: List<Pair<Face, List<Coedge>>> = faces.flatMap { face -> face.loops.map { face to it.coedges } }

    private val closed: List<List<Coedge>> = (between.values + crossed.faces).distinct().map { it.loops.single().coedges }

    /** Where the side goes on from an end one full round shares with the next: that end in the other's loop, by loop and end. */
    private val across: Map<Pair<Int, Edge>, At> = closed.flatMapIndexed { loop, uses ->
        uses.filter { it.edge in crossed.edges }.mapNotNull { use ->
            closed.indices.firstOrNull { it != loop && closed[it].any { other -> other.edge === use.edge } }?.let { other ->
                (loop to use.edge) to At(other, closed[other].indexOfFirst { it.edge === use.edge }, true)
            }
        }
    }.toMap()

    /** Where each rail given up is held: in the loop of the side's face that had it, and in the closed face's. */
    private val held: Map<Edge, Pair<At, At>> = loops.flatMapIndexed { loop, (_, uses) ->
        uses.indices.filter { uses[it].edge in between }.map { index ->
            val edge = uses[index].edge
            val of = closed.indexOfFirst { uses -> uses.any { it.edge === edge } }
            edge to (At(loop, index, false) to At(of, closed[of].indexOfFirst { it.edge === edge }, true))
        }
    }.toMap()

    fun result(): Map<Face, Face> {
        val joined = LinkedHashMap<Face, Face>()
        fun first(face: Face): Face = generateSequence(face) { joined[it] }.last()
        val seen = LinkedHashSet<At>()
        val made = ArrayList<Pair<Face, Loop>>()
        loops.forEachIndexed { loop, (face, uses) ->
            uses.indices.map { At(loop, it, false) }.filter { uses[it.index].edge !in between }.forEach { start ->
                if (!seen.add(start)) return@forEach
                val round = generateSequence(start) { at -> next(at).takeIf { it != start } }.toList()
                seen += round
                round.filterNot { it.closed }.map { loops[it.loop].first }.distinct().forEach { other ->
                    val (a, b) = first(face) to first(other)
                    if (a !== b) joined[b] = a
                }
                made += face to Loop(round.map(::useAt))
            }
        }
        closed.indices.firstOrNull { loop -> closed[loop].indices.none { At(loop, it, true) in seen } }?.let { loop ->
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a round over a rib, in pieces, closes up with no face across the rib's top to put back there",
                listOf(closed[loop].first().edge.midpoint),
            )
        }
        val byFirst = made.groupBy({ first(it.first) }, { it.second })
        return faces.filter { first(it) === it }.mapNotNull { face ->
            val with = faces.filter { first(it) === face }
            with.firstOrNull { !onOneSide(face, it) }?.let { other ->
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "two fillets that are one face close up between ${face.name.value} and ${other.name.value}, which lie on no one surface",
                    faces = listOf(face.name, other.name),
                )
            }
            byFirst[face]?.let { loops ->
                face to Face(face.surface, face.forward, loops, face.name, with.flatMapTo(LinkedHashSet()) { it.origins })
            }
        }.toMap()
    }

    /** Whether [a] and [b] are pieces of one side: on one surface, facing the same way. */
    private fun onOneSide(a: Face, b: Face): Boolean {
        val (one, other) = a.surface to b.surface
        val same = if (one is Plane && other is Plane) {
            (one.frame.z cross other.frame.z).length <= SAME && abs((other.frame.origin - one.frame.origin) dot one.frame.z) <= SAME
        } else {
            one == other
        }
        return a === b || (same && (a.normalAt(a.edges.first().midpoint) dot b.normalAt(b.edges.first().midpoint)) > 0.0)
    }

    private fun usesOf(at: At): List<Coedge> = if (at.closed) closed[at.loop] else loops[at.loop].second

    private fun useAt(at: At): Coedge = usesOf(at)[at.index].let { if (at.closed) Coedge(standing(it.edge), it.forward) else it }

    private companion object {
        /** How far apart, in direction and in millimetres, two planes may lie that are one side's. */
        const val SAME = 1e-6
    }

    /** The place after [at] round the loop the side's face now has. */
    private fun next(at: At): At {
        val after = At(at.loop, (at.index + 1) % usesOf(at).size, at.closed)
        val edge = usesOf(after)[after.index].edge
        return when {
            after.closed && edge in shrunk -> next(after)
            after.closed && edge in crossed.edges -> next(across.getValue(after.loop to edge))
            // From the closed face on to the face of the side that had this rail, past it; and from that face round the closed one.
            edge in between -> next(held.getValue(edge).let { if (after.closed) it.first else it.second })
            else -> after
        }
    }
}

/**
 * [body] with each two of [closing] that are pieces of one surface, facing one way, each bounded by one loop and
 * sharing one edge, made one face across it: a fillet a file wrote in two pieces parted along its length closes to the
 * one edge it rounded, where each piece alone, with one rail, would close its seam to a point and bring its two ends
 * together. The faces closing, among them those so made.
 */
private fun joinedPieces(body: Body, closing: Set<Face>): Pair<Body, Set<Face>> {
    val pair = closing.firstNotNullOfOrNull { a ->
        closing.firstNotNullOfOrNull { b ->
            val shared = a.edges.filter { it in b.edges }
            val joinable = a !== b && a.surface == b.surface && a.forward == b.forward && a.loops.size == 1 && b.loops.size == 1
            shared.singleOrNull()?.takeIf { joinable }?.let { Triple(a, b, it) }
        }
    } ?: return body to closing
    val (a, b, seam) = pair
    // Each loop from just past the seam round to just before it: one runs the seam's way and the other back.
    val past = { face: Face ->
        val coedges = face.loops.single().coedges
        val at = coedges.indexOfFirst { it.edge === seam }
        coedges.indices.map { coedges[(at + 1 + it) % coedges.size] }.dropLast(1)
    }
    val one = Face(a.surface, a.forward, listOf(Loop(past(a) + past(b))), a.name, a.origins + b.origins)
    val faces = body.faces.filter { it !== a && it !== b } + one
    return joinedPieces(Body(faces, null), closing - setOf(a, b) + one)
}

/**
 * [body] with each corner where a face that stays touches a closing cylinder of [closing] at that corner alone, running
 * smoothly into it there, parted in two, with an edge of no length along the cylinder's axis between the two on both
 * faces: as the side between two fillets that are one face, a rib exactly as wide as both, comes to a point at the
 * rib's end. The faces round the corner from the cylinder to the face that touches it go to one, the rest to the
 * other, so that the side, once put back over the rib, ends across it there. The body, and the edges made.
 */
private fun partedAtTouches(body: Body, closing: Set<Face>, rail: (Face, Edge, Map<Edge, List<Face>>) -> Boolean): Parted {
    val touch = touchIn(body, closing, rail) ?: return Parted(body, closing, emptySet(), emptyMap())
    val corner = touch.into.endVertex
    val (one, other) = Vertex(corner.position) to Vertex(corner.position)
    val moved = body.edgesEnding(corner).associateWith { edge ->
        val to = if (edge in touch.first) one else other
        Edge(
            edge.curve,
            edge.start,
            edge.end,
            if (edge.startVertex ===
                corner
            ) {
                to
            } else {
                edge.startVertex
            },
            if (edge.endVertex === corner) to else edge.endVertex,
        )
    }
    val nothing = Edge(Line(corner.position, touch.along), 0.0, 0.0, one, other)
    val faces = body.faces.map { face ->
        face.withLoops(
            face.loops.map { loop ->
                Loop(
                    loop.coedges.flatMap { use ->
                        val made = Coedge(moved[use.edge] ?: use.edge, use.forward)
                        when {
                            face === touch.round && use === touch.into -> listOf(made, Coedge(nothing, true))
                            face === touch.side && made.endVertex === other -> listOf(made, Coedge(nothing, false))
                            else -> listOf(made)
                        }
                    },
                )
            },
        )
    }
    // Both faces take the edge once, the touching face round the other way: else the corner is not parted.
    if (faces.sumOf { face -> face.loops.sumOf { loop -> loop.coedges.count { it.edge === nothing } } } != 2) {
        return Parted(body, closing, emptySet(), emptyMap())
    }
    val now = body.faces.zip(faces).toMap()
    val was = moved.entries.associate { (old, new) -> new to old }
    val rest = partedAtTouches(Body(faces, null), closing.mapTo(LinkedHashSet()) { now.getValue(it) }) { face, edge, facesOf ->
        rail(face, was[edge] ?: edge, facesOf)
    }
    return Parted(rest.body, rest.closing, rest.made + nothing, was + rest.was.mapValues { (_, old) -> was[old] ?: old })
}

/**
 * The first corner of [body] where a face that stays touches a closing face of [closing] alone, smoothly, at the crest
 * of a full round: a face that runs along its crest elsewhere, or square to the round's two walls ([fullRound]).
 */
private fun touchIn(body: Body, closing: Set<Face>, rail: (Face, Edge, Map<Edge, List<Face>>) -> Boolean): Touch? {
    val facesAt = facesAtVertices(body)
    val facesOf = facesOfEdges(body)
    return closing.asSequence().filter { it.loops.size == 1 }.flatMap { round ->
        val walls = round.edges.filter { rail(round, it, facesOf) }.map { round.normalAtMiddleOf(it) }
            .fold(emptyList<Vec3>()) { found, at -> if (found.any { it.distanceTo(at) <= TOUCH }) found else found + at }
        round.loops.single().coedges.asSequence().mapNotNull { into ->
            val corner = into.endVertex
            val crest = round.normalAt(corner.position)
            // Touching where a wall runs into it is a wall going on, not the side across the rib's top.
            val onCrest = { side: Face ->
                walls.none { wall -> wall.distanceTo(crest) <= TOUCH && walls.any { (it dot wall) < OPPOSITE - 1.0 } } &&
                    (side.edges.any { it in round.edges } || fullRound(walls + crest))
            }
            val atCorner = { edge: Edge -> edge.startVertex === corner || edge.endVertex === corner }
            facesAt.getValue(corner).firstOrNull { side ->
                side !in closing && side.edges.none { it in round.edges && atCorner(it) } &&
                    side.normalAt(corner.position).distanceTo(crest) <= TOUCH && onCrest(side)
            }?.let { side ->
                val along = walls.minByOrNull { abs(it dot crest) }?.let { (crest cross it).normalized() } ?: return@mapNotNull null
                aroundTo(facesOf, round, into.edge, corner, side)?.let { Touch(round, side, into, it, along) }
            }
        }
    }.firstOrNull()
}

/** A body with corners parted ([partedAtTouches]): its faces [closing], the edges of no length [made], and the edge each new one [was]. */
private class Parted(val body: Body, val closing: Set<Face>, val made: Set<Edge>, val was: Map<Edge, Edge>)

/** A closing [round] whose loop runs [into] a corner, touched there by [side] alone; the edges at the corner [first] from [into] round to [side]. */
private class Touch(val round: Face, val side: Face, val into: Coedge, val first: Set<Edge>, val along: Vec3)

/** The edges at [corner] from [edge], an edge of [round], round past each face to [side]; null where that way comes back to [round] first. */
private fun aroundTo(facesOf: Map<Edge, List<Face>>, round: Face, edge: Edge, corner: Vertex, side: Face): Set<Edge>? {
    val passed = generateSequence(edge to round) { (along, face) ->
        val next =
            facesOf.getValue(along).singleOrNull { it !== face }?.takeIf { it !== round && it !== side } ?: return@generateSequence null
        next.edges.singleOrNull { it !== along && (it.startVertex === corner || it.endVertex === corner) }?.let { it to next }
    }.take(facesOf.size).toList()
    val (last, at) = passed.last()
    return passed.mapTo(LinkedHashSet()) { it.first }.takeIf { facesOf.getValue(last).any { it === side && it !== at } }
}

/** How far apart the normals of a face and a round it touches at a corner may lie. */
private const val TOUCH = 1e-4

/**
 * Whether [normals], those of a face's rails, are those of a full round over a rib exactly as wide as it: at two
 * opposite places, on the rib's walls, and at most one more, where the side across the rib's top touches it.
 */
private fun fullRound(normals: List<Vec3>): Boolean {
    val places = grouped(normals)
    val walls = places.filter { place -> places.any { (it dot place) < OPPOSITE - 1.0 } }
    return walls.size == 2 && places.size - walls.size <= 1
}

/** [normals], one for each place they lie at as nearly as a file lays a full round's rails. */
private fun grouped(normals: List<Vec3>): List<Vec3> =
    normals.fold(emptyList()) { found, at -> if (found.any { it.distanceTo(at) <= LOOSE }) found else found + at }

/** The ends of a closing face between two of its rails, [before] and [after] them, as its loop runs. */
private class EndStretch(val before: Coedge, val ends: List<Coedge>, val after: Coedge)

/** Each run of [loop]'s edges that are not [along] it, with the rails either side. */
private fun stretchesOf(loop: List<Coedge>, along: List<Coedge>): List<EndStretch> {
    val first = loop.indexOfFirst { it in along }.takeIf { it >= 0 } ?: return emptyList()
    val turned = loop.drop(first) + loop.take(first)
    return (turned.indices.filter { turned[it] in along } + turned.size).zipWithNext().filter { (a, b) -> b - a > 1 }
        .map { (a, b) -> EndStretch(turned[a], turned.subList(a + 1, b), turned[b % turned.size]) }
}

/** Whether [face], closing up, runs smoothly along [edge] into a face that stays, as [facesOf] tells them. */
internal fun smoothInto(facesOf: Map<Edge, List<Face>>, closing: Set<Face>, face: Face, edge: Edge): Boolean {
    val other = facesOf.getValue(edge).firstOrNull { it !== face } ?: return false
    val at = edge.midpoint
    return other !in closing && face.normalAt(at).distanceTo(other.normalAt(at)) <= Collapse.SMOOTH
}

/** The ends [edges] full rounds of one run share, and the closed [faces] that share them. */
private class RibRun(val edges: Set<Edge>, val faces: List<Face>)

/** How near to -1 the cosine between a full round's wall normals comes. */
private const val OPPOSITE = 1e-4

/** How far apart the normals of a full round's rails at one place may lie, as nearly as a file lays them. */
private const val LOOSE = 1e-4
