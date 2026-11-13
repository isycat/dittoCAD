package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.MitreSeam
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.PlanarPath
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TorusSection
import dittocad.kernel.geometry.Touch
import dittocad.kernel.geometry.branchToward
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/** A face's turn at a vertex: the use of an edge arriving there and the use leaving. */
internal class Turn(val face: Face, val arriving: Coedge, val leaving: Coedge)

/** What blending does at a vertex: new ends of edges, where contact lines end, what faces and blend faces follow, and corner faces. */
internal class Joint(
    val ends: Map<Edge, Vertex> = emptyMap(),
    val contacts: Map<Pair<Edge, Face>, Vertex>,
    val links: Map<Face, List<Edge>> = emptyMap(),
    val blendEnds: Map<Edge, List<Edge>>,
    val corners: List<Face> = emptyList(),
)

/** The corner of a blend at a vertex where three planar faces meet, built in closed form from the sweeps' contact lines and surfaces. */
internal class Corners(
    private val sweeps: Map<Edge, Sweep>,
    private val arcs: Map<Edge, Rim>,
    private val alone: Map<Edge, Ending>,
    val name: String,
    val tolerance: Tolerance,
) {
    fun joint(vertex: Vertex, turns: List<Turn>): Joint {
        val edges = turns.flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct()
        val faces = turns.map(Turn::face)
        return curvedJoint(vertex, turns, edges, faces) ?: straightJoint(vertex, turns, edges, faces)
    }

    /** A corner where a blend on a curved edge or face, or a straight one beside curved faces, ends; null at any other. */
    private fun curvedJoint(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint? = when {
        meetsAsCurved(edges) -> aloneEnd(vertex, turns, edges, faces)
        edges.any { it in arcs } -> junction(vertex, turns, edges, faces)
        else -> curvedEnd(vertex, turns, edges, faces)
    }

    /** A corner of straight blends between planes. */
    private fun straightJoint(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint {
        requireBuildable(vertex, edges, faces)
        val blended = edges.filter { it in sweeps }.map(sweeps::getValue)
        val between = { a: Face, b: Face ->
            edges.single { edge -> turns.count { it.touches(edge) && (it.face === a || it.face === b) } == 2 }
        }
        return when (blended.size) {
            1 -> if (faces.size == CORNER_FACES) end(vertex, blended.single(), faces, between) else fan(vertex, blended.single(), turns)
            2 -> if (faces.size > CORNER_FACES && blended[0].shares(blended[1])) {
                fanMitre(vertex, blended[0], blended[1], faces, between)
            } else if (faces.size > CORNER_FACES) {
                twoApart(vertex, blended[0], blended[1], between)
            } else if (blended[0].convex == blended[1].convex) {
                mitre(vertex, blended[0], blended[1], between)
            } else {
                wrapJoint(vertex, blended[0], blended[1], between)
            }
            else -> when {
                blended.map(Sweep::convex).distinct().size > 1 -> MixedCorner(vertex, blended, faces, ::cornerName, tolerance).joint()
                blended.size < faces.size -> threeOfFour(vertex, blended, faces, between)
                else -> corner(vertex, blended, faces)
            }
        }
    }

    /** Blends on curved edges or of varying radius, or three where any is an arc, meet as curved blends do. */
    private fun meetsAsCurved(edges: List<Edge>): Boolean =
        edges.any { it in alone } || (edges.any { it in arcs } && edges.count { it in arcs || it in sweeps } == CORNER_FACES)

    private fun Turn.touches(edge: Edge) = arriving.edge === edge || leaving.edge === edge

    private fun Sweep.shares(other: Sweep) =
        forward === other.forward || forward === other.backward || backward === other.forward || backward === other.backward

    private fun requireBuildable(vertex: Vertex, edges: List<Edge>, faces: List<Face>) {
        val names = faces.map(Face::name)
        if (faces.size != edges.size || faces.size < CORNER_FACES) {
            notBuilt("a blend reaching a vertex whose faces do not fan round it once", vertex, names)
        }
        if (faces.size > CORNER_FACES) requireFanBuildable(vertex, edges, faces)
        if (faces.any { it.surface !is Plane } || edges.any { it.curve !is Line }) {
            notBuilt("a blend reaching a vertex with curved faces or edges", vertex, names)
        }
    }

    /** At a vertex of more than three faces: one blend, two or three of four alike, or every edge blended alike. */
    private fun requireFanBuildable(vertex: Vertex, edges: List<Edge>, faces: List<Face>) {
        val names = faces.map(Face::name)
        val blended = edges.mapNotNull(sweeps::get)
        val sharedPair = blended.size == 2 && faces.size == CORNER_FACES + 1 && blended.let { (a, b) -> a.convex == b.convex }
        val threeOfFour = blended.size == CORNER_FACES && faces.size == CORNER_FACES + 1
        if (blended.size in 2 until faces.size && !sharedPair && !threeOfFour) {
            notBuilt("some but not all of the edges blended at a vertex where ${faces.size} faces meet", vertex, names)
        }
        if (blended.map(Sweep::convex).distinct().size > 1 && blended.size > 2) {
            notBuilt("three or more blends of both kinds meeting at a vertex of more than three faces", vertex, names)
        }
    }

    private fun notBuilt(what: String, vertex: Vertex, faces: List<FaceName>): Nothing =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "$what is not built yet", listOf(vertex.position), faces)

    /**
     * One straight blend reaching a corner of three faces whose third face is curved, or meets its two along curves, as
     * where an earlier fillet cut the edge short: its contacts end where they cross those curves, and the third face's
     * surface cuts it between them. Null at any other corner.
     */
    private fun curvedEnd(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint? {
        val sweep = edges.mapNotNull(sweeps::get).singleOrNull() ?: return null
        val curved = faces.any { it.surface !is Plane } || edges.any { it.curve !is Line }
        if (!curved || faces.size != CORNER_FACES || edges.size != CORNER_FACES) return null
        val (x, y) = sweep.forward to sweep.backward
        val z = faces.single { it !== x && it !== y }
        if (listOf(x, y).any { (it.normalAt(vertex.position) - z.normalAt(vertex.position)).length <= SMOOTH }) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a blend ending where its edge runs on smoothly into an edge not blended is not built yet",
                listOf(vertex.position),
                faces.map(Face::name),
                remedy = "blend the edges it runs on into as well: the whole tangent chain",
            )
        }
        val between = { a: Face, b: Face ->
            edges.single { edge -> turns.count { it.touches(edge) && (it.face === a || it.face === b) } == 2 }
        }
        val (onX, onY) = between(x, z) to between(y, z)
        val endX = Vertex(reachOn(sweep.contact(x), onX, z, vertex, sweep.setback))
        val endY = Vertex(reachOn(sweep.contact(y), onY, z, vertex, sweep.setback))
        val ends = listOf(endX.position, endY.position)
        val section = sectionNear(sweep.surface, z.surface, vertex.position, sweep.section.size, tolerance, ends)
        val cap = along(section, endX, endY, vertex.position)
        return Joint(
            ends = mapOf(onX to endX, onY to endY),
            contacts = mapOf((sweep.edge to x) to endX, (sweep.edge to y) to endY),
            links = mapOf(z to listOf(cap)),
            blendEnds = mapOf(sweep.edge to listOf(cap)),
        )
    }

    /** Where [contact] reaches [edge] on the face beside [third]: the two lines' meeting, or where the contact crosses [third]'s surface on the edge. */
    private fun reachOn(contact: Line, edge: Edge, third: Face, vertex: Vertex, setback: Double): Vec3 {
        if (edge.curve is Line) return meet(contact, lineOf(edge), tolerance)
        val around = contact.parameter(vertex.position)
        val reach = setback * REACH_IN_SETBACKS
        return curveSurfaceContact(contact, around - reach, around + reach, third.surface, tolerance).parameters.map(contact::point)
            .filter { edge.distanceTo(it) <= tolerance.linear }
            .minByOrNull { it.distanceTo(vertex.position) }
            ?: fail(
                FailureKind.INVALID_INPUT,
                "a blend's contact misses an edge at its corner",
                listOf(vertex.position),
                listOf(third.name),
            )
    }

    /** One blended edge: its blend runs on to the third face and ends where that face's plane cuts it. */
    private fun end(vertex: Vertex, sweep: Sweep, faces: List<Face>, between: (Face, Face) -> Edge): Joint {
        val (x, y) = sweep.forward to sweep.backward
        val z = faces.single { it !== x && it !== y }
        val (onX, onY) = between(x, z) to between(y, z)
        val endX = Vertex(meet(sweep.contact(x), lineOf(onX), tolerance))
        val endY = Vertex(meet(sweep.contact(y), lineOf(onY), tolerance))
        val cap = along(section(sweep.surface, planeOf(z), tolerance), endX, endY, vertex.position)
        return Joint(
            ends = mapOf(onX to endX, onY to endY),
            contacts = mapOf((sweep.edge to x) to endX, (sweep.edge to y) to endY),
            links = mapOf(z to listOf(cap)),
            blendEnds = mapOf(sweep.edge to listOf(cap)),
        )
    }

    /** Two blends sharing face `s` meet in a seam down to edge `g`; where they reach `g` unevenly, the farther one cuts face `x`. */
    private fun mitre(vertex: Vertex, a: Sweep, b: Sweep, between: (Face, Face) -> Edge): Joint {
        val s = if (a.forward === b.forward || a.forward === b.backward) a.forward else a.backward
        val (x, y) = a.other(s) to b.other(s)
        val g = between(x, y)
        val start = Vertex(meet(a.contact(s), b.contact(s), tolerance))
        val away = if (g.startVertex === vertex) lineOf(g).direction else -lineOf(g).direction
        val onX = meet(a.contact(x), lineOf(g), tolerance)
        val onY = meet(b.contact(y), lineOf(g), tolerance)
        val reachX = (onX - vertex.position) dot away
        val reachY = (onY - vertex.position) dot away
        val seam = seam(a, b, vertex)
        return when {
            abs(reachX - reachY) <= tolerance.linear -> {
                val foot = Vertex(onX)
                val edge = along(seam, start, foot, vertex.position)
                Joint(
                    ends = mapOf(g to foot),
                    contacts = mapOf((a.edge to s) to start, (b.edge to s) to start, (a.edge to x) to foot, (b.edge to y) to foot),
                    blendEnds = mapOf(a.edge to listOf(edge), b.edge to listOf(edge)),
                )
            }
            reachX < reachY -> overrun(vertex, Mitre(a, b, s, g, start, seam), onY)
            else -> overrun(vertex, Mitre(b, a, s, g, start, seam), onX)
        }
    }

    /**
     * Two blends sharing face `s` where four faces meet: they meet in a seam down from `s` until it reaches the fourth
     * face `z`, which then cuts each blend on to where its contact with its other face meets `z`.
     */
    private fun fanMitre(vertex: Vertex, a: Sweep, b: Sweep, faces: List<Face>, between: (Face, Face) -> Edge): Joint {
        val s = if (a.forward === b.forward || a.forward === b.backward) a.forward else a.backward
        val (x, y) = a.other(s) to b.other(s)
        val z = faces.single { it !== s && it !== x && it !== y }
        val start = Vertex(meet(a.contact(s), b.contact(s), tolerance))
        val seam = seam(a, b, vertex)
        val triple = Vertex(seamCrossing(seam, planeOf(z), vertex.position))
        if (listOf(a, b).any { it.across(triple.position) !in 0.0..1.0 }) {
            notBuilt(
                "two blends whose seam leaves their sections before it reaches the fourth face at their vertex",
                vertex,
                faces.map(Face::name),
            )
        }
        val (gx, gy) = between(x, z) to between(y, z)
        val endA = Vertex(meet(a.contact(x), lineOf(gx), tolerance))
        val endB = Vertex(meet(b.contact(y), lineOf(gy), tolerance))
        val seamEdge = along(seam, start, triple, vertex.position)
        val cutA = along(section(a.surface, planeOf(z), tolerance), triple, endA, vertex.position)
        val cutB = along(section(b.surface, planeOf(z), tolerance), triple, endB, vertex.position)
        return Joint(
            ends = mapOf(gx to endA, gy to endB),
            contacts = mapOf((a.edge to s) to start, (b.edge to s) to start, (a.edge to x) to endA, (b.edge to y) to endB),
            links = mapOf(z to listOf(cutA, cutB)),
            blendEnds = mapOf(a.edge to listOf(seamEdge, cutA), b.edge to listOf(seamEdge, cutB)),
        )
    }

    /** Where a seam crosses [plane] nearest [near]: a chamfer's line in closed form, a fillet's ellipse by its harmonic. */
    internal fun seamCrossing(seam: Curve, plane: Plane, near: Vec3): Vec3 = when (seam) {
        is Line -> crossing(seam, plane, tolerance)
        else -> curveSurfaceContact(seam, 0.0, checkNotNull(seam.period), plane, tolerance).parameters.map(seam::point)
            .minByOrNull { it.distanceTo(near) }
            ?: fail(
                FailureKind.INVALID_INPUT,
                "two blends' seam misses the face beyond their vertex",
                listOf(near),
                remedy = "use a smaller radius",
            )
    }

    /** A mitre seen from the blend whose contact line on its other face `x` reaches the third edge `g` first. */
    private class Mitre(val near: Sweep, val far: Sweep, val s: Face, val g: Edge, val start: Vertex, val seam: Curve) {
        val x: Face get() = near.other(s)
        val y: Face get() = far.other(s)
    }

    private fun overrun(vertex: Vertex, mitre: Mitre, farFoot: Vec3): Joint = with(mitre) {
        val meeting = Vertex(crossing(near.contact(x), dividing(near, far, vertex), tolerance))
        val foot = Vertex(farFoot)
        val seamEdge = along(seam, start, meeting, vertex.position)
        val cut = along(section(far.surface, planeOf(x), tolerance), meeting, foot, vertex.position)
        Joint(
            ends = mapOf(g to foot),
            contacts = mapOf((near.edge to s) to start, (far.edge to s) to start, (near.edge to x) to meeting, (far.edge to y) to foot),
            links = mapOf(x to listOf(cut)),
            blendEnds = mapOf(near.edge to listOf(seamEdge), far.edge to listOf(seamEdge, cut)),
        )
    }

    /** The curve two meeting blends share: for fillets the ellipse in the plane dividing them, for chamfers their planes' line. */
    internal fun seam(a: Sweep, b: Sweep, vertex: Vertex): Curve = when (a.section) {
        is Section.Round -> section(a.surface, mitrePlane(a, b, vertex), tolerance)
        is Section.Flat -> section(a.surface, b.surface as Plane, tolerance)
    }

    /** The plane in which [near]'s contact lines meet the seam. */
    private fun dividing(near: Sweep, far: Sweep, vertex: Vertex): Plane = when (near.section) {
        is Section.Round -> mitrePlane(near, far, vertex)
        is Section.Flat -> far.surface as Plane
    }

    /** The plane through the meeting of two fillets' axes in which they mirror each other: one radius, one side of a shared face. */
    internal fun mitrePlane(a: Sweep, b: Sweep, vertex: Vertex): Plane {
        val meeting = meet(checkNotNull(a.axis), checkNotNull(b.axis), tolerance)
        return Plane(Frame.fromZ(meeting, a.towards(vertex) - b.towards(vertex)))
    }

    private fun corner(vertex: Vertex, blended: List<Sweep>, faces: List<Face>): Joint = when (val section = blended.first().section) {
        is Section.Round -> ball(vertex, blended, faces, section.radius)
        is Section.Flat -> apex(vertex, blended, faces)
    }

    /** Three fillets end on great circles of the ball touching all three faces, whose patch between them fills the corner. */
    private fun ball(vertex: Vertex, blended: List<Sweep>, faces: List<Face>, radius: Double): Joint {
        val centre = meet(checkNotNull(blended[0].axis), checkNotNull(blended[1].axis), tolerance)
        if (blended.any { offAxis(centre, checkNotNull(it.axis)) > tolerance.linear }) {
            return RollingCorner(vertex, blended, faces, radius, ::cornerName, tolerance).joint()
        }
        val side = if (blended.first().convex) 1.0 else -1.0
        val touch = faces.associateWith { Vertex(centre + outwardNormal(it) * (side * radius)) }
        val arcs = blended.associate { sweep ->
            val greatCircle = Circle(Frame.fromZ(centre, sweep.direction), radius)
            sweep.edge to along(greatCircle, touch.getValue(sweep.forward), touch.getValue(sweep.backward), vertex.position)
        }
        val middle = (touch.values.map(Vertex::position).reduce(Vec3::plus) / touch.size.toDouble() - centre).normalized()
        val sphere = Sphere(Frame.fromZ(centre, middle.anyPerpendicular(), -middle), radius)
        val forward = blended.first().convex
        val patch = Face(sphere, forward, listOf(closedLoop(arcs.values.toList(), sphere, forward)), cornerName(faces))
        return Joint(contacts = contactsAt(blended, touch), blendEnds = arcs.mapValues { listOf(it.value) }, corners = listOf(patch))
    }

    /** Both contact lines of each blended edge end at the point given for their face. */
    private fun contactsAt(blended: List<Sweep>, points: Map<Face, Vertex>): Map<Pair<Edge, Face>, Vertex> =
        blended.flatMap { sweep -> listOf(sweep.forward, sweep.backward).map { (sweep.edge to it) to points.getValue(it) } }.toMap()

    /** Three chamfers: each face's two contact lines cross, and the chamfers' planes meet at one point above the corner. */
    private fun apex(vertex: Vertex, blended: List<Sweep>, faces: List<Face>): Joint {
        val top = Vertex(meet(blended[0].surface as Plane, blended[1].surface as Plane, blended[2].surface as Plane))
        if (blended.any { abs((it.surface as Plane).signedDistance(top.position)) > tolerance.linear }) {
            notBuilt("chamfers round a vertex of ${faces.size} faces whose planes do not meet at one point", vertex, faces.map(Face::name))
        }
        val crossings = faces.associateWith { face ->
            val (first, second) = blended.filter { it.forward === face || it.backward === face }
            Vertex(meet(first.contact(face), second.contact(face), tolerance))
        }
        val ridges = crossings.mapValues { (_, crossing) -> segment(crossing, top) }
        if (vertex.position.distanceTo(top.position) <= tolerance.linear) {
            fail(FailureKind.INVALID_RESULT, "three chamfers meet at their corner's own vertex", listOf(vertex.position))
        }
        return Joint(
            contacts = contactsAt(blended, crossings),
            blendEnds = blended.associate { it.edge to listOf(ridges.getValue(it.forward), ridges.getValue(it.backward)) },
        )
    }

    private fun fan(vertex: Vertex, sweep: Sweep, turns: List<Turn>): Joint = fanEnd(vertex, sweep, turns, tolerance)

    /** A blended arc reaching a corner: alone, beside another blend smoothly, or meeting one at an angle in a seam. */
    private fun junction(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint {
        val names = faces.map(Face::name)
        val blended = edges.filter { it in sweeps || it in arcs }
        val arc = arcs.getValue(blended.first { it in arcs })
        val partner = blended.singleOrNull { it !== arc.edge } ?: return cutEnd(vertex, arc.ending, turns, faces, tolerance)
        val partnerFaces = turns.filter { it.arriving.edge === partner || it.leaving.edge === partner }.map(Turn::face)
        val side = partnerFaces.singleOrNull { it !== arc.plane }
        val smooth = side != null && runsSmoothly(vertex, arc, partner, side)
        val cornered = side != null && faces.size == CORNER_FACES && side !== arc.wall
        return when {
            cornered && smooth -> smoothJunction(vertex, arc, partner, checkNotNull(side), edges)
            cornered && partner in sweeps -> straightMitre(vertex, arc, sweeps.getValue(partner), edges)
            cornered && partner in arcs -> arcsMitre(vertex, arc, arcs.getValue(partner), edges)
            else -> null
        } ?: meetingAlone(vertex, turns, edges, faces, blended) ?: notBuilt(ARCS_MEETING, vertex, names)
    }

    /** Whether [partner] runs on from [arc] without a turn, its other face [side] meeting the arc's wall without a crease. */
    private fun runsSmoothly(vertex: Vertex, arc: Rim, partner: Edge, side: Face): Boolean {
        val tangent = { edge: Edge -> edge.curve.derivative(edge.parameterOf(vertex.position)).normalized() }
        return (tangent(arc.edge) cross tangent(partner)).length <= tolerance.angular &&
            (side.normalAt(vertex.position) - arc.wall.normalAt(vertex.position)).length <= tolerance.angular
    }

    /** A blended arc meeting another blend smoothly beside a wall tangent to its face: both sweep one section through the vertex. */
    private fun smoothJunction(vertex: Vertex, arc: Rim, partner: Edge, side: Face, edges: List<Edge>): Joint {
        val g = edges.single { it !== arc.edge && it !== partner }
        val angle = (arc.edge.curve as Circle).parameter(vertex.position)
        val onPlane = Vertex(arc.planeCircle.point(angle))
        val onWall = Vertex(arc.wallCircle.point(angle))
        val section = arc.sectionAt(onPlane, onWall, vertex.position)
        return Joint(
            ends = mapOf(g to onWall),
            contacts = mapOf(
                (arc.edge to arc.plane) to onPlane,
                (arc.edge to arc.wall) to onWall,
                (partner to arc.plane) to onPlane,
                (partner to side) to onWall,
            ),
            blendEnds = mapOf(arc.edge to listOf(section), partner to listOf(section)),
        )
    }

    /**
     * A rolling ball's, a varying fillet's or a curved chamfer's blend ends at a corner it reaches alone, cut there by the
     * third face; two varying fillets sharing a face at a corner of three meet in a seam, three in a set-back corner, and
     * three fillets of one radius in the ball touching all three faces.
     */
    private fun aloneEnd(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint {
        val blended = edges.filter { it in alone || it in arcs || it in sweeps }
        if (blended.size == 1) return cutEnd(vertex, alone.getValue(blended.single()), turns, faces, tolerance)
        return meetingAlone(vertex, turns, edges, faces, blended)
            ?: notBuilt("blends on curved edges or of varying radius meeting another blend at a corner", vertex, faces.map(Face::name))
    }

    /** Two or three blends at a corner of three faces, at least one of them on a curved face or of varying radius. */
    private fun meetingAlone(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>, blended: List<Edge>): Joint? {
        if (faces.size != CORNER_FACES) return null
        val cones = blended.mapNotNull { alone[it] }.filter { it.edge.curve is Line && it.surface is Cone }
        val between = { f: Face, h: Face ->
            edges.single { edge -> turns.count { it.touches(edge) && (it.face === f || it.face === h) } == 2 }
        }
        return when {
            blended.size == 2 -> blended.map(::endingOf).takeIf { (a, b) ->
                shareOne(a, b)
            }?.let { (a, b) -> smoothRun(vertex, a, b, between) ?: TouchingMitre(vertex, a, b, between, tolerance).joint() }
            blended.size == CORNER_FACES && cones.size == CORNER_FACES -> SetbackCorner(
                vertex,
                cones,
                faces,
                ::cornerName,
                tolerance,
            ).joint()
            blended.size == CORNER_FACES -> rolled(blended)?.let { BallCorner(vertex, it, faces, name, tolerance).joint() }
            else -> null
        }
    }

    /**
     * A blended arc meeting a straight blend at a corner they do not run smoothly through, both their balls rolling on the
     * arc's plane: they meet along the seam where their paths, moved out towards their other faces, cross.
     */
    private fun arcMitre(vertex: Vertex, arc: Rim, sweep: Sweep, edges: List<Edge>): Joint? {
        val s = arc.plane
        val names = listOf(s.name, arc.wall.name, sweep.other(s).name)
        if (sweep.forward !== s &&
            sweep.backward !== s
        ) {
            return null
        }
        val y = sweep.other(s)
        val g = edges.single { it !== arc.edge && it !== sweep.edge }
        val towardFace = outwardNormal(s) * (if (sweep.convex) 1.0 else -1.0)
        val axis = checkNotNull(sweep.axis)
        val towardY = (sweep.contact(y).origin - axis.origin).let { it - towardFace * (it dot towardFace) }.normalized()
        val seam = MitreSeam(arc.path, PlanarPath.Straight(axis, towardY), Frame.fromZ(axis.origin, towardFace), arc.size, vertex.position)
        val foot = Vertex(seam.point(0.0))
        val start = Vertex(seam.point(PI / 2))
        if (g.distanceTo(foot.position) > tolerance.linear) {
            return null
        }
        val seamEdge = Edge(seam, 0.0, PI / 2, foot, start)
        return Joint(
            ends = mapOf(g to foot),
            contacts = mapOf(
                (arc.edge to s) to start,
                (arc.edge to arc.wall) to foot,
                (sweep.edge to s) to start,
                (sweep.edge to y) to foot,
            ),
            blendEnds = mapOf(arc.edge to listOf(seamEdge), sweep.edge to listOf(seamEdge)),
        )
    }

    /** A blended arc meeting a straight blend at a corner: fillets along their balls' seam; chamfers, which have no ball, where plane meets cone. */
    private fun straightMitre(vertex: Vertex, arc: Rim, sweep: Sweep, edges: List<Edge>): Joint? =
        if (sweep.axis == null) flatArcMitre(vertex, arc, sweep, edges) else arcMitre(vertex, arc, sweep, edges)

    /**
     * A chamfered arc meeting a straight chamfer at such a corner: the arc's cone and the straight edge's plane meet along
     * one curve, from where their edges on the arc's plane cross to the edge [g] between their other faces, which both
     * reach the chamfer's distance down.
     */
    private fun flatArcMitre(vertex: Vertex, arc: Rim, sweep: Sweep, edges: List<Edge>): Joint? {
        val s = arc.plane
        val y = sweep.other(s)
        val g = edges.single { it !== arc.edge && it !== sweep.edge }
        val onPlane = sweep.contact(s)
        val circle = arc.planeCircle
        val out = onPlane.origin - circle.frame.origin
        val half = out dot onPlane.direction
        val reach = half * half - (out dot out) + circle.radius * circle.radius
        val down = (g.curve as? Line)?.direction
        val onArcsPlane = sweep.forward === s || sweep.backward === s
        if (reach < 0.0 || down == null || !onArcsPlane) return null
        val start = listOf(-half + sqrt(reach), -half - sqrt(reach)).map(onPlane::point).minBy { it.distanceTo(vertex.position) }
        val onSide = sweep.contact(y)
        val square = onSide.direction cross outwardNormal(y)
        val foot = vertex.position + down * (((onSide.origin - vertex.position) dot square) / (down dot square))
        if (arc.wallCircle.let { it.point(it.parameter(foot)).distanceTo(foot) } > tolerance.linear) return null
        val from = Vertex(foot)
        val to = Vertex(start)
        val section = sectionNear(arc.surface, sweep.surface, start, arc.size, tolerance, listOf(foot, start))
        val seam = along(section, from, to, vertex.position)
        return Joint(
            ends = mapOf(g to from),
            contacts = mapOf(
                (arc.edge to s) to to,
                (arc.edge to arc.wall) to from,
                (sweep.edge to s) to to,
                (sweep.edge to y) to from,
            ),
            blendEnds = mapOf(arc.edge to listOf(seam), sweep.edge to listOf(seam)),
        )
    }

    /** Two blended arcs on one plane meeting at a corner they do not run smoothly through: the seam where their moved paths cross. */
    private fun arcsMitre(vertex: Vertex, arc: Rim, other: Rim, edges: List<Edge>): Joint? {
        val s = arc.plane
        val names = listOf(s.name, arc.wall.name, other.wall.name)
        if (other.plane !== s) return null
        val g = edges.single { it !== arc.edge && it !== other.edge }
        val seam = MitreSeam(arc.path, other.path, arc.pathPlane, arc.size, vertex.position)
        val foot = Vertex(seam.point(0.0))
        val start = Vertex(seam.point(PI / 2))
        if (g.distanceTo(foot.position) >
            tolerance.linear
        ) {
            return null
        }
        val seamEdge = Edge(seam, 0.0, PI / 2, foot, start)
        return Joint(
            ends = mapOf(g to foot),
            contacts = mapOf(
                (arc.edge to s) to start,
                (arc.edge to arc.wall) to foot,
                (other.edge to s) to start,
                (other.edge to other.wall) to foot,
            ),
            blendEnds = mapOf(arc.edge to listOf(seamEdge), other.edge to listOf(seamEdge)),
        )
    }

    /**
     * Two blends of one kind and size sharing face `s`, whose edges run on into each other smoothly at [vertex] while
     * their other faces `x` and `y` meet there without a crease, as a straight edge runs on into the arc of a rounded
     * corner: both sweep one section across the vertex, square to their edges, and end on it. That section is a line
     * between their contacts for chamfers, and for fillets the arc of the ball both roll there. Null where they do not run
     * on smoothly, or their contacts do not meet on the section.
     */
    private fun smoothRun(vertex: Vertex, a: Ending, b: Ending, between: (Face, Face) -> Edge): Joint? {
        val at = vertex.position
        val s = listOf(a.first, a.second).single { it === b.first || it === b.second }
        val x = if (a.first === s) a.second else a.first
        val y = if (b.first === s) b.second else b.first
        val t = a.edge.curve.derivative(a.edge.parameterOf(at)).normalized()
        val runsOn = (t cross b.edge.curve.derivative(b.edge.parameterOf(at)).normalized()).length <= SMOOTH &&
            (x.normalAt(at) - y.normalAt(at)).length <= SMOOTH
        if (!runsOn || a.flat != b.flat || abs(a.size - b.size) > tolerance.linear) return null
        val across = Plane(Frame.fromZ(at, t))
        val onS = Vertex(crossingNear(a.contactOn(s), across, at, a.size, tolerance))
        val onSide = Vertex(crossingNear(a.contactOn(x), across, at, a.size, tolerance))
        val reaches = { curve: Curve, p: Vertex -> curve.point(curve.parameter(p.position)).distanceTo(p.position) <= a.size * SMOOTH }
        if (!reaches(b.contactOn(s), onS) || !reaches(b.contactOn(y), onSide)) return null
        val section = if (a.flat) {
            segment(onS, onSide)
        } else {
            val chord = onSide.position - onS.position
            val middle = onS.position + chord * 0.5
            val half = chord.length / 2
            val out = (t cross chord).normalized() * sqrt(maxOf(a.size * a.size - half * half, 0.0))
            // The ball lies on the far side of the contacts' chord from the edge it rounds.
            val centre = listOf(middle + out, middle - out).maxBy { it.distanceTo(at) }
            along(Circle(Frame.fromZ(centre, t), a.size), onS, onSide, at)
        }
        return Joint(
            ends = mapOf(between(x, y) to onSide),
            contacts = mapOf((a.edge to s) to onS, (a.edge to x) to onSide, (b.edge to s) to onS, (b.edge to y) to onSide),
            blendEnds = mapOf(a.edge to listOf(section), b.edge to listOf(section)),
        )
    }

    /** The blend along [edge], whatever its kind, as its end at a corner sees it. */
    private fun endingOf(edge: Edge): Ending = alone[edge] ?: arcs[edge]?.ending ?: sweeps.getValue(edge).ending

    private fun shareOne(a: Ending, b: Ending) = listOf(a.first, a.second).count { it === b.first || it === b.second } == 1

    /** The fillets of one constant radius along [blended], as a ball corner sees them; null where any is not one. */
    private fun rolled(blended: List<Edge>): List<Rolled>? = blended.map { edge ->
        val sweep = sweeps[edge]
        val arc = arcs[edge]
        val ending = alone[edge]
        when {
            sweep != null -> (sweep.section as? Section.Round)?.takeUnless {
                it.varies
            }?.let { Rolled(edge, sweep.forward to sweep.backward, it.radius, sweep.surface) }
            arc != null -> (arc.surface as? Torus)?.let { Rolled(edge, arc.plane to arc.wall, arc.size, it) }
            ending != null -> ending.surface.takeIf { it is Cylinder || it is Torus || (it is Pipe && it.rate == 0.0) }
                ?.let { Rolled(edge, ending.first to ending.second, ending.size, it) }
            else -> null
        } ?: return null
    }

    private fun cornerName(faces: List<Face>) = FaceName(faces.map { it.name.value }.sorted().joinToString("|", "$name[", "]"))

    private companion object {
        const val CORNER_FACES = 3

        /** The sine of the angle under which two edges, or two faces, run on into each other smoothly at a vertex. */
        const val SMOOTH = 1e-6
        const val ARCS_MEETING = "blends on circular arcs meeting another blend at a corner they do not run smoothly through"
    }
}

/**
 * One blend reaching a vertex where more faces meet than its own two: past the vertex its surface is cut by each further
 * face in turn round the vertex, from the face beside one of its own to the face beside the other, each cut ending where
 * the surface crosses the edge to the next face.
 */
private fun fanEnd(vertex: Vertex, sweep: Sweep, turns: List<Turn>, tolerance: Tolerance): Joint {
    val beyond = { face: Face, edge: Edge ->
        turns.single { it.face !== face && (it.arriving.edge === edge || it.leaving.edge === edge) }.face
    }
    val leaving = { face: Face, from: Edge ->
        turns.single { it.face === face }.let { if (it.arriving.edge === from) it.leaving.edge else it.arriving.edge }
    }
    val start = leaving(sweep.forward, sweep.edge)
    val fan = generateSequence(beyond(sweep.forward, start) to start) { (face, entered) ->
        val next = leaving(face, entered)
        beyond(face, next).takeIf { it !== sweep.backward }?.let { it to next }
    }.toList()
    val crossings = fan.zipWithNext { (_, _), (_, between) -> between }
    val ends = listOf(start) + crossings + leaving(fan.last().first, fan.last().second)
    val points = ends.mapIndexed { index, edge ->
        when (index) {
            0 -> Vertex(meet(sweep.contact(sweep.forward), lineOf(edge), tolerance))
            ends.lastIndex -> Vertex(meet(sweep.contact(sweep.backward), lineOf(edge), tolerance))
            else -> Vertex(surfaceCrossing(sweep, lineOf(edge), vertex, tolerance))
        }
    }
    val positions = points.map { sweep.across(it.position) }
    if (positions.zipWithNext().any { (a, b) -> b <= a }) {
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "a blend end that passes a face where ${fan.size + 2} faces meet is not built yet",
            listOf(vertex.position),
            fan.map { it.first.name },
        )
    }
    val cuts = fan.mapIndexed { index, (face, _) ->
        face to along(section(sweep.surface, planeOf(face), tolerance), points[index], points[index + 1], vertex.position)
    }
    return Joint(
        ends = ends.zip(points).toMap(),
        contacts = mapOf((sweep.edge to sweep.forward) to points.first(), (sweep.edge to sweep.backward) to points.last()),
        links = cuts.associate { (face, cut) -> face to listOf(cut) },
        blendEnds = mapOf(sweep.edge to cuts.map { it.second }),
    )
}

/** Where [line], an edge through [vertex], crosses the blend's swept face: for a fillet the cylinder's crossing on the blend's side. */
private fun surfaceCrossing(sweep: Sweep, line: Line, vertex: Vertex, tolerance: Tolerance): Vec3 = when (val surface = sweep.surface) {
    is Plane -> crossing(line, surface, tolerance)
    else -> {
        val near = line.parameter(vertex.position)
        val reach = sweep.setback * REACH_IN_SETBACKS
        curveSurfaceContact(line, near - reach, near + reach, surface, tolerance).parameters.map(line::point)
            .filter { sweep.across(it) in 0.0..1.0 }
            .minByOrNull { it.distanceTo(vertex.position) }
            ?: fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a blend end that misses an edge at its corner is not built yet",
                listOf(vertex.position),
            )
    }
}

private const val REACH_IN_SETBACKS = 1000.0

/**
 * A convex and a concave fillet sharing face `s`, where the other face `y` of one of them (the wrapper) is square to the
 * other (the core) and to `s`: the wrapper's ball rolls on over the core's cylinder, so its path bends round the core's
 * axis in a circle twice the radius out, sweeping a torus patch that the core's other face `x` cuts in a [TorusSection].
 */
internal fun Corners.wrapJoint(vertex: Vertex, a: Sweep, b: Sweep, between: (Face, Face) -> Edge): Joint {
    val s = if (a.forward === b.forward || a.forward === b.backward) a.forward else a.backward
    val square = { wrapper: Sweep, core: Sweep ->
        val wall = outwardNormal(wrapper.other(s))
        (wall cross core.direction).length <= tolerance.angular && abs(wall dot outwardNormal(s)) <= tolerance.angular
    }
    val (convex, concave) = if (a.convex) a to b else b to a
    val squared = listOf(convex to concave, concave to convex).firstOrNull { (core, wrapper) -> square(wrapper, core) }
    val radius = (convex.section as? Section.Round)?.radius ?: return chamferWrap(vertex, convex, concave, s, between)
    if (squared == null) return ObliqueWrap(vertex, Wrapping(convex, concave, s), between, name, tolerance).joint()
    val (core, wrapper) = squared
    val (x, y) = core.other(s) to wrapper.other(s)
    val g = between(x, y)
    val inward = if (core.convex) 1.0 else -1.0
    val up = outwardNormal(y) * (if (wrapper.convex) -1.0 else 1.0)
    val toS = outwardNormal(s) * inward
    val toX = outwardNormal(x) * inward
    val centre = crossing(checkNotNull(core.axis), Plane(Frame.fromZ(planeOf(y).frame.origin + up * radius, up)), tolerance)
    val start = Vertex(meet(core.contact(s), wrapper.contact(s), tolerance))
    val junction = centre + toS * (2 * radius)
    val onWall = Vertex(junction - up * radius)
    val node = Vertex(centre + toX * radius)
    val wallCentre = centre - up * radius
    val across = (up cross toX).let { if ((it dot toS) > 0.0) it else -it }
    val section = TorusSection(centre, up, toX, across, 2 * radius, radius)
    // Where x's section of the torus reaches the wall: on the third edge short of the corner where that edge is convex,
    // as at a step, and past it where it is concave, as at a post's foot.
    val foot = Vertex(section.point(3 * PI / 2))
    val middle = (toS + toX).normalized()
    val torus = Torus(Frame.fromZ(centre, up, -middle), 2 * radius, radius, PI / 4)
    val equator = along(Circle(Frame.fromZ(centre, up), radius), start, node, centre + middle * radius)
    val junctionCircle = Circle(Frame.fromZ(junction, wrapper.direction), radius)
    val junctionArc = along(junctionCircle, start, onWall, junction - (toS + up).normalized() * radius)
    val wallMiddle = ((onWall.position - wallCentre).normalized() + (foot.position - wallCentre).normalized()).normalized()
    val wallArc = along(Circle(Frame.fromZ(wallCentre, up), 2 * radius), onWall, foot, wallCentre + wallMiddle * (2 * radius))
    val cut = Edge(section, PI, 3 * PI / 2, node, foot)
    val forward = wrapper.convex
    val patch = Face(
        torus,
        forward,
        listOf(closedLoop(listOf(junctionArc, wallArc, cut, equator), torus, forward)),
        FaceName(listOf(s, x, y).map { it.name.value }.sorted().joinToString("|", "$name[", "]")),
    )
    return Joint(
        ends = mapOf(g to foot),
        contacts = mapOf((core.edge to s) to start, (core.edge to x) to node, (wrapper.edge to s) to start, (wrapper.edge to y) to onWall),
        links = mapOf(x to listOf(cut), y to listOf(wallArc)),
        blendEnds = mapOf(core.edge to listOf(equator), wrapper.edge to listOf(junctionArc)),
        corners = listOf(patch),
    )
}

/** How far [point] lies from [line]. */
private fun offAxis(point: Vec3, line: Line): Double {
    val offset = point - line.origin
    return (offset - line.direction * (offset dot line.direction)).length
}
