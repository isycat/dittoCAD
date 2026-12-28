package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.concurrent.Volatile
import kotlin.math.abs

internal fun Pipe.normalSections(plane: Plane, fit: Tolerance, region: Aabb?): SurfaceIntersection.Curves? {
    if (varies) return null
    val normal = plane.frame.z
    val rings = when (val path = spine) {
        is Line -> {
            val axis = path.direction
            axis.takeIf { (it cross normal).length <= fit.angular }?.let {
                val centre = path.point(-plane.signedDistance(path.origin) / (axis dot normal))
                listOf(Frame.fromZ(centre, axis))
            }
        }
        is Circle -> path.sections(normal, radius, fit)
        is Ellipse -> path.sections(normal, radius, fit)
        is IntersectionCurve -> region?.let { PipeSection(path, radius, plane, fit).across(it)?.let(::listOf) }
        else -> null
    } ?: return null
    return rings.onPlane(plane, radius, fit, region)
}

private fun List<Frame>.onPlane(plane: Plane, radius: Double, fit: Tolerance, region: Aabb?): SurfaceIntersection.Curves? {
    val square = all {
        val tilt = (it.z cross plane.frame.z).length
        tilt <= fit.angular && abs(plane.signedDistance(it.origin)) + radius * tilt <= fit.linear
    }
    val local = filter { region == null || region.contains(it.origin, radius + fit.linear) }
    return if (square) SurfaceIntersection.Curves(local.map { Circle(it, radius) }) else null
}

private fun Circle.sections(normal: Vec3, size: Double, fit: Tolerance): List<Frame>? {
    val across = frame.z cross normal
    if (size >= radius || abs(frame.z dot normal) > fit.angular) return null
    val side = across.normalized()
    return listOf(side, -side).map { Frame(frame.origin + it * radius, it, frame.z) }
}

// Below the least radius of curvature, moving along an ellipse's normal keeps the signs of both coordinates.
private fun Ellipse.sections(normal: Vec3, radius: Double, fit: Tolerance): List<Frame>? {
    val small = minOf(major, minor)
    if (radius * maxOf(major, minor) >= small * small) return null
    val across = when {
        (normal cross frame.x).length <= fit.angular -> frame.y * minor
        (normal cross frame.y).length <= fit.angular -> frame.x * major
        else -> return null
    }
    return listOf(across, -across).map { Frame(frame.origin + it, it.normalized(), frame.z) }
}

internal object PipeSectionWork {
    @Volatile
    var pieces = 0L
        private set

    fun read(count: Int) {
        pieces += count
    }
}

private class PipeSection(
    private val spine: IntersectionCurve,
    private val radius: Double,
    private val plane: Plane,
    private val fit: Tolerance,
) {
    private val trace = spine.trace
    private val normal = plane.frame.z

    fun across(box: Aabb): Frame? {
        val projected = box.center - normal * plane.signedDistance(box.center)
        val at = spine.parameter(projected)
        val centre = spine.point(at)
        if (abs(plane.signedDistance(centre)) > fit.linear) return null
        val axis = spine.derivative(at).normalized()
        if ((axis cross normal).length > fit.angular) return null
        val way = if ((axis dot normal) > 0.0) normal else -normal
        return if (onlyRing(box, at, way)) Frame.fromZ(centre, axis) else null
    }

    private fun onlyRing(box: Aabb, at: Double, way: Vec3): Boolean {
        val near = trace.chords.overlapping(box, radius + trace.errorBound + fit.linear).toSet()
        PipeSectionWork.read(near.size)
        return trace.locate(at).second.index in near && oneRun(near) && endsClear(box, near) && near.all { crosses(trace.pieces[it], way) }
    }

    // The centre advances faster than the ring's reach along the plane normal can change (at most radius times curvature).
    private fun crosses(piece: TracePiece, way: Vec3): Boolean = (piece.start.tangent dot way) - piece.bend > radius * piece.curvature

    private fun oneRun(near: Set<Int>): Boolean = near.count { i ->
        val before = if (i == 0 && trace.closed) trace.pieces.lastIndex else i - 1
        before !in near
    } == 1

    // An open end continues as a cylinder. Its ray must either continue the same run or be too far to reach the box.
    private fun endsClear(box: Aabb, near: Set<Int>): Boolean = trace.closed ||
        (
            (0 in near || clear(box, 0, -trace.tangents.first())) &&
                (trace.pieces.lastIndex in near || clear(box, trace.points.lastIndex, trace.tangents.last()))
            )

    private fun clear(box: Aabb, index: Int, way: Vec3): Boolean {
        val off = box.center - trace.points[index]
        return (off - way * maxOf(0.0, off dot way)).length > box.size.length / 2 + radius + fit.linear
    }
}
