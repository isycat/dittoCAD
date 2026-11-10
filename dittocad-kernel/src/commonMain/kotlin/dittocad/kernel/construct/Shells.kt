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
import dittocad.kernel.topology.FaceName
import kotlin.math.PI

/** Bodies made from others by moving their faces: offsets, shells and drafts. */
object Shells {
    /**
     * [body] with every face moved [distance] along its outward normal, out for a positive distance and in for a
     * negative one, its faces keeping their names. The offset keeps the body's topology: one that would close faces up
     * or turn them inside out is not built yet.
     */
    fun offset(body: Body, distance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Outcome<Body> =
        outcomeOf { Resurfacing(body, OffsetMove({ distance }, tolerance), tolerance).result() }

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
     * [body] hollowed to walls [thickness] thick: what lies within [thickness] of its outside kept, the rest cut away,
     * and the faces named [open] taken off so the hollow opens there. The hollow's faces are named after [name] and the
     * faces they lie behind.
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
            // The faces to open move out as the rest move in, so the hollow reaches through them.
            val move = OffsetMove({ face -> if (face.name in open) thickness else -thickness }, tolerance)
            val hollow = Resurfacing(body, move, tolerance) {
                FaceName("$name.${it.value}")
            }.result()
            when (val cut = Booleans.subtract(body, hollow, tolerance)) {
                is Outcome.Done -> cut.value
                is Outcome.Failed -> throw FailureException(cut.failure)
            }
        }
}
