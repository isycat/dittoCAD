package dittocad.kernel.construct

import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import kotlin.math.abs

// A complete sphere or ring can change radius without trimming if its swept box meets no other face.
internal class ClosedSurface(
    private val body: Body,
    private val tolerance: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    fun moved(face: Face, distance: Double): Body? {
        if (face.loops.isNotEmpty() || !distance.isFinite() || abs(distance) <= tolerance.linear) return null
        val by = if (face.forward) distance else -distance
        val fit = tolerance.over(body).linear
        val surface = when (val shape = face.surface) {
            is Sphere -> shape.copy(radius = shape.radius + by).takeIf { it.radius > fit }
            is Torus -> shape.copy(minor = shape.minor + by).takeIf { it.minor > fit && it.major - it.minor > fit }
            else -> null
        } ?: return null
        val next = Face(surface, face.forward, emptyList(), face.name, face.origins)
        val box = face.bounds.union(next.bounds)
        return if (meeting(box, fit).any { it !== face }) null else carriedBody(body, mapOf(face to listOf(next)), emptyList())
    }
}
