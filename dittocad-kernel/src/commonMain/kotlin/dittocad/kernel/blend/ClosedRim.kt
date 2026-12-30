package dittocad.kernel.blend

import dittocad.kernel.blend.ChangingStep.Along
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Meeting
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
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.crossingsOf
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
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
 * it would be: the foot of a shaft's shallow step, or the floor of a shallow counterbore, rounded larger than it is deep.
 * The ball rolls on the floor and over the wall's top edge, its rim, as it does over a straight wall's ([OverClosedRim]),
 * and nothing of the wall is left. Turned about an axis, the round is one face all the way round, so that the edge it
 * leaves is one too, for a fillet of that edge to run all the way round.
 */
internal class ClosedRim(private val body: Body, private val name: String, private val tolerance: Tolerance) {
    /** [body] with [edge] rounded so at [radius]; null where it is no such edge, or the ball's contact stays on the wall somewhere. */
    fun made(edge: Edge, radius: Double): Body? {
        val uses = body.usesOf[edge].orEmpty().takeIf { edge.isClosed && it.size == 2 } ?: return null
        val shelf = uses.singleOrNull { it.first.surface is Plane }?.first
        if (shelf != null && edge.curve is Circle) {
            val side = uses.single { it.first !== shelf }.first
            roundedShelf(edge, shelf, side, radius)?.let { return it }
        }
        return overWall(edge, uses, radius)
    }

    private fun overWall(edge: Edge, uses: List<Pair<Face, Coedge>>, radius: Double): Body? {
        // Reading the faces costs next to nothing beside the ball, which most closed edges need not have rolled.
        val walls = uses.mapNotNull { (wall, _) -> lowWall(edge, uses.first { it.first !== wall }.first, wall) }
        val ball = walls.firstOrNull()
            ?.let { outcomeOf { RollingBall(edge, uses, Section.Round(radius), name, tolerance) }.orNull() } ?: return null
        // Past both faces' far edges the ball touches neither face.
        val low = walls.filter { pastAllRound(ball, it) }.singleOrNull() ?: return null
        val round = RimRound(body, low, name)
        return outcomeOf { round.made(OverClosedRim(low, radius, tolerance).pieces()) }.orNull()
            ?.takeIf { BodyCheck.newFindings(it, listOf(body), tolerance.over(body)).isEmpty() }
    }

    private fun innerRim(edge: Edge, shelf: Face, side: Face): Edge? {
        val circle = edge.curve as? Circle ?: return null
        val wall = side.surface as? Cylinder ?: return null
        if (shelf.loops.size != 2 || shelf.edges.size != 2 || !isConvex(edge, shelf, side)) return null
        val rim = shelf.edges.singleOrNull { it !== edge && it.isClosed } ?: return null
        val other = rim.curve as? Circle ?: return null
        val inner = body.facesOn(rim).singleOrNull { it !== shelf } ?: return null
        val next = inner.surface as? Cylinder ?: return null
        return rim.takeIf { aligned(circle, other, wall, next) && !isConvex(it, shelf, inner) }
    }

    private fun aligned(circle: Circle, other: Circle, wall: Cylinder, next: Cylinder): Boolean {
        val axis = circle.frame.z
        val origin = circle.frame.origin
        val level = abs((other.frame.origin - origin) dot axis) <= tolerance.linear
        return level && (other.frame.z cross axis).length <= tolerance.angular &&
            BallPastAxis.turnedAbout(wall, origin, axis, tolerance) && BallPastAxis.turnedAbout(next, other.frame.origin, axis, tolerance)
    }

    // The round passes through the untouched inner rim, even when its centre lies beyond the axis.
    private fun roundedShelf(edge: Edge, shelf: Face, side: Face, radius: Double): Body? {
        val rim = innerRim(edge, shelf, side) ?: return null
        val circle = edge.curve as Circle
        val other = rim.curve as Circle
        val width = abs(circle.radius - other.radius)
        if (width <= tolerance.linear || width >= radius) return null
        val origin = circle.frame.origin
        if (origin.distanceTo(other.frame.origin) > tolerance.linear) {
            return eccentric(edge to rim, shelf, side, radius)
        }
        val level = origin - shelf.normalAt(edge.midpoint) * sqrt(width * (2 * radius - width))
        val contact = circle.copy(frame = circle.frame.copy(origin = level))
        val foot = Vertex(contact.point(edge.start))
        val moved = Edge(contact, edge.start, edge.end, foot, foot)
        val major = if (circle.radius > other.radius) circle.radius - radius else circle.radius + radius
        val torus = Torus(contact.frame, major, radius)
        val seam = seamBetween(torus.parameters(foot.position).y, torus.parameters(rim.midpoint).y)
        return overShelf(edge, shelf, side, moved, torus.copy(seam = seam))
    }

    private fun eccentric(ends: Pair<Edge, Edge>, shelf: Face, side: Face, radius: Double): Body? {
        val down = -shelf.normalAt(ends.first.midpoint)
        val fill = offsetShelf(ends, side, down, radius, tolerance) ?: return null
        val foot = Vertex(fill.contact.point(0.0))
        val moved = Edge(fill.contact, 0.0, fill.contact.period ?: return null, foot, foot)
        return overShelf(ends.first, shelf, side, moved, fill.surface)
    }

    private fun overShelf(edge: Edge, shelf: Face, side: Face, moved: Edge, surface: Surface): Body? {
        if (side.locate(moved.midpoint, tolerance) != Containment.INSIDE) return null
        val called = FaceName(listOf(side.name.value, shelf.name.value).sorted().joinToString("|", "$name[", "]"))
        val ending = { face: Face ->
            face.loops.map { loop -> Loop(loop.coedges.map { if (it.edge === edge) it.copy(edge = moved) else it }) }
        }
        val round = Face(surface, true, ending(shelf), called)
        val made = carriedBody(body, mapOf(side to listOf(side.withLoops(ending(side))), shelf to emptyList()), listOf(round))
        return made.takeIf { BodyCheck.newFindings(it, listOf(body), tolerance.over(body)).isEmpty() }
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

// At each turn of the outer wall the ball's centre is one radius from the inner circle.
internal fun offsetShelf(ends: Pair<Edge, Edge>, side: Face, down: Vec3, radius: Double, tolerance: Tolerance): ChangingStep.Fill? {
    val outer = ends.first.curve as? Circle ?: return null
    val inner = ends.second.curve as? Circle ?: return null
    val wall = side.surface as? Cylinder ?: return null
    val edge = ends.first
    val axis = outer.frame.z
    val shift = inner.frame.origin - outer.frame.origin
    val aligned = BallPastAxis.turnedAbout(wall, outer.frame.origin, axis, tolerance)
    val off = shift.length
    val width = abs(outer.radius - inner.radius)
    val spans = off > tolerance.linear && off < width && width + off < radius
    val level = (inner.frame.z cross axis).length <= tolerance.angular && abs(shift dot axis) <= tolerance.linear
    if (!aligned || !spans || !level) return null
    val major = if (outer.radius > inner.radius) outer.radius - radius else outer.radius + radius
    if (major <= off + tolerance.linear) return null
    val base = Circle(outer.frame, major)
    val cylinder = Cylinder(outer.frame, major)
    val torus = Torus(inner.frame, inner.radius, radius)
    val trace = Meeting(cylinder, torus).trace(edge.start..edge.start + 2 * PI, closed = true) { t ->
        val point = base.point(t)
        val gap = (point - inner.frame.origin).length - inner.radius
        point + down * sqrt((radius - gap) * (radius + gap))
    }
    val path = IntersectionCurve(cylinder, torus, trace)
    return ChangingStep.Fill(path, Pipe(path, radius, wall, -PI), ContactCurve(path, wall), null)
}

/** [body] with the pieces of a round in the place of the [low] wall: the floor ends at their contacts, the face beyond at their tops. */
internal class RimRound(private val body: Body, private val low: LowWall, private val name: String) {
    fun made(pieces: List<RimPiece>): Body {
        val asRoot = runs(low.root, pieces.first().onFloor)
        val wallRuns = body.usesOf.getValue(low.root).single { it.first === low.wall }.second.forward
        val faces = pieces.singleOrNull()?.let { listOf(band(it, wallRuns == asRoot)) } ?: inTurn(pieces, wallRuns == asRoot)
        val swaps = mapOf(
            low.root to (pieces.map { it.onFloor } to asRoot),
            low.rim to (pieces.map { it.onTop } to runs(low.rim, pieces.first().onTop)),
        )
        val replaced = mapOf(low.wall to emptyList<Face>()) +
            swaps.keys.flatMapTo(LinkedHashSet(), body::facesOn).filter { it !== low.wall }.associateWith { face ->
                listOf(Face(face.surface, face.forward, face.loops.map { swapped(it, swaps) }, face.name, face.origins))
            }
        return body.replacingFaces(replaced, faces)
    }

    /** The round in one [piece] all the way round, running along its contact as it is laid where [ahead]. */
    private fun band(piece: RimPiece, ahead: Boolean): Face =
        Face(piece.surface, piece.forward, listOf(use(piece.onFloor, ahead), use(piece.onTop, !ahead)).map { Loop(listOf(it)) }, called())

    /** The round's [pieces], each from the one before to the one after it, running along their contacts as they are laid where [ahead]. */
    private fun inTurn(pieces: List<RimPiece>, ahead: Boolean): List<Face> {
        // The cut across the round where each piece starts, from the floor up, shared with the piece before.
        val across = pieces.map { piece ->
            val (foot, top) = listOf(piece.onFloor, piece.onTop).map { if (it.up) it.edge.startVertex else it.edge.endVertex }
            val out = piece.surface.normal(piece.surface.parameters(foot.position)) * (if (piece.forward) 1.0 else -1.0)
            // A round of a concave edge faces its ball's centre.
            arc(foot.position + out * piece.radius, foot, top, piece.radius)
        }.let { it + it.first() }
        return pieces.mapIndexed { i, piece ->
            // The round takes the wall's place: it runs along its contact as the wall ran along the edge at its foot.
            val loop = if (ahead) {
                listOf(use(piece.onFloor, true), Coedge(across[i + 1], true), use(piece.onTop, false), Coedge(across[i], false))
            } else {
                listOf(use(piece.onFloor, false), Coedge(across[i], true), use(piece.onTop, true), Coedge(across[i + 1], false))
            }
            Face(piece.surface, piece.forward, listOf(Loop(loop)), called("#$i"))
        }
    }

    /** Whether [made], said the way the round is laid, runs the way [old] does beside it. */
    private fun runs(old: Edge, made: Along): Boolean {
        val way = made.edge.curve.derivative((made.edge.start + made.edge.end) / 2) * (if (made.up) 1.0 else -1.0)
        return (old.curve.derivative(old.curve.parameter(made.edge.midpoint)) dot way) > 0.0
    }

    private fun called(piece: String = ""): FaceName =
        FaceName(listOf(low.floor.name.value, low.wall.name.value).sorted().joinToString("|", "$name[", "]$piece"))

    /** [loop] with each edge of [swaps] given over for its pieces, laid as it ran or against it. */
    private fun swapped(loop: Loop, swaps: Map<Edge, Pair<List<Along>, Boolean>>): Loop = Loop(
        loop.coedges.flatMap { old ->
            val (made, same) = swaps[old.edge] ?: return@flatMap listOf(old)
            inSense(made, old.forward == same).map { use(it, true) }
        },
    )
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

    /** The round from the floor to the rim: in one piece where it is turned about an axis, else in two. */
    fun pieces(): List<RimPiece> {
        val foot = Vertex(at(rim.start).foot)
        turned()?.let { return listOf(piece(it, rim.start, rim.end, listOf(foot), listOf(rim.startVertex))) }
        val middle = (rim.start + rim.end) / 2
        val tops = listOf(rim.startVertex, Vertex(rim.curve.point(middle)))
        val feet = listOf(foot, Vertex(at(middle).foot))
        return listOf(
            piece(fitted(rim.start, middle), rim.start, middle, feet, tops),
            piece(fitted(middle, rim.end), middle, rim.end, feet.reversed(), tops.reversed()),
        )
    }

    /** The piece of the round [laid] from [from] to [to] of the rim, from the first of [feet] and [tops] to the last. */
    private fun piece(laid: Triple<Surface, Curve, Curve>, from: Double, to: Double, feet: List<Vertex>, tops: List<Vertex>): RimPiece {
        val (surface, spine, contact) = laid
        val onFloor = Edge(contact, from, to, feet.first(), feet.last())
        val on = onFloor.midpoint
        // A round of a concave edge faces its ball's centre.
        val forward = (surface.normal(surface.parameters(on)) dot (spine.point(spine.parameter(on)) - on)) > 0.0
        return RimPiece(surface, forward, Along(onFloor, true), Along(Edge(rim.curve, from, to, tops.first(), tops.last()), true), radius)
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

    /** The same about the axis of a rim that is a circle over a floor turned about that axis: a torus, between circles. */
    private fun turned(): Triple<Surface, Curve, Curve>? {
        val circle = rim.curve as? Circle ?: return null
        val axis = circle.frame.z
        if (!turnedAbout(circle.frame)) return null
        val about = { p: Vec3 ->
            (p - circle.frame.origin).let {
                circle.frame.copy(origin = circle.frame.origin + axis * (it dot axis)) to
                    (it - axis * (it dot axis)).length
            }
        }
        val (middle, major) = about(at(rim.start).centre)
        val (level, reach) = about(at(rim.start).foot)
        // Seamed away from the round, which would cross it all the way round otherwise.
        val whole = Torus(middle, major, radius)
        val (foot, top) = listOf(at(rim.start).foot, rim.startVertex.position).map { whole.parameters(it).y }
        return Triple(whole.copy(seam = seamBetween(foot, top)), Circle(middle, major), Circle(level, reach))
    }

    /** Whether the floor is turned about the axis of [frame]: a plane square to it, or a round surface about it. */
    private fun turnedAbout(frame: Frame): Boolean {
        val about = when (floor) {
            is Plane -> return (frame.z cross floor.frame.z).length <= tolerance.angular
            is Cylinder -> floor.frame
            is Cone -> floor.frame
            is Torus -> floor.frame
            else -> return false
        }
        return (frame.z cross about.z).length <= tolerance.angular &&
            ((about.origin - frame.origin) cross frame.z).length <= tolerance.linear
    }
}
