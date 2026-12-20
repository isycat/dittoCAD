package dittocad.kernel.construct

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SpanPatch
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.controlPoint
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.spanPatches
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

internal class CrossingRounds(private val move: OffsetMove, private val body: Body, private val fit: Tolerance) : SurfaceMove by move {
    private val known = mutableMapOf<Face, CrossingRoll?>()

    fun concerns(failure: Failure): Boolean =
        failure.kind == FailureKind.UNSUPPORTED_GEOMETRY && body.portCandidates(failure, fit).any { roll(it) != null }

    private fun roll(face: Face): CrossingRoll? {
        val surface = face.surface as? BSplineSurface ?: return null
        if (face !in known) known[face] = read(face, surface)
        return known[face]
    }

    private fun read(face: Face, source: BSplineSurface): CrossingRoll? {
        val beside = body.facesBeside(face)
        val sides = beside.filter { it.surface is Cylinder }
        val ends = beside.filter { it.surface is Plane }
        val paired = sides.size == 2 && ends.size == 2 && sides.size + ends.size == face.edges.size
        val distance = move.distanceOf(face)
        if (!paired || beside.any { move.distanceOf(it) != distance || move.closesUp(it) }) return null
        val x = (ends.first().surface as Plane).frame.z
        val ring = sides.singleOrNull { ((it.surface as Cylinder).frame.z cross x).length <= fit.angular } ?: return null
        val shaft = sides.single { it !== ring }
        return CrossingSupports(ring, shaft, ends, fit).read(source, distance)
    }

    override fun surfaceOf(face: Face): Surface = roll(face)?.pipe ?: move.surfaceOf(face)

    override fun forwardOf(face: Face): Boolean = if (roll(face) == null) move.forwardOf(face) else false

    override fun cornerCarried(faces: List<Face>, p: Vec3): Vec3? {
        val path = faces.firstNotNullOfOrNull(::roll) ?: return move.cornerCarried(faces, p)
        val end = faces.singleOrNull { it.surface is Plane } ?: return null
        val neighbour = faces.singleOrNull { it.surface is Cylinder }
        return neighbour?.let { path.touching(it, move.surfaceOf(end) as Plane) }
    }

    override fun curveCarried(edge: Edge, a: Face, b: Face): Curve? {
        val path = roll(a) ?: roll(b) ?: return move.curveCarried(edge, a, b)
        val on = move.surfaceOf(if (a.surface is BSplineSurface) b else a)
        return if (on is Plane) path.section(on) else ContactCurve(path.pipe.spine, on)
    }
}

internal class CrossingSupports(val ring: Face, val shaft: Face, private val ends: List<Face>, private val fit: Tolerance) {
    private val boss = ring.surface as Cylinder
    private val stem = shaft.surface as Cylinder
    private val x = boss.frame.z
    private val y = stem.frame.z
    val crossing = boss.frame.origin + x * ((stem.frame.origin - boss.frame.origin) dot x)

    private fun fits(distance: Double): Boolean {
        val axes = abs(x dot y) <= fit.angular && abs((stem.frame.origin - crossing) dot (x cross y)) <= fit.linear
        val barrels = ring.forward && shaft.forward && boss.radius > stem.radius && stem.radius + distance > fit.linear
        val parallel = ends.all { ((it.surface as Plane).frame.z cross x).length <= fit.angular }
        return distance < 0 && axes && barrels && parallel
    }

    fun read(source: BSplineSurface, distance: Double): CrossingRoll? {
        if (!fits(distance) || source.fileAccuracy <= 0.0 || source.weights != null) return null
        val radius = radius(source) ?: return null
        val sides = ends.map { face ->
            val plane = face.surface as Plane
            ((plane.frame.origin - crossing) dot x) + (face.normalAt(plane.frame.origin) dot x) * distance
        }
        val roll = CrossingRoll(this, radius, distance, source.net.first().first(), sides.min()..sides.max())
        return roll.takeIf { it.spans() && it.certified(source) }
    }

    private fun radius(source: BSplineSurface): Double? {
        val a = source.net.first()
        val b = source.net.last()
        val first = radius(a.first(), b.first()) ?: return null
        val last = radius(a.last(), b.last()) ?: return null
        return first.takeIf { abs(it - last) <= fit.linear }
    }

    // The lines through the two contact points on their support normals must meet at one ball centre.
    private fun radius(p: Vec3, q: Vec3): Double? {
        if (abs(stem.signedDistance(p)) > fit.linear || abs(boss.signedDistance(q)) > fit.linear) return null
        val n = shaft.normalAt(p)
        val m = ring.normalAt(q)
        val difference = n - m
        if (difference.length <= fit.angular) return null
        val r = ((q - p) dot difference) / (difference dot difference)
        return r.takeIf { it > fit.linear && (p + n * it).distanceTo(q + m * it) <= fit.linear }
    }
}

internal class CrossingRoll(
    supports: CrossingSupports,
    private val original: Double,
    distance: Double,
    near: Vec3,
    private val levels: ClosedFloatingPointRange<Double>,
) {
    private val ring = supports.ring
    private val shaft = supports.shaft
    private val origin = supports.crossing
    private val radius = original - distance
    private val boss = ring.surface.offset(original) as Cylinder
    private val handle = shaft.surface.offset(original) as Cylinder
    private val x = boss.frame.z
    private val y = handle.frame.z.let { it * sign((near - origin) dot it) }
    private val z = (x cross y).normalized().let { it * sign((near - origin) dot it) }
    private val h = handle.radius
    private val square = h * h
    private val gap = boss.radius * boss.radius - square
    private val reach = h - radius
    private val reference = ring.surface.offset(distance)
    private val precision = Tolerance.DEFAULT.linear

    private fun height(t: Double) = sqrt(square - t * t)

    private fun depth(t: Double) = sqrt(gap + t * t)

    private fun centre(t: Double) = origin + x * t + y * depth(t) + z * height(t)

    private fun tangent(t: Double) = x + y * (t / depth(t)) - z * (t / height(t))

    private fun bend(low: Double, high: Double): Double? {
        val t = max(abs(low), abs(high))
        if (t >= h) return null
        val dz = height(t)
        return hypot(1 / sqrt(gap), square / (dz * dz * dz))
    }

    // The derivative of the station equation is least at zero for every point in this quadrant.
    private fun rate(points: List<Vec3>) = points.minOf {
        val p = it - origin
        val v = p dot y
        val w = p dot z
        if (v <= 0.0 || w <= 0.0) -1.0 else 1 - v / sqrt(gap) + w / h
    }

    fun spans(): Boolean {
        val low = levels.start
        val high = levels.endInclusive
        val axial = max(abs(low), abs(high))
        if (high - low <= precision || axial + radius >= h) return false
        val last = axial * h / reach
        return 1 - depth(last) / sqrt(gap) + (height(last) - radius) / h > 0.0 && height(last) > radius
    }

    fun certified(source: BSplineSurface): Boolean {
        val accuracy = source.fileAccuracy
        if (rate(source.net.flatten()) <= 0.0 || !inOrder(source)) return false
        val graph = RollGraph(origin, x, ::centre, ::tangent, ::bend, ::rate)
        return RollEnvelope(source, original, accuracy, graph).holds() && source.spanPatches().all { patch ->
            val start = patch.span.fromU != source.spanU.start || contact(patch, true, accuracy)
            val end = patch.span.toU != source.spanU.endInclusive || contact(patch, false, accuracy)
            start && end
        }
    }

    private fun inOrder(source: BSplineSurface): Boolean {
        val way = (source.net.first().last() - source.net.first().first()) dot x
        return source.net.all { row -> row.zipWithNext().all { (a, b) -> ((b - a) dot x) * way > 0.0 } }
    }

    private fun contact(patch: SpanPatch, atShaft: Boolean, accuracy: Double): Boolean {
        val row = if (atShaft) 0 else patch.degreeU
        val controls = (0..patch.degreeV).map { patch.controlPoint(row, it) }
        val rate = if (atShaft) h / (h - original) else 1.0
        fun level(p: Vec3) = ((p - origin) dot x) * rate
        val low = controls.minOf(::level)
        val high = controls.maxOf(::level)
        val turn = bend(low, high) ?: return false
        val start = contactAt(low, atShaft)
        val end = contactAt(high, atShaft)
        val span = high - low
        if (span <= precision) return false
        val miss = controls.maxOf { p -> p.distanceTo(start + (end - start) * ((level(p) - low) / span)) }
        val half = span / 2
        return if (miss + turn * half * half / 2 <= accuracy - precision) {
            true
        } else {
            val (left, right) = patch.halved(false)
            contact(left, atShaft, accuracy) && contact(right, atShaft, accuracy)
        }
    }

    private fun contactAt(t: Double, atShaft: Boolean): Vec3 {
        val p = centre(t)
        val support = if (atShaft) shaft else ring
        return p - support.normalAt(p) * original
    }

    val pipe: Pipe by lazy {
        val span = (levels.start - radius)..(levels.endInclusive + radius)
        val trace = Meeting(boss, handle).trace(span, false, ::centre)
        Pipe(IntersectionCurve(boss, handle, trace), radius, reference, -PI)
    }

    fun section(plane: Plane): Curve {
        val level = (plane.frame.origin - origin) dot x
        fun cosine(s: Double) = (square - s * s) / (h * boss.radius)
        val span = acos(cosine(level * h / reach))
        val trace = Meeting(pipe, plane).trace(0.0..span, false) { angle ->
            fun stretch(s: Double) = sin(angle) / sqrt(1 - cosine(s) * cosine(s))
            var low = abs(level)
            var high = low + radius
            while (high - low > precision) {
                val m = (low + high) / 2
                if (m <= low || m >= high) break
                if (m * (1 - radius * stretch(m) / h) > abs(level)) high = m else low = m
            }
            val t = sign(level) * (low + high) / 2
            val point = centre(t)
            val u = ring.normalAt(point)
            val v = shaft.normalAt(point)
            point - (u * cos(angle) + (v - u * cosine(t)) * stretch(t)) * radius
        }
        return IntersectionCurve(pipe, plane, trace)
    }

    fun touching(face: Face, plane: Plane): Vec3 {
        val level = (plane.frame.origin - origin) dot x
        val t = if (face === ring) level else level * h / reach
        val p = centre(t)
        return p - face.normalAt(p) * radius
    }
}
