package dittocad.kernel.blend

import dittocad.kernel.blend.ChangingStep.Along
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.curvature
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.hessian
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.crossingsOf
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A [wall] that closes on itself between the edge at its foot, [root], on the [floor], and its [rim], with the face [beyond] that. */
internal class LowWall(val root: Edge, val floor: Face, val wall: Face, val rim: Edge, val beyond: Face)

/**
 * A piece of a round that stands in a low wall's place: its [surface], facing [forward] or not, between its contact
 * [onFloor] and its border [onTop] at the wall's top, both said the way the round is laid, and its ball's [radius].
 */
internal class RimPiece(val surface: Surface, val forward: Boolean, val onFloor: Along, val onTop: Along, val radius: Double)

/**
 * A fillet round the foot of a wall that closes on itself and is lower, all the way round, than the fillet's contact on
 * it would be: the floor of a shallow counterbore, rounded larger than the counterbore is deep. The round keeps the
 * ordinary ball's surface and ends on the face beyond the wall's top edge, its rim, which runs on to meet it
 * ([EndedOnBeyond]). Where that face cuts the ball's arc nowhere, as one that turns further away from the floor, the
 * ball rolls on the floor and over the rim instead ([OverClosedRim]). Either way nothing of the wall is left.
 *
 * The ordinary round stood past the rim as a collar on the wall's own surface, or was refused as outside the part.
 */
internal class ClosedRim(private val body: Body, private val name: String, private val tolerance: Tolerance) {
    /** [body] with [edge] rounded so at [radius]; null where it is no such edge, or the ball's contact stays on the wall somewhere. */
    fun made(edge: Edge, radius: Double): Body? {
        val uses = body.usesOf[edge].orEmpty().takeIf { edge.isClosed && it.size == 2 } ?: return null
        // Reading the faces costs next to nothing beside the ball, which most closed edges need not have rolled.
        val walls = uses.mapNotNull { (wall, _) -> lowWall(edge, uses.first { it.first !== wall }.first, wall) }
        val ball = walls.firstOrNull()
            ?.let { outcomeOf { RollingBall(edge, uses, Section.Round(radius), name, tolerance) }.orNull() } ?: return null
        // Past both faces' far edges the ball touches neither face.
        val low = walls.filter { pastAllRound(ball, it) }.singleOrNull() ?: return null
        val round = RimRound(body, low, name)
        val ended = outcomeOf { EndedOnBeyond(low, ball, tolerance).pieces() }
        val pieces = if (ended is Outcome.Done) {
            ended.value ?: outcomeOf {
                OverClosedRim(low, radius, tolerance).pieces()
            }.orNull()
        } else {
            null
        }
        return pieces?.let { outcomeOf { round.made(it) }.orNull() }
            ?.takeIf { BodyCheck.newFindings(it, listOf(body), tolerance.over(body)).isEmpty() }
    }

    private fun lowWall(edge: Edge, floor: Face, wall: Face): LowWall? {
        // A wall that closes on itself may have a seam, which it runs along both ways.
        val rim = wall.edges.singleOrNull { it !== edge && body.facesOn(it).any { face -> face !== wall } }?.takeIf { it.isClosed }
        val beyond = rim?.let { body.facesOn(it).singleOrNull { face -> face !== wall } }
        val turnsOut = rim != null && beyond != null && isConvex(rim, wall, beyond) && !isConvex(edge, wall, floor)
        return if (turnsOut) LowWall(edge, floor, wall, rim!!, beyond!!) else null
    }

    private fun isConvex(edge: Edge, face: Face, other: Face): Boolean {
        val use = body.usesOf[edge].orEmpty().singleOrNull { it.first === face }?.second ?: return false
        val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
        val outward = (if (use.forward) tangent else -tangent) cross face.normalAt(edge.midpoint)
        return (outward dot other.normalAt(edge.midpoint)) > tangent.length * tolerance.angular
    }

    /** Whether the ordinary ball's contact on the wall lies past the rim, outside the face beyond it, all the way round. */
    private fun pastAllRound(ball: RollingBall, low: LowWall): Boolean {
        val contact = closedLike(ball.contactOn(low.wall), low.root) ?: return false
        val past = { at: Vec3 -> low.beyond.surface.signedDistance(at) * (if (low.beyond.forward) 1.0 else -1.0) - tolerance.linear }
        return past(contact.midpoint) > 0.0 && crossingsOf(contact, past).isEmpty()
    }
}

/** [body] with the pieces of a round in the place of the [low] wall: the floor ends at their contacts, the face beyond at their tops. */
internal class RimRound(private val body: Body, private val low: LowWall, private val name: String) {
    fun made(pieces: List<RimPiece>): Body {
        // The cut across the round where each piece starts, from the floor up, shared with the piece before.
        val across = pieces.map { piece ->
            val (foot, top) = listOf(piece.onFloor, piece.onTop).map { if (it.up) it.edge.startVertex else it.edge.endVertex }
            val out = piece.surface.normal(piece.surface.parameters(foot.position)) * (if (piece.forward) 1.0 else -1.0)
            // A round of a concave edge faces its ball's centre.
            arc(foot.position + out * piece.radius, foot, top, piece.radius)
        }.let { it + it.first() }
        val asRoot = runs(low.root, pieces.first().onFloor)
        val wallRuns = body.usesOf.getValue(low.root).single { it.first === low.wall }.second.forward
        val faces = pieces.mapIndexed { i, piece ->
            // The round takes the wall's place: it runs along its contact as the wall ran along the edge at its foot.
            val loop = if (wallRuns == asRoot) {
                listOf(use(piece.onFloor, true), Coedge(across[i + 1], true), use(piece.onTop, false), Coedge(across[i], false))
            } else {
                listOf(use(piece.onFloor, false), Coedge(across[i], true), use(piece.onTop, true), Coedge(across[i + 1], false))
            }
            Face(piece.surface, piece.forward, listOf(Loop(loop)), called(i))
        }
        val swaps = mapOf(
            low.root to (pieces.map { it.onFloor } to asRoot),
            low.rim to (pieces.map { it.onTop } to runs(low.rim, pieces.first().onTop)),
        )
        val kept = body.faces.filter { it !== low.wall }.map { face ->
            if (face.edges.none {
                    it in swaps
                }
            ) {
                face
            } else {
                Face(face.surface, face.forward, face.loops.map { swapped(it, swaps) }, face.name, face.origins)
            }
        }
        return Body(kept + faces, body.motion)
    }

    /** Whether [made], said the way the round is laid, runs the way [old] does beside it. */
    private fun runs(old: Edge, made: Along): Boolean {
        val way = made.edge.curve.derivative((made.edge.start + made.edge.end) / 2) * (if (made.up) 1.0 else -1.0)
        return (old.curve.derivative(old.curve.parameter(made.edge.midpoint)) dot way) > 0.0
    }

    private fun called(piece: Int): FaceName =
        FaceName(listOf(low.floor.name.value, low.wall.name.value).sorted().joinToString("|", "$name[", "]#$piece"))

    /** [loop] with each edge of [swaps] given over for its pieces, laid as it ran or against it. */
    private fun swapped(loop: Loop, swaps: Map<Edge, Pair<List<Along>, Boolean>>): Loop = Loop(
        loop.coedges.flatMap { old ->
            val (made, same) = swaps[old.edge] ?: return@flatMap listOf(old)
            inSense(made, old.forward == same).map { use(it, true) }
        },
    )
}

/**
 * The ordinary [ball]'s round where the [low] wall is lower than its contact on it all round: its own surface from its
 * contact on the floor up to where the face beyond the wall's rim, run on, cuts it.
 */
internal class EndedOnBeyond(private val low: LowWall, private val ball: RollingBall, private val tolerance: Tolerance) {
    private val radius = ball.size
    private val path = ball.path
    private val floor = low.floor.surface
    private val beyond = low.beyond.surface
    private val known = mutableMapOf<Double, Triple<Vec3, Vec3, Vec3>?>()

    private fun refuse(at: Vec3): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "${low.beyond.name} ends a fillet round the foot of ${low.wall.name} along part of it only",
        listOf(at),
    )

    /**
     * The ball's foot on the floor where its centre is at [s] of its path, the place the face beyond cuts its arc at,
     * and how that place moves; null where it cuts none.
     */
    private fun at(s: Double): Triple<Vec3, Vec3, Vec3>? = known.getOrPut(s) {
        val centre = path.point(s)
        val foot = centre - floor.gradient(centre) * floor.signedDistance(centre)
        val reach = low.wall.surface.let { centre - it.gradient(centre) * it.signedDistance(centre) } - centre
        val x = (foot - centre).normalized()
        val y = (reach - x * (reach dot x)).normalized()
        val on = { a: Double -> centre + (x * cos(a) + y * sin(a)) * radius }
        val full = atan2(reach dot y, reach dot x)
        val angle = newton(
            full,
            { a -> beyond.signedDistance(on(a)) },
            { a -> beyond.gradient(on(a)) dot (y * cos(a) - x * sin(a)) * radius },
            tolerance,
        )?.takeIf { it > 0.0 && it < full } ?: return@getOrPut null
        val top = on(angle)
        // The place stays on the face beyond and on the ball, in the plane square to the path at its centre.
        val way = (top - centre) cross beyond.gradient(top)
        val moves = path.derivative(s)
        val rate = way dot moves
        if (abs(rate) <= tolerance.angular * way.length * moves.length) refuse(top)
        Triple(foot, top, way * ((moves dot moves) * (1.0 - ((top - centre) dot path.curvature(s))) / rate))
    }

    /** The round in two pieces, each half way round; null where the face beyond cuts the ball's arc nowhere. */
    fun pieces(): List<RimPiece>? {
        val whole = closedLike(path, low.root) ?: refuse(low.root.midpoint)
        val marks = listOf(whole.start, (whole.start + whole.end) / 2, whole.end)
        val cuts = marks.dropLast(1).map(::at)
        if (cuts.all { it == null }) return null
        val on = low.root.midpoint
        val (feet, tops) = cuts.map { it ?: refuse(on) }.let { all -> all.map { Vertex(it.first) } to all.map { Vertex(it.second) } }
        val contact = ball.contactOn(low.floor)
        val from = feet.first().position
        val forward = (ball.surface.normal(ball.surface.parameters(from)) dot (path.point(marks.first()) - from)) > 0.0
        val level = turned(tops.first().position)
        return (0..1).map { i ->
            val next = 1 - i
            val way = path.derivative(marks[i])
            val onTop = level?.let { ahead(it, tops[i], tops[next], way) }
                ?: Along(Edge(fitted(marks[i], marks[i + 1], on), marks[i], marks[i + 1], tops[i], tops[next]), true)
            RimPiece(ball.surface, forward, ahead(contact, feet[i], feet[next], way), onTop, radius)
        }
    }

    /** The piece of [curve], which closes on itself, that leaves [from] the [way] the ball goes and comes to [to]. */
    private fun ahead(curve: Curve, from: Vertex, to: Vertex, way: Vec3): Along {
        val period = curve.period ?: refuse(from.position)
        val (a, b) = curve.parameter(from.position) to curve.parameter(to.position)
        return if ((curve.derivative(a) dot way) > 0.0) {
            Along(Edge(curve, a, a + wrapped(b - a, 0.0, period), from, to), true)
        } else {
            Along(Edge(curve, b, b + wrapped(a - b, 0.0, period), to, from), false)
        }
    }

    /** Where the face beyond cuts the round, from [from] to [to] of the ball's path, fitted to the resolution. */
    private fun fitted(from: Double, to: Double, near: Vec3): Curve = hermitesThrough(
        listOf({ s: Double -> at(s)?.second ?: refuse(near) } to { s: Double -> at(s)?.third ?: refuse(near) }),
        from,
        to,
        tolerance.linear / 2,
    ).single()

    /** The circle through [top] the face beyond cuts the round in, where that face is flat and square to the axis of a path that is a circle. */
    private fun turned(top: Vec3): Curve? {
        val frame = (path as? Circle)?.frame ?: return null
        if (beyond !is Plane || (frame.z cross beyond.frame.z).length > tolerance.angular) return null
        val off = top - frame.origin
        return Circle(frame.copy(origin = frame.origin + frame.z * (off dot frame.z)), (off - frame.z * (off dot frame.z)).length)
    }
}

/**
 * A ball of [radius] that rolls on the floor and over the rim of the [low] wall, as [OverRoll] has it along an edge with
 * ends: it touches the floor and passes through the rim. Its round runs from its contact on the floor up to the rim,
 * where it meets the face beyond at an angle.
 */
internal class OverClosedRim(private val low: LowWall, private val radius: Double, private val tolerance: Tolerance) {
    private val rim = low.rim
    private val floor: Surface = low.floor.surface
    private val offset: Surface = floor.offset(radius * (if (low.floor.forward) 1.0 else -1.0))
    private val known = mutableMapOf<Double, At>()

    /** The ball where it passes through the rim at a parameter of it: its [centre], its [foot] on the floor, and how each moves along the rim. */
    private class At(val centre: Vec3, val moves: Vec3, val foot: Vec3, val footing: Vec3)

    private fun refuse(at: Vec3): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a fillet's ball cannot roll on ${low.floor.name} and over the top of ${low.wall.name} all the way round",
        listOf(at),
    )

    /**
     * About where the ball's centre is as it passes through [q] of the rim, which runs [along] there: its radius from
     * [q] square to the rim, and its radius off the floor's tangent plane under [q], on the wall's open side.
     */
    private fun guess(q: Vec3, along: Vec3): Vec3 {
        val under = floor.point(floor.parameters(q))
        val n = low.floor.normalAt(under)
        val u = (n - along * (n dot along)).normalized()
        val w = along cross u
        val (a, b) = (n dot u) to (n dot w)
        val level = 1.0 - (n dot (q - under)) / radius
        val reach = sqrt(a * a + b * b)
        if (abs(level) > reach) refuse(q)
        val (base, spread) = atan2(b, a) to acos(level / reach)
        return listOf(base + spread, base - spread).map { q + (u * cos(it) + w * sin(it)) * radius }
            .maxBy { (it - q) dot low.wall.normalAt(q) }
    }

    private fun at(s: Double): At = known.getOrPut(s) {
        val q = rim.curve.point(s)
        val runs = rim.curve.derivative(s)
        val along = runs.normalized()
        val u = (guess(q, along) - q).normalized()
        val w = along cross u
        val onRing = { a: Double -> q + (u * cos(a) + w * sin(a)) * radius }
        val angle = newton(
            0.0,
            { a -> offset.signedDistance(onRing(a)) },
            { a -> offset.normal(offset.parameters(onRing(a))) dot (w * cos(a) - u * sin(a)) * radius },
            tolerance,
        ) ?: refuse(q)
        val centre = onRing(angle)
        // The centre stays its radius from the rim, square to it, and on the floor's offset.
        val way = (centre - q) cross offset.normal(offset.parameters(centre))
        val rate = way dot along
        if (abs(rate) <= tolerance.angular * radius) refuse(q)
        val moves = way * (runs.length * (1.0 - ((centre - q) dot rim.curve.curvature(s))) / rate)
        val out = floor.gradient(centre)
        val off = floor.signedDistance(centre)
        At(centre, moves, centre - out * off, moves - out * (out dot moves) - floor.hessian(centre) * moves * off)
    }

    /** The round in two pieces, from the floor to the rim. */
    fun pieces(): List<RimPiece> {
        val marks = listOf(rim.start, (rim.start + rim.end) / 2, rim.end)
        val tops = listOf(rim.startVertex, Vertex(rim.curve.point(marks[1])), rim.startVertex)
        val feet = listOf(Vertex(at(marks[0]).foot), Vertex(at(marks[1]).foot)).let { it + it.first() }
        return (0..1).map { half ->
            val (from, to) = marks[half] to marks[half + 1]
            val (surface, spine, contact) = turned() ?: fitted(from, to)
            val onFloor = Edge(contact, from, to, feet[half], feet[half + 1])
            val on = onFloor.midpoint
            // A round of a concave edge faces its ball's centre.
            val forward = (surface.normal(surface.parameters(on)) dot (spine.point(spine.parameter(on)) - on)) > 0.0
            RimPiece(surface, forward, Along(onFloor, true), Along(Edge(rim.curve, from, to, tops[half], tops[half + 1]), true), radius)
        }
    }

    /** The round's surface from [from] to [to] of the rim, with the ball's centre path and its contact on the floor, each fitted to the resolution. */
    private fun fitted(from: Double, to: Double): Triple<Surface, Curve, Curve> {
        val (spine, contact) = hermitesThrough(
            listOf(
                { s: Double -> at(s).centre } to { s: Double -> at(s).moves },
                { s: Double -> at(s).foot } to { s: Double -> at(s).footing },
            ),
            from,
            to,
            tolerance.linear / 2,
        )
        return Triple(Pipe(spine, radius, floor, -PI), spine, contact)
    }

    /** The same about the axis of a rim that is a circle over a flat floor square to that axis: a torus, between circles. */
    private fun turned(): Triple<Surface, Curve, Curve>? {
        val circle = rim.curve as? Circle ?: return null
        val axis = circle.frame.z
        if (floor !is Plane || (axis cross low.floor.normalAt(at(rim.start).foot)).length > tolerance.angular) return null
        val about = { p: Vec3 ->
            (p - circle.frame.origin).let {
                circle.frame.copy(origin = circle.frame.origin + axis * (it dot axis)) to
                    (it - axis * (it dot axis)).length
            }
        }
        val (middle, major) = about(at(rim.start).centre)
        val (level, reach) = about(at(rim.start).foot)
        return Triple(Torus(middle, major, radius), Circle(middle, major), Circle(level, reach))
    }
}
