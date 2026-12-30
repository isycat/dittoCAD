package dittocad.kernel.blend

import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate

/**
 * The faces of [body] that fillets of [radius] on two of [edges], one along either side, leave nothing of: flat strips
 * between two straight concave edges, each between planes, whose contacts on the strip pass each other, as the narrow
 * root between two of a rack's teeth. A ball that large rests on the faces beyond both edges, clear of the strip.
 */
internal fun narrowFaces(body: Body, edges: List<Edge>, radius: Double, tolerance: Tolerance): Set<Face> {
    val sweeps = edges.filter { it.curve is Line }.mapNotNull { edge ->
        val uses = body.usesOf[edge].orEmpty().takeIf { uses -> uses.size == 2 && uses.all { it.first.surface is Plane } }
        val forward = uses?.singleOrNull { it.second.forward }?.first
        val backward = uses?.singleOrNull { !it.second.forward }?.first
        if (forward == null || backward == null) return@mapNotNull null
        tried { Sweep(edge, forward, backward, Section.Round(radius), tolerance) }?.takeUnless { it.convex }
    }
    return sweeps.flatMap { sweep -> listOf(sweep.forward, sweep.backward).map { it to sweep } }
        .groupBy({ it.first }, { it.second })
        .filter { (face, along) -> along.size == 2 && passing(face, along[0], along[1], tolerance) }
        .keys
}

/** Whether the contacts on [face] of [a] and [b], blends of its edges on either side of it, pass each other. */
private fun passing(face: Face, a: Sweep, b: Sweep, tolerance: Tolerance): Boolean {
    if ((a.direction cross b.direction).length > tolerance.angular) return false
    val width = (b.edge.startVertex.position - a.edge.startVertex.position) dot a.into(face)
    return width > 0.0 && a.setbackOn(face) + b.setbackOn(face) > width + tolerance.linear
}

/** The two faces beyond [face], each across one of the two of [edges] along it. */
internal fun beside(body: Body, face: Face, edges: List<Edge>): List<Face> =
    edges.filter { edge -> face in body.facesOn(edge) }.flatMap { edge -> body.facesOn(edge).filter { it !== face } }

/**
 * A fillet along the open [edge] whose ball passes over [strip], and the faces [gone] with it, to rest on [beyond]
 * instead, as across a gear's root to the round of the flank across, or past that to the flank itself: the fillet's
 * contact on [beyond] takes the place of [past], the edge between the last face passed over and [beyond]. It ends at
 * each end of [edge] where the face across it there, the end face, cuts the ball, the end face's edges with what is
 * passed over gone under it. Where [beyond] is a fillet smaller than the ball, [smaller], the ball cannot rest inside
 * it: that fillet goes on after this one, inside it ([Blends.fillet]).
 */
internal class Passed(
    val edge: Edge,
    val strip: Face,
    val gone: Set<Face>,
    val beyond: Face,
    val past: Edge,
    val smaller: Boolean = false,
) {
    /** The edge's uses [users] with the strip's given to [beyond], whose side of the edge it takes. */
    fun uses(users: List<Pair<Face, Coedge>>): List<Pair<Face, Coedge>> = users.map { if (it.first === strip) beyond to it.second else it }

    /** Where the fillet [ball] ends at [vertex], an end of [edge], on the face across its end there; null at any other vertex. */
    fun jointAt(body: Body, vertex: Vertex, ball: RollingBall, tolerance: Tolerance): Joint? {
        if (vertex !== edge.startVertex && vertex !== edge.endVertex) return null
        val other = if (ball.first === beyond) ball.second else ball.first
        val end = endAt(body, vertex, other)
        val at = listOf(past.startVertex, past.endVertex).singleOrNull { end in body.facesAt[it].orEmpty() } ?: unended(body, vertex)
        val onOther = crossingOn(ball, other, vertex.position, end, tolerance) ?: unended(body, vertex)
        val onBeyond = crossingOn(ball, beyond, at.position, end, tolerance) ?: unended(body, vertex)
        val fromOther = between(body, vertex, other, end)?.let { it to Vertex(onOther) } ?: unended(body, vertex)
        val fromBeyond = between(body, at, beyond, end)?.let { it to Vertex(onBeyond) } ?: unended(body, vertex)
        val section = sectionNear(ball.surface, end.surface, vertex.position, ball.size, tolerance, listOf(onOther, onBeyond))
        val cap = along(section, fromOther.second, fromBeyond.second, vertex.position)
        val under = end.edges.filterTo(LinkedHashSet()) { e -> body.facesOn(e).any { it in gone } }
        return Joint(
            ends = mapOf(fromOther),
            contacts = mapOf((edge to other) to fromOther.second, (edge to beyond) to fromBeyond.second),
            links = mapOf(end to listOf(cap)),
            blendEnds = mapOf(edge to listOf(cap)),
            past = Past(at, under, mapOf(fromBeyond), mapOf(end to listOf(cap))),
        )
    }

    /** The face across the end of [edge] at [vertex], beside [other] and the strip. */
    private fun endAt(body: Body, vertex: Vertex, other: Face): Face = body.facesAt[vertex].orEmpty().let { faces ->
        faces.singleOrNull { it !== strip && it !== other }?.takeIf { faces.size == CORNER_FACES }
    } ?: unended(body, vertex)

    /** Refuses the fillet's end at [vertex], where the strip's end is not one face across the fillet. */
    private fun unended(body: Body, vertex: Vertex): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a fillet that passes over a narrow face ends where that face's end is not one face across it",
        listOf(vertex.position),
        body.facesAt[vertex].orEmpty().map(Face::name),
    )

    /** Where the ball's contact on [face] crosses [end], near [near]. */
    private fun crossingOn(ball: RollingBall, face: Face, near: Vec3, end: Face, tolerance: Tolerance): Vec3? =
        ball.contactOn(face).let { contact -> crossing(contact, contact.parameter(near), end.surface, tolerance)?.let(contact::point) }

    /** The edge at [vertex] between [one] and [other]. */
    private fun between(body: Body, vertex: Vertex, one: Face, other: Face): Edge? =
        body.edgesEnding(vertex).singleOrNull { edge -> body.facesOn(edge).let { one in it && other in it } }
}

/**
 * How the fillet of [size] along the open [edge] of this body passes over a strip, where it does: the strip's far edge,
 * not among [edges], runs smoothly into a round laid along it. Where the ball's contact on the strip would lie past that
 * edge it touches the round instead, inside it, and the strip lies under the fillet; where the round is smaller than
 * the ball, the ball cannot rest inside it: a fillet goes on after this one ([Passed.smaller]), and any other face the
 * ball passes over as well, to the face across its other rail. [contactOn] is where the ball rolled between the edge's
 * own two faces touches one of them beside the edge's middle.
 */
internal fun Body.passedBy(edge: Edge, size: Double, edges: Collection<Edge>, tolerance: Tolerance, contactOn: (Face) -> Vec3?): Passed? =
    passedBy(edge, size, edges, tolerance, smallerOnly = false, contactOn = contactOn)

/** Like [passedBy], but only for a fillet passing over a strip onto a smaller round ([Passed.smaller]). */
internal fun Body.passedBySmaller(
    edge: Edge,
    size: Double,
    edges: Collection<Edge>,
    tolerance: Tolerance,
    contactOn: (Face) -> Vec3?,
): Passed? = passedBy(edge, size, edges, tolerance, smallerOnly = true, contactOn = contactOn)?.takeIf { it.smaller }

private fun Body.passedBy(
    edge: Edge,
    size: Double,
    edges: Collection<Edge>,
    tolerance: Tolerance,
    smallerOnly: Boolean = false,
    contactOn: (Face) -> Vec3?,
): Passed? {
    if (edge.isClosed) return null
    val faces = facesOn(edge).takeIf { it.size == 2 } ?: return null
    if (!hasCornerEnds(edge)) return null
    val smooth = faces.associateWith { strip -> smoothFarRims(edge, strip, faces.single { it !== strip }, edges, tolerance) }
    if (smooth.values.all { it.isEmpty() }) return null
    if (smallerOnly && smooth.values.none { rims -> rims.values.any { it.isSmallerRound(size, tolerance) } }) return null
    return faces.firstNotNullOfOrNull { strip ->
        val rims = smooth.getValue(strip).ifEmpty { return@firstNotNullOfOrNull null }
        // Only the edge of the strip nearest where the ball would touch it, past it, is looked at.
        val at = contactOn(strip)?.takeIf { strip.locate(it, tolerance) == Containment.OUTSIDE } ?: return@firstNotNullOfOrNull null
        val rim = strip.edges.minBy { it.distanceTo(at) }
        val round = rims[rim] ?: return@firstNotNullOfOrNull null
        val other = faces.single { it !== strip }
        passedOverRim(Passed(edge, strip, setOf(strip), round, rim), other, at, size, tolerance)
    }
}

private fun Body.hasCornerEnds(edge: Edge): Boolean =
    facesAt[edge.startVertex].orEmpty().size == CORNER_FACES && facesAt[edge.endVertex].orEmpty().size == CORNER_FACES

private fun Body.smoothFarRims(edge: Edge, strip: Face, other: Face, edges: Collection<Edge>, tolerance: Tolerance): Map<Edge, Face> {
    val ends = setOf(edge.startVertex, edge.endVertex)
    return strip.edges.mapNotNull { rim ->
        val far = rim !== edge && rim !in edges && rim.startVertex !in ends && rim.endVertex !in ends
        if (!far || !sideBySide(edge, strip, other, rim)) return@mapNotNull null
        runsInto(this, strip, rim, tolerance)?.takeIf { it !== other }?.let { rim to it }
    }.toMap()
}

private fun Face.isSmallerRound(size: Double, tolerance: Tolerance): Boolean =
    (surface as? Cylinder)?.let { it.radius < size - tolerance.linear } == true

private fun Body.passedOverRim(pass: Passed, other: Face, at: Vec3, size: Double, tolerance: Tolerance): Passed? {
    if (pass.edge.cutsAcross(pass.strip, other, at)) {
        return pass.takeIf { it.onOutsideOfGroove(this, other, size, tolerance) }
    }
    return when {
        !pass.beyond.isSmallerRound(size, tolerance) -> pass
        Rounds.roundOf(this, pass.beyond.name, tolerance) != null ->
            Passed(pass.edge, pass.strip, pass.gone, pass.beyond, pass.past, smaller = true)
        else -> overSmaller(this, pass.edge, pass.strip, pass.beyond, pass.past)?.takeIf { it.beyond !== other }
    }
}

private fun Edge.cutsAcross(strip: Face, other: Face, at: Vec3): Boolean {
    val lip = curve is Line && strip.surface is Plane && other.surface is Cylinder
    return lip && ((at - midpoint) dot other.normalAt(midpoint)) < 0.0
}

// A ball cutting a convex lip touches a concave groove from outside, even if the groove is smaller.
private fun Passed.onOutsideOfGroove(body: Body, other: Face, size: Double, tolerance: Tolerance): Boolean {
    val groove = beyond.surface as? Cylinder ?: return false
    val barrel = other.surface as Cylinder
    val axis = (edge.curve as Line).direction
    val parallel = (groove.frame.z cross axis).length <= tolerance.angular && (barrel.frame.z cross axis).length <= tolerance.angular
    val outside = !beyond.forward && other.forward
    if (!parallel || !outside || past.curve !is Line) return false
    return tried {
        val ball = RollingBall(edge, uses(body.usesOf.getValue(edge)), Section.Round(size), strip.name.value, tolerance)
        ball.convex && listOf(other, beyond).all { wall ->
            val contact = ball.contactOn(wall)
            wall.locate(contact.point(contact.parameter(ball.nearCentre)), tolerance) == Containment.INSIDE
        }
    } == true
}

/**
 * The fillet along [edge] passing over [strip] and over [round] beyond it, a face no fillet but too tight for the ball
 * to rest inside, as a gear's root circle drawn in its profile a few degrees off the flank, to the face across the
 * round's other rail; null where the round has no one other rail.
 */
private fun overSmaller(body: Body, edge: Edge, strip: Face, round: Face, rim: Edge): Passed? {
    val ends = setOf(rim.startVertex, rim.endVertex)
    val rail = round.edges.singleOrNull { it !== rim && it.startVertex !in ends && it.endVertex !in ends } ?: return null
    return body.facesOn(rail).singleOrNull {
        it !== round
    }?.takeIf { it !== strip }?.let { Passed(edge, strip, setOf(strip, round), it, rail) }
}

/**
 * Where a ball of [section] rolled along this edge, whose uses are [uses], between its own two faces touches [face] beside
 * the edge's middle; null where none rolls in its corner. Between planes it is swept in closed form, else rolled by
 * [ball].
 */
internal fun Edge.contactBeside(
    uses: List<Pair<Face, Coedge>>,
    section: Section,
    face: Face,
    tolerance: Tolerance,
    ball: () -> RollingBall?,
): Vec3? = if (curve is Line && uses.all { it.first.surface is Plane }) {
    val forward = uses.single { it.second.forward }.first
    val backward = uses.single { !it.second.forward }.first
    tried { Sweep(this, forward, backward, section, tolerance) }?.takeUnless { it.convex }
        ?.contact(face)?.let { it.point(it.parameter(midpoint)) }
} else {
    ball()?.takeIf { !it.convex || (curve is Line && face.surface is Plane && uses.any { use -> use.first.surface is Cylinder }) }
        ?.let { rolled -> rolled.contactOn(face).let { it.point(it.parameter(rolled.nearCentre)) } }
}

/**
 * Whether [rim], the strip's far edge, runs beside [edge] from end face to end face: at each end of [edge] one face
 * across it, beside [strip] and [other], and that face at an end of [rim] too. Only such a strip ends where the
 * fillet passing over it does ([Passed.jointAt]).
 */
private fun Body.sideBySide(edge: Edge, strip: Face, other: Face, rim: Edge): Boolean =
    listOf(edge.startVertex, edge.endVertex).all { end ->
        val faces = facesAt[end].orEmpty()
        val across = faces.singleOrNull { it !== strip && it !== other }?.takeIf { faces.size == CORNER_FACES }
        across != null && (across in facesAt[rim.startVertex].orEmpty() || across in facesAt[rim.endVertex].orEmpty())
    }

/** The face across [edge] of [face] where the two run smoothly into each other along it; null otherwise. */
private fun runsInto(body: Body, face: Face, edge: Edge, tolerance: Tolerance): Face? =
    body.facesOn(edge).singleOrNull { it !== face }?.takeIf { smoothAlong(edge, face, it, tolerance) }
