package dittocad.kernel.check

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.PLACE_ROUNDING
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Found
import dittocad.kernel.topology.Loop
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs

// Check the retained loops while rebuilding them, including the direction of every edge.
internal class RemadeLoops(private val old: Face, change: (Loop) -> Loop?) {
    private var same = old.loops.size > 1 && old.surface is Plane
    val loops = old.loops.mapIndexedNotNull { index, loop ->
        change(loop).also { if (same && index != 0 && it != loop) same = false }
    }

    fun carryTo(face: Face) {
        if (!same || face.loops !== loops || loops.size != old.loops.size) return
        if (face.surface === old.surface && face.forward == old.forward) face.disks = old.savedDisks()
    }
}

private fun Face.savedDisks(): DiskMeasure = disks ?: DiskMeasure().also { disks = it }

internal fun Face.diskTotals(): Integrals? {
    if (loops.size < 2) return null
    val plane = surface as? Plane ?: return null
    return savedDisks().of(this, plane)
}

// A change of outline leaves each complete disk's area, volume and moments independent of the first vertex.
internal class DiskMeasure {
    @Volatile
    private var kept: Found<Integrals?>? = null

    fun of(face: Face, plane: Plane): Integrals? = (kept ?: Found(sum(face, plane)).also { kept = it }).value

    private fun sum(face: Face, plane: Plane): Integrals? {
        var total = Integrals.ZERO
        for (index in 1 until face.loops.size) {
            val use = face.loops[index].coedges.singleOrNull() ?: return null
            total += disk(use, plane, face.forward) ?: return null
            MeasureWork.disks++
        }
        return total
    }

    private fun disk(use: Coedge, plane: Plane, forward: Boolean): Integrals? {
        val edge = use.edge
        val circle = edge.curve as? Circle ?: return null
        val complete = edge.isClosed && edge.end - edge.start == circle.period && edge.endGap <= BRIDGED
        if (!complete) return null
        return circle.onPlane(plane, use.forward, forward)?.takeIf { it.area > 0.0 }
    }
}

private fun Circle.onPlane(plane: Plane, along: Boolean, forward: Boolean): Integrals? {
    val axis = plane.frame.z
    val direction = frame.z dot axis
    val aligned = abs(direction) == 1.0 && (frame.x dot axis) == 0.0 && (frame.y dot axis) == 0.0
    if (!aligned || ((frame.origin - plane.frame.origin) dot axis) != 0.0) return null
    // Projecting a point onto the plane must leave no strip to the edge, including rounding at the model's position.
    val rounding = PLACE_ROUNDING * (frame.origin.length + plane.frame.origin.length + radius)
    if (rounding > ON_SURFACE) return null
    return flux(along, forward == (direction > 0.0))
}

private fun Circle.flux(along: Boolean, same: Boolean): Integrals {
    val centre = frame.origin
    val signed = (if (along) -PI else PI) * radius * radius
    val area = if (same) signed else -signed
    val facing = frame.z * signed
    // A disk's mean square radius along either in-plane axis is r² / 4.
    val half = radius / 2.0
    fun moment(c: Double, x: Double, y: Double, flux: Double) = flux * (c * c + half * half * (x * x + y * y)) / 2.0
    val first = Vec3(
        moment(centre.x, frame.x.x, frame.y.x, facing.x),
        moment(centre.y, frame.x.y, frame.y.y, facing.y),
        moment(centre.z, frame.x.z, frame.y.z, facing.z),
    )
    return Integrals((centre dot facing) / SPACE_DIMENSIONS, area, first, centre * area, facing = facing)
}
