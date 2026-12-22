package dittocad.kernel.construct

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.holds
import kotlin.math.abs

// A circle on two coaxial cones cuts a parallel cylinder twice. Only one root may lie on its original trim.
internal fun trimmedCrossing(faces: List<Face>, hit: Vec3, tolerance: Tolerance, original: (Face) -> Face?): Vec3? {
    val cones = faces.mapNotNull { it.surface as? Cone }.takeIf { it.size == 2 } ?: return null
    val support = faces.singleOrNull { it.surface is Cylinder } ?: return null
    return reflectedHit(cones.first().frame, cones.last().frame, (support.surface as Cylinder).frame, hit, tolerance)
        ?.takeIf { twin -> faces.none { abs(it.surface.signedDistance(twin)) > tolerance.linear } }
        ?.takeIf { twin ->
            val old = original(support)?.takeIf { it.surface == support.surface }
            old != null && !old.holds(hit, tolerance) && old.holds(twin, tolerance)
        }
}

private fun reflectedHit(axis: Frame, other: Frame, end: Frame, hit: Vec3, tolerance: Tolerance): Vec3? {
    if ((axis.z cross other.z).length > tolerance.angular ||
        axis.offAxis(other.origin) > tolerance.linear ||
        (axis.z cross end.z).length > tolerance.angular
    ) {
        return null
    }
    val across = axis.z cross (end.origin - axis.origin)
    if (across.length <= tolerance.linear) return null
    val normal = across.normalized()
    val twin = hit - normal * (2.0 * (normal dot (hit - axis.origin)))
    return twin.takeUnless { it.distanceTo(hit) <= tolerance.linear }
}
