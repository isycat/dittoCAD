package dittocad.kernel.boolean

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.facesHoldingMeeting
import kotlin.math.abs

// The open pin is connected. With no boundary inside, the inward bore wall puts all of it outside the holder.
fun touchAtBore(one: Body, oneAt: Transform, other: Body, otherAt: Transform): Boolean =
    fittedPin(one, oneAt, other, otherAt) || fittedPin(other, otherAt, one, oneAt)

internal fun fittedPin(pin: Body, at: Transform, holder: Body, heldAt: Transform, visited: () -> Unit = {}): Boolean {
    // The side and its two caps.
    if (pin.faces.size != 1 + 2) return false
    return seatedIn(holder, pin, if (at == heldAt) Transform.IDENTITY else heldAt.inverse() after at, visited)
}

private fun seatedIn(holder: Body, pin: Body, into: Transform, visited: () -> Unit): Boolean {
    val side = pin.faces.singleOrNull { it.forward && it.surface is Cylinder } ?: return false
    val wall = PinWall.of(side, into) ?: return false
    val span = wall.ends(side, into) ?: return false
    if (pin.faces.any { it !== side && !wall.cappedBy(it, into, span) }) return false
    val box = wall.box(span)
    return holder.facesHoldingMeeting(box, 0.0).fold(false) { seated, face ->
        if (!face.extent.overlaps(box, 0.0)) return@fold seated
        visited()
        if (!wall.clearOf(face, span)) return false
        seated || wall.seatedIn(face, span)
    }
}

private class PinSpan(val low: Double, val high: Double)

private class PinWall(val axis: Vec3, val origin: Vec3, val radius: Double) {
    fun box(span: PinSpan): Aabb {
        val foot = origin - axis * (origin dot axis)
        val reach = Vec3(radius, radius, radius) - axis * radius
        return Aabb(foot + axis * span.low - reach, foot + axis * span.high + reach)
    }

    private fun parallel(v: Vec3): Boolean = (axis cross v).largestComponent == 0.0

    private fun coaxial(wall: Cylinder): Boolean = parallel(wall.frame.z) && parallel(wall.frame.origin - origin)

    fun cappedBy(face: Face, into: Transform, span: PinSpan): Boolean {
        val surface = face.surface as? Plane ?: return false
        val edge = face.loops.singleOrNull()?.coedges?.singleOrNull()?.edge ?: return false
        val level = end(edge, into) ?: return false
        return parallel(into.direction(surface.frame.z)) && (into.point(surface.frame.origin) dot axis) == level &&
            (level == span.low || level == span.high)
    }

    fun clearOf(face: Face, span: PinSpan): Boolean = when (val surface = face.surface) {
        is Cylinder -> coaxial(surface) && surface.radius >= radius
        is Plane -> parallel(surface.frame.z) && (surface.frame.origin dot axis).let { it <= span.low || it >= span.high }
        else -> false
    }

    fun seatedIn(face: Face, span: PinSpan): Boolean {
        val bore = face.surface as? Cylinder ?: return false
        if (face.forward || bore.radius != radius) return false
        val opening = ends(face, Transform.IDENTITY) ?: return false
        return opening.low <= span.low && opening.high >= span.high
    }

    private fun end(edge: Edge, into: Transform): Double? {
        val circle = edge.curve as? Circle ?: return null
        if (!edge.isClosed || abs(edge.end - edge.start) != TWO_PI || circle.radius != radius) return null
        val centre = into.point(circle.frame.origin)
        if (!parallel(into.direction(circle.frame.z)) || !parallel(centre - origin)) return null
        return centre dot axis
    }

    fun ends(face: Face, into: Transform): PinSpan? {
        if (face.loops.size != 2) return null
        val (a, b) = face.loops.map { loop ->
            val edge = loop.coedges.singleOrNull()?.edge ?: return null
            end(edge, into) ?: return null
        }
        return if (a == b) null else PinSpan(minOf(a, b), maxOf(a, b))
    }

    companion object {
        fun of(face: Face, into: Transform): PinWall? {
            val side = face.surface as? Cylinder ?: return null
            val direction = into.direction(side.frame.z)
            val axis = listOf(Vec3.X, Vec3.Y, Vec3.Z).firstOrNull { (it cross direction).largestComponent == 0.0 } ?: return null
            return PinWall(axis, into.point(side.frame.origin), side.radius)
        }
    }
}
