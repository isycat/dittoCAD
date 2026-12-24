package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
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
 * A round that crosses two others at a bend, as an inside fillet running round the outside fillets of a rib's two edges:
 * the ball leaves the wall on its one side for that wall's round, and the wall on its other side for that one's. Where
 * the two rounds are of one size it leaves both walls at once, and one face ends at the other. Once one of them is
 * resized it leaves one wall before the other, and between the two places it rolls on the one's round and the other
 * wall: a face of its own, made here, where the body had none.
 */
internal class CrossedRounds(
    private val body: Body,
    private val move: ShiftMove,
    private val roundOf: (Face) -> Round?,
    private val tolerance: Tolerance,
) {
    /** The body with the faces the ball rolls between made beside the crossed rounds, those rounds, and where they all end. */
    class Parted(val body: Body, val anew: List<RoundAnew>, val sections: RoundSections.Index)

    /** A crossed round's [end] on the round it runs on from, and the round and wall on either side there. */
    private class End(val crossed: Face, val end: Edge, val along: Face, val sides: List<Side>, val running: Map<Vertex, Face>)

    /** The [corner] where [round] runs into [wall], the ball's face [along] touching the wall up to it. */
    private class Side(val corner: Vertex, val round: Face, val wall: Face, val rail: Edge, val seam: Edge, val across: Edge)

    /** Where the ball, its [centre] on its middle line, leaves a wall for its round, at [foot]. */
    private class Leaving(val side: Side, val foot: Vec3, val centre: Vec3)

    fun parted(crossed: List<Face>): Parted {
        val placed = RoundSections.Index(crossed.flatMap(::looseRails).toMap(), crossed.flatMap(::tips).toMap())
        return crossed.flatMap(::ends).fold(Parted(body, emptyList(), placed)) { parted, end -> part(parted, end) }
    }

    /** The edges [crossed] runs along a side on that a file fitted too loosely to be read as smooth: the lines it now touches those sides along. */
    private fun looseRails(crossed: Face): List<Pair<Edge, Curve>> {
        val between = roundOf(crossed)?.sides ?: return emptyList()
        return crossed.edges.mapNotNull { edge ->
            val side = body.facesOn(edge).first { it !== crossed }
            val loose = (side.name in between.first || side.name in between.second) && !smoothAlong(edge, crossed, side, tolerance)
            if (loose) edge to line(edge, crossed, side) else null
        }
    }

    /**
     * The corners of a crossed round where one it lies along runs into a wall smoothly and it does not: the point it runs
     * out at, where both rounds it lies between leave one wall, or the corner of an end cut by that wall. Each lies where
     * the two lines that round is touched along there cross.
     */
    private fun tips(crossed: Face): List<Pair<Vertex, Vec3>> {
        val between = roundOf(crossed)?.sides ?: return emptyList()
        val along = crossed.edges.associateBy { edge -> body.facesOn(edge).first { it !== crossed } }
            .filterKeys { it.name in between.first || it.name in between.second }
        return crossed.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().mapNotNull { corner ->
            val faces = body.facesAt.getValue(corner)
            val wall = faces.singleOrNull { it !== crossed && it !in along } ?: return@mapNotNull null
            along.filterKeys { it in faces }.firstNotNullOfOrNull { (round, rail) ->
                body.edgesEnding(corner).singleOrNull { edge -> body.facesOn(edge).let { round in it && wall in it } }
                    ?.takeIf { smoothAlong(it, round, wall, tolerance) && !runsOnInto(crossed, wall) }
                    ?.let { corner to curvesCrossing(line(rail, crossed, round), line(it, round, wall), corner.position) }
            }
        }
    }

    /** Whether [crossed] runs on smoothly into [other] at an end of its own. */
    private fun runsOnInto(crossed: Face, other: Face): Boolean =
        crossed.edges.any { edge -> other in body.facesOn(edge) && smoothAlong(edge, crossed, other, tolerance) }

    private fun ends(crossed: Face): List<End> {
        val between = roundOf(crossed)?.sides ?: return emptyList()
        val lengthwise = between.first + between.second
        return crossed.edges.mapNotNull { edge ->
            val along = body.facesOn(edge).firstOrNull { it !== crossed && it.name !in lengthwise } ?: return@mapNotNull null
            if (!smoothAlong(edge, crossed, along, tolerance) || laidOver(along, crossed, roundOf)) return@mapNotNull null
            // Where the ball rolls on one of the two rounds either side of the end already, it leaves no wall there.
            val (running, leaving) = listOf(edge.startVertex, edge.endVertex).partition { body.facesAt.getValue(it).size == CORNER_FACES }
            val rolledOn = running.associateWith { corner -> runningOn(corner, crossed, along) }
            End(crossed, edge, along, leaving.map { side(it, crossed, along) }, rolledOn)
        }
    }

    private fun runningOn(corner: Vertex, crossed: Face, along: Face): Face =
        body.facesAt.getValue(corner).single { it !== crossed && it !== along }

    private fun side(corner: Vertex, crossed: Face, along: Face): Side {
        val (rounds, walls) = body.facesAt.getValue(corner).filter { it !== crossed && it !== along }
            .partition { crossed in body.facesBeside(it) }
        val (round, wall) = rounds.singleOrNull() to walls.singleOrNull()
        if (round == null || wall == null) notCrossed(crossed, corner.position)
        val between = { a: Face, b: Face ->
            body.edgesEnding(corner).singleOrNull { edge -> body.facesOn(edge).let { a in it && b in it } }
                ?: notCrossed(crossed, corner.position)
        }
        return Side(corner, round, wall, between(along, wall), between(round, wall), between(crossed, round))
    }

    private fun part(parted: Parted, end: End): Parted {
        val rolled = made(end.along)
        val leaving = end.sides.map { leaving(it, rolled) }
        if (leaving.size <= 1) {
            val centre = leaving.firstOrNull()?.centre ?: notCrossed(end.crossed)
            val left = leaving.associate { it.side.corner to it.foot }
            val feet = left + end.running.mapValues { (_, round) -> on(move.surfaceOf(round), centre) }
            return Parted(parted.body, parted.anew, parted.sections + index(end.end, centre, feet))
        }
        val (one, other) = leaving
        val way = end.sides.map(::away).reduce(Vec3::plus)
        val apart = other.centre - one.centre
        if (apart.length <= tolerance.linear) {
            val feet = listOf(one, other).associate { it.side.corner to it.foot }
            return Parted(parted.body, parted.anew, parted.sections + index(end.end, one.centre, feet))
        }
        val (first, last) = if ((apart dot way) > 0.0) one to other else other to one
        return Splitting(parted, end, first, last).result()
    }

    /** The way the crossed round leaves [side]'s corner. */
    private fun away(side: Side): Vec3 = side.across.let { edge ->
        val (t, way) = if (edge.startVertex === side.corner) edge.start to 1.0 else edge.end to -1.0
        edge.curve.derivative(t).normalized() * way
    }

    /** Where the ball of [rolled] leaves [side]'s wall: where the line it touches the wall along crosses the one the round there does. */
    private fun leaving(side: Side, rolled: RoundAnew.Made): Leaving {
        val wall = move.surfaceOf(side.wall)
        val mine = rolled.touching(side.rail, side.wall, wall)
        val foot = curvesCrossing(mine, seam(side), side.corner.position)
        return Leaving(side, foot, centre(rolled, wall, foot))
    }

    /** The middle of the ball of [rolled] where it touches [wall] at [foot], a point of the line it touches it along. */
    private fun centre(rolled: RoundAnew.Made, wall: Surface, foot: Vec3): Vec3 {
        val spine = checkNotNull(rolled.spine) { "a rolled round has a middle line" }
        return spine.point(ContactCurve(spine, wall).parameter(foot))
    }

    /** [face] as the move makes it, or, where it stays, as the round it is. */
    private fun made(face: Face): RoundAnew.Made = move.madeOf(face) ?: run {
        val sides = roundOf(face)?.sides ?: notCrossed(face)
        move.madeBeside(RolledRound(face, sides.first.map(::called) to sides.second.map(::called), tolerance))
    }

    /** The line [side]'s round and wall run into each other along, where the move leaves them. */
    private fun seam(side: Side): Curve = line(side.seam, side.round, side.wall)

    /** The line [one] and [other] run into each other along at [edge], where the move leaves them. */
    private fun line(edge: Edge, one: Face, other: Face): Curve {
        val stays = listOf(one, other).all { move.madeOf(it) == null }
        return if (stays) edge.curve else move.smooth(edge, one, other, edge.startVertex.position, edge.endVertex.position) ?: edge.curve
    }

    private fun called(name: FaceName): Face = checkNotNull(body.facesCalled(name).lastOrNull()) { "a round's side is a face" }

    private fun index(edge: Edge, centre: Vec3, feet: Map<Vertex, Vec3>): RoundSections.Index {
        val arc = arc(centre, feet.getValue(edge.startVertex), feet.getValue(edge.endVertex))
        return RoundSections.Index(listOf(RoundSections.Section(edge, arc, feet)))
    }

    private fun arc(centre: Vec3, from: Vec3, to: Vec3): Circle {
        val x = (from - centre).normalized()
        val z = (x cross (to - centre)).normalized()
        return Circle(Frame(centre, x, z cross x), from.distanceTo(centre))
    }

    /** Where the ball round [centre] touches [surface]. */
    private fun on(surface: Surface, centre: Vec3): Vec3 = centre - surface.gradient(centre) * surface.signedDistance(centre)

    private fun notCrossed(face: Face, at: Vec3 = face.edges.first().midpoint): Nothing =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "a round that crosses others is not resized beside them yet", listOf(at), listOf(face.name))

    /** The face the ball rolls between [first], the wall it leaves first, and [last], put between a crossed round and its end. */
    private inner class Splitting(private val parted: Parted, private val end: End, private val first: Leaving, private val last: Leaving) {
        private val whole = parted.body

        private fun now(face: Face): Face = checkNotNull(whole.facesCalled(face.name).lastOrNull()) { "a face beside a crossed round" }

        private fun edgeAt(corner: Vertex, a: Face, b: Face): Edge =
            whole.edgesEnding(corner).single { edge -> whole.facesOn(edge).let { now(a) in it && now(b) in it } }

        fun result(): Parted {
            val section = edgeAt(first.side.corner, end.crossed, end.along)
            val across = edgeAt(first.side.corner, end.crossed, first.side.round)
            val rail = edgeAt(last.side.corner, end.along, last.side.wall)
            val (beside, acrossRest) = cutFrom(across, first.side.corner)
            // The rail's piece at the corner runs along the wall, under the new face.
            val (under, railRest) = cutFrom(rail, last.side.corner)
            val toFace = farEnd(beside, first.side.corner)
            val toWall = farEnd(under, last.side.corner)
            val entering = reEnded(section, last.side.corner, toWall)
            val leaving = reEnded(section, first.side.corner, toFace)
            val name = FaceName("${end.crossed.name.value}#${parted.anew.size + 1}")
            val crossed = now(end.crossed)
            val uses = listOf(
                use(now(first.side.round), across) to beside,
                use(crossed, section) to leaving,
                use(now(last.side.wall), rail) to under,
                use(now(end.along), section) to entering,
            ).map { (forward, edge) -> Coedge(edge, !forward) }
            val face = Face(crossed.surface, crossed.forward, listOf(Loop(chained(uses, crossed))), name)
            val changes = mapOf(
                across to listOf(beside, acrossRest),
                rail to listOf(under, railRest),
            )
            val replaced = listOf(first.side.round, end.crossed, end.along, last.side.wall).distinct().associate { was ->
                val known = now(was)
                val ends = section to (entering to leaving)
                known to listOf(known.withLoops(known.loops.map { loop -> Loop(loop.coedges.flatMap { swapped(it, was, ends, changes) }) }))
            }
            val laid = carriedBody(whole, replaced, listOf(face))
            val rolled = RolledRound(face, listOf(first.side.round) to listOf(last.side.wall), tolerance, move.resizedTo(end.crossed))
            val made = move.madeBeside(rolled)
            val wall = move.surfaceOf(last.side.wall)
            val round = move.surfaceOf(first.side.round)
            // The ball only touches the wall and the round it rolls on, along lines no search for a crossing finds.
            val (entry, corner) = on(wall, first.centre) to last.side.corner
            val onWall = made.touching(chord(under, corner, last.foot, entry), last.side.wall, wall)
            val foot = curvesCrossing(onWall, seam(last.side), last.foot)
            val centre = centre(made, wall, foot)
            val onRound = made.touching(chord(beside, first.side.corner, first.foot, on(round, centre)), first.side.round, round)
            val sections = index(entering, first.centre, mapOf(first.side.corner to first.foot, toWall to on(wall, first.centre))) +
                index(leaving, centre, mapOf(last.side.corner to foot, toFace to on(round, centre))) +
                RoundSections.Index(mapOf(under to onWall, beside to onRound), emptyMap())
            return Parted(laid, parted.anew + rolled, parted.sections + sections)
        }

        /** The straight edge between where [edge]'s end at [corner] now lies, [here], and its other end, [there], running its way. */
        private fun chord(edge: Edge, corner: Vertex, here: Vec3, there: Vec3): Edge {
            val (from, to) = if (edge.startVertex === corner) here to there else there to here
            return Edge(Line(from, (to - from).normalized()), 0.0, from.distanceTo(to), edge.startVertex, edge.endVertex)
        }

        private fun farEnd(edge: Edge, corner: Vertex): Vertex = if (edge.startVertex === corner) edge.endVertex else edge.startVertex

        private fun reEnded(edge: Edge, was: Vertex, now: Vertex): Edge {
            val (first, last) = listOf(edge.startVertex, edge.endVertex).map { if (it === was) now else it }
            return Edge(edge.curve, edge.start, edge.end, first, last)
        }

        /** Whether [face] runs along [edge] its way. */
        private fun use(face: Face, edge: Edge): Boolean = face.loops.flatMap { it.coedges }.first { it.edge === edge }.forward

        /** [uses], each following on the last. */
        private fun chained(uses: List<Coedge>, of: Face): List<Coedge> = generateSequence(listOf(uses.first())) { run ->
            uses.firstOrNull { it.startVertex === run.last().endVertex && it !in run }?.let { run + it }
        }.last().also { if (it.size != uses.size) notCrossed(of) }

        private fun swapped(use: Coedge, face: Face, section: Pair<Edge, Pair<Edge, Edge>>, changes: Map<Edge, List<Edge>>): List<Coedge> {
            val (was, ends) = section
            if (use.edge === was) return listOf(Coedge(if (face === end.along) ends.first else ends.second, use.forward))
            val pieces = changes[use.edge] ?: listOf(use.edge)
            // The crossed round and the round it runs on from keep the rest alone: the new face has the piece at the corner.
            val run = (if (face === end.crossed || face === end.along) pieces.takeLast(1) else pieces).map { Coedge(it, use.forward) }
            return if (run.first().endVertex === run.last().startVertex) run else run.asReversed()
        }
    }

    companion object {
        /**
         * The rounds of [made], and those a crossed one among them runs on from, where a file wrote them as B-splines: the
         * ball leaves such a round past where the file ended it. The rounds rolled along one of these follow it, by [following].
         */
        fun runOn(
            made: List<Round>,
            crossed: (Round) -> Boolean,
            beside: (Round) -> List<Round>,
            following: (List<Round>) -> List<Round>,
        ): List<Round> = generateSequence(made to made) { (known, fresh) ->
            val names = known.mapTo(LinkedHashSet()) { it.face }
            val more = fresh.filter(crossed).flatMap(beside).filter { it.face !in names }.distinctBy { it.face }
            if (more.isEmpty()) null else following(known + more).let { all -> all to all.filter { it.face !in names } }
        }.last().first

        /** Whether [other] is a round rolled along [face], as a smaller one that fades out over its end: the ball of [face] runs on into none there. */
        private fun laidOver(other: Face, face: Face, roundOf: (Face) -> Round?): Boolean =
            roundOf(other)?.let { face.name in it.sides.first || face.name in it.sides.second } == true

        /** Whether [face] is a round with four edges that runs smoothly into another round at either end and is rolled along one more. */
        fun crosses(face: Face, body: Body, roundOf: (Face) -> Round?, tolerance: Tolerance): Boolean {
            val sides = roundOf(face)?.sides ?: return false
            val across = face.edges.map { edge -> edge to (body.facesOn(edge).firstOrNull { it !== face } ?: return false) }
            if (across.map { it.second }.distinct().size != face.edges.size) return false
            val (along, ends) = across.map { it.second }.partition { it.name in sides.first || it.name in sides.second }
            val (smooth, cut) = across.filter {
                it.second in ends && !laidOver(it.second, face, roundOf)
            }.partition { (edge, other) -> smoothAlong(edge, face, other, tolerance) }
            return along.size == 2 && ends.size <= 2 && along.any { roundOf(it) != null } && smooth.isNotEmpty() &&
                smooth.all { roundOf(it.second) != null } && cut.size <= 1
        }
    }
}
