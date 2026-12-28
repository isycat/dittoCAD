package dittocad.kernel.check

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.RimChanges
import dittocad.kernel.topology.holds
import kotlin.math.abs

// A radial change of coordinates preserves a closed shell if the wall sweeps past no other face.
internal class RimSweep(private val before: Body, private val moved: Body, private val tolerance: Tolerance) {
    private val fit = minOf(tolerance.linear, Tolerance.DEFAULT.linear)
    private val margin = tolerance.linear + before.fit + fit

    fun clear(rims: RimChanges): Boolean {
        val wall = rims.before.keys.singleOrNull { it.surface is Cylinder } ?: return false
        val old = rims.before.getValue(wall)
        val start = old.surface as? Cylinder ?: return false
        val end = wall.surface as Cylinder
        val caps = rims.before.keys - wall
        val valid = start.frame == end.frame && minOf(start.radius, end.radius) > tolerance.linear
        val same = caps.size == 2 && wall.loops.size == caps.size && wall.forward == old.forward
        return valid && same && caps.all { unchangedSupport(it, rims) } &&
            distinctEnds(rims, wall, caps) && clearOfOthers(rims, old, wall, start, end)
    }

    private fun distinctEnds(rims: RimChanges, wall: Face, caps: Set<Face>): Boolean {
        val old = rims.before.getValue(wall)
        val start = old.surface as Cylinder
        val ends = caps.mapNotNull { cap ->
            val index = rims.changed.getValue(cap).singleOrNull() ?: return@mapNotNull null
            val was = rims.before.getValue(cap)
            val then = rim(before, old, was, index, start)
            val now = rim(moved, wall, cap, index, wall.surface as Cylinder)
            now?.frame?.takeIf { it == then?.frame }?.origin
        }
        return ends.size == 2 && abs((ends.first() - ends.last()) dot start.frame.z) > margin
    }

    private fun clearOfOthers(rims: RimChanges, old: Face, wall: Face, start: Cylinder, end: Cylinder): Boolean {
        val sweep = old.bounds.union(wall.bounds)
        val near = before.faceLevelsHeld.value.where({ within(it, sweep, start, end) }, before::holds)
        CheckWork.rimFaces += near.size
        return near.all { it in rims.before.values || encloses(it, start, end) }
    }

    private fun encloses(face: Face, start: Cylinder, end: Cylinder): Boolean {
        val other = face.surface as? Cylinder ?: return false
        if (other.frame.z != start.frame.z && other.frame.z != -start.frame.z) return false
        val distance = start.frame.offAxis(other.frame.origin)
        return distance + maxOf(start.radius, end.radius) + margin < other.radius
    }

    private fun unchangedSupport(cap: Face, rims: RimChanges): Boolean {
        val old = rims.before.getValue(cap)
        return cap.surface is Plane && cap.surface === old.surface && cap.forward == old.forward
    }

    private fun rim(body: Body, wall: Face, cap: Face, index: Int, cylinder: Cylinder): Circle? {
        val use = cap.loops[index].coedges.singleOrNull() ?: return null
        val edge = use.edge
        val circle = edge.curve as? Circle ?: return null
        val plane = cap.surface as Plane
        CheckWork.boundaryReads++
        val complete = edge.isClosed && edge.endGap <= fit && edge.end - edge.start == circle.period
        val aligned = circle.radius == cylinder.radius && circle.frame.z == cylinder.frame.z
        val centred = cylinder.frame.offAxis(circle.frame.origin) <= fit && abs(plane.signedDistance(circle.frame.origin)) <= fit
        val normal = plane.frame.z == cylinder.frame.z || plane.frame.z == -cylinder.frame.z
        val section = complete && aligned && centred
        return circle.takeIf { section && normal && paired(body, edge, wall, cap) }
    }

    private fun paired(body: Body, edge: Edge, wall: Face, cap: Face): Boolean {
        val uses = body.usesOf[edge] ?: return false
        CheckWork.boundaryReads += uses.size
        return uses.size == 2 && uses.first().second.forward != uses.last().second.forward &&
            uses.any { it.first === wall } && uses.any { it.first === cap }
    }

    // The distance from the axis is convex, and changes by at most the distance walked.
    private fun within(box: Aabb, sweep: Aabb, start: Cylinder, end: Cylinder): Boolean {
        if (!box.overlaps(sweep, margin)) return false
        val outer = maxOf(start.radius, end.radius)
        val inner = minOf(start.radius, end.radius)
        val centre = box.center
        val corners = box.corners
        return start.frame.offAxis(centre) <= outer + margin + corners.maxOf { it.distanceTo(centre) } &&
            corners.any { start.frame.offAxis(it) >= inner - margin }
    }
}
