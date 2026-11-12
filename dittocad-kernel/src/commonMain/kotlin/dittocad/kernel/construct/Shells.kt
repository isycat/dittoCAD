package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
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
     * [body] with its face [face] moved [distance] along its outward normal, out for a positive distance and in for a
     * negative one, and only it: the faces round it stretch or shrink to meet it where it now lies, no face is added and
     * none is cut, and every face keeps its name. A move that would close a face up or change how the faces meet is not
     * built yet; [moveRange] says how far the face goes before that.
     */
    fun moveFace(body: Body, face: FaceName, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> = outcomeOf {
        if (body.faces.none { it.name == face }) fail(FailureKind.INVALID_INPUT, "the face $face to move is not a face of the body")
        Resurfacing(body, OffsetMove({ if (it.name == face) distance else 0.0 }, tolerance), tolerance).result()
    }

    /**
     * How far [face] of [body] moves along its outward normal, in and out, as [moveFace] moves it: the stretch round
     * nothing over which every move succeeds, a move counting only where the moved body passes its checks, which
     * [moveFace] already asks. Each way it steps out by a [STEPS]th of the body's size, up to the body's size, then
     * doubles on to [FAR], stops at the first move refused, and halves between that and the last that went to
     * [RESOLUTION] millimetres, a micrometre, finer than any size is written to, then tries the whole micrometre at the
     * limit, which is the range's end where that move goes: at most [STEPS] runs and a few dozen more each way. A way no
     * move is refused up to [FAR] has no end: the body's size is no limit (report 311).
     */
    fun moveRange(body: Body, face: FaceName, tolerance: Tolerance = Tolerance.DEFAULT): ClosedFloatingPointRange<Double> {
        val size = body.bounds.size.length
        fun moves(distance: Double) = moveFace(body, face, distance, tolerance) is Outcome.Done
        fun reach(sign: Double): Double {
            val step = size / STEPS
            val near = (1..STEPS).firstOrNull { !moves(sign * step * it) }?.let { step * (it - 1) to step * it }
            var (good, bad) = near ?: generateSequence(size) { it * 2 }.takeWhile { it <= FAR }.zipWithNext()
                .firstOrNull { (_, next) -> !moves(sign * next) } ?: return sign * Double.POSITIVE_INFINITY
            while (bad - good > RESOLUTION) {
                val middle = (good + bad) / 2
                if (moves(sign * middle)) good = middle else bad = middle
            }
            // The limit itself is often a move that goes, as a face brought to touch a hole: the whole micrometre there is tried.
            val whole = round(bad / RESOLUTION) * RESOLUTION
            return sign * if (whole > good && moves(sign * whole)) whole else good
        }
        return reach(-1.0)..reach(1.0)
    }

    /** What the walls of a shell's opening through a flat face are named after, beside the face. */
    private const val OPENING = "opening"

    private fun <T> made(outcome: Outcome<T>): T = when (outcome) {
        is Outcome.Done -> outcome.value
        is Outcome.Failed -> throw FailureException(outcome.failure)
    }

    // How finely a face's range is stepped out, as a share of its body's size, and found, in millimetres.
    private const val STEPS = 32
    private const val RESOLUTION = 1e-3

    // How far a face's range is looked for beyond its body's size, in millimetres: a kilometre.
    private const val FAR = 1e6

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
            // A flat face to open moves in with the rest, and the hollow is carried out through it by its own outline:
            // the faces beside it may run smoothly into it, as a fillet round it does, and then turn away from where
            // it was. Any other face to open moves out as the rest move in, so the hollow reaches through it.
            val flat = body.faces.filter { it.name in open && Prisms.outline(it) is Outcome.Done }.map { it.name }.toSet()
            val move = OffsetMove({ face -> if (face.name in open && face.name !in flat) thickness else -thickness }, tolerance, true)
            val behind = { face: FaceName -> FaceName("$name.${face.value}") }
            val hollow = Resurfacing(body, move, tolerance, behind).result()
            val opened = flat.fold(made(Booleans.subtract(body, hollow, tolerance))) { cut, face ->
                val floor = hollow.faceNamed(behind(face)) ?: fail(
                    FailureKind.INVALID_INPUT,
                    "walls this thick leave nothing behind $face to open it into",
                    faces = listOf(face),
                    remedy = "use thinner walls",
                )
                val opening = made(Prisms.of(floor, 2 * thickness, "${behind(face).value}.$OPENING", tolerance))
                made(Booleans.subtract(cut, opening, tolerance))
            }
            // An opening's wall that goes on from one of the hollow's is that wall, under its name.
            val walls = hollow.faces.map { it.name }.toSet()
            Body(
                opened.faces.map { face ->
                    val wall = face.origins.filter { it in walls }.minOrNull()
                    if (face.name in walls || wall == null) face else Face(face.surface, face.forward, face.loops, wall, face.origins)
                },
            )
        }
}
