package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesCalledAny

/** Shells whose walls grow outward from a body, the body their hollow; the walls of [Shells] go inward. */
object OutwardShells {
    /**
     * The walls [thickness] thick grown outward round [body], which is cut from them as their hollow: every face moved
     * out by the thickness, the faces round each meeting anew, but the flat faces among [open], which stay where they
     * are so the hollow opens through them flush with the walls' ends, and the curved ones, which move in so the hollow
     * reaches out through them. The body's own faces are the hollow's; the walls' outside is named after [name] and the
     * faces it lies over.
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
            val flat = body.facesCalledAny(open).filter { it.surface is Plane }.map { it.name }.toSet()
            val move = OffsetMove(
                { face ->
                    when (face.name) {
                        in flat -> 0.0
                        in open -> -thickness
                        else -> thickness
                    }
                },
                tolerance,
                true,
            )
            val outside = Resurfacing(body, move, tolerance, { FaceName("$name.${it.value}") }).result()
            Booleans.subtract(outside, body, tolerance).orFail()
        }
}
