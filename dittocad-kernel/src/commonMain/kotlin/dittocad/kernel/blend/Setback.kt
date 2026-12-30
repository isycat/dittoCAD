package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.max

/**
 * Work counted by [Setback], read between two points of one thread's work.
 */
internal object SetbackWork {
    /** How many times a B-spline face was extended past its borders to solve a setback contact. */
    var extensions: Long = 0L
        internal set
}

/** Where a chamfer's sides lie on the faces beside its edge, found within [fit]. */
internal class Setback(private val fit: Tolerance) {
    private val newtonSteps = 8
    private val extended = LinkedHashMap<Pair<Face, Double>, Surface>()

    /**
     * Point on [face]'s surface, run on past its borders ([ranOn]), at exact distance [dist] from [p] along [into] in the
     * plane normal to [travel]; on one of the faces [onward] that [face] runs on into where it has passed over to that one.
     */
    fun at(face: Face, p: Vec3, travel: Vec3, into: Vec3, dist: Double, onward: List<Face> = emptyList()): Vec3 {
        val fallback = p + into * dist
        val foot = if (face.surface is Plane) fallback else solved(face, p, travel, fallback, dist) ?: fallback
        if (onward.isEmpty() || face.locate(foot, fit) != Containment.OUTSIDE) return foot
        return onward.firstNotNullOfOrNull { next ->
            solved(next, p, travel, fallback, dist)?.takeIf { next.locate(it, fit) != Containment.OUTSIDE }
        } ?: foot
    }

    private fun solved(face: Face, p: Vec3, travel: Vec3, seed: Vec3, dist: Double): Vec3? {
        val surface = ranOn(face, dist)
        val solved = iterateNewtonOffset(surface, seed, p, travel, dist) ?: return null
        val errS = surface.point(surface.parameters(solved)).distanceTo(solved)
        val errT = abs((solved - p) dot travel)
        val errD = abs(solved.distanceTo(p) - dist)
        val limit = fit.linear * 2 * 2
        return solved.takeIf { errS <= limit && errT <= limit && errD <= limit }
    }

    /**
     * [face]'s surface, a B-spline run on past its borders ([runOnPastBorders]) as far as a point [dist] from its edge
     * can lie past them: where the face is narrower than the chamfer's distance, the point is found on the surface carried
     * on, as at every other point along the edge, and not on a straight line from the edge, a step between the two that the
     * rails' fit would follow down to the smallest spans.
     */
    private fun ranOn(face: Face, dist: Double): Surface {
        val bspline = face.surface as? BSplineSurface ?: return face.surface
        return extended.getOrPut(face to dist) {
            SetbackWork.extensions += 1
            bspline.runOnPastBorders(dist * 2, fit)
        }
    }

    private fun iterateNewtonOffset(surface: Surface, seed: Vec3, p: Vec3, travel: Vec3, dist: Double): Vec3? {
        var q = seed
        repeat(newtonSteps) {
            val next = newtonOffsetStep(surface, q, p, travel, dist) ?: return null
            if (next.second) return next.first
            q = next.first
        }
        return q
    }

    private fun newtonOffsetStep(surface: Surface, q: Vec3, p: Vec3, travel: Vec3, dist: Double): Pair<Vec3, Boolean>? {
        val uv = surface.parameters(q)
        val ns = surface.normal(uv)
        val f1 = (q - surface.point(uv)) dot ns
        val f2 = (q - p) dot travel
        val diff = q - p
        val r = diff.length
        if (r <= fit.linear) return null
        val u = diff / r
        val f3 = r - dist
        val c1 = travel cross u
        val det = ns dot c1
        return when {
            abs(f1) <= fit.linear && abs(f2) <= fit.linear && abs(f3) <= fit.linear -> q to true
            abs(det) <= fit.angular -> null
            else -> (q - (c1 * f1 + (u cross ns) * f2 + (ns cross travel) * f3) / det) to false
        }
    }
}

/** Whether both the chamfer's sides lie on the solid's skin, their whole distance from its edge, all along it, or past one of [stops]. */
internal fun CarriedChamferContext.liesOnTheSkin(stops: List<Face> = emptyList()): Boolean {
    val within = fit.copy(linear = max(fit.linear, body.fit))
    val steps = listOf(0.0, 0.125, 0.25, 0.375, 0.5, 0.625, 0.75, 0.875, 1.0)
    return steps.all { step ->
        val t = edge.start + (edge.end - edge.start) * step
        val p = edge.curve.point(t)
        val travel = edge.curve.derivative(t).normalized()
        val sides = listOf(Triple(first, first.normalAt(p) cross travel, d1), Triple(second, travel cross second.normalAt(p), d2))
        sides.all { (face, into, distance) ->
            val foot = into.takeIf { it.length > fit.angular }?.let { way ->
                setback.at(face, p, travel, way.normalized(), distance, onward.getValue(face))
            }
            foot != null && (
                stops.any { it.isPassedBy(foot, within.linear) } ||
                    (abs(face.surface.signedDistance(foot)) <= within.linear && face.locate(foot, within) != Containment.OUTSIDE) ||
                    body.locate(foot, within) == Containment.BOUNDARY
                )
        }
    }
}

/** Whether [p] lies on the body's side of this face's surface, carried on, by more than [within]. */
internal fun Face.isPassedBy(p: Vec3, within: Double): Boolean = surface.signedDistance(p) * (if (forward) 1.0 else -1.0) < -within
