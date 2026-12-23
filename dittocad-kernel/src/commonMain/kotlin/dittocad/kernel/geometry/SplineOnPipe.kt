package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.ulp

/** Every point of this spline is within [fit] of the tube on the chosen closed branch of two crossed cylinders. */
internal fun BSplineSurface.followsPipe(
    spine: Curve,
    guide: Cylinder,
    track: Cylinder,
    radius: Double,
    fit: Tolerance,
    enlarged: Double = radius,
): Boolean {
    if (weights != null || spine !is IntersectionCurve || spine.period == null) return false
    val matches = (spine.first == guide && spine.second == track) || (spine.first == track && spine.second == guide)
    val across = guide.frame.z cross track.frame.z
    if (!matches || across.length <= fit.angular || radius <= fit.linear) return false
    val side = across.normalized()
    val apart = abs((guide.frame.origin - track.frame.origin) dot side)
    // Each line of the guide must cut the track twice, on distinct closed branches.
    val reach = (apart + guide.radius) / track.radius
    // The track normal's component along the guide axis bounds the sine between normals from below.
    val sine = across.length * sqrt(1.0 - reach * reach)
    // Each coefficient of the offset along the two normals is at most its length divided by their sine.
    val k = 1.0 - (maxOf(radius, enlarged) + fit.linear) * (1.0 / guide.radius + 1.0 / track.radius) / sine
    if (!k.isFinite() || k <= 0.0) return false
    val proof = TubeDistance(spine, guide, track, radius, fit.linear, k)
    return spans.isNotEmpty() && spans.all(proof::holds)
}

// For every chord h, each cylinder gives 2 n·h = −|h transverse to its axis|² / R.
private class TubeDistance(
    private val spine: IntersectionCurve,
    private val guide: Cylinder,
    private val track: Cylinder,
    private val radius: Double,
    private val within: Double,
    private val k: Double,
) {
    private val across = (guide.frame.z cross track.frame.z).normalized()
    private val originScale = maxOf(guide.frame.origin.largestComponent, track.frame.origin.largestComponent)
    private val up = track.frame.z cross across
    private val branch = sign((spine.point(0.0) - track.frame.origin) dot up)

    // The trace chooses a guide line. Its exact root on the chosen branch supplies a centre on both cylinders.
    private fun centre(point: Vec3): Vec3 {
        val foot = spine.point(spine.parameter(point))
        val start = guide.frame.origin + guide.gradient(foot) * guide.radius
        val from = start - track.frame.origin
        val sideways = from dot across
        val height = branch * sqrt(track.radius * track.radius - sideways * sideways)
        return start + guide.frame.z * ((height - (from dot up)) / (guide.frame.z dot up))
    }

    fun holds(patch: SpanPatch): Boolean {
        stillWanted()
        val span = patch.span
        val point = patch.point(span.middleU, span.middleV)
        val centre = centre(point)
        if (!centre.isFinite || abs(centre.distanceTo(point) - radius) > within) return false
        val scale = maxOf(centre.largestComponent, originScale, track.radius)
        val room = within - 64 * scale.ulp
        return room > 0.0 && bounded(patch, centre, room)
    }

    private fun bounded(patch: SpanPatch, centre: Vec3, room: Double): Boolean {
        val span = patch.span
        val tangent = (guide.gradient(centre) cross track.gradient(centre)).normalized()
        val offset = patch.offsetFrom(centre)
        val along = offset.most(tangent)
        // Completing the square in k|h|² − 2(x·t)(h·t) bounds how much closer any other centre can lie.
        val loss = along * along / k
        val low = (radius - room) * (radius - room)
        val high = (radius + room) * (radius + room)
        val fits = loss <= high - low && offset.dot(offset).c.all { it in (low + loss)..high }
        if (fits && offset.facesCentre(along)) return true
        val axis = tangent.takeIf { loss > radius * radius - low }
        val du = offset.derivative(true, 1.0).most(axis)
        val dv = offset.derivative(false, 1.0).most(axis)
        if (maxOf(du, dv) <= Tolerance.DEFAULT.linear) return false
        val (left, right) = patch.halved(du >= dv)
        return left.span != span && right.span != span && holds(left) && holds(right)
    }

    // Every nearer centre lies within 2|x·t|/k of the chosen one. The natural normal points toward all of them.
    private fun BernsteinPatch.facesCentre(along: Double): Boolean {
        val normal = derivative(true, 1.0).crossPatch(derivative(false, 1.0))
        val margin = normal.most() * (2 * along / k)
        return normal.dot(this).c.all { it < -margin }
    }
}

internal fun BSplineSurface.facesAwayFrom(axis: Cylinder): Boolean = weights == null && spans.isNotEmpty() && spans.all { piece ->
    val points = piece.offsetFrom(axis.frame.origin)
    val normal = points.derivative(true, 1.0).crossPatch(points.derivative(false, 1.0))
    val radial = piece.offsetFrom(axis.frame.origin, axis.frame.z)
    normal.dot(radial).c.all { it > 0.0 }
}

private fun SpanPatch.offsetFrom(centre: Vec3, axis: Vec3? = null): BernsteinPatch {
    val axes = TraceNumbers.AXES
    val coordinates = DoubleArray((degreeU + 1) * (degreeV + 1) * axes)
    for (i in 0..degreeU) {
        for (j in 0..degreeV) {
            val offset = controlPoint(i, j) - centre
            val p = if (axis == null) offset else offset - axis * (axis dot offset)
            val index = (i * (degreeV + 1) + j) * axes
            coordinates[index] = p.x
            coordinates[index + 1] = p.y
            coordinates[index + 2] = p.z
        }
    }
    return BernsteinPatch(degreeU, degreeV, axes, coordinates)
}
