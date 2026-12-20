package dittocad.kernel.construct

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import kotlin.math.abs

internal class RoundContacts(private val move: OffsetMove, private val fit: Tolerance) : SurfaceMove by move {
    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? {
        val carried = move.cornerCarried(faces, p)
        val triple = faces.size == 3
        if (carried != null || !triple) return carried
        val ring = faces.singleOrNull { !it.forward && it.surface is Torus }?.let(move::surfaceOf) as? Torus
        val shaft = faces.singleOrNull { it.forward && it.surface is Cylinder }?.let(move::surfaceOf) as? Cylinder
        val cove = faces.singleOrNull { !it.forward && it.surface is Cylinder }?.let(move::surfaceOf) as? Cylinder
        return if (ring == null || shaft == null || cove == null) null else ring.commonContact(shaft, cove, fit)
    }
}

// The torus touches the shaft along a circle. The cove touches it along a generator through the same point.
internal fun Torus.commonContact(shaft: Cylinder, cove: Cylinder, fit: Tolerance): Vec3? {
    val axis = frame.z
    val aligned = (axis cross shaft.frame.z).length <= fit.angular && (axis cross cove.frame.z).length <= fit.angular
    val centered = ((frame.origin - shaft.frame.origin) cross axis).length <= fit.linear
    val touching = abs(shaft.radius + minor - major) <= fit.linear && abs(cove.radius - minor) <= fit.linear
    if (!aligned || !centered || !touching) return null
    val offset = cove.frame.origin - frame.origin
    val radial = offset - axis * (axis dot offset)
    if (radial.length <= fit.linear || abs(radial.length - major) > fit.linear) return null
    return frame.origin + radial.normalized() * shaft.radius
}
