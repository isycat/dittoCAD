package dittocad.kernel.boolean

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.keepsOff
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.facesHoldingMeeting
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.spanAlong
import kotlin.math.abs
import kotlin.math.sqrt

// A connected pin core clear of every nearby boundary lies outside when its centre does.
internal fun seatedPin(pin: Body, holder: Body, fit: Tolerance, visit: () -> Unit = {}): Boolean {
    // The shaft, a taper at each of its ends and a cap on each taper.
    if (pin.faces.size != 1 + 2 * 2 || fit.linear <= Tolerance.DEFAULT.linear) return false
    val shaft = pin.faces.singleOrNull { it.forward && it.surface is Cylinder } ?: return false
    val cylinder = shaft.surface as? Cylinder ?: return false
    if (fit.linear >= cylinder.radius || pin.fit > Tolerance.DEFAULT.linear) return false
    if (!pin.tapersAtBothEnds(shaft, cylinder)) return false
    val middle = shaft.middleAlong(cylinder, fit) ?: return false
    val centred = cylinder.copy(frame = cylinder.frame.copy(origin = middle))
    val nearby = holder.facesHoldingMeeting(pin.bounds, fit.linear).filter { it.extent.overlaps(pin.bounds, fit.linear) }
    val local = nearby.maxOfOrNull { it.strayWithin(pin.bounds, fit) } ?: return false
    val within = minOf(fit.linear, FIT_MARGIN * local) - Tolerance.DEFAULT.linear
    return within > Tolerance.DEFAULT.linear && PinSeat(holder, centred, fit.copy(linear = within)).fits(pin, nearby, visit)
}

/** The point of [cylinder]'s axis halfway along this shaft; null where the shaft is too short to tell its ends apart. */
private fun Face.middleAlong(cylinder: Cylinder, fit: Tolerance): Vec3? {
    val heights = edges.map { (it.midpoint - cylinder.frame.origin) dot cylinder.frame.z }
    return if (heights.max() - heights.min() <= 2 * fit.linear) null else cylinder.frame.origin + cylinder.frame.z * heights.average()
}

private fun Face.strayWithin(box: Aabb, fit: Tolerance): Double =
    edgeTree.overlapping(box, fit.linear).maxOfOrNull { index -> strays[edges[index]]?.takeIf { it <= LOOSEST_FIT } ?: 0.0 } ?: 0.0

private fun Body.tapersAtBothEnds(shaft: Face, cylinder: Cylinder): Boolean {
    if (shaft.edges.size != 2 || edges.size != 2 * 2) return false
    val (first, last) = shaft.edges.map { capBeyond(it, shaft, cylinder.frame.z) ?: return false }
    return first !== last
}

/** The flat cap of the taper past [edge] of the [shaft] along [axis], facing away from it. */
private fun Body.capBeyond(edge: Edge, shaft: Face, axis: Vec3): Face? {
    val taper = facesOn(edge).singleOrNull { it !== shaft } ?: return null
    val cone = taper.surface as? Cone ?: return null
    if (!taper.forward || (cone.frame.z cross axis).length > Tolerance.DEFAULT.angular) return null
    val last = taper.edges.singleOrNull { it !== edge } ?: return null
    val cap = facesOn(last).singleOrNull { it !== taper } ?: return null
    val plane = cap.surface as? Plane ?: return null
    if (cap.edges.size != 1 || (plane.frame.z cross axis).length > Tolerance.DEFAULT.angular) return null
    return cap.takeIf { ((last.midpoint - edge.midpoint) dot it.normalAt(last.midpoint)) > 0.0 }
}

private class PinSeat(private val holder: Body, private val cylinder: Cylinder, private val fit: Tolerance) {
    private val origin = cylinder.frame.origin
    private val axis = cylinder.frame.z
    private val core = cylinder.radius - fit.linear

    fun fits(pin: Body, nearby: List<Face>, visit: () -> Unit): Boolean {
        val rim = pin.edges.map { edge ->
            val circle = edge.curve as? Circle ?: return false
            if (!edge.isClosed || abs(abs(edge.end - edge.start) - TWO_PI) > Tolerance.DEFAULT.angular) return false
            val tilt = (circle.frame.z cross axis).length
            if (tilt > Tolerance.DEFAULT.angular) return false
            val offset = circle.frame.origin - origin
            val reach = (offset cross axis).length + circle.radius
            if (reach > cylinder.radius + Tolerance.DEFAULT.linear) return false
            val height = abs(offset dot axis) + circle.radius * tilt
            sqrt(height * height + reach * reach)
        }
        val extent = rim.max() + Tolerance.DEFAULT.linear
        if (!nearby.any { !it.forward && (it.surface as? Cylinder)?.let { wall -> along(wall, extent) } == true }) return false
        return nearby.all {
            visit()
            !it.bounds.overlaps(pin.bounds, it.reach) || clear(it, extent)
        } && holder.locate(origin, fit) == Containment.OUTSIDE
    }

    private fun along(wall: Cylinder, extent: Double): Boolean {
        val tilt = (axis cross wall.frame.z).length
        val miss = ((origin - wall.frame.origin) cross wall.frame.z).length
        return tilt <= fit.angular && wall.radius >= core + miss + extent * tilt
    }

    private fun clear(face: Face, extent: Double): Boolean {
        val off = face.bounds.center - origin
        val dir = off - axis * (off dot axis)
        if (dir.length > fit.linear) {
            val radial = dir.normalized()
            val lower = face.spanAlong(radial)?.start
            if (lower != null && lower - (origin dot radial) >= core) return true
        }
        return when (val wall = face.surface) {
            is Cylinder -> along(wall, extent) || throughHole(face, wall)
            is Torus -> wall.major - wall.minor - wall.frame.origin.distanceTo(origin) - face.reach > extent
            is BSplineSurface -> outside(face, wall, 0.0)
            else -> false
        }
    }

    private fun outside(face: Face, sheet: BSplineSurface, extra: Double): Boolean {
        val spare = fit.linear - (face.strays.values.maxOrNull() ?: 0.0) - extra
        return spare > 0.0 && sheet.keepsOff(cylinder, fit.copy(linear = spare), true, face.extent)
    }

    // On a crossing cylinder the distance to the pin axis has an interior minimum only where the axis pierces it.
    private fun throughHole(face: Face, wall: Cylinder): Boolean {
        val across = wall.frame.z
        val foot = origin - wall.frame.origin
        val normal = axis - across * (axis dot across)
        if (normal.length <= fit.angular) return false
        val at = -(foot dot normal) / (normal dot normal)
        val by = ((foot + axis * at) cross across).length
        if (by >= wall.radius - fit.linear) return false
        val half = sqrt(wall.radius * wall.radius - by * by) / normal.length
        val open = listOf(at - half, at + half).all { face.locate(origin + axis * it, fit) == Containment.OUTSIDE }
        return open && face.edges.all { edge ->
            val corners = edge.bounds.corners
            val range = corners.map { (it - origin) dot across }
            val beside = holder.facesOn(edge).singleOrNull { it !== face }
            val sheet = beside?.surface as? BSplineSurface
            val miss = face.strays[edge] ?: 0.0
            val gap = core + miss + abs(axis dot across) * corners.maxOf { it.distanceTo(origin) }
            range.min() > gap || range.max() < -gap || (sheet != null && outside(beside, sheet, miss))
        }
    }
}
