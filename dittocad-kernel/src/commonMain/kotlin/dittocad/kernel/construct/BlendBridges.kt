package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs

/**
 * Where two rounds of one radius that run on into each other across a section part under a move. Each runs between two
 * faces, and at either end of the section the face beside the one runs smoothly into the face beside the other: a
 * cup's upright corner round runs on, past where its two walls run up into large rounds, along the edge between those
 * rounds. A ball rolled along the first comes to where one wall runs into its large round and to where the other does
 * at one place; once a move has rolled one large round anew, at two. Between the two it rolls between the large round
 * on the one side and the wall on the other, and that stretch is a face of its own, made here: the section parts into
 * one at each place, and each corner at its ends into the two corners that stretch ends at there. Where the two places
 * are still one, the rounds still meet at the section, and nothing is made.
 *
 * [surfaces] says where each face of [body] lies once [move]d.
 */
internal class BlendBridges(
    private val body: Body,
    private val surfaces: (Face) -> Surface,
    private val move: SurfaceMove,
    private val tolerance: Tolerance,
    private val edgesAt: Map<Vertex, List<Edge>> = body.edgesAtEnds,
) {
    private val facesOf: Map<Edge, List<Face>> = facesOfEdges(body)

    /** One end of a section: its [corner], the face beside the first round there, the face beside the second, and the edge between those two. */
    private class End(val corner: Vertex, val early: Face, val late: Face, val junction: Edge)

    /**
     * A stretch made, or a section slid: the [faces] made, the corners and edges that take the place of a section's, by
     * the edge and the corner they ended at, and the edges [placed] where they now lie.
     */
    class Bridge internal constructor(
        internal val faces: List<Face>,
        internal val ends: Map<Pair<Edge, Vertex>, Vertex>,
        internal val swapped: Map<Pair<Face, Edge>, Edge>,
        internal val inserted: Map<Pair<Face, Vertex>, Edge> = emptyMap(),
        internal val placed: List<Edge> = faces.flatMap { it.edges },
        internal val gone: Face? = null,
        internal val dropped: Set<Edge> = emptySet(),
        internal val turned: Set<Pair<Face, Edge>> = emptySet(),
    ) {
        /** The corners at the ends of the section the stretch parts. */
        internal val was: Set<Vertex> get() = ends.keys.mapTo(LinkedHashSet()) { it.second }

        /** The corners the placed edges end at, placed where they now lie. */
        val corners: Set<Vertex> get() = placed.flatMap { listOf(it.startVertex, it.endVertex) }.toSet()
    }

    /** The stretches to make at [corners], each section once: none where a corner ends no such section, or its rounds still meet there. */
    fun of(corners: Collection<Vertex>): List<Bridge> = corners.flatMap { edgesAt[it].orEmpty() }.distinct()
        // A stretch's section slid, its other section slides too, though its corners still meet.
        .flatMap { section ->
            listOf(section) +
                sectionCircle(section)?.let { circle ->
                    facesOf.getValue(section).mapNotNull { across(it, section, circle.radius) }
                }.orEmpty()
        }.distinct()
        .mapNotNull { section -> tried { bridge(section) ?: slid(section) } }
        .fold(emptyList()) { kept, bridge -> if (kept.any { it.was.any(bridge.was::contains) }) kept else kept + bridge }

    /** [body] with each of [bridges] made, and the corners and edges of each, which stand where they now lie. */
    fun result(bridges: List<Bridge>): Pair<Body, Placed> {
        val edits = BridgeEdits(bridges, facesOf, ::spanned)
        val replacements = edits.replacements()
        val appended = bridges.flatMap { it.faces }
        val next = if (replacements.isEmpty() && appended.isEmpty()) body else carriedBody(body, replacements, appended)
        return next to Placed(bridges.flatMap { it.corners }.toSet(), bridges.flatMap { it.placed }.toSet())
    }

    private class BridgeEdits(
        bridges: List<Bridge>,
        private val facesOf: Map<Edge, List<Face>>,
        private val spanned: (Edge, Vertex, Vertex) -> Edge,
    ) {
        private val ends = bridges.flatMap { it.ends.entries }.associate { it.key to it.value }
        private val swapped = bridges.flatMap { it.swapped.entries }.associate { it.key to it.value }
        private val inserted = bridges.flatMap { it.inserted.entries }.associate { it.key to it.value }
        private val gone = bridges.mapNotNull { it.gone }.toSet()
        private val dropped = bridges.flatMap { it.dropped }.toSet()
        private val turned = bridges.flatMap { it.turned }.toSet()
        private val rebuilt = LinkedHashMap<Edge, Edge>()

        fun replacements(): Map<Face, List<Face>> {
            val affected = affectedFaces()
            val out = LinkedHashMap<Face, List<Face>>(affected.size + gone.size)
            gone.forEach { out[it] = emptyList() }
            for (face in affected) if (face !in gone) out[face] = listOf(rebuiltFace(face))
            return out
        }

        private fun affectedFaces(): Set<Face> {
            val affected = LinkedHashSet<Face>()
            ends.keys.forEach { (e, _) -> affected += facesOf[e].orEmpty() }
            swapped.keys.forEach { (f, _) -> affected += f }
            inserted.keys.forEach { (f, _) -> affected += f }
            dropped.forEach { e -> affected += facesOf[e].orEmpty() }
            turned.forEach { (f, _) -> affected += f }
            return affected
        }

        private fun rebuiltFace(face: Face): Face = face.withLoops(
            face.loops.map { loop ->
                Loop(
                    loop.coedges.filter { it.edge !in dropped }.flatMap { use ->
                        val now = Coedge(swapped[face to use.edge] ?: edgeOf(use.edge), use.forward != (face to use.edge) in turned)
                        val after = inserted[face to use.endVertex]?.let { edge -> Coedge(edge, edge.startVertex === now.endVertex) }
                        listOfNotNull(now, after)
                    },
                )
            },
        )

        private fun edgeOf(edge: Edge): Edge = rebuilt.getOrPut(edge) {
            val start = ends[edge to edge.startVertex]
            val end = ends[edge to edge.endVertex]
            if (start == null && end == null) edge else spanned(edge, start ?: edge.startVertex, end ?: edge.endVertex)
        }
    }

    /** [edge] run from [start] to [end] on its own curve, as near as the curve passes them: a curve its faces move off is found anew. */
    private fun spanned(edge: Edge, start: Vertex, end: Vertex): Edge {
        val curve = edge.curve
        val from = if (start === edge.startVertex) edge.start else curve.parameter(start.position)
        val to = if (end === edge.endVertex) edge.end else curve.parameter(end.position)
        val period = curve.period
        val span = if (period == null) to else from + wrapped(to - from, 0.0, period).let { if (it == 0.0) period else it }
        return Edge(curve, from, span, start, end)
    }

    /** The stretch that parts [section], between two rounds, where the ball rolled along them reaches the two places apart. */
    private fun bridge(section: Edge): Bridge? {
        val circle = sectionCircle(section) ?: return null
        val (first, second) = facesOf.getValue(section)
            .takeIf { it.size == 2 && it[0] !== it[1] && smoothAlong(section, it[0], it[1], tolerance) } ?: return null
        // The ball at the section touches all four faces beside it, each at its radius.
        val ends = listOf(section.startVertex, section.endVertex).mapNotNull { endAt(it, section, first, second) }
            .takeIf { ends -> ends.size == 2 && ends.all { touches(it.early, circle) && touches(it.late, circle) } } ?: return null
        return stretched(section, circle, first to second, ends)
    }

    /** The way along [first], a round, through the centre of [circle], [section]'s, into the round beyond it. */
    private fun wayFrom(first: Face, section: Edge, circle: Circle): Vec3? {
        val inner = first.edges.flatMap { listOf(it.startVertex, it.endVertex) }
            .filter { it !== section.startVertex && it !== section.endVertex }
        val from = inner.map { it.position }.takeIf { it.isNotEmpty() }?.reduce(Vec3::plus)?.div(inner.size.toDouble())
        return from?.let { circle.frame.z * if (((circle.frame.origin - it) dot circle.frame.z) < 0.0) -1.0 else 1.0 }
    }

    /** The stretch at [section] between the [rounds] it parts, whose [ends] are where the rounds' sides run on smoothly. */
    private fun stretched(section: Edge, circle: Circle, rounds: Pair<Face, Face>, ends: List<End>): Bridge? {
        val way = wayFrom(rounds.first, section, circle) ?: return null
        val centre = circle.frame.origin
        // Each end's line with the ball on it touching the face beside the first round at the other end: the end it
        // reaches sooner, where only that one is found, the other lying past where that face is left behind.
        val reached = ends.zip(ends.reversed()).map { (end, across) -> rolledTo(end, across.early, centre)?.let { end to it } }
        val (sooner, atFirst) = reached.filterNotNull().minByOrNull { (_, at) -> (at - centre) dot way } ?: return null
        val later = ends.single { it !== sooner }
        val other = reached.firstOrNull { it?.first === later }?.second
        // Where the ball reaches both places level, the rounds still run on into each other.
        val atSecond = later.takeIf { other == null || abs((other - atFirst) dot way) > tolerance.linear }
            ?.let { rolledTo(it, sooner.late, centre) } ?: return null
        return Stretch(section, circle, rounds, sooner to later, atFirst to atSecond).made()
    }

    /**
     * [section], between two rounds of one radius that run between three faces in all, the one face both run along and
     * one face each, moved to where the ball now touches those three: a stretch made before, run longer or shorter.
     */
    private fun slid(section: Edge): Bridge? {
        val slide = sliding(section) ?: return null
        val (first, second) = slide.rounds
        val reached = listOf(first, second).firstNotNullOfOrNull { round ->
            across(round, section, slide.radius)?.takeIf { other -> reaches(slide, other) }?.let { round to it }
        }
        return when {
            reached == null -> Bridge(
                emptyList(),
                slide.endsAt(),
                listOf(first, second).associate { (it to section) to slide.arc },
                placed = listOf(slide.arc),
            )
            slide.now.distanceTo(farOf(reached.second)) <= tolerance.linear -> closed(reached.first, section, reached.second)
            // Past the stretch's other end the ball would open a stretch the other way: not built yet.
            else -> null
        }
    }

    /** A section slid: the [rounds] either side, the ball's centre [was] and [now], and the section's corners' [feet] now. */
    private inner class Slide(
        val section: Edge,
        val rounds: Pair<Face, Face>,
        val was: Vec3,
        val now: Vec3,
        val feet: Map<Vertex, Vertex>,
        val radius: Double,
    ) {
        val arc: Edge = feet.getValue(section.startVertex).let { start ->
            val end = feet.getValue(section.endVertex)
            val x = (start.position - now).normalized()
            val z = (x cross (end.position - now)).normalized()
            val turned = Circle(Frame(now, x, z cross x), radius)
            Edge(turned, 0.0, turned.parameter(end.position).let { if (it <= 0.0) it + TURN else it }, start, end)
        }

        /** Where each edge at the section's corners, the section's own left out, now ends. */
        fun endsAt(): Map<Pair<Edge, Vertex>, Vertex> = feet.flatMap { (corner, foot) ->
            edgesAt.getValue(corner).filter { it !== section }.map { (it to corner) to foot }
        }.toMap()
    }

    /** Where [section] slides to, where it does: see [slid]. */
    private fun sliding(section: Edge): Slide? {
        val circle = sectionCircle(section) ?: return null
        val (first, second) = facesOf.getValue(section)
            .takeIf { it.size == 2 && it[0] !== it[1] && smoothAlong(section, it[0], it[1], tolerance) } ?: return null
        val run =
            listOf(section.startVertex, section.endVertex).mapNotNull { endAt(it, section, first, second) }.singleOrNull() ?: return null
        val (lone, along) = (if (run.corner === section.startVertex) section.endVertex else section.startVertex).let { lone ->
            (edgesAt.getValue(lone).flatMap(facesOf::getValue).distinct() - setOf(first, second)).singleOrNull()
                ?.takeIf { face -> listOf(face, run.early, run.late).all { touches(it, circle) } }?.let { lone to it }
        } ?: return null
        val was = circle.frame.origin
        val now = rolledTo(run, along, was)?.takeIf { it.distanceTo(was) > tolerance.linear } ?: return null
        val foot = { face: Face -> surfaces(face).let { on -> Vertex(now - on.gradient(now) * on.signedDistance(now)) } }
        val feet = mapOf(run.corner to foot(run.early), lone to foot(along))
        // Rounds that keep their radius only: a move that sets faces off grows or shrinks the ball as well.
        return Slide(section, first to second, was, now, feet, circle.radius).takeIf { onRounds(feet.values, listOf(first, second)) }
    }

    /** The other section of [round], a stretch, than [section]: an edge it runs smoothly into another round of its radius along. */
    private fun across(round: Face, section: Edge, radius: Double): Edge? = round.edges.firstOrNull { edge ->
        edge !== section && sectionCircle(edge)?.let { abs(it.radius - radius) <= FIT } == true &&
            facesOf.getValue(edge).let { it.size == 2 && smoothAlong(edge, it[0], it[1], tolerance) }
    }

    /** Where the ball's centre at [section] now lies: slid, or where it was. */
    private fun farOf(section: Edge): Vec3 = sliding(section)?.now ?: checkNotNull(sectionCircle(section)).frame.origin

    /** Whether [slide] comes to [other], its stretch's other section, where that now lies, or passes it. */
    private fun reaches(slide: Slide, other: Edge): Boolean {
        val far = farOf(other)
        return ((slide.now - slide.was) dot (far - slide.was)) > 0.0 &&
            slide.now.distanceTo(slide.was) >= far.distanceTo(slide.was) - tolerance.linear
    }

    /**
     * [round], a stretch rolled shut: gone, with the edges along it, and the round across [section] from it meeting the
     * round across [other] at [other], slid where it slides, each corner of [section] going to the corner of [other]
     * on the same face beside.
     */
    private fun closed(round: Face, section: Edge, other: Edge): Bridge {
        val near = facesOf.getValue(section).single { it !== round }
        val far = facesOf.getValue(other).single { it !== round }
        val moved = sliding(other)
        val met = moved?.arc ?: other
        val besideOf = { corner: Vertex, rounds: Set<Face> -> edgesAt.getValue(corner).flatMap(facesOf::getValue).toSet() - rounds }
        val goes = listOf(section.startVertex, section.endVertex).associateWith { corner ->
            listOf(other.startVertex, other.endVertex).single { to ->
                besideOf(corner, setOf(round, near)).any(besideOf(to, setOf(round, far))::contains)
            }.let { moved?.feet?.get(it) ?: it }
        }
        val along = round.edges.filter { it !== section && it !== other }.toSet()
        val farForward = far.loops.flatMap { it.coedges }.first { it.edge === other }.forward
        val nearForward = near.loops.flatMap { it.coedges }.first { it.edge === section }.forward
        val atNear = goes.flatMap { (corner, to) ->
            edgesAt.getValue(corner).filter { it !== section && it !in along }.map {
                (it to corner) to
                    to
            }
        }
        val atFar = moved?.endsAt().orEmpty().filterKeys { (edge, _) -> edge !in along }
        return Bridge(
            emptyList(),
            atNear.toMap() + atFar,
            mapOf((near to section) to met, (far to other) to met),
            placed = listOf(met),
            gone = round,
            dropped = along,
            turned = setOf(near to section).takeIf { nearForward == farForward }.orEmpty(),
        )
    }

    /** Whether each of [corners] lies on each of [rounds] moved. */
    private fun onRounds(corners: Collection<Vertex>, rounds: List<Face>): Boolean =
        corners.all { corner -> rounds.all { abs(surfaces(it).signedDistance(corner.position)) <= tolerance.linear * ENDS } }

    /** Whether the ball in [circle], a section's, touches [face] at its radius. */
    private fun touches(face: Face, circle: Circle): Boolean =
        abs(abs(face.surface.signedDistance(circle.frame.origin)) - circle.radius) <= FIT

    /**
     * The circle [edge] runs round from its start to its end, turning the way of its parameter there, where it is an
     * arc: a circle's, or a file's curve that lies on the circle through its ends and middle. Null for any other edge.
     */
    private fun sectionCircle(edge: Edge): Circle? {
        val (a, m, b) = listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position)
        val (u, v) = (a - m) to (b - m)
        val normal = u cross v
        if (edge.isClosed || normal.length <= tolerance.linear * a.distanceTo(b)) return null
        // The circumcentre of the three points.
        val centre = m + ((v * (u dot u) - u * (v dot v)) cross normal) / (2.0 * (normal dot normal))
        val x = (a - centre).takeIf { it.length > tolerance.linear }?.normalized()
        val y = x?.let { (m - centre).let { d -> d - it * (d dot it) } }?.takeIf { it.length > tolerance.linear }?.normalized()
        if (x == null || y == null) return null
        val circle = Circle(Frame(centre, x, y), a.distanceTo(centre))
        val samples = (1 until ARC_SAMPLES).map { edge.curve.point(edge.start + (edge.end - edge.start) * it / ARC_SAMPLES) }
        return circle.takeIf {
            samples.all { p ->
                abs(p.distanceTo(centre) - circle.radius) <= FIT &&
                    abs((p - centre) dot (x cross y)) <= FIT
            }
        }
    }

    /** The end of [section] at [corner], between rounds [first] and [second]: null where four faces do not meet there, the two beside the rounds smoothly. */
    private fun endAt(corner: Vertex, section: Edge, first: Face, second: Face): End? {
        val at = edgesAt.getValue(corner).takeIf { it.size == CORNER } ?: return null
        val early = beside(first, at, section) ?: return null
        val late = beside(second, at, section) ?: return null
        val junction = at.singleOrNull { facesOf.getValue(it).toSet() == setOf(early, late) } ?: return null
        return End(corner, early, late, junction).takeIf { early !== late && smoothAlong(junction, early, late, tolerance) }
    }

    /** The curve [a] and [b], which meet smoothly along [edge], touch along once moved: its own where both stay. */
    private fun touching(edge: Edge, a: Face, b: Face): Curve = if (surfaces(a) == a.surface && surfaces(b) == b.surface) {
        edge.curve
    } else {
        move.curveCarried(edge, a, b) ?: move.smooth(edge, a, b, edge.startVertex.position, edge.endVertex.position)
            ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a blend ending where the faces it runs between meet smoothly no more is not built yet",
                listOf(edge.midpoint),
            )
    }

    /** The face across the edge of [round] other than [section], of the edges [at] a corner. */
    private fun beside(round: Face, at: List<Edge>, section: Edge): Face? = at.singleOrNull {
        it !== section &&
            round in facesOf.getValue(it)
    }
        ?.let { edge -> facesOf.getValue(edge).singleOrNull { it !== round } }

    /** How far the ball's centre, at [centre], lies off [face] moved, by the moved surface's own normal: as far as it lay off the face. */
    private fun offsetOf(face: Face, centre: Vec3): Double {
        val was = face.surface.signedDistance(centre)
        return if ((surfaces(face).gradient(centre) dot face.surface.gradient(centre)) < 0.0) -was else was
    }

    /**
     * The centre of the ball, at [end]'s faces' offsets as it lay at [centre], where rolled along the line those two
     * now touch along it touches [other] moved at its offset too: from the place nearest the section's old end, by
     * strides that double each way along the line until one passes it. Null where none does.
     */
    private fun rolledTo(end: End, other: Face, centre: Vec3): Vec3? {
        val line = touching(end.junction, end.early, end.late)
        val on = surfaces(end.early)
        val (off, otherOff) = offsetOf(end.early, centre) to offsetOf(other, centre)
        val beyond = surfaces(other)
        val ball = { t: Double -> line.point(t).let { it + on.gradient(it) * off } }
        val miss = OfNumber { t -> beyond.signedDistance(ball(t)) - otherOff }
        val start = line.parameter(end.corner.position)
        val step = SECANT / line.derivative(start).length
        val roots = listOf(step, -step).mapNotNull { first ->
            generateSequence(Triple(start, miss(start), first)) { (t, _, stride) -> Triple(t + stride, miss(t + stride), stride * 2) }
                .take(STRIDES).zipWithNext().firstOrNull { (a, b) -> a.second * b.second <= 0.0 }
                ?.let { (a, b) -> if (a.second == 0.0) a.first else monotoneRoot(miss, a.first, b.first, a.second, b.second) }
        }
        val t = roots.minByOrNull { abs(it - start) } ?: return null
        return ball(t).takeIf { abs(miss(t)) <= tolerance.linear && it.isFinite }
    }

    /**
     * The stretch between [rounds] across [section], from the [ends] the ball comes to sooner and later: it rolls between
     * the face beside the second round at the sooner end and the face beside the first round at the later, from
     * [centres], where it reached the sooner end's line, to where it reaches the later end's.
     */
    private inner class Stretch(
        private val section: Edge,
        private val circle: Circle,
        private val rounds: Pair<Face, Face>,
        private val ends: Pair<End, End>,
        private val centres: Pair<Vec3, Vec3>,
    ) {
        private val sooner = ends.first
        private val later = ends.second

        fun made(): Bridge? {
            val (onLate, onEarly) = surfaces(sooner.late) to surfaces(later.early)
            val (from, to) = centres
            val reach = from.distanceTo(to) + circle.radius * 2.0
            val region = Aabb.of(listOf(from, to)).let { Aabb(it.min - Vec3(reach, reach, reach), it.max + Vec3(reach, reach, reach)) }
            val was = circle.frame.origin
            val walls = listOf(onLate.offset(offsetOf(sooner.late, was)), onEarly.offset(offsetOf(later.early, was)))
            // The spine runs within the ends' allowance of both centres, so each centre lies as near both walls: where one
            // does not, there is no spine, and the region is not searched for one, cell by cell along an offset wall.
            val spineless = walls.any { wall -> centres.toList().any { abs(wall.signedDistance(it)) > tolerance.linear * ENDS } }
            val met = if (spineless) null else intersect(walls[0], walls[1], tolerance, region)
            val off = { curve: Curve ->
                curve.point(curve.parameter(from)).distanceTo(from) +
                    curve.point(curve.parameter(to)).distanceTo(to)
            }
            val spine = (met as? SurfaceIntersection.Curves)?.curves?.minByOrNull(off)?.takeIf { off(it) <= tolerance.linear * ENDS }
                ?: return null
            val (atFrom, atTo) = spine.parameter(from) to spine.parameter(to)
            val (railLate, railEarly) = ContactCurve(spine, onLate) to ContactCurve(spine, onEarly)
            // Where the first round's section now ends: on the sooner end's line, and on the face across; and where the
            // second's does: on the later end's line, and on the face across.
            val (onSoonerLine, acrossSooner) = Vertex(railLate.point(atFrom)) to Vertex(railEarly.point(atFrom))
            val (onLaterLine, acrossLater) = Vertex(railEarly.point(atTo)) to Vertex(railLate.point(atTo))
            val (first, second) = rounds
            if (!onRounds(listOf(onSoonerLine, acrossSooner), listOf(first)) ||
                !onRounds(listOf(onLaterLine, acrossLater), listOf(second))
            ) {
                return null
            }
            val sections = listOf(
                atFrom to mapOf(sooner.corner to onSoonerLine, later.corner to acrossSooner),
                atTo to mapOf(sooner.corner to acrossLater, later.corner to onLaterLine),
            ).map { (t, at) ->
                arc(squareAt(spine.point(t), spine.derivative(t)), at.getValue(section.startVertex), at.getValue(section.endVertex))
            }
            val rails = listOf(
                spanOn(railLate, atTo to acrossLater, atFrom to onSoonerLine),
                spanOn(railEarly, atFrom to acrossSooner, atTo to onLaterLine),
            )
            val pipe = Pipe(spine, circle.radius, onLate, -PI)
            val name = FaceName("${first.name.value}[${sooner.late.name.value}|${later.early.name.value}]")
            val corners = mapOf(
                sooner.corner to mapOf(first to onSoonerLine, sooner.early to onSoonerLine, second to acrossLater),
                later.corner to mapOf(first to acrossSooner, later.early to onLaterLine, second to onLaterLine),
            )
            return Bridge(
                listOf(Face(pipe, facing(pipe, first, sections[0]), listOf(loopOf(first, sections + rails)), name)),
                endsAt(corners),
                mapOf((first to section) to sections[0], (second to section) to sections[1]),
                mapOf((sooner.late to sooner.corner) to rails[0], (later.early to later.corner) to rails[1]),
            )
        }

        /**
         * Where each edge at a section's end now ends, by [corners]: each corner's faces, the first round, the face beside
         * it and the second round, with where an edge of each goes. The edge between the two faces beside the rounds goes
         * where the one beside the first does; the edge beside the second round, from the face beside it, where the
         * second round does; each other edge where the face it leaves the corner on, the round's or the face beside, does.
         */
        private fun endsAt(corners: Map<Vertex, Map<Face, Vertex>>): Map<Pair<Edge, Vertex>, Vertex> = corners.flatMap { (corner, goes) ->
            val (first, second) = rounds
            val end = if (corner === sooner.corner) sooner else later
            edgesAt.getValue(corner).filter { it !== section }.map { edge ->
                val faces = facesOf.getValue(edge)
                val to = when {
                    first in faces -> goes.getValue(first)
                    second in faces -> goes.getValue(second)
                    else -> goes.getValue(end.early)
                }
                (edge to corner) to to
            }
        }.toMap()

        /** A circle about [centre] square to [along], turning the way the section did. */
        private fun squareAt(centre: Vec3, along: Vec3): Circle {
            val z = along.normalized().let { if ((it dot circle.frame.z) < 0.0) it * -1.0 else it }
            val x = (circle.frame.x - z * (circle.frame.x dot z)).normalized()
            return Circle(Frame(centre, x, z cross x), circle.radius)
        }

        /** [section] from [from] to [to], the way the section ran round its circle. */
        private fun arc(section: Circle, from: Vertex, to: Vertex): Edge {
            val start = section.parameter(from.position)
            return Edge(section, start, start + wrapped(section.parameter(to.position) - start, 0.0, TURN), from, to)
        }

        /** [rail] between its two ends, each a parameter and the corner there, its start below its end. */
        private fun spanOn(rail: Curve, one: Pair<Double, Vertex>, other: Pair<Double, Vertex>): Edge = if (one.first <
            other.first
        ) {
            Edge(rail, one.first, other.first, one.second, other.second)
        } else {
            Edge(rail, other.first, one.first, other.second, one.second)
        }

        /** Whether [pipe] faces out where [round], beside it across [section], does. */
        private fun facing(pipe: Pipe, round: Face, section: Edge): Boolean {
            val p = section.midpoint
            val moved = surfaces(round)
            val out = moved.normal(moved.parameters(p)) * if (move.forwardOf(round)) 1.0 else -1.0
            return (pipe.normal(pipe.parameters(p)) dot out) > 0.0
        }

        /**
         * The stretch's loop round [edges]: across the first one the way [round] does not run it, and on along each
         * next from where the last ended.
         */
        private fun loopOf(round: Face, edges: List<Edge>): Loop {
            val start = edges.first().let { edge ->
                Coedge(edge, !round.loops.flatMap { it.coedges }.first { it.edge === section }.forward)
            }
            val coedges = generateSequence(start to edges.drop(1)) { (last, left) ->
                left.firstOrNull { it.startVertex === last.endVertex || it.endVertex === last.endVertex }?.let { next ->
                    Coedge(next, next.startVertex === last.endVertex) to left.filter { it !== next }
                }
            }.map { it.first }.toList()
            return Loop(coedges)
        }
    }
}

/** Corners and edges a change in how faces meet has made where they now lie, which a move places no more. */
internal class Placed(corners: Set<Vertex> = emptySet(), edges: Set<Edge> = emptySet()) {
    private val heldCorners = corners.toMutableSet()
    private val heldEdges = edges.toMutableSet()

    val corners: Set<Vertex> get() = heldCorners
    val edges: Set<Edge> get() = heldEdges

    fun add(other: Placed) {
        heldCorners += other.corners
        heldEdges += other.edges
    }
}

/** How far, in tolerances, a traced middle line may pass from where the ball's centre was found. */
private const val ENDS = 10.0

/** How near its radius a file's round lies from the faces it runs between. */
private const val FIT = LOOSEST_FIT

/** The faces, and edges, at a section's end. */
private const val CORNER = 4

/** How many pieces an edge is read in to tell it is an arc. */
private const val ARC_SAMPLES = 8

/** Once round a circle. */
private const val TURN = 2.0 * PI

/** How far along a line, in millimetres, the search for where the ball touches a face takes its first stride. */
private const val SECANT = 0.01

/** How many strides, each twice the last, that search takes: past them the place is metres off. */
private const val STRIDES = 24
