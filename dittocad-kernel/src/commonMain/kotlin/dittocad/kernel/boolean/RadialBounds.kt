package dittocad.kernel.boolean

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.slab
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

internal fun supportsApart(first: Face, second: Face, reach: Double): Boolean {
    if (first.surface is BSplineSurface || second.surface is BSplineSurface) {
        val shared = first.extent.intersection(second.extent).grown(reach)
        if (first.netMisses(second, shared, reach) || second.netMisses(first, shared, reach)) return true
    }
    if (!first.surface.hasProjectionBound && !second.surface.hasProjectionBound) return false
    return first.surface.clearOfShared(first.extent, second.extent, reach) ||
        second.surface.clearOfShared(first.extent, second.extent, reach)
}

private fun Face.netMisses(other: Face, shared: Aabb, margin: Double): Boolean {
    val patch = surface as? BSplineSurface ?: return false
    val plane = other.surface as? Plane
    if (!patch.netBounds.misses(shared, plane, margin)) return false
    val extra = reach + rim.past
    return extra == 0.0 || patch.netBounds.misses(shared, plane, margin + extra)
}

internal fun supportsApart(edge: Edge, face: Face, reach: Double): Boolean {
    val curve = edge.curve
    if (curve is Line && !face.extent.meetsLine(curve, edge, reach)) return true
    if (!face.surface.hasProjectionBound && curve !is Circle) return false
    return face.surface.clearOfShared(edge.bounds, face.extent, reach) ||
        (curve is Circle && sharedMissesCircle(edge.bounds, face.extent, curve, reach))
}

private fun Aabb.meetsLine(line: Line, edge: Edge, reach: Double): Boolean {
    val ox = line.origin.x + line.direction.x * edge.start
    val oy = line.origin.y + line.direction.y * edge.start
    val oz = line.origin.z + line.direction.z * edge.start
    val dx = line.direction.x
    val dy = line.direction.y
    val dz = line.direction.z
    val lx = minX - reach
    val ly = minY - reach
    val lz = minZ - reach
    val hx = maxX + reach
    val hy = maxY + reach
    val hz = maxZ + reach
    if (missesSlab(ox, dx, lx, hx) || missesSlab(oy, dy, ly, hy) || missesSlab(oz, dz, lz, hz)) return false
    val near = max(max(max(0.0, slab(ox, dx, lx, hx, true)), slab(oy, dy, ly, hy, true)), slab(oz, dz, lz, hz, true))
    val far = min(min(min(edge.end - edge.start, slab(ox, dx, lx, hx, false)), slab(oy, dy, ly, hy, false)), slab(oz, dz, lz, hz, false))
    return near <= far
}

private fun missesSlab(origin: Double, direction: Double, low: Double, high: Double): Boolean =
    direction == 0.0 && (origin < low || origin > high)

private fun sharedOffPlane(a: Aabb, b: Aabb, reach: Double, frame: Frame): Boolean {
    val minX = max(a.minX, b.minX) - reach
    val maxX = min(a.maxX, b.maxX) + reach
    val minY = max(a.minY, b.minY) - reach
    val maxY = min(a.maxY, b.maxY) + reach
    val minZ = max(a.minZ, b.minZ) - reach
    val maxZ = min(a.maxZ, b.maxZ) + reach
    val halfFactor = 0.5
    val n = frame.z
    val half = (abs(n.x) * (maxX - minX) + abs(n.y) * (maxY - minY) + abs(n.z) * (maxZ - minZ)) * halfFactor
    val ox = (minX + maxX) * halfFactor - frame.origin.x
    val oy = (minY + maxY) * halfFactor - frame.origin.y
    val oz = (minZ + maxZ) * halfFactor - frame.origin.z
    return abs(ox * n.x + oy * n.y + oz * n.z) > half + reach
}

private fun sharedMissesCircle(a: Aabb, b: Aabb, circle: Circle, reach: Double): Boolean =
    sharedOffPlane(a, b, reach, circle.frame) || withRadial(a, b, reach, circle.frame) { least, most, _, _ ->
        most + reach < circle.radius || least - reach > circle.radius
    }

private val Surface.hasProjectionBound: Boolean get() = this is Plane || this is Cylinder || this is Cone || this is Torus

private fun Surface.clearOfShared(a: Aabb, b: Aabb, reach: Double): Boolean = when (this) {
    is Plane -> sharedOffPlane(a, b, reach, frame)
    is Cylinder -> withRadial(a, b, reach, frame) { least, most, _, _ -> most + reach < radius || least - reach > radius }
    is Cone -> withRadial(a, b, reach, frame) { least, most, cz, dz ->
        val r = abs(radius + slope * cz)
        val margin = abs(slope) * dz + reach * hypot(slope, 1.0)
        most + margin < r || least - margin > r
    }
    is Torus -> major > minor && withRadial(a, b, reach, frame) { least, most, cz, dz ->
        val near = hypot(maxOf(0.0, major - most, least - major), maxOf(0.0, abs(cz) - dz))
        val far = hypot(maxOf(abs(major - least), abs(major - most)), abs(cz) + dz)
        near > minor + reach || far + reach < minor
    }
    else -> false
}

// Projecting the shared box onto each local axis encloses its full range of heights and distances to the axis.
private inline fun withRadial(a: Aabb, b: Aabb, reach: Double, frame: Frame, block: (Double, Double, Double, Double) -> Boolean): Boolean {
    val minX = max(a.minX, b.minX) - reach
    val maxX = min(a.maxX, b.maxX) + reach
    val minY = max(a.minY, b.minY) - reach
    val maxY = min(a.maxY, b.maxY) + reach
    val minZ = max(a.minZ, b.minZ) - reach
    val maxZ = min(a.maxZ, b.maxZ) + reach
    val halfFactor = 0.5
    val ox = (minX + maxX) * halfFactor - frame.origin.x
    val oy = (minY + maxY) * halfFactor - frame.origin.y
    val oz = (minZ + maxZ) * halfFactor - frame.origin.z
    val hx = (maxX - minX) * halfFactor
    val hy = (maxY - minY) * halfFactor
    val hz = (maxZ - minZ) * halfFactor
    val lx = ox * frame.x.x + oy * frame.x.y + oz * frame.x.z
    val ly = ox * frame.y.x + oy * frame.y.y + oz * frame.y.z
    val lz = ox * frame.z.x + oy * frame.z.y + oz * frame.z.z
    val dx = hx * abs(frame.x.x) + hy * abs(frame.x.y) + hz * abs(frame.x.z)
    val dy = hx * abs(frame.y.x) + hy * abs(frame.y.y) + hz * abs(frame.y.z)
    val dz = hx * abs(frame.z.x) + hy * abs(frame.z.y) + hz * abs(frame.z.z)
    val least = hypot(max(0.0, abs(lx) - dx), max(0.0, abs(ly) - dy))
    val most = hypot(abs(lx) + dx, abs(ly) + dy)
    return block(least, most, lz, dz)
}
