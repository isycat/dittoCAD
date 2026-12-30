package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.bending
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.roundThrough
import dittocad.kernel.geometry.runsAlong
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.cylinderBox
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.facesWhere
import dittocad.kernel.topology.signedDistanceRange
import kotlin.math.abs

/**
 * The faces [shifted] carried by [by], their surfaces moved whole and unturned, every other face keeping its surface
 * and meeting them anew: a hole moved across the plate it goes through, or a flat face pulled with the rounds that run
 * into it. Each of [anew] is a round made anew beside them where it cannot be carried ([RoundAnew]). A shift made in
 * steps is [onItsWay] at all but the last: a hole on its way across another crosses its rim, and only where it comes
 * to rest is asked for. Where it [runsOut], a round made anew may cross a face it only ends on ([parts]).
 */
internal class ShiftMove(
    private val shifted: Set<FaceName>,
    private val by: Vec3,
    private val tolerance: Tolerance,
    private val reach: Double,
    override val onItsWay: Boolean = false,
    private val anew: List<RoundAnew> = emptyList(),
    private val sections: RoundSections? = null,
    private val crossing: RoundSections.Index? = null,
    private val known: Map<FaceName, RoundAnew.Made> = emptyMap(),
    private val runsOut: Boolean = false,
) : SurfaceMove {
    private val shift = Transform.translation(by)
    private val shared = lazy {
        listOfNotNull(sections?.let { RoundSections.Index(it.placed(::surfaceOf)) }, crossing).reduceOrNull(RoundSections.Index::plus)
    }

    /** Whether a corner where a round runs out over an edge is sought on its rail too ([RunOutCorners]). */
    val runningOut: Boolean get() = runsOut && resizing

    /** Whether a try with [runsOut] false hit a branch where [runsOut] true could behave differently. */
    internal var couldRunOut: Boolean = false

    val resizing: Boolean get() = shifted.isEmpty() && by == Vec3.ZERO && anew.isNotEmpty()

    /** The rounds a resize makes anew: none where the move is another. */
    val resized: Set<FaceName> get() = if (resizing) rounds.keys else emptySet()

    fun sectionOn(edge: Edge): Curve? = shared.value?.curves?.get(edge)

    fun sectionAt(vertex: Vertex): Vec3? = shared.value?.feet?.get(vertex)

    // The shift's way as long as the body is wide: a face runs on along it or not however short the move. A move that
    // carries no face, only rounds made anew in place ([ResizedInPlace]), has none.
    private val along = if (by.length > 0.0) by.normalized() * reach else Vec3.ZERO

    private val rounds: Map<FaceName, RoundAnew> = anew.associateBy { it.face }

    // Each in turn, a round that runs between rounds made anew being made after them.
    private val made: Map<FaceName, RoundAnew.Made> by lazy {
        anew.fold(known) { done, round -> if (round.face in done) done else done + (round.face to round.made(Placed(done))) }
    }

    /** [face] as it is made anew, where it is. */
    fun madeOf(face: Face): RoundAnew.Made? = made[face.name]

    /**
     * Whether a resize may leave [a] and [b] crossing where they ran smoothly into each other: two rounds made anew, one
     * at another radius, any two faces at a corner's new [edge] where one is [split] beside them, or a round and a face it
     * only ends on ([endsOn]).
     */
    fun parts(edge: Edge, a: Face, b: Face, split: Boolean = false): Boolean =
        resizing && (split || (a.name in rounds && b.name in rounds) || endsOn(edge, a, b))

    /**
     * Whether a resize makes one of [a] and [b] anew, a round the other is no side of and that crosses it somewhere along
     * [edge]: it only ends there, as a fillet runs out over a slanted wall's foot, however shallowly, and may then touch
     * that face at one corner of the edge and cross it at the other.
     */
    private fun endsOn(edge: Edge, a: Face, b: Face): Boolean {
        val candidate = resizing && listOf(a to b, b to a).any { (round, beside) ->
            beside.name !in rounds && rounds[round.name]?.touches(beside) == false
        } && listOf(edge.start, (edge.start + edge.end) / 2, edge.end).any { !smoothAt(a, b, edge.curve.point(it)) }
        if (candidate && !runsOut) couldRunOut = true
        return runningOut && candidate
    }

    /** [round], none of those this move makes anew, made beside them where they then lie. */
    fun madeBeside(round: RoundAnew): RoundAnew.Made = round.made(Placed(made))

    /** This move with [more] made anew after its own, the rounds that cross others ending as [ends] says. */
    fun with(more: List<RoundAnew>, ends: RoundSections.Index): ShiftMove =
        ShiftMove(shifted, by, tolerance, reach, onItsWay, anew + more, sections, ends, made, runsOut)

    /** Where the faces lie with the rounds [done] made anew: a face carried goes whole, and one that stays goes no way. */
    private inner class Placed(private val done: Map<FaceName, RoundAnew.Made>) : PatchPlacing {
        override fun turned(face: Face): Boolean = done[face.name]?.turned == true

        override fun surfaceOf(face: Face): Surface = surfaceWith(done, face)

        override fun gone(face: Face, p: Vec3): Vec3 = if (carries(face)) by else done[face.name]?.gone(p) ?: Vec3.ZERO

        override fun corner(faces: List<Face>, p: Vec3): Vec3? = cornerWith(done, faces, p)

        override fun standsFor(face: Face): Surface = done[face.name]?.standsFor
            ?: writtenRound(face)?.let { if (carries(face)) it.transformed(shift) else it }
            ?: surfaceWith(done, face)

        override fun runsAlong(a: Face, b: Face): Boolean =
            listOf(a to b, b to a).any { (piece, beside) -> pieceOf(piece)?.touches(beside) == true }

        override fun endCarried(edge: Edge, a: Face, b: Face, end: Vertex): Vec3? = listOf(a to b, b to a)
            .firstOrNull { (piece, beside) -> pieceOf(piece)?.endsBeside(beside) == true }
            ?.let { (piece, beside) -> done[piece.name]?.touching(edge, beside, surfaceOf(beside)) }
            ?.point(if (end === edge.startVertex) edge.start else edge.end)

        override fun stay(faces: List<Face>): Boolean = faces.none { carries(it) || it.name in rounds }

        override fun touchingCurve(edge: Edge, a: Face, b: Face): Curve? = when {
            carries(a) && carries(b) -> edge.curve.transformed(shift)
            listOf(a, b).none { carries(it) || it.name in rounds } -> edge.curve
            // A face carried along one that stays, which runs on along the shift, still touches it along the line carried.
            listOf(a, b).none { it.name in rounds } && listOf(a, b).filterNot(::carries).all { slidesAlong(it, edge) } ->
                edge.curve.transformed(shift)
            else -> listOf(a to b, b to a).firstNotNullOfOrNull { (round, beside) ->
                rounds[round.name]?.takeIf { it.touches(beside) }?.let { done[round.name]?.touching(edge, beside, surfaceOf(beside)) }
            }
        }
    }

    /** The cylinder or torus [face] is where a file writes it as a B-spline, read at its corners and the middles of its edges. */
    private fun writtenRound(face: Face): Surface? = face.writtenRound(tolerance)

    /** Whether [face], which stays, runs on along the shift at [edge], so that a face carried along it still touches it. */
    private fun slidesAlong(face: Face, edge: Edge): Boolean = face.surface.runsAlong(along, tolerance, edge.midpoint)

    /**
     * A face of [faces] already made anew in [done] with one of them it runs into along its length, where there is
     * such a pair: a round before a patch where rounds meet, which takes its corners from the rounds, and a round
     * rolled on another round at this corner before the one it rolls on, so the pair does not depend on face order.
     */
    private fun touching(done: Map<FaceName, RoundAnew.Made>, faces: List<Face>): Pair<Face, Face>? {
        val madeHere = faces.filter { it.name in done }
        return madeHere.sortedWith(
            compareBy<Face> { rounds.getValue(it.name) is PatchAnew }
                .thenBy { round -> madeHere.any { other -> other !== round && rounds.getValue(other.name).touches(round) } },
        ).firstNotNullOfOrNull { round ->
            faces.firstOrNull { it !== round && rounds.getValue(round.name).touches(it) }?.let { round to it }
        }
    }

    /** The radius [face] is made anew at, where it is resized. */
    fun resizedTo(face: Face): Double? = (rounds[face.name] as? RolledRound)?.wanted

    override val flips: Boolean get() = true

    override val merges: Boolean get() = true

    private fun carries(face: Face) = face.name in shifted

    // How far the face goes along its own normal at its middle, where the search for its corners starts.
    override fun distanceOf(face: Face): Double = when {
        carries(face) -> face.normalAt(pointOn(face)) dot by
        else -> made[face.name]?.distance ?: 0.0
    }

    override fun surfaceOf(face: Face): Surface = surfaceWith(made, face)

    override fun forwardOf(face: Face): Boolean = face.forward != (made[face.name]?.turned == true)

    /** Where [face] lies with the faces [done] made anew: never asking for one not among them, which may be being made. */
    private fun surfaceWith(done: Map<FaceName, RoundAnew.Made>, face: Face): Surface = when {
        carries(face) -> face.surface.transformed(shift)
        else -> done[face.name]?.surface ?: face.surface
    }

    /**
     * A corner on a round made anew lies where the round, at that place along it, touches a face there that it runs
     * between, and one where its own pieces part lies where the round takes it.
     */
    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? = cornerWith(made, faces, p)

    /** [cornerCarried] with the faces [done] made anew so far; null where the one that says is not made yet. */
    private fun cornerWith(done: Map<FaceName, RoundAnew.Made>, faces: List<Face>, p: Vec3): Vec3? {
        // A patch where rounds meet places its own corners, where the lines the faces round it touch along cross.
        val pinned = faces.firstNotNullOfOrNull { (done[it.name] as? PinnedResize)?.corner(faces) }
        val patch = faces.firstOrNull { rounds[it.name] is PatchAnew }
        val placed = pinned ?: patch?.let { done[it.name]?.footNear(p, surfaceWith(done, it)) }
            ?: ballFoot(done, faces, p)
            ?: parting(done, faces, p)?.let { (line, other) -> crossing(line, surfaceWith(done, other), p) }
        if (placed != null) return placed
        touching(done, faces)?.let { return onRound(done, it, faces, p) }
        return if (faces.any(::carries)) p + by else faces.firstNotNullOfOrNull { done[it.name] }?.let { p + it.gone(p) }
    }

    /**
     * The corner at [p] of [faces] where a ball made anew touches a face its rounds run between, as it does at one
     * point alone: the foot of its centre there. Null where there is no such ball and face, or the ball is not made yet.
     */
    private fun ballFoot(done: Map<FaceName, RoundAnew.Made>, faces: List<Face>, p: Vec3): Vec3? {
        val ball = faces.firstOrNull { rounds[it.name] is BallAnew } ?: return null
        val anew = rounds.getValue(ball.name) as BallAnew
        // Its own normal there is the ball's: a patch a file wrote for it may close to a point at that very corner.
        val out = (p - anew.sphere.frame.origin).normalized()
        val wall = faces.firstOrNull { it !== ball && !anew.touches(it) && abs(abs(it.normalAt(p) dot out) - 1.0) <= SMOOTH }
        val foot = wall?.let { done[ball.name]?.footNear(p, surfaceWith(done, it)) } ?: return null
        // Rounds made anew that run along that face to the ball end there on their own lines: a file's rounds meet at
        // its ball a little off one point, and the corner is theirs before it is the ball's.
        val lines = faces.filter { it !== ball && rounds[it.name]?.touches(wall) == true }.mapNotNull { done[it.name]?.spine }
        if (lines.isEmpty()) return foot
        val on = surfaceWith(done, wall)
        val met = generateSequence(foot) { at -> lines.map { it.point(it.parameter(at)) }.reduce(Vec3::plus) / lines.size.toDouble() }
            .take(MEETING_STEPS).last()
        return (met - on.gradient(met) * on.signedDistance(met)).takeIf { it.distanceTo(foot) <= LOOSEST_FIT } ?: foot
    }

    /**
     * The corner at [p] of [faces] on a round made anew where it touches a face it runs between ([touching]): the foot
     * of the round there, or where a face that crosses the round, as a hole drilled through it, crosses the line the two
     * touch along. Null where the round is not made yet.
     */
    private fun onRound(done: Map<FaceName, RoundAnew.Made>, touching: Pair<Face, Face>, faces: List<Face>, p: Vec3): Vec3? {
        val (round, beside) = touching
        val made = done[round.name] ?: return null
        val on = surfaceWith(done, beside)
        val rest = faces.filter { it !== round && it !== beside }
        // A round rolled on another round ends on its own smooth neighbour, not on a support wall the inner round rolls on.
        val besideRound = rounds[beside.name]
        val other = rest.filter { smoothAt(round, it, p) && besideRound?.touches(it) != true }
            .firstNotNullOfOrNull { spineWith(done, it) }
            ?: rest.filter { smoothAt(round, it, p) }.firstNotNullOfOrNull { spineWith(done, it) }
        val foot = made.footNear(p, on, other)
        val across = rest.singleOrNull()?.takeIf { other == null && !smoothAt(round, it, p) }
        return across?.let { crossingAlong(made.spine, on, surfaceWith(done, it), foot) } ?: foot
    }

    /**
     * Where two pieces of one round made anew part at a corner of [faces] at [p], with one face more: the line they part
     * along, and that face. None at any other corner.
     */
    private fun parting(done: Map<FaceName, RoundAnew.Made>, faces: List<Face>, p: Vec3): Pair<Line, Face>? {
        val (pieces, others) = faces.partition { done[it.name]?.spine is Line }
        val lines = pieces.map { done.getValue(it.name).spine as Line }
        val one = lines.size == 2 && others.size == 1 && lines.zipWithNext().all { (a, b) ->
            val apart = a.point(a.parameter(b.origin)).distanceTo(b.origin)
            (a.direction cross b.direction).length <= tolerance.angular && apart <= tolerance.linear
        }
        return if (one) done.getValue(pieces.first().name).ruling(p)?.let { it to others.single() } else null
    }

    /**
     * Where [third] crosses the line a round of middle line [spine] touches [on] along, the foot of each point of [spine]
     * on [on]: the first crossing from the foot nearest [near], the way along [spine] that [third] comes nearer, by
     * strides that double until one passes it. A hole that only nicks the round crosses that line twice close together,
     * and steps that sought any crossing landed on the other one, a corner put where its neighbour belongs. None where
     * the round has no middle line of its own, or [third] draws away again before it is crossed.
     */
    private fun crossingAlong(spine: Curve?, on: Surface, third: Surface, near: Vec3): Vec3? {
        if (spine == null) return null
        val foot = { t: Double -> spine.point(t).let { it - on.gradient(it) * on.signedDistance(it) } }
        val off = OfNumber { t -> third.signedDistance(foot(t)) }
        val start = spine.parameter(near)
        val step = SECANT / spine.derivative(start).length
        val here = off(start)
        val way = if ((off(start + step) - here) * here < 0.0) step else -step
        val strides = generateSequence(Triple(start, here, way)) { (t, _, stride) -> Triple(t + stride, off(t + stride), stride * 2) }
            .take(CROSSING_STRIDES).zipWithNext()
            .takeWhile { (from, to) -> from.second * to.second <= 0.0 || abs(to.second) < abs(from.second) }
        val found = strides.firstOrNull { (from, to) -> from.second * to.second <= 0.0 }?.let { (from, to) ->
            if (from.second == 0.0) from.first else monotoneRoot(off, from.first, to.first, from.second, to.second)
        }
        return found?.let(foot)?.takeIf { it.isFinite && abs(third.signedDistance(it)) <= tolerance.linear }
    }

    /** Where [on] crosses [line], from the point of it nearest [near]: none where the line runs along it. */
    private fun crossing(line: Line, on: Surface, near: Vec3): Vec3? =
        (0 until CROSSING_STEPS).fold<Int, Vec3?>(line.point(line.parameter(near))) { q, _ ->
            q?.let { at ->
                (on.gradient(at) dot line.direction).takeIf { abs(it) > tolerance.angular }
                    ?.let { at - line.direction * (on.signedDistance(at) / it) }
            }
        }?.takeIf { abs(on.signedDistance(it)) <= tolerance.linear }

    override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? {
        (sectionOn(edge) ?: partedPiece(edge, a, b))?.let { return it }
        val (carried, staying) = listOf(a, b).partition(::carries)
        // A face carried along one that stays and runs on along the shift meets it along the line carried: no search finds it sooner.
        val slides = staying.none { it.name in rounds } && staying.all { it.surface.runsAlong(along, tolerance, edge.midpoint) }
        return edge.curve.transformed(shift).takeIf { carried.isNotEmpty() && slides }
            ?: splineSeamOrCoaxial(edge, a to b, carried to staying, by, tolerance)
    }

    /** [face]'s round, where it is a sliver of a larger one and made anew with it. */
    private fun pieceOf(face: Face): PieceAnew? = rounds[face.name] as? PieceAnew

    /** The section a sliver of a round and the round it is made anew with part along. */
    private fun partedPiece(edge: Edge, a: Face, b: Face): Curve? = listOf(a to b, b to a)
        .firstOrNull { (piece, whole) -> pieceOf(piece)?.whole?.face == whole.name }
        ?.let { (_, whole) -> made.getValue(whole.name).section(edge, null) }

    /**
     * A smooth edge between faces the shift leaves as they were stays. One between a carried face and a face that runs
     * on along the shift, as a round and the wall it runs into, is carried: the two still touch along it there. One
     * between a round made anew and a face it runs between is the line the two now touch along. None where two rounds
     * made anew no longer run smoothly into each other, or one ends on a face it runs out over ([parts]).
     */
    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? {
        sectionOn(edge)?.let { return it }
        val staying = listOf(a, b).filterNot(::carries)
        if (a === b && (rounds[a.name] as? SeamedRound)?.seam === edge) return seamSection(edge, a, start, end)
        val anew = touching(made, listOf(a, b))
            ?.let { (round, beside) -> made.getValue(round.name).touching(edge, beside, surfaceOf(beside)) }
            ?: listOf(a, b).firstOrNull { it.name in rounds }?.let { ended(edge, made.getValue(it.name), a, b) }
        return when {
            anew != null || parts(edge, a, b) -> anew
            staying.size == 2 -> edge.curve
            staying.all { it.surface.runsAlong(along, tolerance, edge.midpoint) } -> edge.curve.transformed(shift)
            else -> fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "moving a face that meets another smoothly is not built yet",
                listOf(edge.midpoint),
            )
        }
    }

    /**
     * The middle line of [face] where it is a round: of the round made anew, or of a cylinder or torus that stays, its
     * axis or the circle its tube's middle runs round.
     */
    private fun spineOf(face: Face): Curve? = spineWith(made, face)

    /** The middle line of [face] with the faces [done] made anew: never asking for one not among them. */
    private fun spineWith(done: Map<FaceName, RoundAnew.Made>, face: Face): Curve? =
        done[face.name]?.spine ?: axisOf(surfaceWith(done, face)) ?: writtenSpine(face)

    private fun axisOf(surface: Surface): Curve? = when (surface) {
        is Cylinder -> Line(surface.frame.origin, surface.frame.z)
        is Torus -> Circle(surface.frame.copy(), surface.major)
        is Pipe -> surface.spine
        else -> null
    }

    /** The middle line of a staying B-spline round written as a cylinder or torus. */
    private fun writtenSpine(face: Face): Curve? =
        if (carries(face) || face.surface !is BSplineSurface) null else writtenRound(face)?.let(::axisOf)

    /** Whether [a] and [b] run smoothly into each other at [p], a point of both. */
    private fun smoothAt(a: Face, b: Face, p: Vec3): Boolean = a.normalAt(p).distanceTo(b.normalAt(p)) <= SMOOTH

    private fun seamSection(edge: Edge, face: Face, start: Vec3, end: Vec3): Curve {
        val section = made.getValue(face.name).section(edge, null)
        if (listOf(start, end).any { section.point(section.parameter(it)).distanceTo(it) > tolerance.linear }) {
            fail(FailureKind.UNSUPPORTED_GEOMETRY, "the resized round misses its seam", listOf(start, end), listOf(face.name))
        }
        return section
    }

    private fun fitFor(face: Face, edge: Edge): Double {
        val stray = if (face.name !in rounds && !carries(face) && face.surface is BSplineSurface) face.strays[edge] ?: 0.0 else 0.0
        return if (stray <= LOOSEST_FIT) maxOf(tolerance.linear, stray) else tolerance.linear
    }

    /**
     * The curve of [edge] where a round made [anew] ends smoothly beside a face it does not run between, one of [a] and
     * [b]: another round made anew, or one carried whole or left, where the two still lie on one curve there. Null where
     * the two cross there instead ([parts]).
     */
    private fun ended(edge: Edge, anew: RoundAnew.Made, a: Face, b: Face): Curve? {
        val lies = { curve: Curve ->
            listOf(edge.start, (edge.start + edge.end) / 2, edge.end).map(curve::point).all { at ->
                listOf(a, b).all { abs(surfaceOf(it).signedDistance(at)) <= fitFor(it, edge) }
            }
        }
        val curve = endSection(edge, anew, a, b, lies)
        if (!lies(curve) && !parts(edge, a, b)) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a round made anew beside a face it ran smoothly into and no longer would is not built yet",
                listOf(edge.midpoint),
                listOf(a.name, b.name),
            )
        }
        return curve.takeIf(lies)
    }

    /** The section a round made [anew] ends at beside the other of [a] and [b] along [edge], one that [lies] on both where there is one. */
    private fun endSection(edge: Edge, anew: RoundAnew.Made, a: Face, b: Face, lies: (Curve) -> Boolean): Curve {
        val other = listOf(a, b).first { made[it.name] !== anew }
        // A round left as it was beside one made anew parts from it where its middle line touches the new one's.
        val ball = listOf(a, b).firstOrNull { it.surface is Sphere && it.name in rounds }
        return when {
            // Where a round ends at a ball made anew, the edge is the circle the ball touches the round along.
            ball != null -> listOf(a, b).first {
                it !== ball
            }.let { round -> made.getValue(ball.name).touching(edge, round, surfaceOf(round)) }
            a.name in rounds && b.name in rounds -> anew.section(edge, spineOf(other))
            // The round carried runs on where the new one's middle line has moved along it: they part where the two lines touch.
            carries(a) || carries(b) -> edge.curve.transformed(shift).let { with ->
                with.takeIf(lies) ?: spineOf(other)?.let { anew.section(edge, it) } ?: with
            }
            else -> edge.curve.takeIf(lies) ?: spineOf(other)?.let { anew.section(edge, it) } ?: edge.curve
        }
    }

    internal companion object {
        /** How far apart two unit normals may be at a point for their faces to run smoothly into each other there. */
        const val SMOOTH = 1e-4

        /** In how many steps the lines of the rounds at a ball's corner are brought to where they meet. */
        private const val MEETING_STEPS = 60

        // Newton steps along a line to where a surface crosses it.
        private const val CROSSING_STEPS = 8

        // How far along a round's middle line, in millimetres, the search for where a face crosses it takes its first stride.
        private const val SECANT = 0.01

        // How many strides, each twice the last, that search takes: past them a crossing is metres off.
        private const val CROSSING_STRIDES = 24
    }
}

/** What a move of a face carries: the faces carried [whole], and the rounds beside them made [anew] ([RoundAnew]), each after those it runs between. */
internal class Carried(val whole: Set<Face>, val anew: List<RoundAnew>)

/** A point of [face] its normal is read at: the middle of its first edge, or a point inside a face of no edges, a whole ball. */
internal fun pointOn(face: Face): Vec3 = face.edges.firstOrNull()?.midpoint ?: face.interior.first()

/**
 * What a move of [face] of [body] by [by] carries: whole, the face and the faces round it that run smoothly into it or
 * into one another and would not lie where they lay once carried too, as the round of a hole in a flat face pulled,
 * and the ball where two such rounds meet at a corner. A face that runs on along the move, as the hole's wall does,
 * stays, and the round still runs smoothly into it. A round that runs on into a face the move would part it from, as
 * one between the face and a slanted wall, is made anew between the two ([RoundAnew]), and so is one that runs along
 * a round made anew. Where grooves cut the face in pieces, every piece on its surface is carried with what runs
 * smoothly into it, and a round in pieces goes piece and all. With [stepped], a chamfer goes though a face at its end stays.
 */
internal fun carriedWith(body: Body, face: Face, by: Vec3, tolerance: Tolerance, stepped: Boolean = false): Carried {
    val facesOf = facesOfEdges(body)
    val facesAt = facesAtVertices(body)
    // Judged over the body's whole size, so that the same faces are carried however short the move.
    val along = by.normalized() * body.bounds.size.length
    val beside = { carried: Face -> carried.edges.flatMap { edge -> facesOf.getValue(edge).filter { it !== carried }.map { edge to it } } }
    val parted = { edge: Edge, other: Face -> !other.surface.runsAlong(along, tolerance, edge.midpoint) }
    // The face may lie in pieces, as a wall grooves cut through: each piece on its surface is the face too.
    val outward = face.normalAt(pointOn(face))
    val pieces = candidatesOnSameSurface(body, face, tolerance).filterTo(linkedSetOf(face)) { piece ->
        piece !== face && coincident(piece, face, tolerance) && (piece.normalAt(pointOn(piece)) dot outward) > 0.0
    }
    val corners = pieces.flatMapTo(LinkedHashSet()) { piece -> piece.edges.flatMap { listOf(it.startVertex, it.endVertex) } }
    val around = corners.flatMapTo(LinkedHashSet()) { facesAt[it].orEmpty() }
    // A flat face a round runs into is the round's side, not a round: it goes as a piece of the face moved, or stays.
    val alike = { one: Face, other: Face -> coincident(one, other, tolerance) || oneRound(one, other, tolerance) }
    // A fillet laid along a round that goes rides on it wherever it lies, near the face moved or far ([rides]); a round
    // rolled along a face that goes, between it and another, goes with it: it runs between them along its length.
    val rides = { carried: Face, edge: Edge, other: Face -> laidOn(other, carried.takeUnless(pieces::contains), edge, beside, tolerance) }
    val joins = { carried: Face, edge: Edge, other: Face ->
        (other.surface !is Plane || other in pieces) && (other in around || alike(carried, other) || rides(carried, edge, other)) &&
            smoothAlong(edge, carried, other, tolerance) && parted(edge, other)
    }
    // The pieces that meet the face at a corner, with no boundary between them to see, are the face to whoever picks it,
    // as a cross recess's flank either side of its point: they go with it. Pieces across a groove or a hole stay.
    val cornersOf = { piece: Face -> piece.edges.flatMap { listOf(it.startVertex, it.endVertex) }.toSet() }
    val touching = generateSequence(setOf(face) to setOf(face)) { (known, fresh) ->
        val at = fresh.flatMapTo(LinkedHashSet(), cornersOf)
        val next = at.flatMapTo(LinkedHashSet()) { facesAt[it].orEmpty() }.filterTo(LinkedHashSet()) { it in pieces && it !in known }
        next.takeIf { it.isNotEmpty() }?.let { (known + it) to it }
    }.last().first
    val carried = generateSequence(touching to touching) { (known, fresh) ->
        val joined = fresh.flatMap { from -> beside(from).filter { (edge, other) -> joins(from, edge, other) } }.map { it.second }.toSet()
        (joined - known).takeIf { it.isNotEmpty() }?.let { (known + it) to it }
    }.last().first
    // A chamfer goes whole, as a piece of the face moved: never a round to make anew, and a side a round may run into.
    val chamfers = ChamfersRiding(body, beside, parted, tolerance).with(carried, stepped)
    return Remaking(carried + chamfers, pieces + chamfers, beside, parted, facesAt::getValue, tolerance).carried()
}

private fun candidatesOnSameSurface(body: Body, face: Face, tolerance: Tolerance): List<Face> = when (val surface = face.surface) {
    is Plane -> body.facesWhere { box ->
        val (lo, hi) = box.signedDistanceRange(surface.frame.origin, surface.frame.z)
        lo <= tolerance.linear && hi >= -tolerance.linear
    }
    is Cylinder -> body.facesMeeting(body.cylinderBox(surface), tolerance.linear)
    is Sphere -> body.facesMeeting(Aabb.of(listOf(surface.frame.origin)).grown(surface.radius), tolerance.linear)
    is Torus -> body.facesMeeting(Aabb.of(listOf(surface.frame.origin)).grown(surface.major + surface.minor), tolerance.linear)
    else -> body.faces
}

/** The chamfers of [body] that go whole with the faces a move carries, those that run on along it told by [parted]. */
private class ChamfersRiding(
    private val body: Body,
    private val beside: (Face) -> List<Pair<Edge, Face>>,
    private val parted: (Edge, Face) -> Boolean,
    private val tolerance: Tolerance,
) {
    /**
     * The chamfers that go with [whole], the faces a move carries: each chamfer beside them that does not run on
     * along the move, and every face it meets carried, running on along it, or another such chamfer, as the
     * chamfer round the foot of a wall and its round carried along the floor, or a countersink under a top's lip. Carried,
     * it keeps its width, where met anew it would grow, shrink or close up. With [stepped], only the faces a chamfer runs
     * between are asked, not those at its ends: a step stands there between it and one that stays. A chamfer on a curved
     * edge, as where one runs on along a round, is a freeform or ruled face and goes too, held by all it meets.
     */
    fun with(whole: Set<Face>, stepped: Boolean): Set<Face> {
        // A cone a carried round runs into, as a countersink under its lip, is a chamfer with its round taken off.
        val underLip = { face: Face ->
            face.surface is Cone && beside(face).any { (edge, other) -> other in whole && smoothAlong(edge, face, other, tolerance) }
        }
        val found = whole.flatMap(beside).filter { (edge, face) -> face !in whole && parted(edge, face) }.map { it.second }.distinct()
        val lips = found.filter(underLip).toSet()
        val chamfers = (found - lips).associateWith { ChamferMoves.stretchOf(body, it.name, tolerance) }.filterValues { it != null }
        val bent = found.filter { stepped && (it.surface is BSplineSurface || it.surface is Ruled) }
        // One under a lip or on a curved edge is held by all it meets.
        val holds = { face: Face, other: Face ->
            !stepped || chamfers[face]?.let { other.name in it.first || other.name in it.second } != false
        }
        return generateSequence(lips + chamfers.keys + bent) { kept ->
            kept.filter { face ->
                beside(face).all { (edge, other) -> other in whole || other in kept || !holds(face, other) || !parted(edge, other) }
            }.toSet().takeIf { it.size < kept.size }
        }.last()
    }
}

/**
 * Which of the faces [carried] with a face moved, itself in [pieces], go whole and which are made anew. A round is held
 * by the faces it runs into along its length, the two it runs between: what it meets at an angle, or ends beside, is
 * met anew where the round then lies. One with such a face that stays where the move would part them, or that is
 * itself made anew, is made anew between the two.
 */
private class Remaking(
    private val carried: Set<Face>,
    private val pieces: Set<Face>,
    private val beside: (Face) -> List<Pair<Edge, Face>>,
    private val parted: (Edge, Face) -> Boolean,
    private val around: (Vertex) -> List<Face>,
    private val tolerance: Tolerance,
) {
    private val rounds: List<Face> = (carried - pieces).toList()

    /**
     * Each sliver a file cut from a larger cylinder of its own radius, to its fit, with that cylinder: one that lies on
     * another surface than it to the resolution, or runs along a face besides the two the larger one runs between.
     */
    private val slivers: Map<Face, Face> = rounds.filter { it.surface is Cylinder }.let { cylinders ->
        cylinders.mapNotNull { piece ->
            cylinders.filter { piece.liesOn(it.surface, tolerance) && extent(it) > extent(piece) }.maxByOrNull(::extent)
                ?.takeIf { !coincident(it, piece, tolerance) || bySurface(sidesOf(listOf(it, piece), it), tolerance).size > 2 }
                ?.let { piece to it }
        }.toMap()
    }

    /** Each round with the faces it runs between and an edge it runs into each along, its own pieces left out. */
    private val sides: Map<Face, List<Pair<Edge, Face>>> = rounds.associateWith { round ->
        val main = slivers[round] ?: round
        val whole = rounds.filter { it === main || (it !in slivers && coincident(it, main, tolerance)) || oneRound(it, main, tolerance) }
        alongEach(whole, whole + slivers.filterValues { it in whole }.keys, main)
    }

    private fun sidesOf(pieces: List<Face>, main: Face): List<Face> = alongEach(pieces, pieces, main).map { it.second }

    /** The faces [whole], the pieces of the round of [main], runs between, none of [pieces] among them, each with an edge it runs into it along. */
    private fun alongEach(whole: List<Face>, pieces: List<Face>, main: Face): List<Pair<Edge, Face>> = whole.flatMap { piece ->
        beside(piece).filter { (edge, other) -> other !in pieces && lengthwise(edge, piece, other, tolerance) }
    }.distinctBy { it.second }.let { found -> if (main.surface is Cylinder) outermost(main, found) else found }

    /** The rounds that cannot go whole: those a face that stays holds where the move would part them, and those that run along such a round. */
    private val held: Set<Face> = generateSequence(
        rounds.filter { round ->
            sides.getValue(round).any { (edge, other) ->
                other !in carried &&
                    parted(edge, other)
            }
        }.toSet(),
    ) { known ->
        (known + rounds.filter { round -> sides.getValue(round).any { it.second in known } }).takeIf { it.size > known.size }
    }.last()

    fun carried(): Carried = Carried(carried - held, ordered(emptyList(), held).map(::anew))

    /** [left] after [placed], each after the rounds made anew that it runs between. */
    private tailrec fun ordered(placed: List<Face>, left: Set<Face>): List<Face> {
        if (left.isEmpty()) return placed
        val next = left.filter { round -> sides.getValue(round).none { it.second in left } }
        if (next.isEmpty()) notBuilt(left.first())
        return ordered(placed + next, left - next.toSet())
    }

    /** [round] made anew between the two faces it runs between, each perhaps in pieces. */
    private fun anew(round: Face): RoundAnew {
        val between = bySurface(sides.getValue(round).map { it.second }, tolerance)
        // A ball where three or more rounds meet is made anew where their middle lines then meet.
        val ball = if (between.size >= BallAnew.SIDES) BallAnew.sphereOf(round) else null
        if (ball != null) return BallAnew(round, ball, between, tolerance)
        if (round.surface is BSplineSurface && between.size != 2) {
            val neighbours = beside(round).filter { it.second !== round }
            return BlendPatchAnew(round, neighbours, around, tolerance, neighbours.any { it.second in slivers })
        }
        if (between.size != 2) notBuilt(round)
        val sides = between[0] to between[1]
        val whole = RoundAnew.of(slivers[round] ?: round, sides, tolerance)
        return if (round in slivers) PieceAnew(whole, round, between.flatten(), tolerance) else whole
    }

    private fun extent(face: Face): Double = face.bounds.size.length

    private fun notBuilt(round: Face): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a face that runs smoothly into the one moved runs on into one the move would part it from: making it anew is not built yet",
        listOf(round.edges.first().midpoint),
        listOf(round.name) + sides.getValue(round).map { it.second.name },
    )
}

/** Whether [round] runs smoothly into [other] along [edge] and along its own length there, not across its end. */
internal fun lengthwise(edge: Edge, round: Face, other: Face, tolerance: Tolerance): Boolean {
    if (!smoothAlong(edge, round, other, tolerance)) return false
    val uv = round.surface.parameters(edge.midpoint)
    val runs = when (val surface = round.surface) {
        is Cylinder -> surface.frame.z
        is Cone -> surface.derivatives(uv).second.normalized()
        is Torus -> surface.derivatives(uv).first.normalized()
        is Pipe -> surface.spine.derivative(uv.x).normalized()
        is BSplineSurface -> return railOf(edge, round)
        else -> return true
    }
    return abs(edge.curve.derivative((edge.start + edge.end) / 2).normalized() dot runs) > LENGTHWISE
}

/**
 * [faces] grouped by the surface each lies on, in their order: pieces of one surface are one side of a round, though
 * a file's edges between them lie off it as loosely as the file fits them.
 */
internal fun bySurface(faces: List<Face>, tolerance: Tolerance): List<List<Face>> = faces.fold(emptyList()) { groups, face ->
    val at = groups.indexOfFirst {
        it.first().surface == face.surface || it.first().surface.coincidesWith(face.surface, tolerance, pointOn(face))
    }
    if (at < 0) groups.plusElement(listOf(face)) else groups.mapIndexed { index, group -> if (index == at) group + face else group }
}

/**
 * Whether [edge] is a rail of [round], a file's round written as a B-spline: it bends across the patch unlike the
 * round's arcs do, as a rail does beside the arcs that end it, whether it runs on straight or wraps round a pin
 * hardly wider than the round, bending then near as sharply but the other way. How sharply an edge bends is read off
 * the edge, not off the patch at it, which a file may fit loosely along its rails; the round's bend across is read on
 * the patch beside its edges. A patch that bends alike both ways in its middle, as a ball or a corner's patch, runs
 * every way.
 */
internal fun railOf(edge: Edge, round: Face): Boolean {
    // Read on the patch, beside each edge and amid them, never off it: a long round's middle in space may lie far off it.
    val beside = round.edges.map { round.surface.parameters(it.midpoint) }
    val amid = beside.reduce(Vec2::plus).let { Vec2(it.x / beside.size, it.y / beside.size) }
    if (!round.surface.bending(round.surface.point(amid)).runs) return true
    val across = beside.map { round.surface.bending(round.surface.point(it)).sharpest }.average()
    return abs(normalBend(edge, round.surface) - across) > abs(across) * RAIL
}

/**
 * How sharply [edge] bends across [surface] at its middle: its curvature along the surface's normal there, signed as a
 * surface's bend is, so that the centre of the bend lies at the point less the normal over it.
 */
private fun normalBend(edge: Edge, surface: Surface): Double {
    val middle = (edge.start + edge.end) / 2
    val step = (edge.end - edge.start) * STEP
    val acceleration = (edge.curve.derivative(middle + step) - edge.curve.derivative(middle - step)) / (2 * step)
    return -(bending(edge.curve.derivative(middle), acceleration) dot surface.gradient(edge.midpoint).normalized())
}

/**
 * Those of [found], the faces a cylinder [round] runs smoothly into along its length, that it runs between: the ones
 * at either end of its arc. A fillet laid later along a line a flat face cut the round on runs into it along its
 * length too, part way round the arc: it rides on the round, and is no side of it.
 */
private fun outermost(round: Face, found: List<Pair<Edge, Face>>): List<Pair<Edge, Face>> {
    val normals = found.map { (edge, _) -> round.normalAtMiddleOf(edge) }
    val (first, last) = found.indices.flatMap { i -> found.indices.filter { it > i }.map { i to it } }
        .maxByOrNull { (i, j) -> normals[i].distanceTo(normals[j]) } ?: return found
    val ends = listOf(normals[first], normals[last])
    return found.filterIndexed { at, _ -> ends.any { normals[at].distanceTo(it) <= SAME_END } }
}

/**
 * Whether [other] rides on [round], a face that goes, along [edge] ([rides]), or is a round rolled along it, between it
 * and another face, along its length.
 */
private fun laidOn(other: Face, round: Face?, edge: Edge, beside: (Face) -> List<Pair<Edge, Face>>, tolerance: Tolerance): Boolean =
    rides(other, round, beside, tolerance) || (round != null && other.surface is Pipe && lengthwise(edge, other, round, tolerance))

/**
 * Whether [other] is a fillet riding on the cylinder [round], of the faces [beside] it, each with the edge it lies
 * across: one the round runs smoothly into along its length part way round its arc. No face rides on no round, nor on
 * one that is no cylinder.
 */
private fun rides(other: Face, round: Face?, beside: (Face) -> List<Pair<Edge, Face>>, tolerance: Tolerance): Boolean {
    if (round?.surface !is Cylinder) return false
    val along = beside(round).filter { (edge, face) -> lengthwise(edge, round, face, tolerance) }.distinctBy { it.second }
    return along.any { it.second === other } && outermost(round, along).none { it.second === other }
}

// The cosine of half a right angle: an edge nearer a round's length than its girth runs along it.
private const val LENGTHWISE = 0.7071067811865476

// How far the bend across a round of its rails at least lies from its arcs', of that.
private const val RAIL = 0.5

// The share of an edge's span either side of its middle its acceleration is read over.
private const val STEP = 1e-4

// How far apart, as unit normals, two rails of a cylinder may lie that are at one end of its arc.
private const val SAME_END = 1e-4

/** The cylinder or torus [this] face stands for, where it is a round written as a B-spline. */
internal fun Face.writtenRound(tolerance: Tolerance): Surface? =
    (surface as? BSplineSurface)?.roundThrough(edges.flatMap { listOf(it.curve.point(it.start), it.midpoint) }, fit(tolerance))

/** Whether [a] and [b] are pieces of one round written as B-splines: the cylinder or torus each stands for is the other's. */
private fun oneRound(a: Face, b: Face, tolerance: Tolerance): Boolean = listOf(a, b).all { it.surface is BSplineSurface } &&
    a.writtenRound(tolerance)?.let { written -> b.liesOn(written, tolerance) } == true

private fun Face.liesOn(round: Surface, tolerance: Tolerance): Boolean =
    edges.flatMap { listOf(it.curve.point(it.start), it.midpoint) }.all { abs(round.signedDistance(it)) <= fit(tolerance) }

/** How near a file's round written as a B-spline lies to what it stands for. */
private fun fit(tolerance: Tolerance): Double = maxOf(tolerance.linear, LOOSEST_FIT)

/** Carried curve along a fixed B-spline seam or a coaxial circle where a normal-shifted flat face meets a fixed B-spline face. */
private fun splineSeamOrCoaxial(
    edge: Edge,
    faces: Pair<Face, Face>,
    split: Pair<List<Face>, List<Face>>,
    by: Vec3,
    tolerance: Tolerance,
): Curve? {
    val (a, b) = faces
    val (carried, staying) = split
    return when {
        a === b && carried.isEmpty() -> OffsetMove({ 0.0 }, tolerance).curveCarried(edge, a, b)
        carried.size == 1 && staying.size == 1 && carried.single().surface is Plane && staying.single().surface is BSplineSurface -> {
            val planeFace = carried.single()
            val normal = planeFace.normalAt((planeFace.surface as Plane).frame.origin)
            val dist = by dot normal
            if ((by - normal * dist).length <= tolerance.linear) {
                OffsetMove({ if (it === planeFace) dist else 0.0 }, tolerance).curveCarried(edge, a, b)
            } else {
                null
            }
        }
        else -> null
    }
}
