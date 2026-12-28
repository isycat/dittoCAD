package dittocad.kernel.construct

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.offset
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal fun ShellChecks.cutPorts(body: Body, stays: List<Face>, move: OffsetMove, name: String, tolerance: Tolerance): Body = try {
    hollow(body, stays, move, name)
} catch (failed: FailureException) {
    val fit = tolerance.over(body)
    val swept = if (failed.failure.kind == FailureKind.UNSUPPORTED_GEOMETRY) {
        val faces = failed.failure.faces.mapNotNull(body::faceNamed)
        SweptWalls(body, move, fit).hollow(faces, name) ?: PointedWalls(body, move, fit).hollow(faces, name)
    } else {
        null
    }
    val ports = PortRounds(move, body, fit)
    val rolls = CrossingRounds(move, body, fit)
    when {
        swept != null -> swept
        ports.concerns(failed.failure) -> hollow(body, stays, ports, name)
        rolls.concerns(failed.failure) -> hollow(body, stays, rolls, name)
        else -> throw failed
    }
}

internal fun Body.portCandidates(failure: Failure, tolerance: Tolerance): List<Face> {
    val named = failure.faces.mapNotNull(::faceNamed)
    return named.ifEmpty { failure.at.flatMap { facesMeeting(Aabb(it, it), tolerance.linear) }.distinct() }
}

internal class PortRounds(private val move: OffsetMove, private val body: Body, private val fit: Tolerance) : SurfaceMove by move {
    private val known = mutableMapOf<Face, PortRoll?>()

    fun concerns(failure: Failure): Boolean {
        if (failure.kind != FailureKind.UNSUPPORTED_GEOMETRY) return false
        return body.portCandidates(failure, fit).any { roll(it) != null }
    }

    fun roll(face: Face): PortRoll? {
        val surface = face.surface as? BSplineSurface ?: return null
        if (face !in known) known[face] = read(face, surface)
        return known[face]
    }

    private fun read(face: Face, source: BSplineSurface): PortRoll? {
        if (face.loops.size != 1) return null
        val beside = body.facesBeside(face)
        val planes = beside.filter { it.surface is Plane }
        val cones = beside.filter { it.surface is Cone }
        val ends = beside.filter { it.surface is Cylinder }
        val sides = planes.size + cones.size + ends.size
        val paired = planes.size == 1 && cones.size == 1 && ends.size == 2
        if (!paired || face.edges.size != sides) return null
        val walls = PortWalls(planes.single(), cones.single(), ends, fit)
        return walls.roll(move, face, source)
    }

    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? {
        val roll = faces.firstNotNullOfOrNull(::roll) ?: return move.cornerCarried(faces, p)
        val end = faces.singleOrNull { it.surface is Cylinder } ?: return null
        val support = faces.singleOrNull { it.surface is Plane || it.surface is Cone }
        return support?.let { roll.touching(it, (move.surfaceOf(end) as Cylinder).radius) }
    }

    override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? {
        val path = roll(a) ?: roll(b) ?: return move.curveCarried(edge, a, b)
        val on = if (a.surface is BSplineSurface) b else a
        val surface = move.surfaceOf(on)
        return if (surface is Cylinder) {
            path.section(surface, move.surfaceOf(if (on === a) b else a))
        } else {
            ContactCurve(path.spine, surface)
        }
    }
}

private class PortWalls(private val wall: Face, private val taper: Face, private val ends: List<Face>, private val fit: Tolerance) {
    private val plane = wall.surface as Plane
    private val cone = taper.surface as Cone
    private val axis = cone.frame.z

    private fun coaxial(face: Face): Boolean {
        val frame = (face.surface as Cylinder).frame
        return (axis cross frame.z).length <= fit.angular && ((frame.origin - cone.frame.origin) cross axis).length <= fit.linear
    }

    private fun suitable(move: OffsetMove, face: Face): Boolean {
        val distance = move.distanceOf(face)
        val together = distance < 0 && distance == move.distanceOf(wall) && distance == move.distanceOf(taper)
        val upright = abs(cone.slope) > fit.angular && abs(axis dot plane.frame.z) <= fit.angular
        val mouths = ends.all(::coaxial) && ends.first().forward != ends.last().forward && ends.none(move::closesUp)
        return together && upright && mouths
    }

    fun roll(move: OffsetMove, face: Face, source: BSplineSurface): PortRoll? {
        if (!suitable(move, face)) return null
        val radius = radius(source) ?: return null
        val size = radius - move.distanceOf(face)
        val radii = ends.map { (move.surfaceOf(it) as Cylinder).radius }
        val roll = PortRoll(wall, taper, radius, size, face.edges.first().midpoint, radii)
        return roll.takeIf { it.spans(fit) && it.fits(source) }
    }

    private fun radius(source: BSplineSurface): Double? {
        val a = source.net.first()
        val b = source.net.last()
        val first = radius(a.first(), b.first()) ?: radius(b.first(), a.first()) ?: return null
        val last = radius(a.last(), b.last()) ?: radius(b.last(), a.last()) ?: return null
        return first.takeIf { abs(it - last) <= fit.linear }
    }

    private fun radius(p: Vec3, q: Vec3): Double? {
        if (abs(plane.signedDistance(p)) > fit.linear || abs(cone.signedDistance(q)) > fit.linear) return null
        val n = wall.normalAt(p)
        val m = taper.normalAt(q)
        val radius = ((q - p) dot axis) / ((n - m) dot axis)
        return radius.takeIf { it > fit.linear && it.isFinite() && (p + n * it).distanceTo(q + m * it) <= fit.linear }
    }
}

internal class PortRoll(
    private val wall: Face,
    private val taper: Face,
    private val original: Double,
    private val radius: Double,
    near: Vec3,
    private val radii: List<Double>,
) {
    private val side = if (taper.forward) 1.0 else -1.0
    private val surface = taper.surface.offset(side * original) as Cone
    private val slope = surface.slope
    private val axis = surface.frame.z
    private val origin = surface.frame.origin
    private val plane = wall.surface.offset(if (wall.forward) original else -original) as Plane
    private val normal = wall.normalAt(plane.frame.origin)
    private val distance = (plane.frame.origin - origin) dot normal
    private val along = (normal cross axis).normalized().let { if (((near - origin) dot it) >= 0.0) it else -it }
    private val height = abs(distance)
    private val scale = hypot(1.0, slope)
    val spine: Curve by lazy { path() }

    fun band() = ConicBand(surface, normal, along, distance, radii, (original / scale)..(radius / scale))

    fun spans(fit: Tolerance): Boolean {
        val narrow = radii.min()
        return height > fit.linear && narrow - radius > height + fit.linear && radii.max() - narrow > fit.linear
    }

    fun fits(spline: BSplineSurface): Boolean {
        fun centre(t: Double) = point(t, hypot(t, distance))
        fun tangent(t: Double) = along + axis * (t / (hypot(t, distance) * slope))
        fun bend(low: Double, high: Double): Double? {
            val rho = hypot(low, distance)
            return if (low <= 0.0 || high <= low) null else height * height / (abs(slope) * rho * rho * rho)
        }
        val graph = RollGraph(origin, along, ::centre, ::tangent, ::bend)
        return RollEnvelope(spline, original, LOOSEST_FIT, graph).holds()
    }

    // The rolling centre is unchanged when the two supports and the round move equally.
    private fun path(): Curve {
        fun parameter(r: Double) = sqrt((r - height) / (r + height))
        val span = parameter(radii.min() - radius)..parameter(radii.max() + radius)
        val trace = Meeting(surface, plane).trace(span, false) { u ->
            val w = 1 - u * u
            point(height * 2 * u / w, height * (1 + u * u) / w)
        }
        return IntersectionCurve(surface, plane, trace)
    }

    private fun point(s: Double, rho: Double) = origin + normal * distance + along * s + axis * ((rho - surface.radius) / slope)

    fun touching(face: Face, r: Double): Vec3 {
        val d = distance - radius
        val rho = if (face === wall) sqrt(r * r - d * d + distance * distance) else r + side * radius / scale
        val centre = point(sqrt(rho * rho - distance * distance), rho)
        return if (face === wall) centre - normal * radius else centre - taper.normalAt(centre) * radius
    }

    // The roll guides the trace. The intersection belongs to the actual offset spline and cylinder.
    fun section(cylinder: Cylinder, skin: Surface): Curve {
        val r = cylinder.radius
        val span = acos(side * distance / (r * scale + side * radius))
        val trace = Meeting(skin, cylinder).trace(0.0..span, false) { angle ->
            val x = distance - radius * cos(angle)
            val y = sqrt(r * r - x * x)
            val bulb = side * radius * sin(angle)
            val s = station(y, bulb)
            val rho = hypot(s, distance)
            val z = (rho - surface.radius) / slope + bulb * slope * rho / hypot(s, slope * rho)
            origin + normal * x + along * y + axis * z
        }
        return IntersectionCurve(skin, cylinder, trace)
    }

    private fun station(y: Double, bulb: Double): Double {
        var low = y - abs(bulb)
        var high = y + abs(bulb)
        while (high - low > Tolerance.DEFAULT.linear) {
            val s = (low + high) / 2
            if (s <= low || s >= high) break
            if (s - bulb * s / hypot(s, slope * hypot(s, distance)) > y) high = s else low = s
        }
        return (low + high) / 2
    }
}
