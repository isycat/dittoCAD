package dittocad.kernel.construct

import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.boolean.coincident
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import dittocad.kernel.topology.renamed
import kotlin.math.abs
import kotlin.math.atan2

/**
 * A pin's wall pulled out past the edge of what it stands on: a cone or cylinder whose faces run from a foot, where they
 * meet faces that stay, to an end ringed round its axis that the move carries, as a drive dog's pin standing out of a
 * disk's rim, its tip rounded. Pulled out far enough, the pin's wall rises over the round at the disk's top edge, and
 * the faces met one at a time cannot follow: past the round lies the disk's top, which the wall would run along without
 * end. The pin is cut across between its foot and its end: the end is moved on its own, its wall meeting the cut flat as
 * it does any wall it runs along, and the foot gets the layer its wall sweeps, run on deep into what it stands on and
 * joined to it, so the wall meets each face round its foot where it would moved alone. What of the layer rises over a
 * flat face the wall runs alongside, as the disk's top, is taken off over the whole of that face: the pin stands proud
 * of the disk's top as far in as the disk's edge, and no further.
 */
internal object Pins {
    /**
     * [body] with [face] pulled out [distance] by the [ways]' move, where it is the wall of a pin. Null where the move
     * goes in, [face] is no such wall, or no whole solid is made.
     */
    fun moved(body: Body, face: FaceName, distance: Double, tolerance: Tolerance, ways: Ways): Body? {
        val footing = footingOf(Asked(body, face, distance, tolerance), ways.move) ?: return null
        val (rest, end) = ways.cut { footing.cut() } ?: return null
        return ways.alone(end)?.let { footing.made(rest, it) }
    }

    /**
     * How the faces are [move]d, how the pin's end cut off is moved, [alone], and how the body cut in two is kept from
     * one distance to the next, [cut].
     */
    class Ways(val move: SurfaceMove, val cut: (() -> Pair<Body, Body>?) -> Pair<Body, Body>?, val alone: (Body) -> Body?)

    /** A move asked for: [face] of [body] out [distance]. */
    private class Asked(val body: Body, val face: FaceName, val distance: Double, val requested: Tolerance) {
        val tolerance = requested.over(body)
    }

    private fun footingOf(asked: Asked, move: SurfaceMove): Footing? {
        val wall = asked.body.faceCalled(asked.face)?.takeIf { asked.distance > 0.0 } ?: return null
        val turned = Turned.of(wall.surface) ?: return null
        val surface = move.surfaceOf(wall)
        return Turned.of(surface)?.takeIf { turned.sharesAxis(it, asked.tolerance) }?.let { shifted ->
            Pin.of(asked.body, wall, move, turned, asked.tolerance)?.let { pin -> Footing(asked, turned, shifted, surface, pin) }
        }
    }

    /**
     * A pin's wall: its [pieces], the faces round its foot that stay [beside] it, the [seams] where its pieces meet, and
     * where along the axis its foot and its [end] lie.
     */
    private class Pin(
        val footAt: ClosedFloatingPointRange<Double>,
        val end: ClosedFloatingPointRange<Double>,
        val pieces: Set<Face>,
        val beside: Set<Face>,
        val seams: List<Edge>,
    ) {
        /** Which way along the axis the end lies from the foot. */
        val toward: Double get() = if (end.start > footAt.endInclusive) 1.0 else -1.0

        /** Where along the axis the pin is cut across: halfway between its foot and its end. */
        val cut: Double get() = if (toward > 0.0) (footAt.endInclusive + end.start) / 2.0 else (footAt.start + end.endInclusive) / 2.0

        /** How far the cut lies from the foot, and from the end. */
        val clear: Double get() = abs(cut - (if (toward > 0.0) footAt.endInclusive else footAt.start))

        companion object {
            /**
             * The pin [wall] is of: the faces on its surface [move] moves; null where their edges to faces that stay
             * are all rings round the axis, as of a pin on a flat face square to it, it has no end, any seam between
             * them is not a straight line, or the foot and the end are not apart along the axis.
             */
            fun of(body: Body, wall: Face, move: SurfaceMove, turned: Turned, tolerance: Tolerance): Pin? {
                val pieces = reachable(wall) { piece ->
                    body.facesBeside(piece).filter { move.surfaceOf(it) != it.surface && coincident(wall, it, tolerance) }
                }.toSet()
                val users = body.facesOf
                val edges = pieces.flatMap { it.edges }.distinct()
                val others = { edge: Edge -> users.getValue(edge).filter { it !in pieces } }
                val (seams, bounding) = edges.partition { others(it).isEmpty() }
                // The end rings the axis, the faces past it carried with the wall or running along its move, as an end
                // square to the axis does.
                val (ends, foot) = bounding.partition { edge ->
                    turned.rings(edge) && others(edge).all { move.surfaceOf(it) != it.surface || it.squareTo(turned.frame.z) }
                }
                if (foot.isEmpty() || ends.isEmpty() || seams.any { it.curve !is Line }) return null
                val footAt = foot.flatMap(turned::heights).let { it.min()..it.max() }
                val endAt = ends.map { turned.along(it.midpoint) }.let { it.min()..it.max() }
                val apart = endAt.start > footAt.endInclusive || endAt.endInclusive < footAt.start
                return if (apart) Pin(footAt, endAt, pieces, foot.flatMapTo(LinkedHashSet()) { others(it) }, seams) else null
            }
        }
    }

    /** A cone or cylinder about its frame's axis: its radius where it stands at each place along that axis. */
    private class Turned(val frame: Frame, val radius: Double, val slope: Double) {
        fun along(p: Vec3): Double = (p - frame.origin) dot frame.z

        fun heights(edge: Edge): List<Double> {
            MoveWork.pinEdges++
            val ends = listOf(edge.startVertex.position, edge.endVertex.position)
            return (ends + edge.extremes(frame.z).map(edge.curve::point)).map(::along)
        }

        fun radiusAt(along: Double): Double = radius + slope * along

        /** Where on the axis [p] stands across from. */
        fun foot(p: Vec3): Vec3 = at(along(p))

        /** The place on the axis [along] it. */
        fun at(along: Double): Vec3 = frame.origin + frame.z * along

        /** The surface this is [scale] times as far out from its axis. */
        fun surface(scale: Double): Surface = if (slope ==
            0.0
        ) {
            Cylinder(frame, radius * scale)
        } else {
            Cone(frame, radius * scale, slope * scale)
        }

        /** The radius of [other], about the same axis, where this stands at [along]. */
        fun radiusOf(other: Turned, along: Double): Double = other.radiusAt(other.along(at(along)))

        fun sharesAxis(other: Turned, tolerance: Tolerance): Boolean = (frame.z cross other.frame.z).length <= tolerance.angular &&
            (other.frame.origin - foot(other.frame.origin)).length <= tolerance.linear

        /** Whether [edge] runs round the axis at one place along it. */
        fun rings(edge: Edge): Boolean = (edge.curve as? Circle)?.let { (it.frame.z cross frame.z).length == 0.0 } == true

        /** How far round the axis [p] lies, from the frame's x axis. */
        fun angleOf(p: Vec3): Double = (p - frame.origin).let { d -> wrapped(atan2(d dot frame.y, d dot frame.x), 0.0, TWO_PI) }

        companion object {
            fun of(surface: Surface): Turned? = when (surface) {
                is Cone -> Turned(surface.frame, surface.radius, surface.slope)
                is Cylinder -> Turned(surface.frame, surface.radius, 0.0)
                else -> null
            }
        }
    }

    /** The move [asked] of [pin]'s wall, from [turned] to [shifted], its surface [surface]. */
    private class Footing(asked: Asked, val turned: Turned, val shifted: Turned, val surface: Surface, val pin: Pin) {
        val body = asked.body
        val face = asked.face
        val distance = asked.distance
        val tolerance = asked.tolerance
        private val requested = asked.requested
        val axis = turned.frame.z * pin.toward
        val names = body.faces.mapTo(LinkedHashSet()) { it.name }

        // The layer runs as deep into what the pin stands on as its foot runs along the axis and as far again as the
        // wall goes, and on past the cut halfway to the end.
        val from = (pin.footAt.endInclusive - pin.footAt.start + distance).let { deep ->
            if (pin.toward > 0.0) pin.footAt.start - deep else pin.footAt.endInclusive + deep
        }
        val to = pin.cut + pin.toward * pin.clear / 2.0

        /** [body] cut across the pin: what stays, and the pin's end, its faces under their own names. */
        fun cut(): Pair<Body, Body>? {
            val across = body.bounds.size.length * 2.0
            val beyond = Solids.extrude(
                Profile.rectangle(across, across, Vec2(-across / 2.0, -across / 2.0)),
                Frame.fromZ(turned.at(pin.cut), axis),
                across,
                PIN,
                tolerance,
            ).orNull() ?: return null
            val (rest, taken) = Booleans.subtractSeeingTaken(body, beyond, tolerance, names).orNull() ?: return null
            return taken.singleOrNull()?.let { rest to restored(it) }
        }

        /** [rest] with the layer the wall sweeps joined to it, and [end] moved. */
        fun made(rest: Body, end: Body): Body? {
            val layer = layer() ?: return null
            val footed = Booleans.apply(BooleanKind.UNION, rest, layer, tolerance, names).orNull() ?: return null
            val made = Booleans.apply(BooleanKind.UNION, footed, end, tolerance, names).orNull() ?: return null
            return renamed(made).takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
        }

        /**
         * The layer between the wall as moved and a wall as far inside the old one, from deep in what the pin stands on
         * to past the cut, less what of it rises over a flat face the wall runs alongside, over the whole of that face.
         */
        private fun layer(): Body? {
            val outer = listOf(from, to).maxOf { turned.radiusOf(shifted, it) / turned.radiusAt(it) }
            val whole = layer(2.0 - outer)
            val pieces = pin.pieces.mapTo(LinkedHashSet()) { it.name }
            val flats = body.facesMeeting(whole.bounds, tolerance.linear).filter { f ->
                val plane = f.surface as? Plane
                plane != null && f !in pin.pieces && f !in pin.beside && abs(plane.frame.z dot axis) <= tolerance.angular &&
                    f.bounds.overlaps(whole.bounds, tolerance.linear)
            }
            return flats.fold(whole as Body?) { layer, flat ->
                // The face's outline whole, its holes filled: the wall rises over none of what the face goes round.
                layer?.let { stock ->
                    val prism = over(flat) ?: return null
                    Booleans.apply(BooleanKind.SUBTRACTION, stock, prism, requested, pieces).orNull()
                }
            }
        }

        private fun over(flat: Face): Body? {
            val rim = flat.loops.maxBy(::reach)
            val outline = Face(flat.surface, flat.forward, listOf(rim), flat.name)
            val name = "${face.value}~over~${flat.name.value}"
            val prism = Prisms.of(outline, distance * 2.0, name, tolerance).orNull() ?: return null
            // A side follows the face beside the rim when a mirror reverses the loop.
            val sides = rim.coedges.mapIndexed { index, use ->
                val beside = body.facesOn(use.edge).single { it !== flat }
                FaceName("$name.${ExtrusionRoles.side(0, index)}") to FaceName("$name~beside~${beside.name.value}")
            }.toMap()
            return prism.renamed { sides[it] ?: it }
        }

        /** How far across [loop] reaches. */
        private fun reach(loop: Loop): Double {
            val points = loop.coedges.flatMap { listOf(it.edge.startVertex.position, it.edge.midpoint) }
            return points.maxOf { p -> points.maxOf { q -> (p - q).length } }
        }

        /** The layer between the wall [low] times as far out from the axis as the old one and the wall as moved, from [from] to [to]. */
        private fun layer(low: Double): Body {
            val c0 = turned.at(from)
            val c1 = turned.at(to)
            val inner0 = ring(c0, turned.radiusAt(from) * low)
            val inner1 = ring(c1, turned.radiusAt(to) * low)
            val radial = (inner0.midpoint - c0).normalized()
            val innerLoops = listOf(Loop(listOf(Coedge(inner0, true))) to axis, Loop(listOf(Coedge(inner1, true))) to axis * -1.0)
            val inner = faceOf(turned.surface(low), innerLoops, radial * -1.0, FaceName("$PIN.inner"))
            val (outer0, outer1, walls) = walls(c0, c1)
            val end = { outer: List<Coedge>, ring: Edge, center: Vec3, outward: Vec3, name: String ->
                val inward = center - outer.first().edge.midpoint
                val loops = listOf(Loop(outer) to inward, Loop(listOf(Coedge(ring, true))) to (ring.midpoint - center))
                faceOf(Plane(Frame.fromZ(center, outward)), loops, outward, FaceName(name))
            }
            return Body(walls + listOf(inner, end(outer0, inner0, c0, axis * -1.0, "$PIN.from"), end(outer1, inner1, c1, axis, "$PIN.to")))
        }

        /**
         * The wall as moved from [c0] to [c1], a face for each piece of it, parted where the pieces meet and under each
         * piece's name; with the arcs round it at each end, in turn.
         */
        private fun walls(c0: Vec3, c1: Vec3): Triple<List<Coedge>, List<Coedge>, List<Face>> {
            val frame = turned.frame
            val circle0 = Circle(Frame(c0, frame.x, frame.y), turned.radiusOf(shifted, from))
            val circle1 = Circle(Frame(c1, frame.x, frame.y), turned.radiusOf(shifted, to))
            val seams = pin.seams.map { turned.angleOf(it.midpoint) }.sorted().ifEmpty { listOf(0.0) }
            val at0 = seams.map { Vertex(circle0.point(it)) }
            val at1 = seams.map { Vertex(circle1.point(it)) }
            val n = seams.size
            val span = { i: Int -> seams[i] to (if (i + 1 < n) seams[i + 1] else seams[0] + TWO_PI) }
            val arcs0 = seams.indices.map { i -> span(i).let { (a, b) -> Edge(circle0, a, b, at0[i], at0[(i + 1) % n]) } }
            val arcs1 = seams.indices.map { i -> span(i).let { (a, b) -> Edge(circle1, a, b, at1[i], at1[(i + 1) % n]) } }
            val walls = if (pin.seams.isEmpty()) {
                val loops = listOf(Loop(listOf(Coedge(arcs0[0], true))) to axis, Loop(listOf(Coedge(arcs1[0], true))) to axis * -1.0)
                listOf(faceOf(surface, loops, (arcs0[0].midpoint - c0).normalized(), face))
            } else {
                val lines = seams.indices.map { line(at0[it], at1[it]) }
                seams.indices.map { i ->
                    val (a, b) = span(i)
                    val name =
                        pin.pieces.firstOrNull { piece -> piece.interiorPoints().any { q -> within(turned.angleOf(q), a, b) } }?.name
                            ?: face
                    val loop =
                        Loop(
                            listOf(
                                Coedge(arcs0[i], true),
                                Coedge(lines[(i + 1) % n], true),
                                Coedge(arcs1[i], false),
                                Coedge(lines[i], false),
                            ),
                        )
                    faceOf(surface, listOf(loop to axis), (circle0.point((a + b) / 2.0) - c0).normalized(), name)
                }
            }
            return Triple(arcs0.map { Coedge(it, true) }, arcs1.map { Coedge(it, true) }, walls)
        }

        /** Whether [angle] lies from [a] round to [b]. */
        private fun within(angle: Double, a: Double, b: Double): Boolean = wrapped(angle - a, 0.0, TWO_PI) < b - a

        /**
         * A face of [surface] facing [outward] at its first loop's first edge, each of its [loops] run with the face on
         * its left seen from outside, the face lying the way paired with the loop from that loop's first edge.
         */
        private fun faceOf(surface: Surface, loops: List<Pair<Loop, Vec3>>, outward: Vec3, name: FaceName): Face {
            val at = loops.first().first.coedges.first().edge.midpoint
            val forward = (surface.normal(surface.parameters(at)) dot outward) > 0.0
            val ordered = loops.map { (loop, inside) ->
                val first = loop.coedges.first()
                val tangent = first.edge.curve.derivative((first.edge.start + first.edge.end) / 2.0) * (if (first.forward) 1.0 else -1.0)
                val normal = surface.normal(surface.parameters(first.edge.midpoint)) * (if (forward) 1.0 else -1.0)
                if (((normal cross tangent) dot inside) >
                    0.0
                ) {
                    loop
                } else {
                    Loop(loop.coedges.asReversed().map { Coedge(it.edge, !it.forward) })
                }
            }
            return Face(surface, forward, ordered, name)
        }

        /** [cut] with each face cut from one of the body's under that name again. */
        private fun restored(cut: Body): Body = Body(
            cut.faces.map { f ->
                val own = f.origins.filter { it in names }.singleOrNull()
                if (own == null || own == f.name) f else Face(f.surface, f.forward, f.loops, own, f.origins)
            },
        )

        /**
         * [made] with the faces the cut parted made one again, each under the name it had: the cut is no part of the
         * move. A face the move made where the wall rises over a flat face keeps the name it was made under.
         */
        private fun renamed(made: Body): Body = Body(
            Simplifier(tolerance, names).run(made.faces).map { f ->
                val own = f.origins.filterTo(LinkedHashSet()) { it in names }
                if (f.name !in names && own.size == 1) Face(f.surface, f.forward, f.loops, own.single(), f.origins) else f
            },
        )

        private fun ring(center: Vec3, radius: Double): Edge {
            val circle = Circle(Frame(center, turned.frame.x, turned.frame.y), radius)
            val v = Vertex(circle.point(0.0))
            return Edge(circle, 0.0, TWO_PI, v, v)
        }

        private fun line(from: Vertex, to: Vertex): Edge =
            Edge(Line(from.position, (to.position - from.position).normalized()), 0.0, from.position.distanceTo(to.position), from, to)
    }

    /** The name the solids the move is made with are made under: none of it is left. */
    private const val PIN = "pin~"
}

/** Whether this face is flat and square to [axis]. */
private fun Face.squareTo(axis: Vec3): Boolean = (surface as? Plane)?.let { (it.frame.z cross axis).length == 0.0 } == true
