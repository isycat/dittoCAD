package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.offset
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
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.abs

/** A wheel's faces: those that go [whole] round, the [roots] between teeth, and each tooth's ends by its two sides. */
private class ToothedWheel private constructor(
    private val axis: Frame,
    private val tolerance: Tolerance,
    val whole: List<Face>,
    private val roots: List<Face>,
    val teeth: Map<Map<Face, Cone>, List<Face>>,
) {
    fun withoutTeeth(): Body? = turned(whole.map(::listOf) + roots.groupBy(::rims).values)

    fun withTeethAllRound(): Body? = turned(whole.map(::listOf) + tips.values)

    /** The name [end] goes by in the wheel [withTeethAllRound]. */
    fun roundName(end: Face): FaceName = tips.getValue(rims(end)).first().name

    private inner class Rim(circle: Circle) {
        val height = (circle.frame.origin - axis.origin) dot axis.z
        val radius = circle.radius

        fun same(other: Rim) = abs(height - other.height) <= tolerance.linear && abs(radius - other.radius) <= tolerance.linear
    }

    private val arcs = (whole + roots + teeth.values.flatten()).flatMap(Face::edges).distinct()
        .mapNotNull { edge -> (edge.curve as? Circle)?.takeIf { axis.sharesAxis(it.frame, tolerance) }?.let { edge to Rim(it) } }.toMap()

    /** Each arc's whole circle, the arc itself where it is one. */
    private val circles: Map<Edge, Edge> = arcs.keys.groupBy { edge -> arcs.values.first { it.same(arcs.getValue(edge)) } }
        .flatMap { (rim, edges) -> (edges.singleOrNull { it.isClosed } ?: circle(rim)).let { round -> edges.map { it to round } } }.toMap()

    private fun circle(rim: Rim): Edge {
        val curve = Circle(Frame(axis.origin + axis.z * rim.height, axis.x, axis.y), rim.radius)
        val seam = Vertex(curve.point(0.0))
        return Edge(curve, 0.0, TWO_PI, seam, seam)
    }

    private fun rims(face: Face): Set<Edge> = face.edges.mapNotNullTo(LinkedHashSet(), circles::get)

    private val tips = teeth.values.flatten().groupBy(::rims)

    private fun turned(rings: List<List<Face>>): Body? =
        Body(rings.map(::ring)).takeIf { made -> made.faces.isNotEmpty() && made.edges.all { made.facesOn(it).size == 2 } }

    private fun ring(pieces: List<Face>): Face {
        val face = pieces.first()
        val rims = face.loops.flatMap(Loop::coedges).filter { it.edge in circles }.distinctBy { circles.getValue(it.edge) }
        return Face(face.surface, face.forward, rims.map { Loop(listOf(around(it))) }, face.name)
    }

    private fun around(use: Coedge): Coedge {
        val round = circles.getValue(use.edge)
        val alike = ((use.edge.curve as Circle).frame.z dot (round.curve as Circle).frame.z) > 0.0
        return Coedge(round, use.forward == alike)
    }

    companion object {
        /** [body] read as a wheel about [axis]; null where a face neither turns about it nor is a round side of one tooth. */
        fun of(body: Body, axis: Frame, tolerance: Tolerance): ToothedWheel? {
            val (round, sides) = body.faces.partition { axis.turns(it, tolerance) }
            val walls = sides.associateWith { side -> body.coneOutside(side) ?: return null }
            val beside = round.associateWith { face -> body.facesBeside(face).filter { it in walls } }
            val (whole, pieces) = round.partition { beside.getValue(it).isEmpty() }
            val (ends, roots) = pieces.partition { piece ->
                beside.getValue(piece).all { walls.getValue(it).signedDistance(piece.edges.middle()) < 0.0 }
            }
            val teeth = ends.groupBy { end -> beside.getValue(end).associateWith(walls::getValue) }
            val sided = teeth.keys.flatMap { it.keys }
            val paired = teeth.keys.all { it.size == 2 } && sided.size == sides.size && sided.toSet() == sides.toSet()
            return ToothedWheel(axis, tolerance, whole, roots, teeth).takeIf { paired && teeth.isNotEmpty() }
        }

        private fun List<Edge>.middle(): Vec3 = fold(Vec3.ZERO) { sum, edge -> sum + edge.midpoint } * (1.0 / size)
    }
}

private fun Frame.sharesAxis(other: Frame, tolerance: Tolerance) =
    (z cross other.z).length <= tolerance.angular && offAxis(other.origin) <= tolerance.linear

private fun Frame.turns(face: Face, tolerance: Tolerance): Boolean = when (val surface = face.surface) {
    is Plane -> (z cross surface.frame.z).length <= tolerance.angular
    is Cylinder -> sharesAxis(surface.frame, tolerance)
    is Cone -> sharesAxis(surface.frame, tolerance)
    else -> false
}

// Where the walls behind a tooth's sides meet over its root, its room stands apart from the hollow of the wheel without teeth.
internal class ToothRooms(private val body: Body, private val wall: Double, private val name: String, private val asked: Tolerance) {
    private val tolerance = asked.over(body)

    /** [body] opened through its flat ring [opening], [hollowed] shelling the wheel without teeth; null where it is no such wheel. */
    fun opened(opening: FaceName, hollowed: (Body) -> Body?): Body? {
        val face = body.facesCalled(opening).singleOrNull()?.takeIf { it.surface is Plane } ?: return null
        val axis = (face.edges.firstOrNull()?.curve as? Circle)?.frame ?: return null
        return ToothedWheel.of(body, axis, tolerance)?.takeIf { face in it.whole }
            ?.let { wheel -> outcomeOf { hollow(wheel, face, hollowed) }.orNull() }
            ?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun hollow(wheel: ToothedWheel, opening: Face, hollowed: (Body) -> Body?): Body? {
        val bare = wheel.withoutTeeth() ?: return null
        val made = hollowed(bare) ?: return null
        val kept = bare.faces.mapTo(LinkedHashSet()) { it.name } - opening.name
        val (rim, inner) = made.faces.filter { it.name !in kept }.partition { opening.name == it.name || opening.name in it.origins }
        val opened = carriedBody(body, mapOf(opening to rim), inner)
        val rooms = wheel.withTeethAllRound()?.let { rooms(wheel, it) }
        return rooms?.flatMap(Body::faces)?.let { if (it.isEmpty()) opened else Booleans.subtract(opened, Body(it), asked).orFail() }
            ?.takeIf { it.shells.size == made.shells.size + rooms.size }
    }

    private fun rooms(wheel: ToothedWheel, blank: Body): List<Body> {
        val under = Resurfacing(blank, OffsetMove({ -wall }, asked, true), asked).result()
        return wheel.teeth.map { (sides, ends) ->
            val between = sides.map { (side, cone) -> behind(side, cone) }.reduce { a, b -> Booleans.intersect(a, b, asked).orFail() }
            val room = Booleans.intersect(under, between, asked).orFail()
            named(room, ends.associateBy(wheel::roundName), sides.keys)
        }.filterNot(Body::isEmpty)
    }

    /** [room] with its faces named after the [ends] and [sides] of its own tooth, and past them after the wheel's. */
    private fun named(room: Body, ends: Map<FaceName, Face>, sides: Set<Face>): Body = Body(
        room.faces.map { face ->
            val behind = ends[face.name] ?: sides.firstOrNull { face.name.value.startsWith("${it.name}.") }
            val called = behind?.name ?: "${face.name}.${sides.first().name}"
            Face(face.surface, face.forward, face.loops, FaceName("$name.$called"))
        },
    )

    /** What lies behind [side]'s wall, as far as the body goes. */
    private fun behind(side: Face, cone: Cone): Body {
        val inner = cone.offset(-wall) as Cone
        val reach = ((body.bounds.center - inner.frame.origin) dot inner.frame.z) + body.bounds.size.length
        val apex = Vec2(0.0, -inner.radius / inner.slope)
        val profile = Profile.polygon(listOf(apex, Vec2(inner.radius + inner.slope * reach, reach), Vec2(0.0, reach)))
        val half = Frame(inner.frame.origin, inner.frame.x, inner.frame.z)
        return Solids.revolve(profile, half, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, side.name.value, asked).orFail()
    }
}
