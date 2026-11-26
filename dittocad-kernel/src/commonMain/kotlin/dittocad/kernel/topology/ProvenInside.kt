package dittocad.kernel.topology

import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3

/**
 * Whether [p] is proven to lie inside this solid, further than the tolerance from its boundary: false where it is not, and
 * where the kernel could not tell, so nothing is proven of it.
 */
fun Body.provenInside(p: Vec3, tolerance: Tolerance): Boolean = try {
    locate(p, tolerance) == Containment.INSIDE
} catch (_: FailureException) {
    false
}
