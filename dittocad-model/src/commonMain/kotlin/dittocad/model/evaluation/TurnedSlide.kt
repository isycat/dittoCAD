package dittocad.model.evaluation

import dittocad.code.units.Dimension
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.FaceReference
import dittocad.model.document.FaceRotation
import dittocad.model.document.Feature
import dittocad.model.document.RotationAxis
import dittocad.model.document.rotationsHeld
import kotlin.math.abs

/*
 * A flat face its holder both locates and turns (Model: attributes): its location carries its plane before its turns,
 * the faces round it meeting it anew, so only the part of the location along the way it faced before its turns moves
 * it. Turned about lines that stay where they are, its plane then lies that far out along the way it faces now, and its
 * corners slide along the edges round it to meet it there. Turned last about a line of its own, its edge or its axis,
 * that line slides as the face goes out, so the plane lies as far out as the line's slide carries it.
 */

/**
 * How a location moves a flat face its holder turns: its middle moves [slide] as
 * its plane goes out a unit along the way it faces now, which the location [out], in the holder's own coordinates,
 * takes it. One measure for the run's links and the window's drag, so the two move the face alike.
 */
class TurnedSlide internal constructor(val slide: Vec3, val out: Vec3) {
    /**
     * The location, in the holder's own coordinates, that moves the face's middle [move] along each of [directions];
     * null where it cannot move so along every one of them.
     */
    fun shiftFor(move: Vec3, directions: List<Vec3>): Vec3? = outAlong(slide, move, directions)?.let { out * it }

    /** How far, where the face is made, a change of [location] in the holder's own coordinates moves its middle. */
    fun moveOf(location: Vec3): Vec3 = slide * ((location dot out) / (out dot out))
}

/**
 * How a location moves [face], on [body] where it names one, that this, its holder, turns ([TurnedSlide]), its scope
 * standing at [place], as [evaluation] makes the part; null where this does not turn it, or the move is not one the
 * model measures: the face is not flat, it turns about more than one line of its own or not last, or a corner meets
 * other than one straight edge.
 */
fun Feature.turnedSlideOf(face: FaceReference, body: BodyId?, place: Transform, evaluation: Evaluation): TurnedSlide? {
    val turns = rotationsHeld.filter { it.face == face }
    val values = evaluation.parameters.inScope
    val reached = RunSoFar(evaluation.bodies.laidOutView(), place, values, { _, _ -> null }, applied = true, datums = evaluation.datums)
    val made = flatFaceOf(face, body, reached)?.takeIf { turns.isNotEmpty() } ?: return null
    val carry = motionIn(place, values, reached.bodies, evaluation.datums)?.from(place) ?: return null
    return turnedSlideOf(turns, made, carry, reached)
}

/**
 * How a location moves [face], made and turned by [turns] where the run has [reached] it ([TurnedSlide]), [carry]
 * taking what its holder writes to where the face is made; null where it turns about a line of its own other than as
 * its last turn, or a corner meets other than one straight edge.
 */
internal fun turnedSlideOf(turns: List<FaceRotation>, face: StandingFace, carry: OwnMotion, reached: RunSoFar): TurnedSlide? {
    // The holder's own motion, where its scope stands: its faces turn before it carries them.
    val back = reached.place after carry.back
    val own = turns.filter { it.face in it.about.faces }
    // A turn about a line of the face's own is measured once the face stands turned so: only the last may be one.
    if (own.size > 1 || own.any { it != turns.last() }) return null
    val turned = turns.fold(Transform.IDENTITY) { so, turn -> (linearOf(turn, back, reached) ?: return null) after so }
    // Read where the face's solid stands, the slide carried into the part as the normal is.
    val normal = face.normal.normalized()
    val out = if (own.isEmpty()) 1.0 else ownLineOut(own.single(), face, normal, reached)
    val slide = slideOf(face, normal)
    return if (slide == null || out == null) {
        null
    } else {
        TurnedSlide(slide, reached.place.inverse().direction(turned.inverse().direction(back.direction(normal))) * (1.0 / out))
    }
}

/**
 * How far out along [normal], the way [face] faces now, its plane goes as its location moves it a unit along the way it
 * faced before [turn], a turn about a line of its own. About its own edge, where it meets its neighbour, the edge slides
 * along the neighbour's plane as the face goes out; about its own axis, through the middle of its corners, that middle
 * slides as the corners do along the edges round it; the face turns about the line there. Null where the line is not
 * there, the neighbour is not flat, or the line would not slide so.
 */
private fun ownLineOut(turn: FaceRotation, face: StandingFace, normal: Vec3, reached: RunSoFar): Double? {
    val angle = angleOf(turn, reached) ?: return null
    return when (val about = turn.about) {
        is RotationAxis.Edge -> lineOfEdge(about.edge, reached.bodies)?.direction?.let { along ->
            val beside = FaceName(listOf(about.edge.first, about.edge.second).first { it != turn.face }.value)
            val flat = reached.bodies.foundStanding({ body -> (body.faceCalled(beside)?.surface as? Plane)?.frame?.z }) { direction(it) }
            // The edge slides across itself within the neighbour's plane.
            flat?.let { edgeSlideOut(flat cross along, normal, Transform.rotation(along, -angle).direction(normal)) }
        }
        is RotationAxis.OwnAxis -> ownAxisOf(about, reached.bodies)?.direction?.let { along ->
            slideOf(face, Transform.rotation(along, -angle).direction(normal))?.let { it dot normal }
        }
        else -> null
    }
}

/** How far out along [normal] a plane goes that slides [across] as it goes out a unit along [before]. */
private fun edgeSlideOut(across: Vec3, normal: Vec3, before: Vec3): Double? =
    ((normal dot across) / (before dot across)).takeIf { abs(before dot across) > LEAN }

private fun angleOf(turn: FaceRotation, reached: RunSoFar): Double? =
    evaluateExpression(turn.angle, reached.parameters).valueOrNull()?.takeIf { it.dimension == Dimension.ANGLE }?.value

/**
 * How far out a plane must go for a middle moving [slide] as it goes out a unit to move [move] along each of
 * [directions]; null where it cannot move so along every one of them.
 */
private fun outAlong(slide: Vec3, move: Vec3, directions: List<Vec3>): Double? {
    val axis = directions.maxByOrNull { abs(it dot slide) }?.takeIf { abs(slide dot it) > LEAN } ?: return null
    val out = (move dot axis) / (slide dot axis)
    return out.takeIf { directions.all { abs((slide dot it) * out - (move dot it)) <= MET } }
}

/**
 * How far [standing]'s middle moves, in the part, as its plane goes out a unit along [normal], a way in the part, each
 * corner sliding along the one other edge that meets it on its solid, read where that stands; null where a corner meets
 * none, more than one, or a curved one, or one along the face.
 */
private fun slideOf(standing: StandingFace, normal: Vec3): Vec3? =
    slideOf(standing.on.solid, standing.face, standing.on.backAlong(normal))?.let(standing.on::direction)

/**
 * How far [face]'s middle moves as its plane goes out a unit along [normal], each corner sliding along the one other
 * edge that meets it on [body]; null where a corner meets none, more than one, or a curved one, or one along the face.
 */
private fun slideOf(body: Body, face: Face, normal: Vec3): Vec3? {
    val own = face.edges.toSet()
    val corners = face.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinctBy { it.position }
    val slides = corners.map { corner ->
        val other =
            body.edges.filter { it !in own && (it.startVertex.position == corner.position || it.endVertex.position == corner.position) }
                .singleOrNull()?.takeIf { it.curve is Line } ?: return null
        val along = other.endVertex.position - other.startVertex.position
        if (abs(along.normalized() dot normal) <= LEAN) return null
        along * (1.0 / (along dot normal))
    }
    return slides.fold(Vec3.ZERO) { sum, slide -> sum + slide } * (1.0 / slides.size.coerceAtLeast(1))
}

/**
 * The turn [turn] makes of the ways things point, where the face's holder makes it, [back] taking a way found on the
 * part as made there; null where its line is not there.
 */
private fun linearOf(turn: FaceRotation, back: Transform, reached: RunSoFar): Transform? {
    val angle = angleOf(turn, reached) ?: return null
    val direction = when (val about = turn.about) {
        is RotationAxis.Fixed -> reached.place.direction(Vec3(about.direction[0], about.direction[1], about.direction[2]))
        is RotationAxis.Principal -> reached.place.direction(unitOf(about.axis))
        is RotationAxis.Construction -> (reached.datums[about.feature] as? DatumGeometry.Line)?.direction
        is RotationAxis.OfFace -> axisOfFace(about.face, reached.bodies)?.direction?.let(back::direction)
        is RotationAxis.Edge -> lineOfEdge(about.edge, reached.bodies)?.direction?.let(back::direction)
        is RotationAxis.OwnAxis -> ownAxisOf(about, reached.bodies)?.direction?.let(back::direction)
    } ?: return null
    return Transform.rotation(direction, angle)
}

private fun unitOf(axis: Axis): Vec3 = when (axis) {
    Axis.X -> Vec3.X
    Axis.Y -> Vec3.Y
    Axis.Z -> Vec3.Z
}

// An edge or a way leaning on a face within this, as a cosine, runs along it: the face cannot be brought along it so.
private const val LEAN = 1e-6

// How near, in millimetres, the middle must come along each way held for the face to be brought there.
private const val MET = 1e-6
