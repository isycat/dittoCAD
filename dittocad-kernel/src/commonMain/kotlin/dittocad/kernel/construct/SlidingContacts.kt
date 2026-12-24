package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.runsAlong
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.over
import kotlin.math.abs

internal class SlidingContacts(private val body: Body, private val face: Face, private val asked: Tolerance) {
    private val tolerance = asked.over(body)
    private val normal = face.normalAt(face.edges.first().midpoint)

    private val reach = body.bounds.size.length

    fun moved(by: Vec3, going: () -> Boolean): Body? {
        val distance = normal dot by
        if ((by - normal * distance).length > tolerance.linear) return null
        val shifts = shifts(distance, going)?.takeIf { it.isNotEmpty() } ?: return null
        val plane = shifts.values.distinct().singleOrNull() ?: ShiftMove(setOf(face.name), by, tolerance, reach)
        return outcomeOf { Resurfacing(body, ContactMove(plane, shifts), asked, going = going).result() }.orNull()
    }

    private fun shifts(distance: Double, going: () -> Boolean): Map<Face, ShiftMove>? {
        val shifts = mutableMapOf<Face, ShiftMove>()
        for (start in touching(face)) {
            if (start in shifts) continue
            if (start.surface is Plane) return null
            val patch = connected(start, going)
            val direction = direction(patch.fixed) ?: return null
            val shift = direction * (distance / (normal dot direction))
            val moving = patch.curved.filterNot { it.surface.runsAlong(direction * reach, tolerance, it.edges.first().midpoint) }
            val move = ShiftMove(moving.mapTo(mutableSetOf(face.name)) { it.name }, shift, tolerance, reach)
            patch.curved.forEach { shifts[it] = move }
        }
        return shifts
    }

    private fun touching(from: Face): List<Face> = from.edges.mapNotNull { edge ->
        body.facesOn(edge).singleOrNull { it !== from }?.takeIf { smoothAlong(edge, from, it, tolerance) }
    }

    private class Patch(val curved: Set<Face>, val fixed: Set<Face>)

    private fun connected(start: Face, going: () -> Boolean): Patch {
        val curved = linkedSetOf(start)
        val pending = ArrayDeque(listOf(start))
        val fixed = linkedSetOf<Face>()
        while (pending.isNotEmpty()) {
            whileWanted(going)
            for (next in touching(pending.removeFirst())) {
                when {
                    next === face -> Unit
                    next.surface is Plane -> fixed += next
                    curved.add(next) -> pending.addLast(next)
                }
            }
        }
        return Patch(curved, fixed)
    }

    // Only the normal component is shared by the separate contacts on the picked plane.
    private fun direction(fixed: Set<Face>): Vec3? {
        val normals = fixed.map { it.normalAt(it.edges.first().midpoint) }
        val first = normals.firstOrNull() ?: return normal
        val axis = normals.map { first cross it }.maxBy { it.length }
        val free = if (axis.length > tolerance.angular) axis else normal - first * (normal dot first)
        val unit = free.takeIf { it.length > tolerance.angular }?.normalized() ?: return null
        return unit.takeIf { abs(normal dot unit) > tolerance.angular && normals.all { abs(it dot unit) <= tolerance.angular } }
    }
}

private class ContactMove(private val plane: ShiftMove, private val shifts: Map<Face, ShiftMove>) : SurfaceMove by plane {
    override fun surfaceOf(face: Face) = (shifts[face] ?: plane).surfaceOf(face)

    override fun distanceOf(face: Face) = (shifts[face] ?: plane).distanceOf(face)

    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? =
        (faces.firstNotNullOfOrNull(shifts::get) ?: plane).cornerCarried(faces, p)

    override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? =
        if (shifts[a] != null && shifts[b] != null && shifts[a] !== shifts[b]) null else move(a, b).curveCarried(edge, a, b)

    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3): Curve? = move(a, b).smooth(edge, a, b, start, end)

    private fun move(a: Face, b: Face): ShiftMove = shifts[a] ?: shifts[b] ?: plane
}
