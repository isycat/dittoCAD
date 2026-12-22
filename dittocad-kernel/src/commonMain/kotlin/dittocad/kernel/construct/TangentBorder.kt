package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.clamped
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.sideAlongU
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.sign

internal class TangentBorder(private val wall: Plane, private val flank: Plane, private val old: Circle, private val fit: Tolerance) {
    fun on(spline: BSplineSurface, seam: Edge): BSplineCurve? {
        val surface = spline.clamped()
        val ends = listOf(seam.startVertex.position, seam.endVertex.position)
        return along(surface, ends) ?: along(surface.transposed(), ends)
    }

    // The border and its first transverse derivative lie in the plane over every span.
    private fun along(surface: BSplineSurface, ends: List<Vec3>): BSplineCurve? = listOf(true, false).firstNotNullOfOrNull { start ->
        val flat = surface.net.all { row ->
            val pair = if (start) row.take(2) else row.takeLast(2)
            pair.all { abs(flank.signedDistance(it)) <= Tolerance.DEFAULT.linear }
        }
        if (!flat) return@firstNotNullOfOrNull null
        surface.sideAlongU(start).takeIf { side -> ends.all { side.point(side.parameter(it)).distanceTo(it) <= fit.linear } }
    }

    fun at(side: BSplineCurve, foot: Vec3, toe: Vec3, size: Double): RimSection.Contact? {
        val from = old.frame.origin
        val across = flank.frame.z * sign(flank.signedDistance(from))
        val up = wall.frame.z * sign(wall.signedDistance(from))
        val axis = across cross up
        val fits = (from - across * old.radius).distanceTo(foot) <= fit.linear && (from - up * old.radius).distanceTo(toe) <= fit.linear
        if (!fits || axis.length <= fit.angular || size <= fit.linear) return null
        val p = side.crossing(wall, (up - across) * size) ?: return null
        val centre = p + across * size
        val normal = if ((axis dot old.frame.z) > 0.0) axis else -axis
        return RimSection.Contact(Circle(Frame.fromZ(centre, normal), size), p, centre - up * size)
    }

    // One sign change of the weighted control heights bounds the number of roots by one.
    private fun BSplineCurve.crossing(plane: Plane, shift: Vec3): Vec3? {
        val cut = plane.copy(frame = plane.frame.copy(origin = plane.frame.origin + shift))
        val heights = points.map(cut::signedDistance)
        val signs = heights.filter { it != 0.0 }.map { sign(it) }
        if (heights.first() * heights.last() >= 0.0 || signs.zipWithNext().count { (a, b) -> a != b } != 1) return null
        val t = monotoneRoot(OfNumber { cut.signedDistance(point(it)) }, from, to)
        return point(t).takeIf { abs(cut.signedDistance(it)) <= Tolerance.DEFAULT.linear }
    }
}
