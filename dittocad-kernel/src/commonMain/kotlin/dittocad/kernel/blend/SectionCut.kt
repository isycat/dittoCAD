package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.subtractSeeingTakenLocally
import dittocad.kernel.boolean.unionLocally
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.anyFaceHoldingMeeting
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.facesHoldingMeeting
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.withFaces
import dittocad.numbers.Message
import kotlin.math.PI
import kotlin.math.abs

/**
 * One blended edge as the cut sees it: the faces either side, where the blend meets each at the edge's start, how far
 * from the edge that is, and, for a fillet, a point of its ball's centre line.
 */
internal class Wedge(
    val edge: Edge,
    val first: Face,
    val second: Face,
    val contacts: Pair<Vec3, Vec3>,
    val size: Double,
    val centre: Vec3?,
    val concave: Boolean = false,
    val varying: VaryingSection? = null,
) {
    /** What the blend's size is called in a message. */
    val noun: String get() = if (centre == null) "distance" else "radius"

    /** What the blend is called in a message. */
    val kind: String get() = if (centre == null) "chamfer" else "fillet"

    val start: Vec3 get() = edge.startVertex.position
    val onFirst: Vec3 get() = contacts.first
    val onSecond: Vec3 get() = contacts.second

    /** A point beyond the edge, outside both faces, as far from it as the contacts are. */
    val outside: Vec3 get() = beyond(size)

    /** A point beyond the edge, outside both faces, [reach] from it. */
    fun beyond(reach: Double): Vec3 = start - ((onFirst - start) + (onSecond - start)).normalized() * reach
}

/** The side a sweep makes from the third piece of its section's path. */
private const val BLEND_SIDE = "side2"

/** What a swept section's faces are named after the blend: its sides, the blend's own among them, and its ends. */
private const val SIDE = "side"

/** What a Boolean puts between a split face's name and the faces round the piece. */
private const val SPLIT_MARK = "~"

/** Steps along an edge for containment and face side checks. */
private const val EDGE_SAMPLES = 16

/**
 * A side wall one of the convex blends' cutters has left in [cut], with its blend: the cut ran on past an end of its
 * edge into the solid there, as into an upright the edge ends on beside a short round, and took a notch out of it.
 * The walls stand on the blend's contacts and lie outside the solid wherever the cut takes only the corner it rounds.
 * The cutters' faces are named after [blendName] of their blend's wedge. Only [wedges] swept piece by piece, which a
 * cut held at its ends can end short: a chain's cutter stands its sides square to the chord, so on a curved face they
 * may leave a skin under it that is no wall. Null where none is left.
 */
private fun wallLeft(cut: Body, wedges: List<Wedge>, blendName: (Wedge) -> FaceName): Pair<Wedge, Face>? =
    cut.faces.firstNotNullOfOrNull { face ->
        // The faces' names past the blend's own, which may hold split marks of the faces it was named after.
        wedges.firstNotNullOfOrNull { wedge ->
            face.name.value.removePrefix("${blendName(wedge).value}.")
                .takeIf { it !== face.name.value && it.startsWith(SIDE) && it.substringBefore(SPLIT_MARK) != BLEND_SIDE }
                ?.let { wedge to face }
        }
    }

/** Fails for [wall], left by [wedge]'s cutter ([wallLeft]). */
private fun notched(wedge: Wedge, wall: Face): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "the ${wedge.noun} of the edge between ${wedge.first.name.value} and ${wedge.second.name.value} cut away as one piece $NOTCHES",
    listOf(wall.bounds.center),
    listOf(wedge.first.name, wedge.second.name),
    remedy = "use a ${wedge.noun} that ends within the faces at the edge's ends",
)

internal fun List<Body>.holdingPartsOf(edge: Edge, tolerance: Tolerance): List<Int> {
    val along = edge.samples(EDGE_SAMPLES).drop(1).dropLast(1)
    return indices.filter { index ->
        val lump = this[index]
        along.any { lump.locate(it, tolerance) != Containment.OUTSIDE } || lump.keepsArcOf(edge, tolerance)
    }
}

// A cut can leave a short end of the rim between samples. Its split edges keep the original curve.
private fun Body.keepsArcOf(edge: Edge, tolerance: Tolerance): Boolean {
    val circle = edge.curve as? Circle ?: return false
    val turn = edge.end - edge.start
    return edgesMeeting(edge.bounds, tolerance.linear).any { part ->
        if (part.curve !== circle) return@any false
        val from = wrapped(part.start - edge.start, 0.0, TWO_PI)
        val span = part.end - part.start
        fun shared(at: Double) = minOf(turn, at + span) - maxOf(0.0, at)
        maxOf(shared(from), shared(from - TWO_PI)) * circle.radius > tolerance.linear
    }
}

/** The region past the planes through [centre] square to each of [towards], the way each points, out to twice [reach]. */
internal fun beyond(centre: Vec3, reach: Double, towards: List<Vec3>, corner: FaceName, tolerance: Tolerance): Body =
    towards.mapIndexed { index, toward ->
        val frame = Frame.fromZ(centre, toward)
        val origin = centre - (frame.x + frame.y) * (2 * reach)
        val box = Vec3(4 * reach, 4 * reach, 2 * reach)
        Solids.box(box, "${corner.value}.past$index", Frame(origin, frame.x, frame.y), tolerance).orFail()
    }.reduce { held, box -> Booleans.intersect(held, box, tolerance).orFail() }

/**
 * A face at an end of a convex blend's edge that the blend's cut is held to ([heldEnds]), on the side the edge lies: in
 * [front] of it, or behind. A round the edge runs into past its axis holds the cut only beyond the plane through its axis
 * square to the edge ([curvingBack]): short of that plane the cut runs on as the edge does.
 */
private class HeldEnd(val face: Face, val front: Boolean, val curvingBack: CurvingBack? = null)

// A short edge along the end plane can bring a cone between the two contacts of the round.
private fun Body.conesBesideEnd(wedge: Wedge, section: List<Vec3>, held: List<HeldEnd>, tolerance: Tolerance): List<HeldEnd> {
    val edge = wedge.edge
    if (edge.curve !is Line || wedge.concave || wedge.centre == null) return emptyList()
    val sides = listOf(wedge.first, wedge.second)
    val planes = held.map { it.face }.filter { it.surface is Plane }
    if (planes.isEmpty()) return emptyList()
    return listOf(edge.startVertex, edge.endVertex).flatMap { end ->
        val out = if (end === edge.startVertex) -edge.curve.derivative(edge.start) else edge.curve.derivative(edge.end)
        edgesEnding(end).filter { step ->
            val pair = facesOn(step)
            step !== edge && step.curve is Line && pair.any { it in sides } && pair.any { it in planes }
        }.mapNotNull { step ->
            val cone = coneAcross(step, end) ?: return@mapNotNull null
            BlendWork.coneStop()
            cone.takeIf {
                it !in sides && held.none { stop -> stop.face === it } &&
                    (it.normalAt(end.position) dot out.normalized()) < -tolerance.angular && inFront(it, end.position, tolerance) &&
                    section.any { p -> inFront(it, p, tolerance, behind = true) }
            }
        }
    }.distinct().map { HeldEnd(it, front = true) }
}

/** The convex cone at the other end of [step] from [end], where it alone meets the step's own faces. */
private fun Body.coneAcross(step: Edge, end: Vertex): Face? {
    val faces = facesAt.getValue(if (step.startVertex === end) step.endVertex else step.startVertex)
    return if (faces.size == facesOn(step).size + 1) faces.singleOrNull { it.surface is Cone && it.forward } else null
}

/** The plane through a round's axis, square to an edge that runs into the round past it: what lies on [toward]'s side of [origin] is past it. */
private class CurvingBack(val origin: Vec3, val toward: Vec3) {
    fun past(p: Vec3, tolerance: Tolerance): Boolean = ((p - origin) dot toward) > tolerance.linear

    /** A box, named [name], holding all of [held] short of the plane. */
    fun shortOf(held: Body, name: String, tolerance: Tolerance): Body {
        val reach = held.bounds.size.length + (held.bounds.center - origin).length
        val frame = Frame.fromZ(origin, toward)
        val corner = origin - (frame.x + frame.y) * reach - frame.z * (2 * reach)
        return Solids.box(Vec3(2 * reach, 2 * reach, 2 * reach), name, Frame(corner, frame.x, frame.y), tolerance).orFail()
    }
}

/**
 * Where the edge ending at the first of [end], running the second's way there, runs into the cylinder of [face] past the plane through its axis
 * square to the edge, the round's surface curving back across the edge's own stretch: that plane, the edge's own points
 * on the side of the surface the cut is held away from all short of it. Null otherwise, and for any other surface.
 */
private fun curvingBack(face: Face, end: Pair<Vec3, Vec3>, samples: List<Vec3>, front: Boolean, tolerance: Tolerance): CurvingBack? {
    val (at, out) = end
    val surface = face.surface as? Cylinder ?: return null
    val axis = surface.frame.z
    val toward = (out - axis * (out dot axis)).takeIf { it.length > tolerance.angular }?.normalized() ?: return null
    val plane = CurvingBack(surface.frame.origin, toward)
    return plane.takeIf {
        it.past(at, tolerance) &&
            samples.filter { p -> inFront(face, p, tolerance, behind = front) }.none { p -> it.past(p, tolerance) }
    }
}

/**
 * The faces at the ends of a convex [wedge]'s edge, other than its two, that its line runs on through out of the edge,
 * each flat, a cylinder or a cone: a cut held at its ends ends on them, as a sweep's blend ends where a third face cuts
 * it. A face facing on along the edge holds the cut behind it; a wall the edge runs into, as a boss's edge runs into
 * the round side of the part it stands out from, holds it in front, where the edge lies. A curved face holds the cut
 * by its whole surface, so only where the edge lies all along on the side it keeps: a groove's round the edge ends on,
 * its surface curving back across the edge's own stretch, holds nothing. A curved face the edge's line only touches
 * holds the cut in front of it where it is a wall across one of the edge's two faces ([standsAcross]). None for a
 * concave one, nor at an end the cut goes [onward] past.
 */
private fun heldEnds(body: Body, wedge: Wedge, onward: CutOnward, tolerance: Tolerance): List<HeldEnd> = if (wedge.concave) {
    emptyList()
} else {
    val edge = wedge.edge
    listOf(
        edge.startVertex to -edge.curve.derivative(edge.start),
        edge.endVertex to edge.curve.derivative(edge.end),
    ).filter { (vertex, _) -> onward.held || vertex !in onward }.flatMap { (vertex, out) ->
        body.facesAt[vertex].orEmpty().filter { face ->
            face !== wedge.first && face !== wedge.second && (face.surface is Plane || face.surface is Cylinder || face.surface is Cone)
        }.mapNotNull { face ->
            val facing = face.normalAt(vertex.position) dot out.normalized()
            val front = facing < 0.0
            val samples = edge.samples(EDGE_SAMPLES)
            when {
                abs(facing) <= tolerance.angular ->
                    HeldEnd(face, front = true)
                        .takeIf { samples.any { inFront(face, it, tolerance) } && body.standsAcross(wedge, vertex, face) }
                face.surface is Plane || samples.none { inFront(face, it, tolerance, behind = front) } -> HeldEnd(face, front)
                else -> curvingBack(face, vertex.position to out, samples, front, tolerance)?.let { HeldEnd(face, front, it) }
            }
        }
    }.distinctBy { it.face }
}

/**
 * Whether [wall] stands up from one of [wedge]'s faces at the end [at] of its edge, the two meeting in a concave edge
 * there: as the round side of a tube does from the end of a plate whose under side runs on smoothly into it.
 */
private fun Body.standsAcross(wedge: Wedge, at: Vertex, wall: Face): Boolean = listOf(wedge.first, wedge.second).any { side ->
    side.loops.flatMap { it.coedges }.any { use ->
        val edge = use.edge
        val ends = edge !== wedge.edge && (edge.startVertex === at || edge.endVertex === at) && wall in facesOn(edge)
        val tangent = edge.curve.derivative(if (edge.startVertex === at) edge.start else edge.end).normalized()
        val outward = (if (use.forward) tangent else -tangent) cross side.normalAt(at.position)
        ends && (outward dot wall.normalAt(at.position)) < 0.0
    }
}

/**
 * The walls of this body the cut of [wedge], reaching over [reach], runs into past an end of its edge, other than those at the end
 * itself ([held]): faces flat, a cylinder or a cone, facing back along the edge, that the edge's [section] lies in front
 * of all along it. As a round along a boss's edge keeps its surface past the edge's end, over a face that falls away
 * below it, until it runs into the round side of the part the boss stands out from: it ends on that wall, in front of it.
 */
private fun Body.wallsAhead(wedge: Wedge, section: List<Vec3>, reach: Aabb, held: List<HeldEnd>, tolerance: Tolerance): List<HeldEnd> {
    val edge = wedge.edge
    val ends = listOf(
        edge.startVertex.position to -edge.curve.derivative(edge.start),
        edge.endVertex.position to edge.curve.derivative(edge.end),
    )
    return facesHoldingMeeting(reach, tolerance.linear).filter { face ->
        face !== wedge.first && face !== wedge.second && held.none { it.face === face } &&
            (face.surface is Plane || face.surface is Cylinder || face.surface is Cone) &&
            face.extent.overlaps(reach, tolerance.linear)
    }.mapNotNull { face ->
        val facingBack = ends.filter { (at, out) ->
            (face.normalAt(face.surface.point(face.surface.parameters(at))) dot out) < -tolerance.angular
        }
        when {
            facingBack.isEmpty() -> null
            section.all { inFront(face, it, tolerance) } -> HeldEnd(face, front = true)
            // A round beside the end, its surface curving back across the edge's stretch, holds the cut past its axis
            // where the edge itself lies short of that: the blend keeps its surface there and ends on the round.
            else -> facingBack.filter { (at, _) -> face.extent.contains(at, wedge.size) }.firstNotNullOfOrNull { (at, out) ->
                curvingBack(face, at to out, edge.samples(EDGE_SAMPLES), front = true, tolerance)
            }?.let { HeldEnd(face, front = true, curvingBack = it) }
        }
    }
}

/**
 * Whether [p] lies in front of [face]'s surface, on the side its outward normal points to, by more than the resolution;
 * or, asked of what lies [behind], behind it so.
 */
private fun inFront(face: Face, p: Vec3, tolerance: Tolerance, behind: Boolean = false): Boolean =
    face.surface.signedDistance(p) * (if (face.forward == behind) -1.0 else 1.0) > tolerance.linear

/** The flat face beside [wedge]'s arc, square to its circle's axis. */
private fun flatOf(wedge: Wedge, tolerance: Tolerance): Face? {
    val circle = wedge.edge.curve as? Circle ?: return null
    return listOf(wedge.first, wedge.second).firstOrNull { face ->
        face.surface is Plane && (outwardNormal(face) cross circle.frame.z).length <= tolerance.angular
    }
}

/**
 * Where the straight way from [from], on [face]'s edge, to [to], off the face, leaves it: by halving, the face's own
 * answer at each step. The face answers within [tolerance], so the point lies within that of the face's edge there,
 * which for a file's solid is far more than a millionth of a millimetre.
 */
internal fun leftAt(face: Face, from: Vec3, to: Vec3, tolerance: Tolerance): Vec3 =
    (0 until HALVINGS).fold(0.0 to 1.0) { (inside, outside), _ ->
        val middle = (inside + outside) / 2
        if (face.locate(from + (to - from) * middle, tolerance) == Containment.OUTSIDE) inside to middle else middle to outside
    }.let { (inside, _) -> from + (to - from) * inside }

/** How often the way from an edge to a contact off its face is halved to find where it leaves the face. */
private const val HALVINGS = 50

/** How near an edge a contact off its face leaves the face ([leftAt]). */
internal const val LEFT_AT = 1e-6

private const val HALF = 0.5

/**
 * Whether the line of straight [piece] runs on past [end] across a face of this body: one of the edge's faces goes
 * on there and the other has turned away from the body, as a wall does that runs on smoothly into a round turning
 * outwards. The edge has ended and its blend ends with it, square to it: swept on, the section would cut a groove
 * along the face for as long as the body goes on under it. Past an end where the line leaves the body, or runs on
 * along an edge between the same two surfaces, the blend runs on, but for a piece of one edge drawn in several, whose
 * blend ends at the split ([splitAt]).
 */
internal fun Body.endsInFace(piece: Wedge, end: Vertex, tolerance: Tolerance): Boolean {
    val (past, on) = facesPast(piece, end, tolerance)
    val sameEdge = on.size == 2 && listOf(piece.first, piece.second).all { own ->
        on.any { it.surface.coincidesWith(own.surface, tolerance, past) }
    }
    return on.isNotEmpty() && (!sameEdge || splitsAt(piece, end, tolerance))
}

/** The edge of this body the line of straight [piece] runs on along past [end]; null where it runs along none. */
private fun Body.edgePast(piece: Wedge, end: Vertex, tolerance: Tolerance): Edge? {
    val (past, on) = facesPast(piece, end, tolerance)
    return on.flatMap { it.edges }.distinct().filter { it.startVertex === end || it.endVertex === end }
        .firstOrNull { it.curve is Line && it.distanceTo(past) <= tolerance.linear }
}

/** The point the blend's size on past [end] along the line of straight [piece], and the faces of this body it lies on: two on an edge. */
private fun Body.facesPast(piece: Wedge, end: Vertex, tolerance: Tolerance): Pair<Vec3, List<Face>> {
    val direction = (piece.edge.curve as Line).direction
    val far = if (end === piece.edge.startVertex) piece.edge.endVertex else piece.edge.startVertex
    val past = end.position + direction * (piece.size * if (((end.position - far.position) dot direction) > 0.0) 1.0 else -1.0)
    return past to facesHoldingMeeting(Aabb(past, past), tolerance.linear).filter { face ->
        face.bounds.contains(past, tolerance.linear) && abs(face.surface.signedDistance(past)) <= tolerance.linear &&
            face.locate(past, tolerance) != Containment.OUTSIDE
    }
}

/**
 * The round face [arc]'s edge ends on at [end], beside neither of its faces, facing back along the arc as a wall the arc
 * runs into does, which the arc's circle, carried on [run] past there going [way], does not meet again: the cut carried
 * on is ended by its surface. Null where there is none.
 */
private fun Body.roundWall(arc: Wedge, end: Vertex, way: Double, run: Double, tolerance: Tolerance): Face? {
    val circle = arc.edge.curve as Circle
    val at = if (end === arc.edge.endVertex) arc.edge.end else arc.edge.start
    val (low, high) = if (way > 0) at to at + run else at - run to at
    val onward = circle.derivative(at).normalized() * way
    val beside = (arc.first.edges + arc.second.edges).filter { it !== arc.edge && (it.startVertex === end || it.endVertex === end) }
    return beside.flatMap(::facesOn).distinct().filter { it !== arc.first && it !== arc.second && it.surface is Cylinder }
        .singleOrNull()?.takeIf { wall ->
            val again = curveSurfaceContact(circle, low, high, wall.surface, tolerance).parameters
            (wall.normalAt(end.position) dot onward) < -tolerance.angular && again.none { abs(it - at) * circle.radius > tolerance.linear }
        }
}

/** The round walls [arc]'s ends run into ([roundWall]), by the end each ends. */
private fun Body.roundWalls(arc: Wedge, run: Double, tolerance: Tolerance): Map<Vertex, Face> =
    listOf(arc.edge.startVertex to -1.0, arc.edge.endVertex to 1.0).mapNotNull { (end, way) ->
        roundWall(arc, end, way, run, tolerance)?.let { end to it }
    }.toMap()

/** [cut] less what of it lies past each of [walls]' cylinders, on the side away from [arc]'s edge. */
private fun keptBy(cut: Body, walls: Collection<Face>, arc: Wedge, name: String, tolerance: Tolerance): Body =
    walls.fold(cut) { kept, wall -> keptBy(kept, wall, arc, name, tolerance) }

/** [cut] less what of it lies past [wall]'s cylinder, on the side away from [arc]'s edge, by a cylinder named [name]. */
private fun keptBy(cut: Body, wall: Face, arc: Wedge, name: String, tolerance: Tolerance): Body {
    val cylinder = wall.surface as Cylinder
    val axis = cylinder.frame
    val along = cut.vertices.map { (it.position - axis.origin) dot axis.z }
    val reach = cut.bounds.size.length
    val from = along.min() - reach
    val towards = (cut.bounds.center - axis.origin).let { it - axis.z * (it dot axis.z) }.normalized()
    val frame = Frame(axis.origin + axis.z * from, -towards, axis.z cross -towards)
    val solid = Solids.cylinder(cylinder.radius, along.max() + reach - from, name, frame, tolerance).orFail()
    val outside = cylinder.signedDistance(arc.edge.midpoint) > 0.0
    return (if (outside) Booleans.subtract(cut, solid, tolerance) else Booleans.intersect(cut, solid, tolerance)).orFail()
}

/** Inward-facing planar walls at the free curved ends of [chain] that keep every edge of [chain] on their outward side. */
private fun Body.chainEndWalls(chain: List<Wedge>, tolerance: Tolerance): List<Face> {
    val freeEnds = if (chain.size == 1) {
        val single = chain.single()
        listOf(single to single.edge.startVertex, single to single.edge.endVertex)
    } else {
        val firstFree = listOf(chain.first().edge.startVertex, chain.first().edge.endVertex)
            .first { it !== shared(chain.first(), chain[1]) }
        val lastFree = listOf(chain.last().edge.startVertex, chain.last().edge.endVertex)
            .first { it !== shared(chain.last(), chain[chain.size - 2]) }
        listOf(chain.first() to firstFree, chain.last() to lastFree)
    }
    return freeEnds.filter { (w, _) -> w.edge.curve !is Line }
        .flatMap { (w, end) -> endWalls(this, w, end, tolerance) }
        .distinct()
        .filter { wall ->
            val plane = wall.surface as Plane
            val out = plane.frame.z * if (wall.forward) 1.0 else -1.0
            chain.all { w ->
                listOf(w.edge.startVertex.position, w.edge.midpoint, w.edge.endVertex.position).all { p ->
                    ((p - plane.frame.origin) dot out) >= -tolerance.linear
                }
            }
        }
}

/**
 * How far a curved [piece] carries past [end]: its size where it [runsOut] or ends at a planar wall in [wallClips], else
 * none; halfway to where its circle comes to the body again ([metAgain]) where that is nearer, as a straight edge's cut
 * runs halfway to the next part of the body along its line.
 */
private fun Body.curvedPastEnd(piece: Wedge, end: Vertex, wallClips: Set<Face>, tolerance: Tolerance): Double {
    if (endWalls(this, piece, end, tolerance).any { it in wallClips }) return piece.size
    if (!runsOut(this, piece, end, tolerance)) return 0.0
    return metAgain(this, piece, end, tolerance) ?: piece.size
}

private fun <T> made(outcome: Outcome<T>): T = when (outcome) {
    is Outcome.Done -> outcome.value
    is Outcome.Failed -> throw FailureException(outcome.failure)
}

private fun endsDiffer(held: List<HeldEnd>, unheld: List<HeldEnd>): Boolean =
    held.size != unheld.size || held.zip(unheld).any { (a, b) -> a.face !== b.face || a.front != b.front || a.curvingBack != null }

/**
 * Blends on convex edges, made by cutting away what each blend removes: its section, the corner between the two
 * contacts and the blend's own line or arc, swept along a straight edge or turned round a circular one. Where a blend
 * takes the whole of an edge beside it, or more, or ends on a face that curves away under it, the faces round it change
 * in ways no moving of edge ends follows; cut away, the body's own faces bound the blend wherever it runs.
 *
 * The section is swept along the edge's whole line through the body. Of what it holds of the body, only the lumps the
 * chosen edges lie on are cut away: a blend runs on past its edge's end for as long as the body goes on under it, and
 * stops where the body does, at a slot's wall or an earlier blend's face. Each cutter passes out through the two faces
 * beside its edge and ends in the open, so none of its faces lies on one of the body's.
 */
internal class SectionCut private constructor(
    private val body: Body,
    private val wedges: List<Wedge>,
    private val radius: Double?,
    private val name: String,
    private val tolerance: Tolerance,
    /** Whether each convex blend's cut stops at the flat faces its edge's ends stand on, facing on along it ([heldEnds]). */
    private val heldAtEnds: Boolean = false,
    /** Where a cut goes on past an edge's end it would stop short at, inside the solid. */
    private val onward: CutOnward = CutOnward(),
) {
    /** The chains of edges whose section changes along them, each cut whole ([smoothChains]). */
    private val chains: List<List<Wedge>> = smoothChains(wedges, tolerance)
    private val limits = mutableMapOf<Wedge, List<Face>>()
    private val openWedges = ArrayList<Triple<Wedge, Aabb, List<HeldEnd>>>()

    private fun limitsOf(wedge: Wedge): List<Face> = limits.getOrPut(wedge) { body.overrun(wedge, tolerance) }

    /**
     * What the blends of [chain] cut away ([ChainCut]): an open chain's cut runs on past a straight end into the open as
     * a straight edge's cut does ([pastEnd]). Kept, as a straight edge's is, to its own side of each flat face a blend of
     * the chain has grown past.
     */
    private fun Body.lessChain(chain: List<Wedge>): Body {
        val pieces = chain.map {
            it.varying
                ?: if (it.edge.curve is Line) VaryingSection.straight(it, radius) else turned(it, radius, name, tolerance)
        }
        val closed = closesOnItself(chain)
        val wallClips = if (closed) emptyList() else body.chainEndWalls(chain, tolerance)
        val past = { piece: Wedge, end: Vertex -> pastEnd(piece, end, wallClips.toSet()) }
        val ends = if (closed) null else endedOnRounds(body, chain, pieces, endsPast(chain, pieces, past), tolerance)
        val spec = ChainSpec(chain, pieces, closed)
        val mayFit = hasSplineRuled(pieces)
        return body.cutToRim(chain, pieces, ends, tolerance) { span ->
            val run = { fit: Boolean -> cutChainSpan(spec, span, wallClips, fit) }
            if (mayFit) outcomeOf { run(true) }.orNull() ?: run(false) else run(false)
        }
    }

    private fun Body.cutChainSpan(spec: ChainSpec, span: Pair<Double, Double>?, wallClips: List<Face>, fitSplines: Boolean): Body {
        val cutter = ChainCut(spec.pieces, spec.chain.map(::blendName), spec.closed, span, tolerance, fitSplines).cutter()
        val (flat, floors) = (
            spec.chain.flatMap {
                body.overrun(it, tolerance, rounds = spec.chain.size == 1)
            } + wallClips
            ).distinct().partition { it.surface is Plane }
        val onSides = flat.fold(cutter) { left, face -> made(Booleans.intersect(left, sideOf(face, left, spec.chain.first()), tolerance)) }
        val within = "${blendName(spec.chain.first()).value}.$WITHIN"
        val clipped = floors.fold(onSides) { left, floor ->
            outcomeOf { heldToTooth(left, spec.chain.single().edge, floor, within, tolerance) }.orNull() ?: left
        }
        return less(clipped).also { cut ->
            val over = tolerance.over(this)
            val failed = BodyCheck.newFindings(cut, listOf(this), over).firstOrNull() ?: return@also
            val meet = tolerance.meeting(this)
            val keptAtFit = meet.linear > over.linear &&
                BodyCheck.newFindings(cut, listOf(this), meet).isEmpty() &&
                !CarriedCut.hasNewShallowAngle(this, cut)
            if (!keptAtFit) fail(FailureKind.UNSUPPORTED_GEOMETRY, failed.said, listOfNotNull(failed.at), failed.faces)
        }
    }

    /**
     * How far the cut of [piece] runs on past [end] where its chain ends there: a curved edge's by the blend's size
     * where it runs out of the body there ([runsOut]), or past a planar end wall in [wallClips] so clipping to the wall
     * plane leaves the cut flush, else none; none where a straight edge ends in a face ([endsInFace]); else, as a
     * straight edge's own cut does, across the rest of the part of the body it lies on, and on into the open by the
     * blend's size, or halfway to the next part where that is nearer.
     */
    private fun pastEnd(piece: Wedge, end: Vertex, wallClips: Set<Face>): Double {
        val line = piece.edge.curve as? Line ?: return body.curvedPastEnd(piece, end, wallClips, tolerance)
        if (end !in onward && body.endsInFace(piece, end, tolerance)) return 0.0
        val other = if (piece.edge.startVertex === end) piece.edge.endVertex else piece.edge.startVertex
        val sign = if (((end.position - other.position) dot line.direction) > 0.0) 1.0 else -1.0
        val along = { p: Vec3 -> ((p - end.position) dot line.direction) * sign }
        // Looked at from the edge's middle out past its end: the rest of the chain lies the other way.
        val middle = (piece.edge.midpoint - piece.start) dot line.direction
        val beyond = body.bounds.corners.maxOf { ((it - piece.start) dot line.direction) * sign } * sign
        val (low, high) = listOf(middle, beyond + piece.size * sign).sorted()
        val (lumps, on) = heldBy(body, prism(piece, line.direction, low, high), listOf(piece))
        val spans = lumps.map { lump -> lump.bounds.corners.map(along).let { it.min() to it.max() } }
        val reach = on.single().maxOfOrNull { spans[it].second } ?: 0.0
        val gap = spans.indices.filterNot { it in on.single() }.map { spans[it].first }.filter { it >= reach }.minOrNull()
            ?.let { (it - reach) / 2 } ?: piece.size
        return maxOf(reach, 0.0) + minOf(gap, piece.size)
    }

    /** The wedges along one line, or round one circle, between the same two surfaces: pieces of one edge, blended as one. */
    private val runs: List<List<Wedge>> = wedges.filterNot {
        it.concave || isBallArc(it, radius, tolerance) || isConeArc(it) || chains.any { chain -> it in chain }
    }.fold(emptyList()) { groups, wedge ->
        val at = groups.indexOfFirst { sameRun(it.first(), wedge, tolerance) }
        if (at < 0) groups + listOf(listOf(wedge)) else groups.mapIndexed { index, group -> if (index == at) group + wedge else group }
    }

    /** The vertices where three of the fillets meet: there a ball rounds the corner, which the cylinders alone do not. */
    private val corners: Map<Vertex, List<Wedge>> = wedges.takeIf { radius != null }.orEmpty()
        .flatMap { wedge -> listOf(wedge.edge.startVertex to wedge, wedge.edge.endVertex to wedge) }
        .groupBy({ it.first }, { it.second })
        .filterValues { it.size == BALL_EDGES }

    private val insideCorners: List<InsideCorner> by lazy { insideCorners(wedges, tolerance) }

    /**
     * What the ball of [arc]'s fillet cannot reach: within the arc's part of the turn, above the ball's centre, all
     * that lies outside the ball. The cutter is made in one piece, its section turned round the upright's axis through
     * the arc's own part of the turn: the ball's quarter circle from its top, on the axis, down to its widest, out
     * level with its centre, up past the flat face and back to the axis. Its two flat ends lie on the planes through
     * the axis that the straight fillets' cutters end on, and the ball's top is a corner of it, on the axis.
     */
    private fun arcCutter(arc: Wedge): Body {
        val circle = arc.edge.curve as Circle
        val centre = checkNotNull(arc.centre)
        val size = checkNotNull(radius)
        val up = (circle.frame.origin - centre).normalized()
        val turn = arc.edge.end - arc.edge.start
        val whole = arc.edge.startVertex === arc.edge.endVertex
        if (!whole && turn >= PI - tolerance.angular) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a fillet round an arc of its own radius that turns half way round or more is not built yet",
                listOf(arc.edge.midpoint),
                listOf(arc.first.name, arc.second.name),
            )
        }
        val reach = 2 * size
        val section = Profile(
            ProfileLoop.Path(
                Vec2(0.0, size),
                listOf(
                    Segment.ArcTo(Vec2(size, 0.0), Vec2(0.0, 0.0), false),
                    Segment.LineTo(Vec2(reach, 0.0)),
                    Segment.LineTo(Vec2(reach, reach)),
                    Segment.LineTo(Vec2(0.0, reach)),
                    Segment.LineTo(Vec2(0.0, size)),
                ),
            ),
        )
        // It turns the way the arc runs about the flat face's normal, from the arc's end that way round comes first.
        val from = if ((circle.frame.z dot up) > 0.0) arc.edge.start else arc.edge.end
        val start = (circle.point(from) - circle.frame.origin).normalized()
        val corner = blendName(arc)
        val turned = made(Solids.revolve(section, Frame(centre, start, up), UPRIGHT, turn, corner.value, tolerance))
        // The ball is the fillet's face, read about an axis that leaves its poles and its seam off it.
        val (ball, rest) = turned.faces.partition { it.surface is Sphere }.let { (balls, others) -> balls.single() to others }
        val surface = if (whole) Sphere(Frame(centre, start, up cross start), size) else ballAbout(centre, arc.edge, size)
        return Body(rest + Face(surface, ball.forward, ball.loops, corner))
    }

    /**
     * Whether [wedge] is a chamfer round an arc where a flat face meets a rounded upright square to its axis, running on
     * at each end into a straight edge chamfered with it, by no more than the upright's radius. Its face is a piece of
     * one cone about the upright's axis, which holds its apex where the distance is the radius: there the chamfer's
     * edge on the flat face has closed to the arc's centre.
     */
    private fun isConeArc(wedge: Wedge): Boolean {
        val circle = wedge.edge.curve as? Circle ?: return false
        return radius == null && !wedge.concave && flatOf(wedge, tolerance) != null && wedge.size <= circle.radius + tolerance.linear &&
            runsOnBothWays(wedge)
    }

    /**
     * What the chamfer round [arc] cuts away: within the arc's part of the turn, near where its contact on the upright
     * lies and above, all that lies outside the cone through its two contacts. The cone is the line through the contacts
     * turned round the upright's axis. The cutter is made in one piece, its section turned round that axis through the
     * arc's own part of the turn: the cone's line from where it meets the axis down to a floor below the contact, out
     * along the floor, up past the flat face and back to the axis. Its two flat ends lie on the planes through the axis
     * that the straight chamfers' cutters end on, and the cone's point is a corner of it, on the axis.
     *
     * It was the region past those planes, three boxes, less the whole cone: the boxes' shared edge ran along the
     * cone's axis through its point, and that subtraction failed for some sizes and not others (a block's rim chamfered
     * 1.7 or 2.5 mm round uprights of the same radius).
     */
    private fun coneCutter(arc: Wedge): Body {
        val circle = arc.edge.curve as Circle
        val flat = checkNotNull(flatOf(arc, tolerance))
        val up = outwardNormal(flat)
        val centre = circle.frame.origin
        val (onFlat, onSide) = if (arc.first === flat) arc.onFirst to arc.onSecond else arc.onSecond to arc.onFirst
        val out = { p: Vec3 -> (p - centre).let { (it - up * (it dot up)).length } }
        val height = { p: Vec3 -> (p - centre) dot up }
        // The cone rises this much for each millimetre in towards the axis.
        val rise = (height(onFlat) - height(onSide)) / (out(onSide) - out(onFlat))
        val apex = height(onFlat) + out(onFlat) * rise
        val reach = out(onSide) + (height(onFlat) - height(onSide))
        val turn = arc.edge.end - arc.edge.start
        val whole = arc.edge.startVertex === arc.edge.endVertex
        if (!whole && turn >= PI - tolerance.angular) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a chamfer round an arc of half a turn or more between straight edges is not built yet",
                listOf(arc.edge.midpoint),
                listOf(arc.first.name, arc.second.name),
            )
        }
        // The floor lies below the contact, by as much as the contacts are apart in height: there the cone is wider
        // than the upright and holds all of it, so the cone does not meet the floor where it meets the upright.
        val floor = height(onSide) - (height(onFlat) - height(onSide))
        val section = Profile(
            ProfileLoop.Path(
                Vec2(0.0, apex),
                listOf(
                    Segment.LineTo(Vec2((apex - floor) / rise, floor)),
                    Segment.LineTo(Vec2(2 * reach, floor)),
                    Segment.LineTo(Vec2(2 * reach, floor + 2 * reach)),
                    Segment.LineTo(Vec2(0.0, floor + 2 * reach)),
                    Segment.LineTo(Vec2(0.0, apex)),
                ),
            ),
        )
        // It turns the way the arc runs about the flat face's normal, from the arc's end that way round comes first.
        val from = if ((circle.frame.z dot up) > 0.0) arc.edge.start else arc.edge.end
        val start = (circle.point(from) - centre).normalized()
        val corner = blendName(arc)
        val turned = made(Solids.revolve(section, Frame(centre, start, up), UPRIGHT, turn, corner.value, tolerance))
        return Body(turned.faces.map { if (it.surface is Cone) Face(it.surface, it.forward, it.loops, corner) else it })
    }

    /** The body blended: empty where the blend has grown so far past its faces that it leaves nothing of the body. */
    fun result(): Body = named(held())

    fun circularCutter(): Body = ring(wedges.single())

    /**
     * The body cut, its blends' own faces named. A cut run on past an edge's end into the solid there, which would
     * notch it, or across a gap into the next face in line, is made again held to the faces the edge's ends stand on,
     * where the blends end as a sweep's would.
     */
    private fun held(afterCorners: Body? = null): Body {
        val rims = roundRims()
        val balled by lazy { afterCorners ?: cutCorners() }
        val cut = ownNamed(rims ?: pieceByPiece(balled))
        val left = wallLeft(cut, runs.flatten(), ::blendName)
        // The blend of an edge that is no line or circle ends where it did however it is held: made again it is the same.
        val holding = wedges.filter { !it.concave && it.goesOn }
        val next = left == null && !heldAtEnds && onward.isNone && body.takesNext(cut, holding, ::blendName, tolerance)
        val canHold = lazy { rims == null && openWedges.any { (wedge, box, unheld) -> endsDiffer(endsWhenHeld(wedge, box), unheld) } }
        if (next && canHold.value) atEnds(balled).orNull()?.let { return it }
        val (wedge, wall) = left ?: return onwardFrom(cut)
        return if (heldAtEnds || !canHold.value) notched(wedge, wall) else atEnds(balled).orFail()
    }

    private fun endsWhenHeld(wedge: Wedge, bounds: Aabb): List<HeldEnd> {
        val section = listOf(wedge.onFirst, wedge.onSecond).flatMap { on ->
            stationsOf(wedge, on).flatMap { (at, contact) -> listOf(at, contact) }
        }
        val held = heldEnds(body, wedge, onward, tolerance)
        val walls = held + body.conesBesideEnd(wedge, section, held, tolerance)
        return walls + body.wallsAhead(wedge, section, bounds, walls, tolerance)
    }

    // The corner balls already stop at the end faces unless a cut was carried on past them.
    private fun atEnds(balled: Body): Outcome<Body> = outcomeOf {
        SectionCut(body, wedges, radius, name, tolerance, heldAtEnds = true).held(balled.takeIf { onward.isNone })
    }

    /**
     * [cut], or where a cutter's end is left standing in it, inside the solid past its edge's end, the cut carried on
     * there along the edge's line or circle until it comes out of the solid, so that the blend ends on the body's own
     * faces. [cut] as it is where it does not come out, and where a straight edge's line runs on along no other edge or
     * on past that one's end: the cut would be a groove across the faces there, or take other edges in line. An end at
     * the split of an edge drawn in pieces stays: the blend ends there.
     */
    private fun onwardFrom(cut: Body): Body {
        // Only a straight piece's cut and a round one's go on past their ends: with neither, a cut made again would be
        // this one less the faces it is held to, its cutters' ends where they stand.
        if (wedges.none { it.goesOn }) return cut
        val standing = body.endsStanding(cut, wedges, ::blendName, tolerance).ifEmpty { return cut }
        val left = standing.mapTo(LinkedHashSet()) { it.second }
        val runs = wedges.filter { it.edge.curve is Line }.flatMap { listOf(it to it.edge.startVertex, it to it.edge.endVertex) }
            .filter { it.second in left }.map { (piece, end) -> body.edgePast(piece, end, tolerance)?.let { RunOn(piece, end, it) } }
        // A cut whose arc would still stop inside the solid leaves that end standing again: it is not made, only passed.
        // One held to the faces at its ends has no end of its own there, and is always made.
        val passed = generateSequence(onward.further(left, wedges)) { it.further(left, wedges) }.toList()
        val reaching = passed.indexOfFirst { it.held || !stopsInside(it, standing) }.takeIf { it >= 0 && null !in runs } ?: return cut
        val (next, held) = passed[reaching] to (heldAtEnds || passed.take(reaching + 1).any { it.held })
        return outcomeOf { SectionCut(body, wedges, radius, name, tolerance, held, next).held() }.orNull()
            ?.takeIf { made ->
                body.endsStanding(made, wedges, ::blendName, tolerance).isEmpty() &&
                    runs.filterNotNull().all { run ->
                        made.facesSince(body).filter { it.name.value.startsWith(blendName(run.piece).value) }.all(run::holds)
                    }
            } ?: cut
    }

    /**
     * Whether a cut carried [on] would leave one of the cutters' ends [standing] again: an arc's, which ends where a
     * round meets it however far the cut is carried, or which, carried its size that many times over round its circle
     * with no wall to end it sooner, has the middle of its section there within the solid. The cutter's end there is
     * a face of what the cut leaves, so that cut is no better than this one.
     */
    private fun stopsInside(on: CutOnward, standing: List<Pair<Wedge, Vertex>>): Boolean = standing.any { (arc, end) ->
        val circle = arc.edge.curve as? Circle ?: return@any false
        if (roundEnd(body, arc, end, tolerance) != null) return@any true
        val run = on.times * arc.size / circle.radius
        // Half way from the edge to the blend across the section where the edge starts, turned with the section.
        val across = arc.centre?.let { it + (arc.start - it).normalized() * arc.size } ?: ((arc.onFirst + arc.onSecond) * HALF)
        val at = if (end === arc.edge.startVertex) arc.edge.start - run else arc.edge.end + run
        val middle = Transform.rotation(circle.frame.z, at - arc.edge.start, circle.frame.origin).point((arc.start + across) * HALF)
        // Another piece of the same circle, carried as far towards it, may take that end with its own cut.
        val met = wedges.any { other ->
            val same = other !== arc && (other.edge.curve as? Circle)?.coincidesWith(circle, tolerance) == true
            same && wrapped(at - (other.edge.start - run), 0.0, TWO_PI) <= other.edge.end - other.edge.start + 2 * run
        }
        !met && body.roundWalls(arc, run, tolerance).isEmpty() && body.locate(middle, tolerance) == Containment.INSIDE
    }

    /**
     * The body less one cutter for each whole rim the chosen edges make ([RimSweep]); null where they are not whole
     * smooth rims, or such a cutter cannot be made or cut, or a blend has grown past a face it must be kept to the
     * right side of ([overrun]), and the edges are then cut piece by piece.
     */
    private fun roundRims(): Body? {
        if (wedges.any { limitsOf(it).isNotEmpty() }) return null
        val rims = RimSweep(body, wedges, name, tolerance)
        val loops = rims.loops() ?: return null
        return outcomeOf { loops.fold(body) { cut, loop -> cut.less(rims.cutter(loop)) } }.orNull()
    }

    private fun cutCorners(): Body = lessDisjoint(body, corners.entries.map { (vertex, three) -> cornerCutter(vertex, three) })

    private fun pieceByPiece(balled: Body): Body {
        val turned = lessDisjoint(
            balled,
            insideCorners.flatMap { corner ->
                val held = { section: Body, wedge: Wedge, wall: Face -> heldBy(HeldEnd(wall, front = true), section, wedge) }
                corner.cutters(::sweptAlong, held, tolerance).flatMap { keptOff(corner, it) }
            },
        )
        val arced = lessDisjoint(turned, wedges.filter { isBallArc(it, radius, tolerance) }.map(::arcCutter))
        val coned = lessDisjoint(arced, wedges.filter(::isConeArc).map(::coneCutter))
        val cornered = chains.fold(coned) { cut, chain -> cut.lessChain(chain) }
        // Whole rims first, their rings together; then each line's pieces and the arcs between straight edges.
        val (rims, rest) = runs.partition { pieces -> pieces.first().edge.curve is Circle && !pieces.all(::runsOnBothWays) }
        val ringed = lessRings(cornered, rims)
        val less = rest.fold(ringed) { cut, pieces -> lessDisjoint(cut, cutters(cut, pieces)) }
        // A concave edge's blend is added: its section, between the edge and the blend's line or arc, along the edge.
        return wedges.filter { it.concave }.fold(less) { filled, wedge ->
            EndOverhang(body, fill(wedge), wedge, blendName(wedge), tolerance).add(filled)
        }
    }

    // Cutters whose boxes lie apart share no geometry and subtract from the solid in one Boolean pass.
    private fun lessDisjoint(cut: Body, cutters: List<Body>): Body =
        disjointCutters(cutters, tolerance.linear).fold(cut) { left, tool -> left.less(tool) }

    /** The parts of [taken] the blends of [corner] may cut: behind a further wall they reach past, only what its own blend takes too. */
    private fun keptOff(corner: InsideCorner, taken: Body): List<Body> {
        val further = corner.furtherWalls(insideCorners, corner.wedges.flatMap(::limitsOf))
        return further.entries.fold(listOf(taken).filterNot { it.isEmpty }) { parts, (wall, next) ->
            val beside = lazy { next?.sectionBeside(wall, ::sweptAlong, tolerance) }
            parts.flatMap { part ->
                val corners = part.bounds.corners
                if (corners.none { inFront(wall, it, tolerance, behind = true) }) return@flatMap listOf(part)
                val front = if (corners.all { inFront(wall, it, tolerance, behind = true) }) {
                    null
                } else {
                    sideOf(wall, part, corner.wedges.first())
                }
                val nextSection = beside.value?.takeIf { part.bounds.overlaps(it.bounds, tolerance.linear) }
                listOfNotNull(front, nextSection).map { made(Booleans.intersect(part, it, tolerance)) }
            }.filterNot { it.isEmpty }
        }
    }

    /**
     * What a ball of the fillets' radius cannot reach in the corner at [vertex], where [three] fillets between three
     * flat faces meet. The ball's centre lies the radius within each face. Nearest the centre, of all the body shrunk by
     * the radius, are the points past the three planes through it square to the edges, towards the corner: there the
     * rounded body is the ball alone, so what lies there outside the ball is cut away before the fillets' sections,
     * which then run on through it and leave the ball's face between their cylinders. Nothing of the corner lies farther
     * from the centre than its vertex, so boxes that far reach hold it all. Where they reach other faces of the body too,
     * as the floor beside a step lower than the radius, only what lies within the faces at the ends of the corner's edges is cut.
     */
    private fun cornerCutter(vertex: Vertex, three: List<Wedge>): Body {
        val faces = three.flatMap { listOf(it.first, it.second) }.distinct()
        val normals = faces.map(::outwardNormal)
        val (a, b, c) = normals
        val inward = ((b cross c) + (c cross a) + (a cross b)) * (checkNotNull(radius) / (a dot (b cross c)))
        val corner = FaceName(faces.map { it.name.value }.sorted().joinToString("|", "$name[", "]"))
        val towards = three.map { wedge ->
            val from = if (wedge.edge.startVertex === vertex) wedge.edge.endVertex else wedge.edge.startVertex
            vertex.position - from.position
        }
        val cutter = CornerBall(vertex.position - inward, checkNotNull(radius), normals, tolerance).cutter(inward.length, towards, corner)
        if (!body.hasOtherNear(cutter.bounds, faces, tolerance.linear)) return cutter
        val ends = three.flatMap { wedge -> heldEnds(body, wedge, onward, tolerance).map { it to wedge } }.distinctBy { it.first.face }
        return ends.fold(cutter) { held, (end, wedge) ->
            if (held.isEmpty) held else made(Booleans.intersect(held, heldBy(end, held, wedge), tolerance))
        }
    }

    private fun Body.less(cutter: Body): Body =
        cutLast?.takeIf { (cut, tool) -> cut === this && tool === cutter }?.third ?: made(Booleans.subtract(this, cutter, tolerance))

    /**
     * The last body a tool was asked to hold lumps of ([heldBy]), the tool, and the body less the tool: both come of the
     * one Boolean, and the tool is most often the cutter then taken from that body. Each of a line's or a circle's
     * pieces of a fillet otherwise arranged the body against the same tool twice, once to see what it held and again
     * to cut it.
     */
    private var cutLast: Triple<Body, Body, Body>? = null

    private fun cutters(body: Body, pieces: List<Wedge>): List<Body> {
        if (body.isEmpty) return emptyList()
        return if (pieces.first().edge.curve is Line) alongLine(body, pieces) else roundCircle(body, pieces)
    }

    /**
     * [cut] less the ring of each of [rims], a circle's pieces each: the section turned the whole way round the
     * circle's axis. Rings that lie apart are one tool, cut in one Boolean however many they are, which also says
     * what it took: a plate with a hundred holes had its rims cut one whole-body Boolean after another, two a rim.
     * Rings that touch or pass through each other, as the blends of two holes no further apart than their blends are
     * wide, go into different passes, so the later one is cut from what the earlier left and ends on its edges: a
     * row of such rims takes two passes, whatever its length.
     */
    private fun lessRings(cut: Body, rims: List<List<Wedge>>): Body {
        if (rims.isEmpty()) return cut
        // A circle that meets the body past its pieces is turned through each piece's own part of the turn alone.
        val arced = rims.map { pieces -> meetsBodyElsewhere(cut, pieces, tolerance, CIRCLE_SAMPLES) }
        val rings = rims.mapIndexed { index, pieces ->
            if (arced[index]) {
                pieces.map(::arcRing).reduce { all, one -> made(Booleans.union(all, one, tolerance)) }
            } else {
                ring(pieces.first()).let { ring -> pieces.singleOrNull()?.let { endedAtLines(ring, it) } ?: ring }
            }
        }
        val gap = { i: Int, j: Int -> gapBetween(rims[i].first(), rings[i], rims[j].first(), rings[j], tolerance) }
        // Each rim goes into the first pass whose rims it lies apart from, every one.
        val passes = rims.indices.fold(emptyList<List<Int>>()) { passes, rim ->
            val at = passes.indexOfFirst { pass -> pass.all { gap(it, rim) == Gap.APART } }
            if (at < 0) passes + listOf(listOf(rim)) else passes.mapIndexed { index, pass -> if (index == at) pass + rim else pass }
        }
        return passes.fold(cut) { left, pass -> lessRing(left, pass.map(rims::get), pass.map(rings::get), cut, pass.map(arced::get)) }
    }

    /**
     * [cut] less [rings], the rings of [rims], in one Boolean. Every lump taken must be one a piece of a rim lies on,
     * and each circle turned whole ([arced] false) must leave the body wherever no piece runs along it. Where an earlier pass has taken a rim's own edge, as a blend round
     * one rim of a wall does that is larger than the wall is high, the lumps are those the rings hold of [whole], the
     * body before any pass.
     */
    private fun lessRing(cut: Body, rims: List<List<Wedge>>, rings: List<Body>, whole: Body, arced: List<Boolean>): Body {
        if (cut.isEmpty) return cut
        val tool = Body(rings.flatMap { it.faces })
        val (less, taken) = made(Booleans.subtractSeeingTaken(cut, tool, tolerance))
        val pieces = rims.flatten()
        val gone = cut !== whole && foundOn(taken, pieces).any { it.isEmpty() }
        val (seen, lumps) = if (gone) whole to lumpsOf(made(Booleans.intersect(whole, tool, tolerance)), pieces).first else cut to taken
        val elsewhere = rims.indices.firstOrNull { !arced[it] && meetsBodyElsewhere(seen, rims[it], tolerance, CIRCLE_SAMPLES) }
        if (lumpsOn(lumps, pieces).flatten().distinct().size != lumps.size || elsewhere != null) {
            val wedge = rims[elsewhere ?: 0].first()
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a ${wedge.kind} of part of a circular edge whose circle meets the body elsewhere too is not built yet",
                listOf(wedge.edge.midpoint),
                listOf(wedge.first.name, wedge.second.name),
            )
        }
        return less
    }

    /**
     * The lumps of [held], and for each of [pieces] the lumps it lies on, at any of a few points along it: a corner's
     * ball may already have taken the edge's middle and left its far end. A piece on none has been cut away whole.
     */
    private fun lumpsOf(held: Body, pieces: List<Wedge>): Pair<List<Body>, List<List<Int>>> =
        held.shells.map { shell -> Body(shell) }.let { lumps -> lumps to lumpsOn(lumps, pieces) }

    /**
     * The lumps [tool] holds of [cut], and for each of [pieces] the lumps it lies on. Where an earlier cut has taken
     * a piece's own edge, as the blend of the edge across a face from it does that is larger than the face is wide,
     * the lumps are those [tool] holds of the body before any cut.
     */
    private fun heldBy(cut: Body, tool: Body, pieces: List<Wedge>): Pair<List<Body>, List<List<Int>>> {
        val (less, lumps) = made(Booleans.subtractSeeingTaken(cut, tool, tolerance))
        cutLast = Triple(cut, tool, less)
        val on = foundOn(lumps, pieces)
        if (on.none { it.isEmpty() }) return lumps to on
        return if (cut === body) lumps to lumpsOn(lumps, pieces) else lumpsOf(made(Booleans.intersect(body, tool, tolerance)), pieces)
    }

    private fun foundOn(lumps: List<Body>, pieces: List<Wedge>): List<List<Int>> =
        pieces.map { piece -> lumps.holdingPartsOf(piece.edge, tolerance) }

    /** For each of [pieces] the [lumps] it lies on, at any of a few points along it; a piece on none has been cut away whole. */
    private fun lumpsOn(lumps: List<Body>, pieces: List<Wedge>): List<List<Int>> {
        val on = foundOn(lumps, pieces)
        if (on.any { it.isEmpty() }) {
            val wedge = pieces.first()
            fail(
                FailureKind.INVALID_INPUT,
                "the ${wedge.noun} leaves nothing of an edge between the corners at its ends",
                listOf(wedge.edge.midpoint),
                listOf(wedge.first.name, wedge.second.name),
                remedy = "use a smaller ${wedge.noun}",
            )
        }
        return on
    }

    /**
     * The cutters for one line's [pieces]: the section swept through the whole body holds lumps of it, apart along the
     * line; each lump a piece lies on is cut by the section swept its own length, and on into the open at each end by
     * the blend's size, or halfway to the next lump where that is nearer. A piece whose line runs on across a face
     * past its end ([endsInFace]) is cut no further than that end.
     */
    private fun alongLine(body: Body, pieces: List<Wedge>): List<Body> {
        // A piece that runs on into an arc blended with it is looked at no further than there: beyond, its line passes
        // through what the arc's fillet leaves, which is not its to cut.
        val endsOf = { piece: Wedge -> listOf(piece.edge.startVertex, piece.edge.endVertex) }
        val (stopped, free) = pieces.partition { piece -> endsOf(piece).any { stopsAt(piece, it) } }
        val alone = stopped.flatMap { piece ->
            val (along, span) = spanAlong(body, piece)
            val ends = endsOf(piece).sortedBy { along(it.position) }
            val (first, last) = ends.map { end -> along(end.position).takeIf { stopsAt(piece, end) } }
            swept(body, listOf(piece), first ?: span.first, last ?: span.second)
        }
        val rest = if (free.isEmpty()) emptyList() else spanAlong(body, free.first()).second.let { swept(body, free, it.first, it.second) }
        return alone + rest
    }

    /** The cutters for [pieces] of one line, the body looked at from [low] to [high] along it. */
    private fun swept(body: Body, pieces: List<Wedge>, low: Double, high: Double): List<Body> {
        val wedge = pieces.first()
        val direction = (wedge.edge.curve as Line).direction
        // The section through the whole body, looked at for the lumps it holds, is not yet kept off the steps its
        // contact passes over ([passedOver]): that would part a lump beside the edge's end from the edge's own.
        val whole = prism(wedge, direction, low, high, passed = false)
        val (lumps, on) = heldBy(body, whole, pieces)
        // One lump, with any stopped ends already clipped by [low]..[high]: the whole cutter holds that lump alone and
        // has been cut from the body already.
        if (lumps.size == 1 && on.all { it == listOf(0) }) return listOf(passedOver(whole, wedge))
        val projection = StripProjection(wedge.start, direction, tolerance)
        val reaches = projection.reaches(lumps, pieces, on, besideCorner(pieces), ::stopsAt)
        return reaches.distinct().map { (from, to) -> prism(wedge, direction, from, to) }
    }

    /** Whether the cut of straight [piece] goes no further along its line than [end]. */
    private fun stopsAt(piece: Wedge, end: Vertex): Boolean =
        turnsInto(piece, end) || (end !in onward && body.endsInFace(piece, end, tolerance))

    /**
     * Whether straight [piece] runs on smoothly at [end] into an arc blended with it, whose own cutter takes over there:
     * its part of the section's turn, or its ball's corner, which ends on the plane square to the edge at that end.
     */
    private fun turnsInto(piece: Wedge, end: Vertex): Boolean = wedges.any { arc -> arc !== piece && joins(arc, piece, end) }

    /**
     * [ring], the section of [arc] turned the whole way round, ended on the plane square to the arc at each end where
     * the arc runs on smoothly into a straight edge blended with it: past there the line's own cutter takes over, and the
     * whole ring would lie along it, touching its cylinder round a circle and crossing it beside. Null where neither
     * end does.
     */
    private fun endedAtLines(ring: Body, arc: Wedge): Body? {
        val circle = arc.edge.curve as Circle
        val reach = ring.bounds.size.length
        val ends = listOf(arc.edge.startVertex to (arc.edge.start to 1.0), arc.edge.endVertex to (arc.edge.end to -1.0))
            .filter { (end, _) -> wedges.any { line -> line !== arc && joins(arc, line, end) } }
        if (ends.isEmpty()) return null
        return ends.foldIndexed(ring) { index, held, (_, side) ->
            val (at, into) = side
            val frame = Frame.fromZ(circle.point(at), circle.derivative(at).normalized() * into)
            val origin = frame.origin - (frame.x + frame.y) * reach
            val size = Vec3(2 * reach, 2 * reach, 2 * reach)
            val box = made(Solids.box(size, "${blendName(arc).value}.end$index", Frame(origin, frame.x, frame.y), tolerance))
            made(Booleans.intersect(held, box, tolerance))
        }
    }

    /** Whether each end of [arc] runs on smoothly into a straight edge blended with it. */
    private fun runsOnBothWays(arc: Wedge): Boolean = listOf(arc.edge.startVertex, arc.edge.endVertex).all { end ->
        wedges.any { line -> line !== arc && joins(arc, line, end) }
    }

    /**
     * Points along the other fillets of each corner one of [pieces] ends at, out to a few sizes from the corner: where
     * the corner is not square, what such a fillet takes reaches round into this one's section.
     */
    private fun besideCorner(pieces: List<Wedge>): List<Vec3> = corners.entries
        .filter { (_, three) -> three.any { it in pieces } }
        .flatMap { (vertex, three) ->
            three.filterNot { it in pieces }.flatMap { other ->
                val far = if (other.edge.startVertex === vertex) other.edge.endVertex else other.edge.startVertex
                val reach = far.position - vertex.position
                val step = minOf(reach.length, CORNER_REACH * other.size) / CORNER_SAMPLES
                (1..CORNER_SAMPLES).map { vertex.position + reach.normalized() * (step * it) }
            }
        }

    /**
     * The cutters for one circle's [pieces]. Arcs that run on at both ends into straight edges blended with them each
     * take the section turned through their own part of the turn. Else the section turned the whole way round the
     * circle's axis: every lump of the
     * body it holds must be one a piece lies on, and the circle must leave the body wherever no piece runs along it; a
     * ring that would also cut a part of the body no chosen edge lies on is not built yet. Such is an arc that runs on
     * smoothly into straight edges: its circle goes on across the face beside them, and the ring would cut a groove there.
     */
    private fun roundCircle(body: Body, pieces: List<Wedge>): List<Body> {
        val wedge = pieces.first()
        val ring = ring(wedge)
        // Arcs between straight edges blended with them: each takes its section round its own part of the turn.
        if (pieces.all(::runsOnBothWays)) {
            val reach = ring.bounds.size.length
            return pieces.map { arc -> made(Booleans.intersect(ring, sector(arc, reach, blendName(arc), tolerance), tolerance)) }
        }
        val (lumps, on) = heldBy(body, ring, pieces)
        if (on.flatten().distinct().size != lumps.size || meetsBodyElsewhere(body, pieces, tolerance, CIRCLE_SAMPLES)) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "a ${wedge.kind} of part of a circular edge whose circle meets the body elsewhere too is not built yet",
                listOf(wedge.edge.midpoint),
                listOf(wedge.first.name, wedge.second.name),
            )
        }
        return listOf(ring)
    }

    /** The section of [wedge], drawn [reach] out past its edge, swept from [low] to [high] along the edge's line. */
    private fun sweptAlong(wedge: Wedge, low: Double, high: Double, reach: Double = wedge.size): Body {
        val direction = (wedge.edge.curve as Line).direction
        val frame = Frame.fromZ(wedge.start + direction * low, direction, wedge.onFirst - wedge.start)
        val blend = blendName(wedge)
        return made(Solids.extrude(wedgeSection(wedge, wedge.start, frame.x, frame.y, reach), frame, high - low, blend.value, tolerance))
            .blendNamed(blend)
    }

    /** [sweptAlong] from [from] to [to], held to what the blend may take past its edge's ends. */
    private fun prism(wedge: Wedge, direction: Vec3, from: Double, to: Double, passed: Boolean = true): Body {
        val solid = { low: Double, high: Double -> sweptAlong(wedge, low, high) }
        val tool = solid(from, to)
        return within(tool, wedge, passed) { ends ->
            val (limits, remaining) = axialSplit(wedge, tolerance, ends, direction, from..to)
            when {
                limits == null -> Body(emptyList()) to emptyList()
                limits.start == from && limits.endInclusive == to -> tool to remaining
                else -> solid(limits.start, limits.endInclusive) to remaining
            }
        }
    }

    /**
     * What a concave [wedge]'s blend adds: its section along a straight edge from one end to the other, or once round a
     * whole rim. Where an end's other faces face on along the edge but are not flat and square to it, as the round wall a
     * pocket opens through, the section runs on past that end and stops at those faces' surfaces: the blend fills the
     * corner as far as the faces round the pocket go, as the pocket's own corner does, and no further: of what those
     * surfaces leave, the one part the edge lies on, not what lies past a hole the edge runs out into. Where one wall
     * runs on into a round at an end, the section goes on past it as far as the body closes the hollow there
     * ([hollowPast]). An end of the section left open in the pocket is the blend's end face.
     */
    private fun fill(wedge: Wedge): Body = (wedge.edge.curve as? Line)?.direction?.let { direction ->
        val (low, high) = listOf(wedge.edge.startVertex, wedge.edge.endVertex).sortedBy { (it.position - wedge.start) dot direction }
        val (from, to) = listOf(low, high).map { (it.position - wedge.start) dot direction }
        val (back, on) = body.facingOn(low, wedge, -direction, tolerance) to body.facingOn(high, wedge, direction, tolerance)
        val past = (body.bounds.center - wedge.start).length + body.bounds.size.length
        val prism = prism(wedge, direction, if (back.isEmpty()) from else from - past, if (on.isEmpty()) to else to + past)
        val blend = blendName(wedge).value
        // The prism already lies behind every plane the concave section runs past.
        val remaining = (back + on).filterNot { it in limitsOf(wedge) }
        val faced = remaining.fold(prism) { left, face -> made(Booleans.intersect(left, behind(face, left, wedge), tolerance)) }
        // Past an end where the blend's faces run on round, the corner runs on as far as the hollow inside both rounds does.
        val runs = listOf(Triple(low, -direction, from - past to from), Triple(high, direction, to to to + past))
            .filter { (vertex, out) -> body.facingOn(vertex, wedge, out, tolerance).isEmpty() }
            .mapNotNull { (vertex, out, span) -> body.runOnRounds(vertex, wedge, out, tolerance)?.let { it to span } }
        val rounded = runs.fold(faced.onEdge(wedge, tolerance)) { filled, (rounds, span) ->
            val beyond = prism(wedge, direction, span.first, span.second)
            val hollow = rounds.fold(beyond) { left, face ->
                made(Booleans.intersect(left, made(insideRound(face, left, "$blend.$WITHIN", tolerance)), tolerance))
            }
            if (hollow.isEmpty) filled else made(Booleans.union(filled, hollow, tolerance))
        }
        listOf(Triple(low, -direction, from - past to from), Triple(high, direction, to to to + past)).fold(rounded) {
                filled,
                (vertex, out, span),
            ->
            if (!body.runsOnBesideAWall(vertex, wedge, out, tolerance)) return@fold filled
            val beyond = remaining.fold(prism(wedge, direction, span.first, span.second)) { left, face ->
                made(Booleans.intersect(left, behind(face, left, wedge), tolerance))
            }
            body.hollowPast(beyond, vertex to out, back + on, blend, tolerance)
                ?.let { made(Booleans.union(filled, it, tolerance)) } ?: filled
        }.renamed { if (it.value == "$blend.$PRISM_START" || it.value == "$blend.$PRISM_END") FaceName("$blend.$END") else it }
    } ?: ring(wedge)

    /**
     * What lies on the body's side of [face]'s whole surface, as far as [held] reaches: behind a plane, inside a
     * cylinder or a cone round the body and outside one the body lies round.
     */
    private fun behind(face: Face, held: Body, wedge: Wedge, bodySide: Boolean = true): Body = when (face.surface) {
        is Cone -> aroundCone(face, held, "${blendName(wedge).value}.$WITHIN", bodySide, tolerance)
        is Cylinder -> aroundCylinder(face, held, "${blendName(wedge).value}.$WITHIN", bodySide, tolerance)
        else -> sideOf(face, held, wedge, behind = bodySide)
    }

    /**
     * [swept], the section of [wedge] swept, kept to its own side of each flat face its blend has grown past
     * ([overrun]). The blend keeps its surface there and ends on that face: what is added past an outside corner would
     * stand proud of the face round it, and what is cut away past an inside corner would be a slit down into it.
     */
    private fun within(
        swept: Body,
        wedge: Wedge,
        passed: Boolean = true,
        clipped: ((List<HeldEnd>) -> Pair<Body, List<HeldEnd>>)? = null,
    ): Body {
        val ends = if (heldAtEnds) {
            endsWhenHeld(wedge, swept.bounds)
        } else {
            // At an inside corner the blend stops at the other's wall however it is held: past it stands the body there.
            insideCorners.mapNotNull { it.wallAhead(wedge) }.distinct().map { HeldEnd(it, front = true) }.also {
                openWedges += Triple(wedge, swept.bounds, it)
            }
        }
        val (base, remaining) = clipped?.invoke(ends) ?: (swept to ends)
        val past = limitsOf(wedge).fold(base) { left, face -> clipPlane(left, face, wedge, behind = wedge.concave) }
        val kept = if (remaining.size == 2 && ends.size == 2 && turnsPastHalf(wedge)) {
            lessGap(past, remaining, wedge)
        } else {
            remaining.fold(past) { left, end -> clipEnd(left, end, wedge) }
        }
        return if (passed) passedOver(kept, wedge) else kept
    }

    private fun clipPlane(left: Body, face: Face, wedge: Wedge, behind: Boolean): Body =
        clipByPlane(left, face, tolerance, behind) { made(Booleans.intersect(left, sideOf(face, left, wedge, behind = behind), tolerance)) }

    private fun clipEnd(left: Body, end: HeldEnd, wedge: Wedge): Body = when {
        left.isEmpty -> left
        end.face.surface is Plane && end.curvingBack == null -> clipPlane(left, end.face, wedge, behind = !end.front)
        else -> made(Booleans.intersect(left, heldBy(end, left, wedge), tolerance))
    }

    private fun lessGap(held: Body, ends: List<HeldEnd>, wedge: Wedge): Body =
        if (held.isEmpty) held else cutArcGap(held, ends.map { heldBy(it, held, wedge) }, wedge, blendName(wedge), tolerance)

    /**
     * What [end] keeps of [held], the cut of [wedge]: what lies on the side of its face the edge lies, and where the
     * face is a round the edge runs into past its axis, all short of the plane through that axis too.
     */
    private fun heldBy(end: HeldEnd, held: Body, wedge: Wedge): Body = behind(end.face, held, wedge, bodySide = !end.front).let { side ->
        end.curvingBack?.let { made(Booleans.union(side, it.shortOf(held, "${blendName(wedge).value}.$WITHIN", tolerance), tolerance)) }
            ?: side
    }

    /** [cut], the cut of [wedge], less what lies behind each step its contact passes over along part of the edge ([stepsPassed]). */
    private fun passedOver(cut: Body, wedge: Wedge): Body =
        stepsPassed(body, wedge, limitsOf(wedge).toSet(), tolerance).fold(cut) { left, step ->
            val behind = left.takeUnless { it.isEmpty }?.let { sideOf(step.face, it, wedge, behind = true) } ?: return left
            made(
                Booleans.subtract(
                    left,
                    made(Booleans.intersect(behind, made(step.slab(body, "${blendName(wedge).value}.$WITHIN", tolerance)), tolerance)),
                    tolerance,
                ),
            )
        }

    /** A box that holds all of [held] on one side of [face]'s plane: [behind] it, as for a blend added, or before it, as for one cut away. */
    private fun sideOf(face: Face, held: Body, wedge: Wedge, behind: Boolean = wedge.concave): Body =
        made(sideBox(face, held, "${blendName(wedge).value}.$WITHIN", tolerance, behind))

    /**
     * The section of [wedge] turned once round its circle's axis. Inside an elbow, where the body lies outside the
     * circle, the open side of the edge lies towards the axis: the section's corner beyond the edge stops half way to
     * the axis, however large the blend, so the section stays on its own side of it.
     */
    private fun ring(wedge: Wedge, from: Double = wedge.edge.start, turn: Double = TWO_PI): Body {
        val circle = wedge.edge.curve as Circle
        val frame = Frame(circle.frame.origin, (wedge.start - circle.frame.origin).normalized(), circle.frame.z)
        val past = listOf(wedge.onFirst, wedge.onSecond).maxOf { -((it - frame.origin) dot frame.x) }
        if (past > tolerance.linear) pastAxis(wedge, circle, past)
        val blend = blendName(wedge)
        val inward = (wedge.start - wedge.outside) dot frame.x
        val reach = if (inward > circle.radius * HALF) wedge.size * circle.radius * HALF / inward else wedge.size
        val section = wedgeSection(wedge, frame.origin, frame.x, frame.y, reach)
        // The section is the same at every turn about the axis, so it is turned from where the turn begins.
        val begun = Frame(frame.origin, (circle.point(from) - frame.origin).normalized(), frame.y)
        return within(made(Solids.revolve(section, begun, UPRIGHT, turn, blend.value, tolerance)).blendNamed(blend), wedge)
    }

    /**
     * The section of [arc], an arc whose circle meets the body past it, turned through the arc's own part of the turn
     * and on past each end the circle leaves the body at, by the blend's size along the circle, as a straight edge's
     * cut runs on into the open; past an end the circle goes on in or on the body at, as across the face of a lug the
     * rim's face ends against, it stops square to the arc there, as a straight edge's does that ends in a face, and kept
     * off the walls of the inside corner there ([wallsAt]). At an end a round meets, it ends where [roundEnd] says.
     */
    private fun arcRing(arc: Wedge): Body {
        val circle = arc.edge.curve as Circle
        val once = arc.size / circle.radius
        val run = once * onward.times
        val free = { at: Double -> body.locate(circle.point(at), tolerance) == Containment.OUTSIDE }
        val near = { p: Vec3, to: Double -> to + wrapped(circle.parameter(p) - to + PI, 0.0, TWO_PI) - PI }
        val walled = body.roundWalls(arc, run, tolerance)
        val from = roundEnd(body, arc, arc.edge.startVertex, tolerance)?.let { near(it, arc.edge.start) }
            ?: (
                arc.edge.start -
                    if (arc.edge.startVertex in onward || free(arc.edge.start - run) || arc.edge.startVertex in walled) run else 0.0
                )
        val to = roundEnd(body, arc, arc.edge.endVertex, tolerance)?.let { near(it, arc.edge.end) }
            ?: (arc.edge.end + if (arc.edge.endVertex in onward || free(arc.edge.end + run) || arc.edge.endVertex in walled) run else 0.0)
        if (walled.isNotEmpty()) return keptBy(ring(arc, from, to - from), walled.values, arc, "${blendName(arc).value}.$WITHIN", tolerance)
        if (to - from >= TWO_PI) return ring(arc)
        // Where it stops in an inside corner, it is kept off the wall there, which would otherwise lose a sliver.
        val ends = listOf(arc.edge.startVertex to (from == arc.edge.start), arc.edge.endVertex to (to == arc.edge.end)).filter { it.second }
        return ends.fold(ring(arc, from, to - from)) { cut, (end, _) ->
            wallsAt(body, arc, end, tolerance).fold(cut) { kept, wall ->
                val half = halfAt(arc, end, kept, "${blendName(arc).value}.$WITHIN", tolerance)
                made(Booleans.subtract(kept, made(Booleans.intersect(sideOf(wall, kept, arc, behind = true), half, tolerance)), tolerance))
            }
        }
    }

    /** The face the section's closing side swept takes the blend's name. */
    private fun Body.blendNamed(blend: FaceName): Body = renamed { if (it.value.startsWith("${blend.value}.$BLEND_SIDE")) blend else it }

    private fun blendName(wedge: Wedge): FaceName =
        FaceName(listOf(wedge.first.name.value, wedge.second.name.value).sorted().joinToString("|", "$name[", "]"))

    /**
     * [filled] with the body's faces under their own names: where an added section's end lies on a face of the body the
     * two are one face, which is the body's and keeps its name, not the section's.
     */
    private fun ownNamed(filled: Body): Body = filled.ownNamedOn(body, wedges.map(::blendName).toSet())

    /** Blend faces that share a name, as the pieces of a split edge, get an index ordered by position, as swept ones do. */
    private fun named(cut: Body): Body = cut.indexedBlends(body, wedges.map(::blendName).toSet())

    companion object {
        /** The ends of a swept section, as the sweep names them, and what an end a fill leaves open in a pocket is named after the blend. */
        private const val PRISM_START = "bottom"
        private const val PRISM_END = "top"
        private const val END = "end"

        /** What a blend's own pieces are named after while its cutter is made. */
        private const val CUT = "cut"

        /** How many edges meet where a ball rounds a corner. */
        private const val BALL_EDGES = 3

        /** How far along a corner's other fillets, in their sizes, and at how many points, their lumps are looked for. */
        private const val CORNER_REACH = 4.0
        private const val CORNER_SAMPLES = 32

        /** At how many points round a blended circle the body is looked for beyond the chosen edges. */
        private const val CIRCLE_SAMPLES = 64

        /** The axis a section turns about, drawn where x is the distance from it. */
        private val UPRIGHT = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

        /**
         * The cut for [edges] of [body], or null where it does not apply. It applies to convex edges: straight ones
         * between planes, for a chamfer also beside a cylinder they run along, and a chamfer's circular ones where a
         * plane meets a cylinder square to its axis. Fillets may share a vertex as two, whose cylinders cross, or as
         * three where three square faces and no others meet, which a ball rounds.
         */
        fun of(body: Body, edges: List<Edge>, section: Section, name: String, tolerance: Tolerance): SectionCut? {
            // An arc tighter than the blend is wide has no section of its size: the blend eases down to the arc's radius
            // as it comes to it, which the sweep makes ([EasedCorner]).
            if (edges.any { tighter(it, body.usesOf[it].orEmpty(), section, tolerance) }) return null
            val cut = edges.distinct()
            val wedges = cut.map { edge -> wedgeOf(body, edge, section, tolerance) }
            val made = wedges.filterNotNull()
            val convex = made.filterNot { it.concave }
            val fits = section !is Section.Round || (!section.varies && cornersFit(body, convex, tolerance))
            val applies = made.isNotEmpty() && made.size == wedges.size && fits && fillsFit(body, made, tolerance) &&
                varyingFit(made) { w, end -> runsOut(body, w, end, tolerance) || endWalls(body, w, end, tolerance).isNotEmpty() }
            return if (applies) SectionCut(body, made, (section as? Section.Round)?.radius, name, tolerance) else null
        }

        /**
         * Whether [edge] is an arc tighter than [section] is wide, where a flat face meets a rounding square to it and
         * turns round the body: a flat face's rim round an upright edge rounded by less than the rim is blended by. No
         * ball of the blend's size rolls round it, and no chamfer's cone holds: the blend swallows it.
         */
        private fun tighter(edge: Edge, uses: List<Pair<Face, Coedge>>, section: Section, tolerance: Tolerance): Boolean {
            val circle = edge.curve as? Circle ?: return false
            val (first, second) = uses.singleOrNull { it.second.forward }?.first to uses.singleOrNull { !it.second.forward }?.first
            return first != null && second != null && !edge.isClosed && circle.radius < section.size - tolerance.linear &&
                turnsRoundBody(first, second) &&
                Rim.fits(edge, listOf(first to Coedge(edge, true), second to Coedge(edge, false)), tolerance)
        }

        /**
         * Whether an arc between [first] and [second], a flat face and a rounding square to it, turns round the body:
         * the rounding has the body inside it, so a blend's contact on the flat face lies nearer the arc's axis than the
         * arc does, and a blend wider than the arc's radius has nowhere to lie. Round the other way, as a flat face's
         * rim inside an elbow, the contact lies further out than the arc, and no blend is too wide for it.
         */
        fun turnsRoundBody(first: Face, second: Face): Boolean = listOf(first, second).any { it.surface is Cylinder && it.forward }

        /**
         * Whether fillets that share vertices do so as the cut makes them: two at a vertex meet where their cylinders
         * cross, and three where three square faces and no others meet round it with a ball.
         */
        private fun cornersFit(body: Body, wedges: List<Wedge>, tolerance: Tolerance): Boolean =
            wedges.flatMap { wedge -> listOf(wedge.edge.startVertex to wedge, wedge.edge.endVertex to wedge) }
                .groupBy({ it.first }, { it.second })
                .all { (vertex, meeting) ->
                    meeting.size < BALL_EDGES || (meeting.size == BALL_EDGES && square(body, vertex, meeting, tolerance))
                }

        /**
         * Whether each concave blend can be added as its section along its own edge: it shares no end with another of
         * the blends, and every other face at its ends is flat and square to the edge, so the section's end lies on it;
         * or runs on along the edge there, where the section ends square to the edge; or, flat or round, faces on along
         * it, where the section runs on and stops at its surface ([facingOn]). A whole rim has no ends.
         */
        private fun fillsFit(body: Body, wedges: List<Wedge>, tolerance: Tolerance): Boolean {
            val ends = wedges.flatMap { listOf(it.edge.startVertex, it.edge.endVertex) }.groupingBy { it }.eachCount()
            return wedges.filter { it.concave && !it.edge.isClosed }.all { wedge ->
                val direction = (wedge.edge.curve as Line).direction
                val along = { vertex: Vertex -> if (((vertex.position - wedge.start) dot direction) > 0.0) direction else -direction }
                listOf(wedge.edge.startVertex, wedge.edge.endVertex).all { vertex ->
                    ends.getValue(vertex) == 1 && othersAt(body, vertex, wedge).all { face ->
                        val facing = face.normalAt(vertex.position) dot along(vertex)
                        square(face, direction, tolerance) || abs(facing) <= tolerance.angular ||
                            (facing > 0.0 && (face.surface is Plane || face.surface is Cylinder || face.surface is Cone))
                    }
                }
            }
        }

        private fun facesAround(body: Body, vertex: Vertex): List<Face> = body.facesAt[vertex].orEmpty()

        /** The faces at [vertex], an end of [wedge]'s edge, other than the two beside the edge. */
        private fun othersAt(body: Body, vertex: Vertex, wedge: Wedge): List<Face> =
            facesAround(body, vertex).filter { it !== wedge.first && it !== wedge.second }

        /** Whether the three fillets [meeting] at [vertex] lie between three flat faces, and no others, that a ball rounds. */
        private fun square(body: Body, vertex: Vertex, meeting: List<Wedge>, tolerance: Tolerance): Boolean {
            val faces = meeting.flatMap { listOf(it.first, it.second) }.distinct()
            val normals = faces.takeIf { all -> all.all { it.surface is Plane } }.orEmpty().map(::outwardNormal)
            return normals.size == BALL_EDGES && facesAround(body, vertex).size == BALL_EDGES &&
                cornerBallAxes(normals, tolerance).isNotEmpty()
        }

        /** The wedge along [edge] between the two faces that use it, where the cut applies to it. */
        private fun wedgeOf(body: Body, edge: Edge, section: Section, tolerance: Tolerance): Wedge? {
            val uses = body.usesOf[edge].orEmpty()
            val first = uses.singleOrNull { it.second.forward }?.first
            val second = uses.singleOrNull { !it.second.forward }?.first
            val at = edge.startVertex.position
            if (uses.size != 2 || first == null || second == null) return null
            val concave = ((first.normalAt(at) cross edge.curve.derivative(edge.start)) dot second.normalAt(at)) >= 0.0
            val flat = edge.curve is Line && first.surface is Plane && second.surface is Plane
            val rim = edge.isClosed && Rim.fits(edge, listOf(first to Coedge(edge, true), second to Coedge(edge, false)), tolerance)
            val wedge = when {
                concave && !flat && !rim -> null
                section is Section.Round -> rolled(edge, first, second, section, tolerance)
                else -> bevelled(edge, first, second, section as Section.Flat, tolerance)
            }
            return if (concave) wedge?.let { concaveOf(body, it, flat && section is Section.Round, tolerance) } else wedge
        }

        /** [made] as a concave wedge, rolled over a wall lower than it where it [rolls] and meets one ([overWall]). */
        private fun concaveOf(body: Body, made: Wedge, rolls: Boolean, tolerance: Tolerance): Wedge =
            (if (rolls) overWall(made, body, tolerance) else null)
                ?: Wedge(made.edge, made.first, made.second, made.contacts, made.size, made.centre, concave = true)

        /**
         * A fillet's wedge: on a straight edge between planes, its contacts and its ball's centre line from the sweep;
         * round a circle where a plane meets a cylinder square to it, the faces are square all round, so each contact
         * is the radius from the edge and the ball's centre the corner of the square they make with it.
         */
        private fun rolled(edge: Edge, first: Face, second: Face, section: Section, tolerance: Tolerance): Wedge? {
            val straight = edge.curve is Line && first.surface is Plane && second.surface is Plane
            val rim = edge.curve is Circle && Rim.fits(edge, listOf(first to Coedge(edge, true), second to Coedge(edge, false)), tolerance)
            val at = edge.startVertex.position
            return when {
                straight -> {
                    val sweep = Sweep(edge, first, second, section, tolerance)
                    val (onFirst, onSecond) = at + sweep.into(first) * sweep.setback to at + sweep.into(second) * sweep.setback
                    Wedge(edge, first, second, onFirst to onSecond, sweep.setback, sweep.axis?.origin)
                }
                rim -> {
                    val (onFirst, onSecond) = foot(edge, first, first, section.size) to foot(edge, second, first, section.size)
                    Wedge(edge, first, second, onFirst to onSecond, section.size, onFirst + onSecond - at)
                }
                else -> VaryingSection.rolled(edge, first to second, section.size, CUT, tolerance)?.let {
                    varyingWedge(edge, first, second, it)
                }
            }
        }

        /** Where [face] is cut [distance] from [edge]'s start, square to the edge; [first] is the face the edge runs forward on. */
        private fun foot(edge: Edge, face: Face, first: Face, distance: Double): Vec3 {
            val side = (if (face.forward) 1.0 else -1.0) * (if (face === first) 1.0 else -1.0)
            return NormalFoot(edge.curve, face.surface, distance, side).point(edge.start)
        }

        /**
         * A chamfer's wedge: each face cut at the chamfer's distance from the edge, square to it. Along a straight edge the
         * faces are planes or cylinders the edge runs along, so the section is the same all along; round a circle, a plane
         * and a cylinder square to it, so it is the same all round.
         */
        private fun bevelled(edge: Edge, first: Face, second: Face, section: Section.Flat, tolerance: Tolerance): Wedge? {
            val curve = edge.curve
            val constant = when (curve) {
                is Line -> listOf(first, second).all { face ->
                    val surface = face.surface
                    surface is Plane || (surface is Cylinder && (surface.frame.z cross curve.direction).length <= tolerance.angular)
                }
                is Circle -> Rim.fits(edge, listOf(first to Coedge(edge, true), second to Coedge(edge, false)), tolerance)
                else -> false
            }
            if (!constant) {
                return section.takeIf { it.even }?.let { VaryingSection.bevelled(edge, first, second, it.distance, CUT) }
                    ?.let { varyingWedge(edge, first, second, it) }
            }
            val feet = foot(edge, first, first, section.on(first, second)) to foot(edge, second, first, section.on(second, first))
            return Wedge(edge, first, second, feet, section.size, null)
        }
    }
}

private fun meetsBodyElsewhere(body: Body, pieces: List<Wedge>, tolerance: Tolerance, samples: Int): Boolean {
    val circle = pieces.first().edge.curve as Circle
    return (0 until samples).map { circle.point(TWO_PI * it / samples) }.any { point ->
        pieces.none { it.edge.distanceTo(point) <= tolerance.linear } && body.locate(point, tolerance) != Containment.OUTSIDE
    }
}

private fun wedgeSection(wedge: Wedge, origin: Vec3, x: Vec3, y: Vec3, reach: Double = wedge.size): Profile {
    val flat = { p: Vec3 -> (p - origin).let { Vec2(it dot x, it dot y) } }
    val apex = if (wedge.concave) wedge.start else wedge.beyond(reach)
    val (one, other, outside) = Triple(flat(wedge.onFirst), flat(wedge.onSecond), flat(apex))
    val turn = { a: Vec2, b: Vec2 -> a.x * b.y - a.y * b.x }
    val (first, last) = if (turn(outside - one, other - one) > 0.0) one to other else other to one
    val closing = wedge.centre?.let(flat)?.let { centre -> Segment.ArcTo(first, centre, turn(last - centre, first - centre) > 0.0) }
        ?: Segment.LineTo(first)
    return Profile(ProfileLoop.Path(first, listOf(Segment.LineTo(outside), Segment.LineTo(last), closing)))
}

/** What the faces of a box that keeps a blend within a face it has grown past are named after the blend. */
private const val WITHIN = "within"

private fun cutArcGap(held: Body, heldEnds: List<Body>, wedge: Wedge, blend: FaceName, tolerance: Tolerance): Body {
    val circle = wedge.edge.curve as Circle
    val centre = circle.frame.origin
    val reach = held.bounds.size.length + (held.bounds.center - centre).length
    val gap = (circle.point(wedge.edge.end + (TWO_PI - (wedge.edge.end - wedge.edge.start)) / 2) - centre).normalized()
    val ahead = heldEnds.fold(beyond(centre, reach, listOf(gap), blend, tolerance)) { left, endBody ->
        val front = outside(endBody, Frame.fromZ(centre, circle.frame.z), reach, "${blend.value}.$WITHIN", tolerance)
        Booleans.intersect(left, front, tolerance).orFail()
    }
    return Booleans.subtract(held, ahead, tolerance).orFail()
}

private fun disjointCutters(cutters: List<Body>, gap: Double): List<Body> {
    val active = cutters.filterNot { it.isEmpty }
    if (active.size <= 1) return active
    val boxes = active.map { it.bounds }
    val passes = active.indices.fold(emptyList<List<Int>>()) { passes, i ->
        val at = passes.indexOfFirst { pass -> pass.none { j -> boxes[j].overlaps(boxes[i], gap) } }
        if (at < 0) passes + listOf(listOf(i)) else passes.mapIndexed { index, pass -> if (index == at) pass + i else pass }
    }
    return passes.map { pass -> if (pass.size == 1) active[pass.single()] else Body(pass.flatMap { active[it].faces }) }
}

private fun clipByPlane(left: Body, face: Face, tolerance: Tolerance, behind: Boolean, cut: () -> Body): Body {
    if (left.isEmpty) return left
    val corners = left.bounds.corners
    if (corners.all { inFront(face, it, tolerance, behind = behind) }) return left
    if (corners.all { inFront(face, it, tolerance, behind = !behind) }) return Body(emptyList())
    return cut()
}

private fun sideBox(face: Face, held: Body, name: String, tolerance: Tolerance, behind: Boolean): Outcome<Body> {
    val out = outwardNormal(face)
    val offset = (held.bounds.center - planeOf(face).frame.origin) dot out
    val reach = held.bounds.size.length + abs(offset)
    val centre = held.bounds.center - out * offset
    val frame = Frame.fromZ(centre, out)
    val origin = centre - (frame.x + frame.y) * reach - if (behind) out * (2 * reach) else Vec3.ZERO
    val box = Vec3(2 * reach, 2 * reach, 2 * reach)
    return Solids.box(box, name, Frame(origin, frame.x, frame.y), tolerance)
}

/**
 * The part of space between the planes through [arc]'s ends and its circle's axis, on the arc's side: where its
 * section, turned round the axis, is its own and not that of the edges it runs on into. Under half a turn it is what
 * lies beyond both planes, at half a turn one side of the one plane they are, and past it what lies beyond either. Its
 * faces are named for [blend].
 */
private fun sector(arc: Wedge, reach: Double, blend: FaceName, tolerance: Tolerance): Body {
    val circle = arc.edge.curve as Circle
    val turn = arc.edge.end - arc.edge.start
    val sides = listOf(arc.edge.start to 1.0, arc.edge.end to -1.0).mapIndexed { index, (at, into) ->
        val frame = Frame.fromZ(circle.point(at), circle.derivative(at).normalized() * into)
        val origin = frame.origin - (frame.x + frame.y) * reach
        val box = Vec3(2 * reach, 2 * reach, reach)
        Solids.box(box, "${blend.value}.end$index", Frame(origin, frame.x, frame.y), tolerance).orFail()
    }
    return when {
        abs(turn - PI) <= tolerance.angular -> sides.first()
        turn > PI -> Booleans.union(sides.first(), sides.last(), tolerance).orFail()
        else -> Booleans.intersect(sides.first(), sides.last(), tolerance).orFail()
    }
}

/** Whether [wedge]'s edge is an arc of more than half a turn. */
private fun turnsPastHalf(wedge: Wedge): Boolean = wedge.edge.curve is Circle && wedge.edge.end - wedge.edge.start > PI

/** [on], a contact of [wedge] at its edge's start, carried along the edge to its start, its middle and its end, each with the edge's point there. */
internal fun stationsOf(wedge: Wedge, on: Vec3): List<Pair<Vec3, Vec3>> {
    val edge = wedge.edge
    varyingStations(wedge, on)?.let { return it }
    val stations = listOf(edge.start, (edge.start + edge.end) / 2, edge.end).map(edge.curve::point)
    val circle = edge.curve as? Circle ?: return stations.map { it to on + (it - wedge.start) }
    val out = (on - circle.frame.origin).let { it - circle.frame.z * (it dot circle.frame.z) }
    val up = on - circle.frame.origin - out
    return stations.map { it to circle.frame.origin + (it - circle.frame.origin) * (out.length / circle.radius) + up }
}

// A plane square to the sweep constrains only its length. Intersect the axial ends before making the solid.
private fun axialSplit(
    wedge: Wedge,
    tolerance: Tolerance,
    ends: List<HeldEnd>,
    direction: Vec3,
    span: ClosedFloatingPointRange<Double>,
): Pair<ClosedFloatingPointRange<Double>?, List<HeldEnd>> {
    if (ends.isEmpty()) return span to emptyList()
    val root = wedge.start
    val rim = listOf(wedge.outside, wedge.onFirst, wedge.onSecond)
    val circle = wedge.centre?.let {
        it.distanceTo(root) + maxOf(it.distanceTo(wedge.onFirst), it.distanceTo(wedge.onSecond))
    } ?: 0.0
    val reach = maxOf(circle, rim.maxOf { root.distanceTo(it) })
    var from = span.start
    var to = span.endInclusive
    val remaining = ArrayList<HeldEnd>()
    ends.forEach { end ->
        val cut = axialCut(end, root, direction, reach, tolerance)
        when {
            cut == null -> remaining += end
            cut.second -> from = maxOf(from, cut.first)
            else -> to = minOf(to, cut.first)
        }
    }
    return (from..to).takeIf { to - from > tolerance.linear } to remaining
}

private fun axialCut(end: HeldEnd, root: Vec3, direction: Vec3, reach: Double, tolerance: Tolerance): Pair<Double, Boolean>? {
    if (end.curvingBack != null) return null
    val plane = end.face.surface as? Plane ?: return null
    val into = if (end.front) outwardNormal(end.face) else -outwardNormal(end.face)
    val slope = into dot direction
    val skew = (into cross direction).length
    if (skew > tolerance.angular || slope == 0.0) return null
    val at = ((plane.frame.origin - root) dot into) / slope
    // Across the whole profile disk the plane's signed distance changes by at most skew times its radius.
    val stray = abs(plane.signedDistance(root + direction * at)) + skew * reach
    return if (stray <= tolerance.linear * abs(slope)) at to (slope > 0) else null
}

private class ChainSpec(val chain: List<Wedge>, val pieces: List<VaryingSection>, val closed: Boolean)

private fun hasSplineRuled(pieces: List<VaryingSection>): Boolean = pieces.any { piece ->
    (piece.radius != null || piece.surface is Ruled) &&
        listOf(piece.first.surface, piece.second.surface).any { it is BSplineSurface || it is OffsetSurface }
}

/**
 * Of this fill of a concave [wedge], stopped at the surfaces of the faces past its ends, the one lump its edge lies on.
 * A face's whole surface lets the section through again past it, as a round pocket's far wall does: the blend is only
 * what is reached from its edge, not the corner in line with it across the pocket.
 */
private fun Body.onEdge(wedge: Wedge, tolerance: Tolerance): Body = shells.takeIf { it.size > 1 }?.map { Body(it) }
    ?.singleOrNull { lump -> lump.bounds.contains(wedge.edge.midpoint, tolerance.linear) } ?: this

/**
 * Cutters for any overhang where a concave linear blend's square flat end extends past a smooth edge onto a tangent
 * convex cylinder, leaving a flat shelf over the round.
 */
private class EndOverhang(
    private val body: Body,
    private val added: Body,
    private val wedge: Wedge,
    private val blend: FaceName,
    private val tolerance: Tolerance,
) {
    fun add(filled: Body): Body {
        val overhangs = cutters()
        if (overhangs.isEmpty()) return Booleans.union(filled, added, tolerance).orFail()
        val unioned = unionLocally(filled, added, tolerance).orFail()
        return trimEndOverhangs(body, unioned, added, overhangs, tolerance)
    }

    fun cutters(): List<Body> {
        val direction = (wedge.edge.curve as? Line)?.direction ?: return emptyList()
        val ends = listOf(wedge.edge.startVertex to wedge.edge.endVertex, wedge.edge.endVertex to wedge.edge.startVertex)
        return ends.flatMap { (vertex, other) ->
            val out = if (((vertex.position - other.position) dot direction) > 0.0) direction else -direction
            val caps = body.facesAt[vertex].orEmpty().filter { face ->
                face !== wedge.first && face !== wedge.second &&
                    face.surface is Plane &&
                    (outwardNormal(face) cross out).length <= tolerance.angular &&
                    (outwardNormal(face) dot out) > 0.0
            }
            val shift = vertex.position - wedge.start
            val contacts = listOf(wedge.onFirst + shift, wedge.onSecond + shift)
            caps.flatMap { cap ->
                contacts.filter { cap.locate(it, tolerance) == Containment.OUTSIDE }.mapNotNull { contact ->
                    cutter(cap, vertex.position to contact, out)
                }
            }
        }
    }

    private fun cutter(cap: Face, segment: Pair<Vec3, Vec3>, out: Vec3): Body? {
        val (from, contact) = segment
        val left = leftAt(cap, from, contact, tolerance)
        val (crossed, beyond) = cap.edges.filter { it.distanceTo(left) <= LEFT_AT + tolerance.linear }.firstNotNullOfOrNull { edge ->
            val other = body.facesOn(edge).singleOrNull { it !== cap }
            other?.takeIf { it !== wedge.first && it !== wedge.second && it.surface is Cylinder && it.forward }?.let { edge to it }
        } ?: return null
        val cyl = beyond.surface as Cylinder
        val axis = cyl.frame.z
        val tangent = abs(axis dot out) <= tolerance.angular &&
            inFront(beyond, contact, tolerance) &&
            smoothAlong(crossed, cap, beyond, tolerance)
        val awayRaw = (contact - left).let { it - out * (it dot out) - axis * (it dot axis) }
        return if (tangent && awayRaw.length > tolerance.linear) quadrantOutside(cyl, axis, awayRaw, out) else null
    }

    private fun quadrantOutside(cyl: Cylinder, axis: Vec3, awayRaw: Vec3, out: Vec3): Body? {
        val away = awayRaw.normalized()
        val corners = added.bounds.corners
        val axVals = corners.map { (it - cyl.frame.origin) dot axis }
        val awayVals = corners.map { (it - cyl.frame.origin) dot away }
        val outVals = corners.map { (it - cyl.frame.origin) dot out }
        val awayMax = maxOf(awayVals.max(), awayRaw.length)
        val axStart = axVals.min() - wedge.size
        val axLen = axVals.max() - axVals.min() + 2 * wedge.size
        val awaySpan = if (awayMax < cyl.radius) minOf(awayMax + wedge.size, (awayMax + cyl.radius) * HALF) else awayMax + wedge.size
        val outSpan = maxOf(outVals.max(), cyl.radius) + wedge.size
        val tag = "${blend.value}.overhang"
        val cylFrame = Frame.fromZ(cyl.frame.origin + axis * axStart, axis)
        val cylSolid = Solids.cylinder(cyl.radius, axLen, tag, cylFrame, tolerance).orNull() ?: return null
        val boxAxis = if (((axis cross away) dot out) > 0.0) axis else -axis
        val boxOrigin = cyl.frame.origin + boxAxis * (if (boxAxis === axis) axStart else -(axStart + axLen))
        val quad = Solids.box(Vec3(axLen, awaySpan, outSpan), tag, Frame(boxOrigin, boxAxis, away), tolerance).orNull() ?: return null
        return Booleans.subtract(quad, cylSolid, tolerance).orNull()
    }
}

private fun spanAlong(body: Body, anchor: Wedge): Pair<(Vec3) -> Double, Pair<Double, Double>> {
    val direction = (anchor.edge.curve as Line).direction
    val along = { p: Vec3 -> (p - anchor.start) dot direction }
    val bounds = body.bounds.corners.map(along).let { it.min() - anchor.size to it.max() + anchor.size }
    return along to bounds
}

private fun trimEndOverhangs(body: Body, unioned: Body, added: Body, cutters: List<Body>, tolerance: Tolerance): Body {
    val meet = tolerance.meeting(body)
    return cutters.fold(unioned) { current, cutter ->
        val (cut, taken) = subtractSeeingTakenLocally(current, cutter, tolerance).orNull()
            ?: return@fold current
        val margin = tolerance.linear * 2
        val ok = taken.isNotEmpty() &&
            taken.all { lump -> added.bounds.contains(lump.bounds.min, margin) && added.bounds.contains(lump.bounds.max, margin) } &&
            BodyCheck.wholeSince(cut, listOf(body), meet) &&
            !CarriedCut.hasNewShallowAngle(body, cut)
        if (ok) cut else current
    }
}

/**
 * The faces at [vertex], an end of a concave [wedge]'s edge, that face on along the edge, [out] of it there, where
 * they are not all flat and square to it: the edge's line runs out of the body through them, and the fill stops at
 * their surfaces past the end. None where the line runs on into the body or along a face, or ends on square faces.
 */
private fun Body.facingOn(vertex: Vertex, wedge: Wedge, out: Vec3, tolerance: Tolerance): List<Face> {
    val others = facesAt[vertex].orEmpty().filter { face -> face !== wedge.first && face !== wedge.second }
    if (others.all { square(it, out, tolerance) }) return emptyList()
    return others.filter { (it.normalAt(vertex.position) dot out) > tolerance.angular }
}

/** The solid round inside [face]'s cylinder, named [name], the hollow side of a round the body lies outside, as far as [held] reaches. */
private fun insideRound(face: Face, held: Body, name: String, tolerance: Tolerance): Outcome<Body> {
    val surface = face.surface as Cylinder
    val axis = surface.frame.z
    val reach = held.bounds.size.length + (held.bounds.center - surface.frame.origin).length
    val frame = Frame.fromZ(surface.frame.origin - axis * reach, axis)
    return Solids.cylinder(surface.radius, 2 * reach, name, frame, tolerance)
}

/** Whether [face] is flat and square to [direction]: a fill's section ends on it where the edge does. */
private fun square(face: Face, direction: Vec3, tolerance: Tolerance): Boolean =
    face.surface is Plane && (outwardNormal(face) cross direction).length <= tolerance.angular

private fun Body.ownNamedOn(body: Body, blends: Set<FaceName>): Body {
    val renamed = LinkedHashMap<Face, List<Face>>()
    for (face in facesSince(body)) {
        if (body.faceCalled(face.name) != null || face.name in blends) continue
        val was = face.origins.filter { body.faceCalled(it) != null }.minOrNull() ?: continue
        renamed[face] = listOf(Face(face.surface, face.forward, face.loops, was, face.origins))
    }
    return withFaces(renamed)
}

private fun Body.indexedBlends(body: Body, blends: Set<FaceName>): Body {
    val renamed = LinkedHashMap<Face, List<Face>>()
    val grouped = LinkedHashMap<FaceName, MutableList<Pair<Face, Face>>>()
    // A piece of a blend face a later cut split off is named for the faces round it, the cutters' own among them:
    // it is the blend's face still.
    for (face in facesSince(body)) {
        val base = FaceName(face.name.value.substringBefore(SPLIT_MARK))
        if (base !in blends) continue
        val plain = if (base != face.name) Face(face.surface, face.forward, face.loops, base, face.origins) else face
        grouped.getOrPut(base) { ArrayList() } += face to plain
    }
    for ((base, same) in grouped) {
        if (same.size > 1) {
            same.sortedWith(compareBy({ it.second.bounds.minX }, { it.second.bounds.minY }, { it.second.bounds.minZ }))
                .forEachIndexed { index, (orig, plain) ->
                    val indexed = Face(plain.surface, plain.forward, plain.loops, FaceName("${base.value}#$index"), plain.origins)
                    renamed[orig] = listOf(indexed)
                }
        } else {
            val (orig, plain) = same.single()
            if (plain !== orig) renamed[orig] = listOf(plain)
        }
    }
    return withFaces(renamed)
}

private fun Body.hasOtherNear(box: Aabb, faces: List<Face>, margin: Double): Boolean =
    anyFaceHoldingMeeting(box, margin) { it !in faces && it.bounds.overlaps(box, margin) }
