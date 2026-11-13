package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.round

/** Bodies made from others by moving their faces: offsets, shells and drafts. */
object Shells {
    /**
     * [body] with every face moved [distance] along its outward normal, out for a positive distance and in for a
     * negative one, its faces keeping their names. A curved face whose radius the distance takes to nothing closes up:
     * a fillet into the sharp edge it rounded, a hole filled, a pin gone. An offset that would close a flat face up or
     * turn the body inside out is not built yet.
     */
    fun offset(body: Body, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf { Resurfacing(body, OffsetMove({ distance }, tolerance, closing = true), tolerance).result() }

    /**
     * [body] with its faces named [faces] drafted by [angle] radians for pulling from a mould along [neutral]'s normal:
     * each turned about where it crosses the neutral plane, [neutral]'s xy plane, so the body narrows along the pull, a
     * hole widening. Flat faces and cylinders about the pull draft; the faces round them meet them anew.
     */
    fun draft(body: Body, faces: Set<FaceName>, angle: Double, neutral: Frame, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf {
            if (angle <= 0.0 || angle >= PI / 2) {
                fail(FailureKind.INVALID_INPUT, "a draft's angle lies between nothing and a right angle", remedy = "give it a few degrees")
            }
            val missing = faces - body.faces.map { it.name }.toSet()
            if (missing.isNotEmpty()) {
                fail(FailureKind.INVALID_INPUT, "the faces ${missing.joinToString()} to draft are not faces of the body")
            }
            Resurfacing(body, DraftMove(faces, angle, neutral, tolerance), tolerance).result()
        }

    /**
     * [body] with its flat face [face] turned by [angle] radians, right-handed about [hinge], one of its straight edges
     * or any line not square to it: the faces round it stretch or shrink to meet it where it now lies, no face is
     * added and none is cut, and every face keeps its name. A turn that would close a face up or change how the faces
     * meet is refused, saying so.
     */
    fun turnFace(body: Body, face: FaceName, hinge: Line, angle: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf {
            if (body.faces.none { it.name == face }) fail(FailureKind.INVALID_INPUT, "the face $face to turn is not a face of the body")
            if (abs(angle) >= PI / 2) {
                fail(FailureKind.INVALID_INPUT, "a face turns by less than a right angle", remedy = "turn it by fewer degrees")
            }
            Resurfacing(body, TurnMove(face, hinge, angle, tolerance), tolerance).result()
        }

    /**
     * [body] with its face [face] carried by [by], its surface moved whole and unturned, as a hole moved across a plate:
     * the faces round it stretch or shrink to meet it, no face is added and none is cut, and every face keeps its name.
     */
    fun shiftFace(body: Body, face: FaceName, by: Vec3, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> = outcomeOf {
        val shifted = body.faces.firstOrNull { it.name == face }
            ?: fail(FailureKind.INVALID_INPUT, "the face $face to move is not a face of the body")
        if (by.length <= tolerance.linear) return@outcomeOf body
        val carried = carried(body, shifted, by, tolerance)
        // In steps no longer than the face's own size, so each starts its corners' search near where they end.
        val size = shifted.bounds.let { (it.max - it.min).length } * SHIFT_STEP
        val steps = kotlin.math.ceil(by.length / size).toInt().coerceAtLeast(1)
        (1..steps).fold(body) { moved, step ->
            Resurfacing(moved, ShiftMove(carried, by / steps.toDouble(), tolerance.over(body), step < steps), tolerance).result()
        }
    }

    /** The faces a move of [face] by [by] carries whole ([carriedWith]), by name. */
    private fun carried(body: Body, face: Face, by: Vec3, tolerance: Tolerance): Set<FaceName> =
        carriedWith(body, face, by, tolerance.over(body)).map { it.name }.toSet()

    /**
     * [body] with its face [face] moved [distance] along its outward normal, out for a positive distance and in for a
     * negative one: the faces round it stretch or shrink to meet it where it now lies, no face is added and none is
     * cut, and every face keeps its name. A flat face takes with it the faces that run smoothly into it, as the rounds
     * of the holes in it, each as it is, and the faces those run into stretch ([carriedWith]). A move that would close
     * a face up or change how the faces meet is not built yet; [moveRange] says how far the face goes before that.
     */
    fun moveFace(body: Body, face: FaceName, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> = outcomeOf {
        val moved = body.faces.firstOrNull { it.name == face }
            ?: fail(FailureKind.INVALID_INPUT, "the face $face to move is not a face of the body")
        val by = (moved.surface as? Plane)?.takeIf { distance != 0.0 }?.let { moved.normalAt(moved.edges.first().midpoint) * distance }
        val carried = by?.let { carried(body, moved, it, tolerance) }.orEmpty()
        val move = if (by != null && carried.size > 1) {
            ShiftMove(carried, by, tolerance.over(body))
        } else {
            OffsetMove({ if (it.name == face) distance else 0.0 }, tolerance)
        }
        Resurfacing(body, move, tolerance).result()
    }

    /**
     * How far [face] of [body] moves along its outward normal, in and out, as [moveFace] moves it: the stretch round
     * nothing over which every move succeeds, a move counting only where the moved body passes its checks, which
     * [moveFace] already asks. Each way it steps out by a [STEPS]th of the body's size, up to the body's size, then
     * doubles on to [FAR], stops at the first move refused, and halves between that and the last that went to
     * [RESOLUTION] millimetres, a micrometre, finer than any size is written to. Within that last micrometre it tries,
     * the furthest first, where the face comes to a point its body turns at ([passingsOf]) and the whole micrometre: the
     * furthest that goes is the range's end, so a face brought to touch a hole ends exactly where they touch. At most
     * [STEPS] runs and a few dozen more each way. A way no move is refused up to [FAR] has no end: the body's size is no
     * limit (report 311). The least move is tried first each way: where it is refused the face does not go that way,
     * and one move has said so.
     */
    fun moveRange(body: Body, face: FaceName, tolerance: Tolerance = Tolerance.DEFAULT): ClosedFloatingPointRange<Double> {
        val size = body.bounds.size.length
        fun moves(distance: Double) = moveFace(body, face, distance, tolerance) is Outcome.Done
        val passings by lazy { body.faceNamed(face)?.let { passingsOf(body, it) }.orEmpty() }
        fun reach(sign: Double): Double {
            // A face that does not go the least way goes no way: one move says so, not a search for how far.
            if (!moves(sign * RESOLUTION)) return sign * 0.0
            val step = size / STEPS
            val near = (1..STEPS).firstOrNull { !moves(sign * step * it) }?.let { step * (it - 1) to step * it }
            var (good, bad) = near ?: generateSequence(size) { it * 2 }.takeWhile { it <= FAR }.zipWithNext()
                .firstOrNull { (_, next) -> !moves(sign * next) } ?: return sign * Double.POSITIVE_INFINITY
            while (bad - good > RESOLUTION) {
                val middle = (good + bad) / 2
                if (moves(sign * middle)) good = middle else bad = middle
            }
            // The limit itself is often a move that goes, as a face brought to touch a hole: where it comes to a point of the
            // body within the last step, and the whole micrometre there, are tried, the furthest first.
            val whole = round(bad / RESOLUTION) * RESOLUTION
            val ends = (passings.map { it * sign } + whole).filter { it > good && it <= bad }.distinct().sortedDescending()
            return sign * (ends.firstOrNull { moves(sign * it) } ?: good)
        }
        return reach(-1.0)..reach(1.0)
    }

    /**
     * How far [face] moves along its outward normal to pass through each point its [body] turns at: its vertices and,
     * for a flat face, where its edges turn back along the normal, as a hole's rim does where the face comes to touch it.
     */
    private fun passingsOf(body: Body, face: Face): List<Double> {
        val turns = (face.surface as? Plane)?.frame?.z?.let { normal ->
            body.edges.flatMap { edge -> edge.extremes(normal).map(edge.curve::point) }
        }.orEmpty()
        val sense = if (face.forward) 1.0 else -1.0
        return (body.vertices.map { it.position } + turns).map { sense * face.surface.signedDistance(it) }
    }

    /** What the walls of a shell's opening through a flat face are named after, beside the face. */
    private const val OPENING = "opening"

    /** What the blocks that keep a wall under a leaning face are named after, beside that face. */
    private const val KEPT = "kept"

    private fun <T> made(outcome: Outcome<T>): T = when (outcome) {
        is Outcome.Done -> outcome.value
        is Outcome.Failed -> throw FailureException(outcome.failure)
    }

    // How finely a face's range is stepped out, as a share of its body's size, and found, in millimetres.
    private const val STEPS = 32
    private const val RESOLUTION = 1e-3

    // How far a face's range is looked for beyond its body's size, in millimetres: a kilometre.
    private const val FAR = 1e6

    // A face carried across its body goes a tenth of its own size at a time.
    private const val SHIFT_STEP = 0.1

    /**
     * [body] hollowed to walls [thickness] thick: what lies within [thickness] of its outside kept, the rest cut away,
     * and the faces named [open] taken off so the hollow opens there. The hollow's faces are named after [name] and the
     * faces they lie behind. A fillet no larger than the walls are thick closes up in the hollow, whose faces meet
     * there in a sharp edge.
     */
    fun shell(body: Body, thickness: Double, open: Set<FaceName>, name: String, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf {
            if (thickness <= tolerance.linear) {
                fail(FailureKind.INVALID_INPUT, "a shell's walls need a thickness", remedy = "give the walls a thickness")
            }
            val missing = open - body.faces.map { it.name }.toSet()
            if (missing.isNotEmpty()) {
                fail(FailureKind.INVALID_INPUT, "the faces ${missing.joinToString()} to open are not faces of the body")
            }
            // A flat face to open stays where it is as the rest move in: the hollow ends on it, between the walls
            // beside it, each as thick there as everywhere whichever way it leans, and nothing is cut beyond it where
            // the body goes on past it. Where a face runs smoothly into it, as a fillet round it does, that face moved
            // in turns away from where it was and never meets it: such a flat face moves in with the rest, and the
            // hollow is carried up to it by its own outline, straight. A curved face to open moves out as the rest
            // move in, so the hollow reaches through it.
            val behind = { face: FaceName -> FaceName("$name.${face.value}") }
            val walls = LeaningWalls(body, thickness, tolerance)
            val flat = body.faces.filter { it.name in open && it.surface is Plane }
            // Beside a face that leans next to one opened straight, the hollow is cut back to that face's own offset.
            val straight = flat.filter(walls::smooth).associateWith { face -> walls.beside(face) { "${behind(it).value}.$KEPT" } }
            val carried = straight.keys.map { it.name }.toSet()
            val stays = flat.map { it.name }.toSet() - carried
            val move = OffsetMove(
                { face ->
                    when (face.name) {
                        in stays -> 0.0
                        in carried -> -thickness
                        in open -> thickness
                        else -> -thickness
                    }
                },
                tolerance,
                true,
            )
            val movedIn = ShellChecks(thickness, tolerance).hollow(body, flat.filter { it.name in stays }, move, name)
            // Where the leaning face's offset is still a face of the hollow, the hollow lies within it already.
            val hollow = straight.values.flatten().fold(movedIn) { cut, wall ->
                if (cut.faceNamed(behind(wall.face.name)) != null) cut else made(Booleans.subtract(cut, wall.block, tolerance))
            }
            val opened = straight.entries.fold(made(Booleans.subtract(body, hollow, tolerance))) { cut, (face, leaning) ->
                val floor = hollow.faceNamed(behind(face.name)) ?: fail(
                    FailureKind.INVALID_INPUT,
                    "walls this thick leave nothing behind ${face.name} to open it into",
                    faces = listOf(face.name),
                    remedy = "use thinner walls",
                )
                val straightOut = made(Prisms.of(floor, thickness, "${behind(face.name).value}.$OPENING", tolerance))
                val opening = leaning.fold(straightOut) { way, wall -> made(Booleans.subtract(way, wall.block, tolerance)) }
                made(Booleans.subtract(cut, opening, tolerance))
            }
            val kept = straight.values.flatten().associate { it.inner to behind(it.face.name) }
            // An opening's wall that goes on from one of the hollow's is that wall, under its name.
            // The face a kept wall is left with is the leaning face's own, moved in.
            val inside = hollow.faces.map { it.name }.toSet() - kept.keys
            Body(
                opened.faces.map { face ->
                    val wall = kept[face.name] ?: face.origins.filter { it in inside }.minOrNull()
                    if (face.name in inside || wall == null) face else Face(face.surface, face.forward, face.loops, wall, face.origins)
                },
            )
        }
}
