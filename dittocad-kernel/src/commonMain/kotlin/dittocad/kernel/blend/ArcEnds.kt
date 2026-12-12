package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.numbers.Message
import kotlin.math.abs

// The cut of a convex arc's blend ([SectionCut]): its section turned round the arc, where it ends, on a round met at
// an end or held off the walls of an inside corner it stops in, and the blend too large for its circle.

/** The end of [piece] it does not share with [other], the next piece of its chain. */
internal fun freeEnd(piece: Wedge, other: Wedge): Vertex =
    listOf(piece.edge.startVertex, piece.edge.endVertex).first { it !== shared(piece, other) }

/**
 * Where the cut of arc [piece] ends at [end] where a round meets it there, as the round along a lug's top edge meets
 * a rim: at the far end of the edge between that round and the face of the arc it cuts across, where that face ends against
 * the face beyond the round, as the arc's edge would end there without the round. The round's own surface lies below
 * the blend's past there, so the blend meets it along their crossing. An edge whose far end lies off the arc's circle's
 * radius is not that edge: the round runs on along it past the rim, as along a rail it leaves a face at a slight angle
 * by. Null where no round meets [end].
 */
internal fun roundEnd(body: Body, piece: Wedge, end: Vertex, tolerance: Tolerance): Vec3? {
    if (piece.edge.curve !is Circle || piece.edge.isClosed) return null
    val rounds = body.facesAt[end].orEmpty().filter { face ->
        face !== piece.first && face !== piece.second && (face.surface is Cylinder || face.surface is Cone)
    }
    // The face the round cuts across, not the one it runs on from smoothly.
    val crossed = { own: Face, edge: Edge, round: Face ->
        (own.normalAt(edge.midpoint) cross round.normalAt(edge.midpoint)).length > tolerance.angular
    }
    // A fillet's face, not a curved wall the arc runs into.
    return rounds.filter { round -> Rounds.roundOf(body, round.name, tolerance) != null }.firstNotNullOfOrNull { round ->
        listOf(piece.first, piece.second).firstNotNullOfOrNull { own ->
            sharedAt(own, round, end).filter { edge -> edge !== piece.edge && crossed(own, edge, round) }
                .map { edge -> if (edge.startVertex === end) edge.endVertex.position else edge.startVertex.position }
                .firstOrNull { far -> offRadius(piece.edge.curve as Circle, far) <= tolerance.linear + body.strayMost }
        }
    }
}

/** How far [p] lies in or out from [circle]'s radius about its axis, wherever along the axis it lies. */
private fun offRadius(circle: Circle, p: Vec3): Double {
    val d = p - circle.frame.origin
    return abs((d - circle.frame.z * (d dot circle.frame.z)).length - circle.radius)
}

/**
 * The quarter of space about [arc]'s circle's axis that holds [end] and no other part of the arc near the axis's far
 * side: on [end]'s side of the plane through the axis and the arc's middle, and of the plane through the axis square
 * to [end]'s way out from it. As far as [held] reaches, its faces named [name].
 */
internal fun halfAt(arc: Wedge, end: Vertex, held: Body, name: String, tolerance: Tolerance): Body {
    val circle = arc.edge.curve as Circle
    val centre = circle.frame.origin
    val middle = (arc.edge.start + arc.edge.end) / 2
    val toward = circle.derivative(middle).normalized() * if (end === arc.edge.endVertex) 1.0 else -1.0
    val outward = (end.position - centre).let { it - circle.frame.z * (it dot circle.frame.z) }.normalized()
    val reach = held.bounds.size.length + held.bounds.center.distanceTo(centre)
    val half = { way: Vec3 ->
        val frame = Frame.fromZ(centre, way)
        val origin = centre - (frame.x + frame.y) * reach
        Solids.box(Vec3(2 * reach, 2 * reach, reach), name, Frame(origin, frame.x, frame.y), tolerance).orFail()
    }
    return Booleans.intersect(half(toward), half(outward), tolerance).orFail()
}

/** The flat faces at [end] of [arc], other than its own two, that face back along it: walls of an inside corner it stops in. */
internal fun wallsAt(body: Body, arc: Wedge, end: Vertex, tolerance: Tolerance): List<Face> {
    val edge = arc.edge
    val last = end === edge.endVertex
    val out = edge.curve.derivative(if (last) edge.end else edge.start).normalized() * if (last) 1.0 else -1.0
    return body.facesAt[end].orEmpty().filter { face ->
        face !== arc.first && face !== arc.second && face.surface is Plane && (outwardNormal(face) dot out) < -tolerance.angular
    }
}

/** The edges [one] and [other] share that end at [end]. */
private fun sharedAt(one: Face, other: Face, end: Vertex): List<Edge> =
    one.edges.filter { edge -> (edge.startVertex === end || edge.endVertex === end) && other.edges.any { it === edge } }

/** The section of [arc], an arc of a circle, turned about the circle's axis: a fillet's ball of [radius] rolled round it, a chamfer's band. */
internal fun turned(arc: Wedge, radius: Double?, name: String, tolerance: Tolerance): VaryingSection {
    val faces = arc.first to arc.second
    val section = radius?.let { size -> VaryingSection.rolled(arc.edge, faces, size, name, tolerance) }
        ?: VaryingSection.bevelled(arc.edge, arc.first, arc.second, arc.size, name)
    return section ?: fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "the ${arc.noun} cannot be carried round the arc between ${arc.first.name.value} and ${arc.second.name.value}",
        listOf(arc.edge.midpoint),
        listOf(arc.first.name, arc.second.name),
    )
}

/** [ends], the parameters an open [chain]'s cut ends at on its end [pieces], each ended on a round there instead ([roundEnd]). */
internal fun endedOnRounds(
    body: Body,
    chain: List<Wedge>,
    pieces: List<VaryingSection>,
    ends: Pair<Double, Double>,
    tolerance: Tolerance,
): Pair<Double, Double> {
    val (first, last) = if (chain.size == 1) {
        chain.single().let { it.edge.startVertex to it.edge.endVertex }
    } else {
        freeEnd(chain.first(), chain[1]) to freeEnd(chain.last(), chain[chain.size - 2])
    }
    return (roundEnd(body, chain.first(), first, tolerance)?.let(pieces.first()::at) ?: ends.first) to
        (roundEnd(body, chain.last(), last, tolerance)?.let(pieces.last()::at) ?: ends.second)
}

/**
 * A blend round [circle] wider than the circle: its contact on the face inside the circle would lie [past] the
 * circle's centre, by as much as it is short of fitting.
 */
internal fun pastAxis(wedge: Wedge, circle: Circle, past: Double): Nothing = throw FailureException(
    Failure(
        FailureKind.INVALID_INPUT,
        Message.say(
            "the ${wedge.noun} of {} is larger than the radius of {} of the edge between ${wedge.first.name} and " +
                "${wedge.second.name}: it leaves nothing of the face inside that edge",
            Message.Size.Length(wedge.size),
            Message.Size.Length(circle.radius),
        ),
        at = listOf(wedge.edge.midpoint),
        faces = listOf(wedge.first.name, wedge.second.name),
        fix = Message.say("use a ${wedge.noun} under {}", Message.Size.Length(circle.radius)),
        short = past,
    ),
)

/** Whether [a] and [b] lie along one curve between the same two surfaces. */
internal fun sameRun(a: Wedge, b: Wedge, tolerance: Tolerance): Boolean = a.edge.curve.coincidesWith(b.edge.curve, tolerance) &&
    listOf(b.first, b.second).all { face ->
        listOf(a.first, a.second).any { it.surface.coincidesWith(face.surface, tolerance, b.edge.midpoint) }
    }

/**
 * Whether [wedge] is a fillet of [radius] round an arc of its own radius, inside the arc: where a flat face ends on a rounded
 * upright edge and is rounded by as much. Its ball's centre does not travel: it stays on the arc's axis, and the
 * fillet is a piece of that one ball, between the fillets of the edges the arc runs on into.
 */
internal fun isBallArc(wedge: Wedge, radius: Double?, tolerance: Tolerance): Boolean {
    val circle = wedge.edge.curve as? Circle ?: return false
    val centre = wedge.centre ?: return false
    val offAxis = (centre - circle.frame.origin).let { it - circle.frame.z * (it dot circle.frame.z) }
    return !wedge.concave && radius != null && abs(circle.radius - radius) <= tolerance.linear && offAxis.length <= tolerance.linear
}

/** Whether [arc], round a circle, and straight [line] meet at [end] and run on smoothly into each other. */
internal fun joins(arc: Wedge, line: Wedge, end: Vertex): Boolean {
    if (arc.edge.curve !is Circle && arc.varying == null) return false
    if (line.edge.curve !is Line) return false
    return !arc.concave && !arc.edge.isClosed && runOnAt(arc.edge, line.edge, end)
}
