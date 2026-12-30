package dittocad.kernel.construct

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.slab
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.anyFaceMeeting
import dittocad.kernel.topology.box
import dittocad.kernel.topology.closelyBoxed
import dittocad.kernel.topology.isWhole
import dittocad.kernel.topology.turnsAlong

// A wall can pass all the way through a hollow without crossing an edge in the result.
internal fun clearForRefit(full: Body, result: Body, names: Set<FaceName>, tolerance: Tolerance): Boolean =
    clearForRefit(full, result, names, tolerance, null)

internal fun clearForRefit(full: Body, result: Body, names: Set<FaceName>, tolerance: Tolerance, rolling: RollingContacts?): Boolean =
    full.clearForRefit(result, names, tolerance, rolling, null)

internal fun Body.clearForRefit(
    result: Body,
    names: Set<FaceName>,
    tolerance: Tolerance,
    rolling: RollingContacts?,
    misses: ((Face, Edge) -> Boolean)?,
): Boolean = names.all { name ->
    val was = facesCalled(name).single()
    val now = result.facesCalled(name).single()
    val sweep = FaceSweep(was, now, tolerance, rolling, misses)
    val beside = facesBeside(was)
    !anyFaceMeeting(sweep.box, tolerance.linear) { other ->
        MoveWork.surfacesRead++
        other !== was && other !in beside && sweep.crosses(other)
    }
}

private class FaceSweep(
    private val was: Face,
    private val now: Face,
    private val tolerance: Tolerance,
    private val rolling: RollingContacts?,
    private val misses: ((Face, Edge) -> Boolean)?,
) {
    val box = was.box.union(now.box)
    private val fit = tolerance.linear
    private val before = was.surface
    private val after = now.surface
    private val sign = if (was.forward == now.forward) 1.0 else -1.0
    private val axes = listOfNotNull((before as? Plane)?.frame?.z, (after as? Plane)?.frame?.z).distinct()

    fun crosses(face: Face): Boolean = face.isWhole ||
        face.edgeTree.overlapping(box, fit).any {
            val edge = face.edges[it]
            crosses(edge) && rolling?.holds(was, now, edge) != true && misses?.invoke(face, edge) != true
        } ||
        (face.closelyBoxed && axes.any { face.turnsAlong(it, fit, tolerance).any(::crossed) })

    private fun crosses(edge: Edge): Boolean {
        MoveWork.edgesRead++
        if (crossed(edge.startVertex.position) || crossed(edge.endVertex.position) || crossed(edge.midpoint)) return true
        if (edge.curve is Line) return crossesSegment(edge.startVertex.position, edge.endVertex.position)
        return axes.any { axis -> edge.extremes(axis).any { crossed(edge.curve.point(it)) } }
    }

    // Clip the segment before asking which side it lies on. Its ends and middle may all be outside.
    private fun crossesSegment(a: Vec3, b: Vec3): Boolean {
        val d = b - a
        val bounds = box.grown(fit)
        fun limit(enter: Boolean): Double {
            val x = slab(a.x, d.x, bounds.minX, bounds.maxX, enter)
            val y = slab(a.y, d.y, bounds.minY, bounds.maxY, enter)
            val z = slab(a.z, d.z, bounds.minZ, bounds.maxZ, enter)
            return if (enter) maxOf(0.0, x, y, z) else minOf(1.0, x, y, z)
        }
        val low = limit(true)
        val high = limit(false)
        if (low > high) return false
        val start = a + d * low
        val end = a + d * high
        if (before !is Plane || after !is Plane) return crossed(start) || crossed(end) || crossed((start + end) / 2.0)
        val first = before.signedDistance(start)
        val last = before.signedDistance(end)
        val next = after.signedDistance(start) * sign
        val other = after.signedDistance(end) * sign
        return (maxOf(first, last) > fit && minOf(next, other) <= fit) ||
            (minOf(first, last) < -fit && maxOf(next, other) >= -fit)
    }

    private fun crossed(p: Vec3): Boolean {
        if (!box.contains(p, fit)) return false
        val start = before.signedDistance(p)
        val end = after.signedDistance(p) * sign
        return (start > fit && end <= fit) || (start < -fit && end >= -fit)
    }
}
