package dittocad.kernel.construct

import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.wrapped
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
import dittocad.kernel.topology.withFaces
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.atan2

/** This body, [before] with [move] made, its fillets' pieces between the sides they touch where a resize changes those ([ChangedSides]). */
internal fun Body.withSidesChanged(before: Body, move: SurfaceMove, tolerance: Tolerance): Body =
    (move as? ShiftMove)?.let { ChangedSides(this, tolerance).mended(before, it.resized) } ?: this

/** This body with the two edges at each of [points] made one. */
internal fun Body.joinedAt(points: Set<Vertex>, tolerance: Tolerance): Body {
    if (points.isEmpty()) return this
    val beside = points.flatMap { facesAt[it].orEmpty() }.distinct().sortedWith(inBodyOrder)
    if (beside.isEmpty()) return this
    val joined = beside.zip(Simplifier(tolerance).joinEdges(beside, points::contains)).filterNot { (was, now) -> was === now }
    return withFaces(joined.associate { (was, now) -> was to listOf(now) })
}

/**
 * A fillet whose ball runs on from face to face on both its sides is in pieces, parted where it leaves a face on either.
 * Rolled anew beside a face made anew, its ball may come to the end of a face on one side before that on the other, where
 * it came to it after: the piece between the two then has both its rails turned round. Between them it touches the other
 * two of the four faces there, and is made anew between those, the pieces at its ends cut back to it.
 */
internal class ChangedSides(private val body: Body, private val tolerance: Tolerance) {
    private val borders = RoundBorders(tolerance)

    /**
     * [body] with each piece among [rolled] and beside them whose rails run the other way than in [before] made anew between
     * its other sides. A face two of them lie on is whole only once both are made: no body between is measured.
     */
    fun mended(before: Body, rolled: Set<FaceName>): Body {
        val changed = LinkedHashMap<Face, Face>()
        around(before, rolled).fold(body) { made, was ->
            val face = made.facesCalled(was.name).singleOrNull()
            val turned = face?.let { turnedRails(was, it) } ?: return@fold made
            val replaced = outcomeOf { ChangedSides(made, tolerance).changed(face, turned) }.orNull() ?: return@fold made
            val first = changed.entries.associate { (from, to) -> to to from }
            replaced.forEach { (from, to) -> changed[first[from] ?: from] = to }
            Body(made.faces.map { replaced[it] ?: it }, null)
        }
        return if (changed.isEmpty()) body else carriedBody(body, changed.mapValues { listOf(it.value) }, emptyList())
    }

    /** The faces [rolled] names in [before], and those that meet them along an arc across the fillet. */
    private fun around(before: Body, rolled: Set<FaceName>): List<Face> {
        val named = rolled.mapNotNull { before.facesCalled(it).singleOrNull() }
        return (named + named.flatMap { face -> face.edges.filter { it.curve is Circle }.flatMap(before::facesOn) }).distinct()
    }

    /** The two of [face]'s four edges, across from each other, that alone run the other way than in [was]; null where there are none. */
    private fun turnedRails(was: Face, face: Face): List<Coedge>? {
        val old = was.loops.singleOrNull()?.coedges.orEmpty()
        val uses = face.loops.singleOrNull()?.coedges.orEmpty()
        val turned = uses.indices.filter { old.size == uses.size && (chord(old[it]) dot chord(uses[it])) < 0.0 }
        val opposite = turned.size == 2 && uses.size == turned.size * 2 && (turned.last() - turned.first()) * 2 == uses.size
        return if (opposite) turned.map(uses::get) else null
    }

    private fun chord(use: Coedge): Vec3 = use.endVertex.position - use.startVertex.position

    private fun across(edge: Edge, face: Face): Face? = body.facesOn(edge).singleOrNull { it !== face }

    /** Where the ball leaves a face: the edge it leaves it over, the corner it did so at, and the face beyond. */
    private class Leaving(val seam: Edge, val corner: Vertex, val left: Face, val onto: Face)

    /** The ball at a [centre], touching a face at [on] and the one on its other side at [opposite]. */
    private class Ball(val centre: Vec3, val on: Vertex, val opposite: Vertex)

    private fun changed(piece: Face, rails: List<Coedge>): Map<Face, Face> {
        val leaving = rails.map { leaving(piece, it) }
        val arcs = leaving.map { one -> piece.edges.single { edge -> rails.none { it.edge === edge } && ends(edge, one.corner) } }
        // Where the ball leaves the one side it still runs along the face the other side's piece before ran along.
        val balls = leaving.indices.map { at -> ballAt(leaving[at], arcs[at], leaving[1 - at].onto) }
        return Pieces(piece, rails, leaving, arcs, balls).result()
    }

    private fun ends(edge: Edge, at: Vertex) = edge.startVertex === at || edge.endVertex === at

    private fun refuse(at: Vertex): Nothing =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "a ball leaving its sides in the other order is not rolled here yet", listOf(at.position))

    /** Where the ball leaves the face across [rail] of [piece]: at the end of it where that face ends and another begins. */
    private fun leaving(piece: Face, rail: Coedge): Leaving {
        val left = across(rail.edge, piece) ?: refuse(rail.startVertex)
        val seams = listOf(rail.startVertex, rail.endVertex).flatMap { corner ->
            left.edges.filter { it !== rail.edge && ends(it, corner) }.mapNotNull { seam ->
                val onto = across(seam, left)?.takeIf { beyond -> piece.edges.none { arc -> beyond in body.facesOn(arc) } }
                onto?.let { Leaving(seam, corner, left, it) }
            }
        }
        return seams.singleOrNull() ?: refuse(rail.startVertex)
    }

    /** The ball of [arc] where it touches [one]'s seam and [other]: found along the seam from the corner it left it at. */
    private fun ballAt(one: Leaving, arc: Edge, other: Face): Ball {
        val circle = arc.curve as? Circle ?: refuse(one.corner)
        val side = { face: Surface -> if (face.signedDistance(circle.frame.origin) < 0.0) -circle.radius else circle.radius }
        val (on, against) = side(one.left.surface) to side(other.surface)
        val centre = { t: Double -> one.seam.curve.point(t).let { it + one.left.surface.gradient(it) * on } }
        val near = if (one.corner === one.seam.startVertex) one.seam.start else one.seam.end
        val reach = 2.0 * arc.startVertex.position.distanceTo(arc.endVertex.position) / one.seam.curve.derivative(near).length
        val off = OfNumber { t -> other.surface.signedDistance(centre(t)) - against }
        if (off(near - reach) * off(near + reach) > 0.0) refuse(one.corner)
        val at = monotoneRoot(off, near - reach, near + reach)
        val middle = centre(at)
        val foot = middle - other.surface.gradient(middle) * other.surface.signedDistance(middle)
        return if (abs(off(at)) <= tolerance.linear) Ball(middle, Vertex(one.seam.curve.point(at)), Vertex(foot)) else refuse(one.corner)
    }

    /** The faces round [piece] with it between the two faces the ball runs [onto][Leaving.onto], from the one of [balls] to the other. */
    private inner class Pieces(
        private val piece: Face,
        private val rails: List<Coedge>,
        private val leaving: List<Leaving>,
        private val arcs: List<Edge>,
        private val balls: List<Ball>,
    ) {
        private val radius = (arcs.first().curve as Circle).radius

        /** The arc each ball leaves its side along, which the piece now ends on at the other end than it did. */
        private val sections = listOf(1, 0).map { at ->
            arcs[at] to section(balls[1 - at], fromSeam = arcs[at].endVertex === leaving[at].corner)
        }

        /** Each edge that ran to a corner of the piece, ending where it does now, and the arcs. */
        private val anew: Map<Edge, Edge> = leaving.indices.flatMap { at ->
            val (own, other) = balls[at] to balls[1 - at]
            // The corner the ball left this side at, and the one it came to this side's rail at.
            val left = leaving[at]
            val came = listOf(rails[at].startVertex, rails[at].endVertex).single { it !== left.corner }
            val next = left.onto.edges.single { it !== left.seam && ends(it, left.corner) }
            val before = left.left.edges.single { it !== rails[at].edge && ends(it, came) }
            listOf(
                left.seam to ended(left.seam, left.corner, own.on),
                next to ended(next, left.corner, other.opposite),
                before to ended(before, came, own.on),
            )
        }.toMap() + sections

        private val rolled = rolled()

        /** The line the piece touches each face it runs on to along. */
        private val touching = leaving.indices.map { at ->
            val (from, to) = balls[at].on to balls[1 - at].opposite
            val chord = to.position - from.position
            val straight = Edge(Line(from.position, chord.normalized()), 0.0, chord.length, from, to)
            val onto = leaving[at].onto
            borders.between(rolled.touching(straight, onto, onto.surface), from, to)?.edge ?: refuse(from)
        }

        fun result(): Map<Face, Face> {
            val gone = rails.mapTo(LinkedHashSet()) { it.edge }
            val beside = (anew.keys + gone).flatMap(body::facesOn).distinct().filter { it !== piece }
            val (arc, made) = sections.first()
            val use = across(arc, piece)?.loops.orEmpty().flatMap { it.coedges }.single { it.edge === arc }
            val border = chainedLoops(listOf(Coedge(made, !use.forward)), touching + sections.last().second) ?: refuse(made.startVertex)
            return beside.associateWith { face -> face.withLoops(face.loops.map { bordered(face, it, gone) }) } +
                (piece to Face(rolled.surface, forward(), border, piece.name, piece.origins))
        }

        /** [loop] of [face] with its edges as they run now: without the rail the piece left it by, with the one it comes to it by. */
        private fun bordered(face: Face, loop: Loop, gone: Set<Edge>): Loop {
            val uses = loop.coedges.filterNot { it.edge in gone }.map { use -> anew[use.edge]?.let { Coedge(it, use.forward) } ?: use }
            val closed = uses.indices.all { uses[it].endVertex === uses[(it + 1) % uses.size].startVertex }
            val added = touching.filterIndexed { at, _ -> leaving[at].onto === face }
            return if (closed) Loop(uses) else chainedLoops(uses, added)?.singleOrNull() ?: refuse(uses.first().startVertex)
        }

        /** [edge] ending at [to] in place of [corner], along its own curve. */
        private fun ended(edge: Edge, corner: Vertex, to: Vertex): Edge {
            val first = corner === edge.startVertex
            val was = if (first) edge.start else edge.end
            val found = edge.curve.parameter(to.position)
            val at = edge.curve.period?.let { wrapped(found, was - it / 2, it) } ?: found
            val (start, end) = if (first) at to edge.end else edge.start to at
            if (start >= end) refuse(to)
            return Edge(edge.curve, start, end, if (first) to else edge.startVertex, if (first) edge.endVertex else to)
        }

        /** The circle the ball touches both faces on, the short way between them, [fromSeam] or to it. */
        private fun section(ball: Ball, fromSeam: Boolean): Edge {
            val (from, to) = if (fromSeam) ball.on to ball.opposite else ball.opposite to ball.on
            val x = (from.position - ball.centre).normalized()
            val end = to.position - ball.centre
            val y = (end - x * (end dot x)).normalized()
            return Edge(Circle(Frame(ball.centre, x, y), radius), 0.0, atan2(end dot y, end dot x), from, to)
        }

        /** Whether the piece's face holds the body on the ball's side. */
        private fun forward(): Boolean = arcs.first().let { arc ->
            (piece.normalAt(arc.midpoint) dot (arc.midpoint - (arc.curve as Circle).frame.origin)) > 0.0
        }

        /** The ball rolled between the two faces it runs on to. */
        private fun rolled(): RoundAnew.Made {
            val (first, second) = sections.map { it.second }
            val ball = Sphere(Frame.WORLD.copy(origin = balls.first().centre), radius)
            val seat = Face(ball, forward(), listOf(Loop(listOf(Coedge(first, true), Coedge(second, true)))), piece.name)
            val between = listOf(leaving.first().onto) to listOf(leaving.last().onto)
            return RolledRound(seat, between, tolerance, radius, passing = balls.first().centre).made(AsTheyLie)
        }
    }

    private object AsTheyLie : RoundAnew.Placing {
        override fun surfaceOf(face: Face): Surface = face.surface

        override fun gone(face: Face, p: Vec3): Vec3 = Vec3.ZERO
    }
}
