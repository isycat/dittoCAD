package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.runOnReach
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.round

/**
 * A fillet of one edge between any two faces, its ends decided by a cut and not by what stands at them. The ball
 * rolled between the two faces' surfaces is carried on past both ends of the edge, as far as its path goes. What it
 * cannot reach, between the two surfaces and the ball's, is one wedge. The solid less the lump of it that the wedge holds
 * along the edge is the fillet, whatever faces the wedge crosses on its way out of the solid: a face the edge ends on,
 * an edge it runs on into, a rim, the rest of a split edge. An inside edge is filled the same way: the wedge's lump
 * outside the solid along the edge is added. The wedge stops at an end of the edge only where it would run on into the
 * solid's own volume (or, filling, out of it): there it ends square to the ball's path.
 */
internal class CarriedCut(
    private val body: Body,
    private val joints: Set<Vertex>,
    private val ball: RollingBall,
    private val name: String,
    private val tolerance: Tolerance,
    private val curvedCarry: Boolean,
) {
    private val own = setOf(ball.first.name, ball.second.name)

    private val edge = ball.edge
    private val size = ball.size
    val path = ball.path
    private val convex = ball.convex
    private val blendName = FaceName(listOf(ball.first.name.value, ball.second.name.value).sorted().joinToString("|", "$name[", "]"))

    private fun footOn(surface: Surface, centre: Vec3): Vec3 = surface.point(surface.parameters(centre))

    private fun speed(at: Double): Double = path.derivative(at).length

    /** One section of the wedge, where the ball's centre is at [at] of its path. */
    private inner class Cut(val at: Double) {
        val centre = path.point(at)
        val along = path.derivative(at).normalized()
        val onFirst = Vertex(footOn(ball.first.surface, centre))
        val onSecond = Vertex(footOn(ball.second.surface, centre))
        val apex = Vertex(apexOf(centre, along, onFirst.position, onSecond.position))
        val arc: Edge by lazy {
            along(Circle(Frame.fromZ(centre, along, onFirst.position - centre), size), onFirst, onSecond, apex.position)
        }
        val sideFirst: Edge by lazy { across(ball.first.surface, onFirst) }
        val sideSecond: Edge by lazy { across(ball.second.surface, onSecond) }

        private fun across(surface: Surface, contact: Vertex): Edge {
            val middle = (contact.position + apex.position) / 2.0
            return along(sectionOf(surface, Plane(Frame.fromZ(centre, along)), contact.position, apex.position), contact, apex, middle)
        }

        fun cap(outward: Vec3, tag: String): Face {
            val flat = Plane(Frame.fromZ(centre, outward))
            val inward = apex.position - arc.midpoint
            return Face(flat, true, listOf(loopOf(listOf(arc, sideFirst, sideSecond), flat, true, arc, inward)), FaceName("$name.$tag"))
        }
    }

    /** Where the two faces' surfaces meet in the plane through [centre] square to [along]. */
    private fun apexOf(centre: Vec3, along: Vec3, onFirst: Vec3, onSecond: Vec3): Vec3 {
        val (a, b) = (onFirst - centre) / size to (onSecond - centre) / size
        val start = centre + (a + b) * (size / (1.0 + (a dot b)))
        val surfaces = listOf(ball.first.surface, ball.second.surface)
        val gap = { p: Vec3 -> surfaces.maxOf { abs(it.signedDistance(p)) } }
        val nearer = { p: Vec3 ->
            val gaps = surfaces.map { it.signedDistance(p) } + ((p - centre) dot along)
            val (n1, n2, n3) = surfaces.map { it.normal(it.parameters(p)) } + along
            val det = n1 dot (n2 cross n3)
            val step = ((n2 cross n3) * gaps[0] + (n3 cross n1) * gaps[1] + (n1 cross n2) * gaps[2]) / det
            (p - step).takeIf { abs(det) > tolerance.angular }
        }
        val settled = generateSequence(start) { p -> nearer(p)?.takeIf { gap(it) < gap(p) } }.last()
        return settled.takeIf { gap(it) <= tolerance.linear } ?: fail(
            FailureKind.INVALID_INPUT,
            "the fillet's ball does not fit between ${ball.first.name} and ${ball.second.name} all along the edge",
            listOf(centre),
            listOf(ball.first.name, ball.second.name),
        )
    }

    /**
     * The curve the two faces' surfaces meet in through [from] and [to]: the edge's own where it reaches them, else, the
     * wedge carried past the edge's ends, their meeting followed on out there.
     */
    private fun meetingThrough(from: Vec3, to: Vec3): Curve {
        val off = { curve: Curve, p: Vec3 -> curve.point(curve.parameter(p)).distanceTo(p) }
        if (off(edge.curve, from) + off(edge.curve, to) <= tolerance.linear * 2) return edge.curve
        val region = Aabb(from, from).including(to).including(edge.midpoint).grown(size)
        val meeting = intersect(ball.first.surface, ball.second.surface, tolerance, region)
        val curves = (meeting as? SurfaceIntersection.Curves)?.curves.orEmpty()
        return curves.minByOrNull { off(it, from) + off(it, to) }?.takeIf { off(it, from) + off(it, to) <= tolerance.linear * 2 }
            ?: noSection(from)
    }

    /** The curve [surface] is cut in by [plane] that passes [from] and [to]. */
    private fun sectionOf(surface: Surface, plane: Plane, from: Vec3, to: Vec3): Curve {
        if (surface is Plane) return Line(from, (to - from).normalized())
        val region = Aabb(from, from).including(to).grown(size)
        val curves = (intersect(surface, plane, tolerance, region) as? SurfaceIntersection.Curves)?.curves.orEmpty()
        val off = { curve: Curve, p: Vec3 -> curve.point(curve.parameter(p)).distanceTo(p) }
        return curves.minByOrNull { off(it, from) + off(it, to) }?.takeIf { off(it, from) + off(it, to) <= tolerance.linear * 2 }
            ?: noSection(from)
    }

    private fun noSection(at: Vec3): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a fillet's section does not cross a face in one curve",
        listOf(at),
    )

    /** [edges] in a loop of a face on [surface], run so that from [test]'s middle the face lies towards [inward]. */
    private fun loopOf(edges: List<Edge>, surface: Surface, forward: Boolean, test: Edge, inward: Vec3): Loop {
        val loop = Loop(walk(edges.first().startVertex, edges))
        val at = test.midpoint
        val normal = surface.normal(surface.parameters(at)) * (if (forward) 1.0 else -1.0)
        val runs = test.curve.derivative((test.start + test.end) / 2)
        val wanted = ((normal cross runs) dot inward) > 0.0
        return if (loop.coedges.first { it.edge === test }.forward == wanted) loop else loop.reversed()
    }

    private fun closed(curve: Curve): Edge {
        val vertex = Vertex(curve.point(0.0))
        return Edge(curve, 0.0, checkNotNull(curve.period), vertex, vertex)
    }

    private fun sideForward(face: Face): Boolean = face.forward == convex

    /** The wedge between the sections at [from] and [to] of the path, ended flat at both. */
    private fun wedge(from: Double, to: Double): Body {
        val (low, high) = Cut(from) to Cut(to)
        val middle = Cut((from + to) / 2)
        val onFirst = along(ball.firstContact, low.onFirst, high.onFirst, middle.onFirst.position)
        val onSecond = along(ball.secondContact, low.onSecond, high.onSecond, middle.onSecond.position)
        val apex = along(meetingThrough(low.apex.position, high.apex.position), low.apex, high.apex, middle.apex.position)
        val across = { one: Edge, other: Edge -> other.curve.point(other.parameterOf(one.midpoint)) - one.midpoint }
        val blend = Face(
            ball.surface,
            false,
            listOf(loopOf(listOf(onFirst, high.arc, onSecond, low.arc), ball.surface, false, onFirst, across(onFirst, onSecond))),
            blendName,
        )
        val side = { face: Face, contact: Edge, lowSide: Edge, highSide: Edge, tag: String ->
            val forward = sideForward(face)
            val loop = loopOf(listOf(apex, highSide, contact, lowSide), face.surface, forward, contact, across(contact, apex))
            Face(face.surface, forward, listOf(loop), FaceName("$name.$tag"))
        }
        return Body(
            listOf(
                blend,
                side(ball.first, onFirst, low.sideFirst, high.sideFirst, "first"),
                side(ball.second, onSecond, low.sideSecond, high.sideSecond, "second"),
                low.cap(-low.along, "low"),
                high.cap(high.along, "high"),
            ),
        )
    }

    /** The wedge all the way round a closed path: three bands. */
    private fun ring(): Body {
        val (onFirst, onSecond, apex) = Triple(closed(ball.firstContact), closed(ball.secondContact), closed(edge.curve))
        val across = { one: Edge, other: Edge -> other.curve.point(other.curve.parameter(one.midpoint)) - one.midpoint }
        val band = { surface: Surface, forward: Boolean, one: Edge, other: Edge, named: FaceName ->
            val loops = listOf(one to other, other to one).map { (rim, opposite) ->
                loopOf(listOf(rim), surface, forward, rim, across(rim, opposite))
            }
            Face(surface, forward, loops, named)
        }
        return Body(
            listOf(
                band(ball.surface, false, onFirst, onSecond, blendName),
                band(ball.first.surface, sideForward(ball.first), apex, onFirst, FaceName("$name.first")),
                band(ball.second.surface, sideForward(ball.second), apex, onSecond, FaceName("$name.second")),
            ),
        )
    }

    /** The path's parameters at the edge's two ends, in order, the edge's middle between them. */
    private fun span(): Pair<Double, Double> {
        val (startAt, endAt) = path.parameter(edge.startVertex.position) to path.parameter(edge.endVertex.position)
        val period = path.period ?: return minOf(startAt, endAt) to maxOf(startAt, endAt)
        if (edge.isClosed) return startAt to startAt + period
        val ahead = (path.parameter(edge.midpoint) - startAt).mod(period) <= (endAt - startAt).mod(period)
        return if (ahead) startAt to startAt + (endAt - startAt).mod(period) else endAt to endAt + (startAt - endAt).mod(period)
    }

    private fun endAt(at: Double): Vertex {
        val there = path.point(at)
        return listOf(edge.startVertex, edge.endVertex).minBy { it.position.distanceTo(there) }
    }

    /**
     * How far, in the path's parameter, the wedge can be carried past one end along [way]: to where a line leaves the
     * solid's box, half the [rest] of a closed path, no further along any other.
     */
    private fun room(at: Double, way: Double, rest: Double?): Double = when {
        path is Line && edge.curve is Line -> {
            val from = path.point(at)
            val heading = path.derivative(at) * way
            val corners = body.bounds.let { (min, max) ->
                listOf(min.x, max.x).flatMap { x -> listOf(min.y, max.y).flatMap { y -> listOf(min.z, max.z).map { z -> Vec3(x, y, z) } } }
            }
            (corners.maxOf { (it - from) dot heading.normalized() }.coerceAtLeast(0.0) + size) / heading.length
        }
        rest != null && edge.curve.period != null && ending.isNotEmpty() -> rest / 2
        curvedCarry && path is IntersectionCurve && path.period == null -> clearOf(path.knots, at, way)
        else -> 0.0
    }

    /**
     * How far along [knots] past [at], going [way], the ball's centre first stands a radius out past every other face at
     * the edge's end there; not at all where it never does.
     */
    private fun clearOf(knots: List<Double>, at: Double, way: Double): Double = clearing(knots, at, way).first

    /** How far past [at] the centre first stands clear, and whether the path ends before it does. */
    private fun clearing(knots: List<Double>, at: Double, way: Double): Pair<Double, Boolean> {
        val vertex = endAt(at)
        val heading = path.derivative(at) * way
        // A wall the path runs into ends the wedge where it stands ([ending]); the faces the path leaves through are passed.
        val ends = body.facesAt[vertex].orEmpty().filter { it.name !in own && (it.normalAt(vertex.position) dot heading) > 0.0 }
        if (ends.isEmpty()) return (if (ending.isEmpty()) 0.0 else size / speed(at)) to false
        val out = { p: Vec3 -> ends.all { it.surface.signedDistance(p) * (if (it.forward) 1.0 else -1.0) >= size } }
        val ahead = (if (way > 0) knots else knots.asReversed()).filter { (it - at) * way > 0.0 }
        val clear = ahead.firstOrNull { out(path.point(it)) }
        return (clear?.let { abs(it - at) } ?: 0.0) to (clear == null)
    }

    /** The free ends of a curved open path, each as its parameter and the way past it. */
    private val curvedEnds: List<Pair<Double, Double>> by lazy {
        val open = curvedCarry && path is IntersectionCurve && path.period == null
        if (!open) emptyList() else span().let { (from, to) -> listOf(from to -1.0, to to 1.0) }.filter { (at, _) -> endAt(at) !in joints }
    }

    /** Whether the wedge differs from one ended square: carried past an end along a curved path, or let by a wall alongside. */
    val carries: Boolean by lazy {
        ending.size != walls.size || curvedEnds.any { (at, way) -> clearOf((path as IntersectionCurve).knots, at, way) > 0.0 }
    }

    /** Whether the path stops at a B-spline face's border before the ball clears an end: its faces must run on. */
    val runsOut: Boolean by lazy {
        listOf(ball.first, ball.second).any { it.surface is BSplineSurface } &&
            curvedEnds.any { (at, way) -> clearing((path as IntersectionCurve).knots, at, way).second }
    }

    /** Whether [other] rises from [face] along the edge [between] them: an inside corner there. */
    private fun rises(face: Face, other: Face, between: Edge): Boolean {
        val uses = face.loops.flatMap(Loop::coedges).firstOrNull { it.edge === between } ?: return false
        val at = between.midpoint
        val runs = between.curve.derivative((between.start + between.end) / 2).normalized() * (if (uses.forward) 1.0 else -1.0)
        return ((face.normalAt(at) cross runs) dot other.normalAt(at)) > tolerance.angular
    }

    /** The flat faces that end the wedge: the [walls] but, carried along a curved path, those it rolls by. */
    private val ending: List<Face> by lazy { walls.filterNot { curvedCarry && alongside(it) } }

    /**
     * The flat faces beside either of the wedge's two faces across an inside corner (filling, an outside one), which
     * stand in the ball's way, the whole edge lying to one side of each.
     */
    private val walls: List<Face> by lazy {
        listOf(ball.first, ball.second).flatMap { face ->
            face.edges.filter { it !== edge }.flatMap { between ->
                body.facesOn(between).filter { other ->
                    other.name !in own && other.surface is Plane && rises(face, other, between) == convex
                }
            }
        }.distinct().filter { wall ->
            val ahead = { p: Vec3 -> (wall.surface.signedDistance(p) * (if (wall.forward) 1.0 else -1.0)) * (if (convex) 1.0 else -1.0) }
            listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { ahead(it) >= -tolerance.linear }
        }
    }

    // A wall the edge runs along at both its ends, square to it there, does not stand in the ball's way: the ball rolls by it.
    private fun alongside(wall: Face): Boolean = listOf(edge.start, edge.end).all { t ->
        val way = edge.curve.derivative(t).normalized()
        abs(wall.normalAt(edge.curve.point(t)) dot way) <= tolerance.angular
    }

    /** [tool] less what of it lies past each of the [ending] faces' planes. */
    private fun ended(tool: Body): Body = ending.fold(tool) { left, wall ->
        val plane = wall.surface as Plane
        val outward = plane.frame.z * (if (wall.forward == convex) 1.0 else -1.0)
        val reach = left.bounds.size.length + (left.bounds.center - plane.frame.origin).length
        val frame = Frame.fromZ(plane.frame.origin, outward)
        val corner = plane.frame.origin - (frame.x + frame.y) * reach - frame.z * (2 * reach)
        val past = Solids.box(Vec3(2 * reach, 2 * reach, 2 * reach), "$name.past", Frame(corner, frame.x, frame.y), tolerance).orFail()
        Booleans.subtract(left, past, tolerance).orFail()
    }

    /** Whether [lump] lies along the edge: its box holds the edge's middle. */
    private fun holdsEdge(lump: Body): Boolean = lump.bounds.contains(edge.midpoint, maxOf(tolerance.linear, body.fit))

    /** The solid cut or filled by all of [tool], and the lumps the tool holds of the solid, or, filling, holds outside it. */
    private fun cut(on: Body, tool: Body): Pair<Body, List<Body>> = if (convex) {
        val (made, taken) = Booleans.subtractSeeingTaken(on, tool, tolerance).orFail()
        made to taken.ifEmpty { Booleans.intersect(on, tool, tolerance).orFail().shells.map { Body(it) } }
    } else {
        Booleans.union(on, tool, tolerance).orFail() to Booleans.subtract(tool, on, tolerance).orFail().shells.map { Body(it) }
    }

    /** Fails where the wedge meets more of the solid than lies along its edge. */
    private fun aside(): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a blend past pieces of the body that lie side by side along its edge is not built yet",
        listOf(edge.midpoint),
        listOf(ball.first.name, ball.second.name),
    )

    /** A cut made, and whether a lump it took along the edge reaches further past the edge's low or high end than the ball does. */
    private class Tried(val made: Body, val pastLow: Boolean, val pastHigh: Boolean)

    /**
     * [on] with the edge filleted. The wedge is carried on past each free end; where the lump it then takes reaches
     * further past that end than the ball's own radius, it has run on into the volume there, and the cut is made again
     * with the wedge stopped at that end.
     */
    fun result(on: Body): Body {
        val carried = tried(on, stopLow = false, stopHigh = false)
        if (!carried.pastLow && !carried.pastHigh) return carried.made
        val stopped = tried(on, carried.pastLow, carried.pastHigh)
        if (stopped.pastLow || stopped.pastHigh) {
            aside()
        }
        return stopped.made
    }

    /** Where along the path the corners of [lumps] lie, counted round a closed path on the side of [middle]. */
    private fun reached(lumps: List<Body>, middle: Double): List<Double> = lumps.flatMap { it.vertices }.map { vertex ->
        val at = path.parameter(vertex.position)
        path.period?.let { at + it * round((middle - at) / it) } ?: at
    }

    /** How far the wedge goes: the edge's own [from] and [to] of the path, its ends [low] and [high], the ends left free. */
    private class Carry(val from: Double, val to: Double, val low: Double, val high: Double, val freeLow: Boolean, val freeHigh: Boolean)

    /** Where the wedge ends past the edge's end [at], going [way]: at a joint, a ball's reach on where it is stopped, else carried. */
    private fun endPast(at: Double, way: Double, free: Boolean, rest: Double?): Double = when {
        endAt(at) in joints -> at
        free -> at + way * room(at, way, rest)
        ending.isEmpty() -> at
        else -> at + way * size / speed(at)
    }

    private fun carry(stopLow: Boolean, stopHigh: Boolean): Carry {
        val (from, to) = span()
        val rest = path.period?.let { it - (to - from) }
        val freeLow = endAt(from) !in joints && (edge.isClosed || !stopLow)
        val freeHigh = endAt(to) !in joints && (edge.isClosed || !stopHigh)
        return Carry(from, to, endPast(from, -1.0, freeLow, rest), endPast(to, 1.0, freeHigh, rest), freeLow, freeHigh)
    }

    /** Whether the wedge goes all the way round: a closed edge, or an arc of a rim that walls end, free at both ends. */
    private fun wholeRim(carry: Carry): Boolean =
        path.period != null && (edge.isClosed || (carry.freeLow && carry.freeHigh && ending.isNotEmpty() && edge.curve.period != null))

    private fun tried(on: Body, stopLow: Boolean, stopHigh: Boolean): Tried {
        val carry = carry(stopLow, stopHigh)
        val whole = wholeRim(carry)
        val (made, lumps) = cut(on, ended(if (whole) ring() else wedge(carry.low, carry.high)))
        val mine = lumps.filter(::holdsEdge)
        if (mine.isEmpty() && lumps.isNotEmpty()) {
            aside()
        }
        val ends = reached(mine, (carry.from + carry.to) / 2)
        val slack = { at: Double -> (size + maxOf(tolerance.linear, body.fit)) / speed(at) }
        val pastLow = !whole && carry.freeLow && ends.any { it < carry.from - slack(carry.from) }
        val pastHigh = !whole && carry.freeHigh && ends.any { it > carry.to + slack(carry.to) }
        val done = if (mine.size == lumps.size || pastLow || pastHigh) made else again(on, ends, carry.low..carry.high, whole)
        return Tried(done, pastLow, pastHigh)
    }

    /** The cut made again with the wedge no longer than [ends], where the lumps along the edge lie, and the ball's reach past them. */
    private fun again(on: Body, ends: List<Double>, carried: ClosedFloatingPointRange<Double>, whole: Boolean): Body {
        val margin = { at: Double -> size / speed(at) }
        val (lowest, highest) = ends.min().let { it - margin(it) } to ends.max().let { it + margin(it) }
        val (start, end) = if (whole) lowest to highest else maxOf(carried.start, lowest) to minOf(carried.endInclusive, highest)
        if (path.period?.let { end - start >= it } == true) {
            aside()
        }
        val (made, lumps) = cut(on, ended(wedge(start, end)))
        if (!lumps.all(::holdsEdge)) {
            aside()
        }
        return made
    }

    companion object {
        /**
         * [body] with [edges] filleted: one edge, or a run of edges each running on into the next smoothly, the ball rolling
         * on over them, one wedge to each edge, the wedges meeting square to the path where the edges join. Null where the
         * edges are no such run, or where the solid so made is not sound.
         */
        fun of(body: Body, edges: List<Edge>, section: Section, name: String, tolerance: Tolerance): Body? {
            if (edges.isEmpty() || !tangentChains(body, edges.take(1)).containsAll(edges)) return null
            val ends = edges.filterNot(Edge::isClosed).flatMap { listOf(it.startVertex, it.endVertex) }
            val joints = ends.filterTo(LinkedHashSet()) { vertex -> ends.count { it === vertex } > 1 }
            val reach = body.runOnReach((section as? Section.Round)?.radius ?: 0.0)
            // A piece on its faces run on is given the path its ball rolls on them as drawn, which it walks on from.
            val piece = { edge: Edge, curved: Boolean, drawn: Curve? ->
                val uses = body.facesOn(edge).map { face ->
                    val held = if (drawn != null && !runsInto(body, face, edge)) runOn(face, reach, tolerance) else face
                    held to face.loops.flatMap(Loop::coedges).first { it.edge === edge }
                }
                CarriedCut(body, joints, RollingBall(edge, uses, section, name, tolerance, drawn), name, tolerance, curved)
            }
            val cuts = { curved: Boolean -> edges.map { piece(it, curved, null) } }
            // Carried past its ends along a curved path, a wedge runs on over its faces' surfaces where its own path stops at
            // their borders first; where no end is carried, that is refused, or the solid so made is not sound, it ends square
            // at the edge's ends.
            val plain = outcomeOf { cuts(true) }.orNull()
            val curved = plain?.let { pieces ->
                outcomeOf { edges.zip(pieces).map { (edge, cut) -> if (cut.runsOut) piece(edge, true, cut.path) else cut } }.orNull()
            }
            curved?.takeIf { pieces -> pieces.any { it.carries } }?.let { pieces -> outcomeOf { made(body, pieces, tolerance) }.orNull() }
                ?.let { return it }
            return made(body, cuts(false), tolerance)
        }

        private fun made(body: Body, pieces: List<CarriedCut>, tolerance: Tolerance): Body? =
            pieces.fold(body) { cut, piece -> piece.result(cut) }.takeIf { BodyCheck.findingsSince(it, listOf(body), tolerance).isEmpty() }

        // Past an end of [edge], a face that meets another B-spline face there would run on along that face at a shallow angle.
        private fun runsInto(body: Body, face: Face, edge: Edge): Boolean = face.edges.filter { it !== edge }.any { side ->
            listOf(edge.startVertex, edge.endVertex).any { it === side.startVertex || it === side.endVertex } &&
                body.facesOn(side).any { other -> other !== face && other.surface is BSplineSurface }
        }

        // [face] where it lies on a B-spline, that surface run on past its borders by [reach], the face where it was.
        private fun runOn(face: Face, reach: Double, tolerance: Tolerance): Face {
            val surface = face.surface as? BSplineSurface ?: return face
            val on = surface.runOnPastBorders(reach, tolerance)
            return if (on === surface) face else Face(on, face.forward, face.loops, face.name, face.origins)
        }
    }
}
