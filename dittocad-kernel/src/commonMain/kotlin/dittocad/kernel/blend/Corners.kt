package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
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
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TorusSection
import dittocad.kernel.geometry.Touch
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import dittocad.numbers.Message
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/** A face's turn at a vertex: the use of an edge arriving there and the use leaving. */
internal class Turn(val face: Face, val arriving: Coedge, val leaving: Coedge)

/** Every face's turns at [vertex]. */
internal fun Body.turnsAt(vertex: Vertex): List<Turn> {
    val incident = facesAt[vertex] ?: return emptyList()
    val out = ArrayList<Turn>(incident.size)
    for (face in incident) appendTurns(face, vertex, out)
    return out
}

private fun appendTurns(face: Face, vertex: Vertex, out: MutableList<Turn>) {
    for (loop in face.loops) {
        val coedges = loop.coedges
        val count = coedges.size
        for (i in 0 until count) {
            if (coedges[i].endVertex === vertex) {
                out.add(Turn(face, coedges[i], coedges[(i + 1) % count]))
            }
        }
    }
}

/** What blending does at a vertex: new ends of edges, where contact lines end, what faces and blend faces follow, and corner faces. */
internal class Joint(
    val ends: Map<Edge, Vertex> = emptyMap(),
    val contacts: Map<Pair<Edge, Face>, Vertex>,
    val links: Map<Face, List<Edge>> = emptyMap(),
    val blendEnds: Map<Edge, List<Edge>>,
    val corners: List<Face> = emptyList(),
    val past: Past? = null,
    /** Edges at the vertex that the blends cover whole, as a short edge two blends meet over ([PartedCorner]). */
    val gone: Set<Edge> = emptySet(),
    /**
     * Vertices the joint places only as nearly as the faces it joins across meet, as a file's faces that run on into each
     * other meet only as nearly as it fits: how far the blends' contacts may end from each.
     */
    val loose: Map<Vertex, Double> = emptyMap(),
    /** Edges the joint lays between its [loose] vertices, each lying off the blends' faces no further than those miss. */
    val looseEdges: Map<Edge, Double> = emptyMap(),
)

/**
 * Where the blend along [edge] ends on [face] at this joint's [corner]. A joint made for another blend alone, as one
 * where a round rolled over a face's rim ends, has no end there for a second blend that comes to the same corner:
 * said, not thrown.
 */
internal fun Joint.contactOf(edge: Edge, face: Face, corner: Vertex, noun: String): Vertex = contacts[edge to face] ?: fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "two blends meet at a corner in a way that is not built yet: the corner made for one of them leaves the other no end on ${face.name}",
    listOf(corner.position),
    listOf(face.name),
    remedy = "use a smaller $noun",
)

/**
 * What a blend does past its own corner, at the vertex [at] an edge from that corner ends on: the edges it covers whole
 * are [gone], others there end at new [ends], and faces there follow the [links]. Where it runs on over more than one
 * such edge, [onward] is what it does past the next.
 */
internal class Past(
    val at: Vertex,
    val gone: Set<Edge>,
    val ends: Map<Edge, Vertex>,
    val links: Map<Face, List<Edge>>,
    val onward: Past? = null,
) {
    /** This and every one past it, in the order the blend comes to them. */
    val all: List<Past> get() {
        val out = ArrayList<Past>()
        var cur: Past? = this
        while (cur != null) {
            out.add(cur)
            cur = cur.onward
        }
        return out
    }
}

/** The share of an edge a stretch easing at one end may take where another eases at its other. */
internal const val SHARED = 0.45

/** The corner of a blend at a vertex where three planar faces meet, built in closed form from the sweeps' contact lines and surfaces. */
internal class Corners(
    internal val sweeps: Map<Edge, Sweep>,
    internal val arcs: Map<Edge, Rim>,
    internal val alone: Map<Edge, Ending>,
    val name: String,
    val tolerance: Tolerance,
    /** The resolution the body was made at: a file's faces that run on into each other meet only as nearly as it fits. */
    internal val fit: Tolerance = tolerance,
    /** The resolution blends run on into each other at: [fit], but that of its other edges where a file laid a few beyond any fit. */
    internal val held: Tolerance = fit,
    /** The faces' turns at any vertex of the body. */
    internal val turnsAt: (Vertex) -> List<Turn> = { emptyList() },
    /** How far an edge of the body may lie off its faces, as a file laid it ([looselyLaid]): nothing for one that lies on them. */
    internal val stray: (Edge) -> Double = { 0.0 },
) {
    private val cutThrough by lazy {
        arcs.values.filter(Rim::cutsThrough).flatMap { CutterCorner(this, it).joints().toList() }.toMap()
    }

    fun joint(vertex: Vertex, turns: List<Turn>): Joint {
        cutThrough[vertex]?.let { return it }
        val edges = turns.flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct()
        val faces = turns.map(Turn::face)
        val made = outcomeOf {
            easedRun(vertex, turns, edges, faces)
                ?: throughSplit(vertex, turns, edges, faces)
                ?: curvedJoint(vertex, turns, edges, faces)
                ?: straightJoint(vertex, turns, edges, faces)
        }
        return when (made) {
            is Outcome.Done -> made.value
            is Outcome.Failed -> faded(vertex, turns, edges, faces) ?: throw FailureException(made.failure)
        }
    }

    /**
     * Where one blend of a sweep or a rim ends at a corner of three faces, its edge running on smoothly into an edge not
     * blended between its flat face and a side running on smoothly from its other face, and no face there cuts it off
     * as it runs on: it runs out along that edge ([FadedEnd]). Null at any other corner, or where the edge on has no
     * room for the blend to run out along it.
     */
    internal fun faded(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint? {
        val edge = edges.filter { it in sweeps || it in arcs || it in alone }.singleOrNull()
            ?.takeIf { faces.size == CORNER_FACES && edges.size == CORNER_FACES }
        val sweep = edge?.let(sweeps::get)
        val arc = edge?.let(arcs::get)
        val openArc = arc?.takeUnless { it.swallows }
        if (openArc != null && openArc.closesToApex) return pinnedEnd(vertex, openArc, turns, edges, faces)
        val lone = edge?.let(alone::get)
        val section = sweep?.section ?: openArc?.section ?: lone?.section
        val onward = if (edge != null && section != null) onwardFrom(vertex, turns, edges, edge, section) else null
        val sides = sidesOf(edge)
        return onward?.let { (way, plane) ->
            val round = roundRoom(way.edge, checkNotNull(edge), vertex)
            val size = checkNotNull(section).size
            val ease = Ease(size, 0.0, runOutRoom(way.edge, checkNotNull(edge), vertex, size), roundRoom = round)
            val end = FadedEnd(vertex, checkNotNull(edge), ease, plane to sides.single { it !== plane }, way, cornerName(faces))
                .takeIf { it.fits }
            if (lone == null) end?.joint() else end?.handedFrom(lone, turns, tolerance, fit, ::cornerName)
        }
    }

    /** The two faces the blend of [edge] lies between. */
    private fun sidesOf(edge: Edge?): List<Face> = edge?.let(sweeps::get)?.let { listOf(it.forward, it.backward) }
        ?: listOfNotNull(arcs[edge]?.plane ?: alone[edge]?.first, arcs[edge]?.wall ?: alone[edge]?.second)

    /**
     * The edge [edge], blended to [section], runs on smoothly into at [vertex], with the flat one of its blend's faces that
     * edge shares and its other face running on smoothly from the blend's other; null where there is none.
     */
    private fun onwardFrom(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, edge: Edge, section: Section): Pair<Onward, Face>? {
        val sides = sidesOf(edge)
        val tangent = { e: Edge -> e.curve.derivative(e.parameterOf(vertex.position)).normalized() }
        val onward = edges.singleOrNull { it !== edge && (tangent(it) cross tangent(edge)).length <= SMOOTH }
        val uses = turns.flatMap { turn -> listOf(turn.arriving, turn.leaving).filter { it.edge === onward }.map { turn.face to it } }
        val plane = sides.singleOrNull { face ->
            val bore = section is Section.Flat && face.surface is Cylinder && onward?.curve is Circle
            (face.surface is Plane || bore) && uses.any { it.first === face }
        }
        val side = uses.map { it.first }.singleOrNull { it !== plane }
        val smooth = plane != null && side != null &&
            (side.normalAt(vertex.position) - sides.single { it !== plane }.normalAt(vertex.position)).length <= SMOOTH
        return if (smooth && onward != null) {
            val g = edges.single { it !== edge && it !== onward }
            val flat = checkNotNull(plane)
            val kept = (section as? Section.Flat)?.takeUnless { it.even }?.facing(flat, sides.single { it !== flat }) ?: section
            Onward.of(onward, checkNotNull(side) to g, uses, kept, tolerance)?.let { it to flat }
        } else {
            null
        }
    }

    /** Two blends running on into each other at a split or closed-surface seam where only their own two faces meet ([SplitThrough]). */
    private fun throughSplit(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint? =
        splitOrSeam(vertex, turns, edges, faces)

    internal fun isBlended(edge: Edge) = edge in sweeps || edge in arcs || edge in alone

    /** A corner where a blend on a curved edge or face, or a straight one beside curved faces, ends; null at any other. */
    private fun curvedJoint(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint? = when {
        edges.any { arcs[it]?.closesToApex == true } && faces.size == CORNER_FACES -> junction(vertex, turns, edges, faces)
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
            1 -> when {
                faces.size != CORNER_FACES -> fan(vertex, blended.single(), turns)
                else -> partedAt(vertex, blended.single(), edges)?.joint(vertex) ?: end(vertex, blended.single(), faces, between)
            }
            2 -> if (faces.size > CORNER_FACES && blended[0].shares(blended[1])) {
                fanMitre(vertex, blended[0], blended[1], faces, between)
            } else if (faces.size > CORNER_FACES) {
                twoApart(vertex, blended[0], blended[1], between)
            } else if (blended[0].convex == blended[1].convex && !roundsApart(blended[0], blended[1])) {
                mitre(vertex, blended[0], blended[1], between)
            } else if (blended[0].convex == blended[1].convex) {
                // Fillets of different radii meet in no plane: their seam is the branch of their surfaces' meeting from where they touch.
                TouchingMitre(vertex, blended[0].ending, blended[1].ending, between, tolerance).joint()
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

    /** Each corner come apart in two, by the short edge between them ([PartedCorner]), worked out once for both its ends. */
    private val parted = LinkedHashMap<Edge, PartedCorner?>()

    /**
     * The corner come apart in two that [vertex] is one end of, where [sweep] ends there and another blend like it ends
     * at the far end of a short edge left sharp from [vertex], sharing no face with it, the short edge between a face of
     * each, and either blend ended on its own corner would run on past the short edge's far end; null otherwise.
     */
    private fun partedAt(vertex: Vertex, sweep: Sweep, edges: List<Edge>): PartedCorner? = edges.asSequence()
        .filter { it !== sweep.edge && it.curve is Line }
        .mapNotNull { short -> parted.getOrPut(short) { partedOver(short, vertex, sweep) } }
        .firstOrNull()

    private fun partedOver(short: Edge, vertex: Vertex, sweep: Sweep): PartedCorner? {
        val far = if (short.startVertex === vertex) short.endVertex else short.startVertex
        val farTurns = turnsAt(far)
        val farEdges = farTurns.flatMap { listOf(it.arriving.edge, it.leaving.edge) }.distinct()
        val other = farEdges.filter { it in sweeps }.singleOrNull()?.let(sweeps::getValue) ?: return null
        val shortFaces = farTurns.filter { it.touches(short) }.map { it.face }.toSet()
        if (farTurns.size != CORNER_FACES || farEdges.size != CORNER_FACES || !partsWith(sweep, other, shortFaces)) return null
        val runsPast = { s: Sweep, from: Vertex ->
            val to = if (from === vertex) far else vertex
            val way = (to.position - from.position).normalized()
            val reach = (meet(s.contact(shortFaces.single { it in s.faces() }), lineOf(short), tolerance) - from.position) dot way
            reach !in -tolerance.linear..from.position.distanceTo(to.position) + tolerance.linear
        }
        return PartedCorner(this, short, sweep, other).takeIf { runsPast(sweep, vertex) || runsPast(other, far) }
    }

    /** Whether [other] is a blend like [sweep], sharing no face with it, and the short edge lies between [shortFaces], one of each. */
    private fun partsWith(sweep: Sweep, other: Sweep, shortFaces: Set<Face>): Boolean =
        other !== sweep && other.section == sweep.section && other.convex == sweep.convex &&
            other.faces().none { it in sweep.faces() } && shortFaces.size == 2 &&
            shortFaces.count { it in sweep.faces() } == 1 && shortFaces.count { it in other.faces() } == 1

    private fun Sweep.faces() = setOf(forward, backward)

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
     * surface cuts it between them; where that face turns away from the blend, it stops square to its edge
     * ([stoppedEnd]), or runs out along the edge it runs on into smoothly ([faded]). Null at any other corner.
     */
    private fun curvedEnd(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint? {
        val sweep = edges.mapNotNull(sweeps::get).singleOrNull() ?: return null
        val curved = faces.any { it.surface !is Plane } || edges.any { it.curve !is Line }
        if (!curved || faces.size != CORNER_FACES || edges.size != CORNER_FACES) return null
        val (x, y) = sweep.forward to sweep.backward
        val z = faces.single { it !== x && it !== y }
        val between = { a: Face, b: Face ->
            edges.single { edge -> turns.count { it.touches(edge) && (it.face === a || it.face === b) } == 2 }
        }
        val (onX, onY) = between(x, z) to between(y, z)
        val reached =
            outcomeOf { listOf(x to onX, y to onY).map { (face, edge) -> Vertex(reachOn(face, edge, z, vertex, sweep)) } }
        val (endX, endY) = when (reached) {
            is Outcome.Done -> reached.value
            is Outcome.Failed -> return runOut(vertex, sweep.ending, turns, z)
                ?: faded(vertex, turns, edges, faces)
                ?: overShortEdge(vertex, sweep.ending, turns, faces)
                ?: stoppedEnd(vertex, sweep.ending, z, onX, onY)
                ?: throw FailureException(reached.failure)
        }
        val ends = listOf(endX.position, endY.position)
        val section = capAcross(Meeting(sweep.surface, z.surface), vertex.position, sweep.section.size, tolerance, ends)
        val cap = along(section, endX, endY, vertex.position)
        return Joint(
            ends = mapOf(onX to endX, onY to endY),
            contacts = mapOf((sweep.edge to x) to endX, (sweep.edge to y) to endY),
            links = mapOf(z to listOf(cap)),
            blendEnds = mapOf(sweep.edge to listOf(cap)),
        )
    }

    /**
     * Where the blend's contact on [face] reaches [edge] on the face beside [third]: the two lines' meeting, or where the
     * contact crosses [third]'s surface on the edge, the nearest crossing. Where the blend's edge runs into [third] as
     * into a wall, that face turned back towards it, the contact may first cross [third]'s surface on [face] short of
     * [vertex], on the edge's curve run on back past it: as a rib's round does a boss's wall it runs into flush with the
     * boss's top. The blend ends there, and is carried on to it, where that crossing is nearer than any on the edge.
     */
    private fun reachOn(face: Face, edge: Edge, third: Face, vertex: Vertex, sweep: Sweep): Vec3 {
        val contact = sweep.contact(face)
        if (edge.curve is Line) return meet(contact, lineOf(edge), tolerance)
        val around = contact.parameter(vertex.position)
        val reach = sweep.setback * REACH_IN_SETBACKS
        val crossings = curveSurfaceContact(
            contact,
            around - reach,
            around + reach,
            third.surface,
            tolerance,
        ).parameters.map(contact::point)
        val back = backOn(crossings, face, edge, vertex, tolerance).takeIf { walls(third, sweep, vertex, tolerance) }
        (crossings.filter { edge.distanceTo(it) <= tolerance.linear } + listOfNotNull(back))
            .minByOrNull { it.distanceTo(vertex.position) }?.let { return it }
        // The contact crosses the face beyond, only past the edge it should end on: the blend is wider than the faces there.
        if (crossings.isNotEmpty()) {
            fail(
                FailureKind.INVALID_INPUT,
                "the ${sweep.section.noun} is too large for the faces at this corner: the blend runs past the edge it would end on",
                listOf(vertex.position),
                listOf(third.name, sweep.forward.name, sweep.backward.name),
                remedy = "use a smaller ${sweep.section.noun}",
            )
        }
        fail(FailureKind.INVALID_INPUT, "a blend's contact misses an edge at its corner", listOf(vertex.position), listOf(third.name))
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
     * face `z`, which then cuts each blend on to where its contact with its other face meets `z`. Fillets of different
     * radii meet in the branch of their surfaces' meeting from where they touch on `s` to where both meet `z`.
     */
    private fun fanMitre(vertex: Vertex, a: Sweep, b: Sweep, faces: List<Face>, between: (Face, Face) -> Edge): Joint {
        val s = if (a.forward === b.forward || a.forward === b.backward) a.forward else a.backward
        val (x, y) = a.other(s) to b.other(s)
        val z = faces.single { it !== s && it !== x && it !== y }
        val start = Vertex(meet(a.contact(s), b.contact(s), tolerance))
        val triple = Vertex(
            if (roundsApart(a, b)) commonPoint(a, b, planeOf(z), vertex) else seamCrossing(seam(a, b, vertex), planeOf(z), vertex.position),
        )
        val seam = if (roundsApart(a, b)) touchingSeam(a.surface, b.surface, start.position, triple.position) else seam(a, b, vertex)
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

    /** Where [plane] meets both [a]'s and [b]'s surfaces within their sections, nearest [vertex]. */
    private fun commonPoint(a: Sweep, b: Sweep, plane: Plane, vertex: Vertex): Vec3 {
        val cut = section(a.surface, plane, tolerance)
        return curveSurfaceContact(cut, 0.0, checkNotNull(cut.period), b.surface, tolerance).parameters.map(cut::point)
            .filter { a.across(it) in 0.0..1.0 && b.across(it) in 0.0..1.0 }
            .minByOrNull { it.distanceTo(vertex.position) }
            ?: notBuilt("two fillets of different radii whose seam misses the fourth face at their vertex", vertex, listOf(a.forward.name))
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

    /** Whether [a] and [b] are fillets of different radii, which no plane mirrors into each other. */
    internal fun roundsApart(a: Sweep, b: Sweep): Boolean = a.section is Section.Round && a.section != b.section

    /** The plane through the meeting of two fillets' axes in which they mirror each other: one radius, one side of a shared face. */
    internal fun mitrePlane(a: Sweep, b: Sweep, vertex: Vertex): Plane {
        val meeting = meet(checkNotNull(a.axis), checkNotNull(b.axis), tolerance)
        return Plane(Frame.fromZ(meeting, a.towards(vertex) - b.towards(vertex)))
    }

    /** Three fillets of one radius end on a ball, of two radii they are made in turn ([UnequalInTurn]); three chamfers end at an apex. */
    private fun corner(vertex: Vertex, blended: List<Sweep>, faces: List<Face>): Joint = when (val section = blended.first().section) {
        is Section.Round -> if (blended.all { it.section == section }) {
            ball(vertex, blended, faces, section.radius)
        } else {
            unequal(vertex, faces.map(Face::name))
        }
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
        // A ball closing to an apex meets a blend on a curved face as it meets one between planes.
        val blended = edges.filter(::isBlended)
        val arc = junctionArc(blended)
        val partner = blended.singleOrNull { it !== arc.edge } ?: return cutEnd(vertex, arc.ending, turns, faces)
        val partnerFaces = turns.filter { it.arriving.edge === partner || it.leaving.edge === partner }.map(Turn::face)
        val side = partnerFaces.singleOrNull { it !== arc.plane }
        val smooth = side != null && runsSmoothly(vertex, arc, partner, side)
        val cornered = side != null && faces.size == CORNER_FACES && side !== arc.wall
        return when {
            cornered && smooth -> smoothJunction(vertex, arc, partner, checkNotNull(side), edges)
            arc.closesToApex || arcs[partner]?.closesToApex == true -> notBuilt(APEX_MEETING, vertex, names)
            cornered && partner in sweeps -> straightMitre(vertex, arc, sweeps.getValue(partner), edges)
            cornered && partner in arcs -> arcsMitre(vertex, arc, arcs.getValue(partner), edges)
            else -> null
        } ?: meetingOrHeld(vertex, turns, edges, faces, blended) ?: notBuilt(ARCS_MEETING, vertex, names)
    }

    /** The blended arc a junction turns on: one wider than its radius where there is one, as it decides the corner. */
    private fun junctionArc(blended: List<Edge>): Rim = blended.mapNotNull(arcs::get).let { found ->
        found.firstOrNull(Rim::swallows)
            ?: found.first()
    }

    /** Whether [partner] runs on from [arc] without a turn, its other face [side] meeting the arc's wall without a crease. */
    private fun runsSmoothly(vertex: Vertex, arc: Rim, partner: Edge, side: Face): Boolean {
        val tangent = { edge: Edge -> edge.curve.derivative(edge.parameterOf(vertex.position)).normalized() }
        // As nearly as a tangent chain runs on: a chain's arcs and lines meet at its own bound.
        return (tangent(arc.edge) cross tangent(partner)).length <= SMOOTH &&
            (side.normalAt(vertex.position) - arc.wall.normalAt(vertex.position)).length <= SMOOTH
    }

    /** A blended arc meeting another blend smoothly beside a wall tangent to its face: both sweep one section through the vertex. */
    private fun smoothJunction(vertex: Vertex, arc: Rim, partner: Edge, side: Face, edges: List<Edge>): Joint {
        if (arc.swallows) return eased(vertex, arc, partner, side, edges)
        val g = edges.single { it !== arc.edge && it !== partner }
        val angle = arc.wallCircle.parameter(vertex.position)
        val onPlane = arc.apex ?: arcs[partner]?.apex ?: Vertex(arc.planeCircle.point(angle))
        val onWall = Vertex(arc.wallContactAt(g, vertex.position))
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
     * A blended arc wider than its radius meeting the blend that runs on into it: that blend eases down to the arc's
     * radius as it comes to it ([EasedCorner]). A partner that cannot ease, being itself as tight, is refused as meeting
     * an apex.
     */
    private fun eased(vertex: Vertex, arc: Rim, partner: Edge, side: Face, edges: List<Edge>): Joint {
        val g = edges.single { it !== arc.edge && it !== partner }
        val faces = listOf(arc.plane, arc.wall, side)
        val rim = arcs[partner]?.takeUnless { it.closesToApex || it.section != arc.section }
        val sweep = sweeps[partner]
        // The partner eases over at most part of its length where it eases down to an arc at its other end too, else all of
        // it: a stretch at each end leaves some of its own size between them.
        val far = if (partner.startVertex === vertex) partner.endVertex else partner.startVertex
        val easesThere = turnsAt(far).flatMap { listOf(it.arriving.edge, it.leaving.edge) }.any {
            it !== partner &&
                arcs[it]?.swallows == true
        }
        val room = EasedStretch.lengthOf(partner) * if (easesThere) SHARED else 1.0
        val round = roundRoom(partner, arc.edge, vertex)
        val corner = (rim ?: sweep)?.let { EasedCorner(vertex, arc, Onward(partner, side, g, sweep, rim), room, round, cornerName(faces)) }
        return corner?.takeIf { it.fits }?.joint() ?: notBuilt(APEX_MEETING, vertex, faces.map(Face::name))
    }

    /**
     * A rolling ball's, a varying fillet's or a curved chamfer's blend ends at a corner it reaches alone, cut there by the
     * third face; two varying fillets sharing a face at a corner of three meet in a seam, and three
     * fillets of one radius in the ball touching all three faces.
     */
    private fun aloneEnd(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint {
        val blended = edges.filter { it in alone || it in arcs || it in sweeps }
        if (blended.size == 1) return cutEnd(vertex, alone.getValue(blended.single()), turns, faces)
        return meetingAlone(vertex, turns, edges, faces, blended)
            ?: notBuilt("blends on curved edges or of varying radius meeting another blend at a corner", vertex, faces.map(Face::name))
    }

    /** [meetingAlone], or two blends that a fourth face cuts off together ([heldPair]). */
    private fun meetingOrHeld(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>, blended: List<Edge>): Joint? =
        meetingAlone(vertex, turns, edges, faces, blended)
            ?: blended.takeIf { it.size == 2 }?.let { (a, b) -> heldPair(vertex, endingOf(a), endingOf(b), turns, faces) }

    /** Two or three blends at a corner of three faces, at least one of them on a curved face or of varying radius. */
    private fun meetingAlone(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>, blended: List<Edge>): Joint? {
        if (faces.size == CORNER_FACES + 1 && blended.size == 2) {
            val facesAt = edges.associateWith { edge -> turns.filter { it.touches(edge) }.map(Turn::face).distinct() }
            return passingOrClosedUp(vertex, endingOf(blended[0]) to endingOf(blended[1]), facesAt)
        }
        if (faces.size != CORNER_FACES) return null
        val cones = blended.mapNotNull { alone[it] }.filter { it.edge.curve is Line && it.surface is Cone }
        val between = { f: Face, h: Face ->
            edges.single { edge -> turns.count { it.touches(edge) && (it.face === f || it.face === h) } == 2 }
        }
        return when {
            blended.size == 2 -> blended.map(::endingOf).takeIf { (a, b) ->
                shareOne(a, b)
            }?.let { (a, b) ->
                SmoothRun(vertex, a, b, between, ::cornerName, tolerance, held).joint()
                    ?: runAcross(vertex, a, b, between)
                    ?: mitred(vertex, a, b, between)
            }
            blended.size == CORNER_FACES && blended.map(::endingOf).all(Ending::flat) ->
                ChamferApex(vertex, blended.map(::endingOf), faces, tolerance).joint()
            blended.size == CORNER_FACES && cones.size == CORNER_FACES -> unequal(vertex, faces.map(Face::name))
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
     * The two fillets mitred where they touch ([TouchingMitre]); where that cannot be, and they would have rolled on
     * across a face past the end of the edge between their other faces but for a crease where one of those runs into
     * it, the crease is why: a file's faces that meet at a turn a ball cannot roll across are never taken as smooth.
     */
    private fun mitred(vertex: Vertex, a: Ending, b: Ending, between: (Face, Face) -> Edge): Joint? =
        when (val made = outcomeOf { TouchingMitre(vertex, a, b, between, tolerance, stray).joint() }) {
            is Outcome.Done -> made.value
            is Outcome.Failed -> {
                val crease = acrossFrom(vertex, a, b, between)?.crease() ?: throw FailureException(made.failure)
                fail(
                    FailureKind.INVALID_INPUT,
                    Message.say(
                        "the fillets would roll across the tip of ${crease.into.name.value}, but ${crease.from.name.value} " +
                            "meets it at a crease of {} there, which no fillet can roll across",
                        Message.Size.Angle(crease.turn),
                    ),
                    listOf(crease.at),
                    listOf(crease.from.name, crease.into.name),
                )
            }
        }

    /** The blend along [edge], whatever its kind, as its end at a corner sees it. */
    internal fun endingOf(edge: Edge): Ending = alone[edge] ?: arcs[edge]?.ending ?: sweeps.getValue(edge).ending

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
            ending != null -> ending.surface.takeIf { it is Cylinder || it is Torus || (it is Pipe && !it.varies) }
                ?.let { Rolled(edge, ending.first to ending.second, ending.size, it) }
            else -> null
        } ?: return null
    }

    internal fun cornerName(faces: List<Face>) = FaceName(faces.map { it.name.value }.sorted().joinToString("|", "$name[", "]"))

    private companion object {
        const val CORNER_FACES = 3

        const val APEX_MEETING = "a blend as wide as the rounded corner it runs round meeting another blend at an angle"
        const val ARCS_MEETING = "blends on circular arcs meeting another blend at a corner they do not run smoothly through"
    }
}

private fun Corners.splitOrSeam(vertex: Vertex, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint? {
    if (faces.distinct().size != 2) return null
    if (turns.size == 2 && edges.size == 2 && edges.all(::isBlended)) {
        return SplitThrough(vertex, endingOf(edges[0]), endingOf(edges[1]), tolerance, held).joint()
    }
    val (blended, unblended) = edges.partition(::isBlended)
    val seam = unblended.singleOrNull()?.takeIf { turns.size == CORNER_FACES && blended.size == 2 }
    val seamFace = seam?.let { s ->
        turns.filter { it.arriving.edge === s || it.leaving.edge === s }.map(Turn::face).distinct().singleOrNull()
    }
    return seamFace?.let {
        SplitThrough(vertex, endingOf(blended[0]), endingOf(blended[1]), tolerance, held).joint(seam to it)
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

/** Whether [sweep]'s edge runs into [third] at [vertex] as into a wall: that face turned back along the edge towards it. */
private fun walls(third: Face, sweep: Sweep, vertex: Vertex, tolerance: Tolerance): Boolean =
    (third.normalAt(vertex.position) dot (sweep.edge.midpoint - vertex.position).normalized()) > tolerance.angular

/** The nearest of [crossings] to [vertex] that lies in [face] on [edge]'s curve run on back past [vertex]; null where none does. */
private fun backOn(crossings: List<Vec3>, face: Face, edge: Edge, vertex: Vertex, tolerance: Tolerance): Vec3? =
    crossings.filter { at -> edge.runsBackTo(vertex, at, tolerance) && face.locate(at, tolerance) != Containment.OUTSIDE }
        .minByOrNull { it.distanceTo(vertex.position) }

/**
 * A convex and a concave fillet sharing face `s`, where the other face `y` of one of them (the wrapper) is square to the
 * other (the core) and to `s`: the wrapper's ball rolls on over the core's cylinder, so its centre bends round the core's
 * axis in a circle both radii out, sweeping a torus patch, the wrapper's radius round, that the core's other face `x`
 * cuts in a [TorusSection].
 */
internal fun Corners.wrapJoint(vertex: Vertex, a: Sweep, b: Sweep, between: (Face, Face) -> Edge): Joint {
    val s = if (a.forward === b.forward || a.forward === b.backward) a.forward else a.backward
    val square = { wrapper: Sweep, core: Sweep ->
        val wall = outwardNormal(wrapper.other(s))
        (wall cross core.direction).length <= tolerance.angular && abs(wall dot outwardNormal(s)) <= tolerance.angular
    }
    val (convex, concave) = if (a.convex) a to b else b to a
    val squared = listOf(convex to concave, concave to convex).firstOrNull { (core, wrapper) -> square(wrapper, core) }
    if (convex.section !is Section.Round) return chamferWrap(vertex, convex, concave, s, between)
    if (squared == null) return ObliqueWrap(vertex, Wrapping(convex, concave, s), between, name, tolerance).joint()
    val (core, wrapper) = squared
    val (round, ball) = core.section.size to wrapper.section.size
    val (x, y) = core.other(s) to wrapper.other(s)
    val g = between(x, y)
    val inward = if (core.convex) 1.0 else -1.0
    val up = outwardNormal(y) * (if (wrapper.convex) -1.0 else 1.0)
    val toS = outwardNormal(s) * inward
    val toX = outwardNormal(x) * inward
    val centre = crossing(checkNotNull(core.axis), Plane(Frame.fromZ(planeOf(y).frame.origin + up * ball, up)), tolerance)
    val start = Vertex(meet(core.contact(s), wrapper.contact(s), tolerance))
    val junction = centre + toS * (round + ball)
    val onWall = Vertex(junction - up * ball)
    val node = Vertex(centre + toX * round)
    val wallCentre = centre - up * ball
    val across = (up cross toX).let { if ((it dot toS) > 0.0) it else -it }
    val section = TorusSection(centre, up, toX, across, round + ball, ball)
    // Where x's section of the torus reaches the wall: on the third edge short of the corner where that edge is convex,
    // as at a step, and past it where it is concave, as at a post's foot.
    val foot = Vertex(section.point(3 * PI / 2))
    val middle = (toS + toX).normalized()
    val torus = Torus(Frame.fromZ(centre, up, -middle), round + ball, ball, PI / 4)
    val equator = along(Circle(Frame.fromZ(centre, up), round), start, node, centre + middle * round)
    val junctionCircle = Circle(Frame.fromZ(junction, wrapper.direction), ball)
    val junctionArc = along(junctionCircle, start, onWall, junction - (toS + up).normalized() * ball)
    val wallMiddle = ((onWall.position - wallCentre).normalized() + (foot.position - wallCentre).normalized()).normalized()
    val wallArc = along(Circle(Frame.fromZ(wallCentre, up), round + ball), onWall, foot, wallCentre + wallMiddle * (round + ball))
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

/** Two fillets rolled on across a face past the end of the edge between their other faces; null where none lies there. */
private fun Corners.runAcross(vertex: Vertex, a: Ending, b: Ending, between: (Face, Face) -> Edge): Joint? =
    acrossFrom(vertex, a, b, between)?.joint()

/** The fillets' run across a face past the end of the edge between their other faces; null where that edge ends on nothing. */
private fun Corners.acrossFrom(vertex: Vertex, a: Ending, b: Ending, between: (Face, Face) -> Edge): RunAcross? {
    val shared = listOf(a.first, a.second).single { it === b.first || it === b.second }
    val g = between(listOf(a.first, a.second).single { it !== shared }, listOf(b.first, b.second).single { it !== shared })
    val far = if (g.startVertex === vertex) g.endVertex else g.startVertex
    return turnsAt(far).takeIf { it.isNotEmpty() }?.let { RunAcross(a, b, g, it, ::cornerName, tolerance, fit) }
}

/** How far [point] lies from [line]. */
private fun offAxis(point: Vec3, line: Line): Double {
    val offset = point - line.origin
    return (offset - line.direction * (offset dot line.direction)).length
}

/**
 * How far [edge] of [body] may lie off the faces it bounds, as a file laid it, a few points of it gauged ([FIT_MARGIN]):
 * a blend's contact on one of those faces meets the edge as nearly. Nothing for an edge that lies on its faces, or one
 * beyond [LOOSEST_FIT], which is no edge of them to meet.
 */
internal fun looselyLaid(body: Body, edge: Edge): Double =
    (body.looseness[edge] ?: 0.0).let { stray -> if (stray <= LOOSEST_FIT) stray * FIT_MARGIN else 0.0 }
