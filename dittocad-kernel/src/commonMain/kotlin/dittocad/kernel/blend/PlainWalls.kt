package dittocad.kernel.blend

import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Bending
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.bending
import dittocad.kernel.geometry.liesOn
import dittocad.kernel.geometry.splitAt
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.withFaces
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * [body] with each B-spline face beside the two of one of [edges], within a chamfer of [size]'s reach, on the cylinder it
 * follows, as a file writes the root of a thread, or [flat] too, on the plane it follows, so that a wedge can stop at the
 * whole of it. Every other face stays.
 */
internal class PlainWalls(
    body: Body,
    edges: List<Edge>,
    size: Double,
    fit: Tolerance,
    flat: Boolean = false,
    throughEnds: Boolean = true,
) {
    private val previous: (() -> PlainWalls)?
    private val written: Map<Face, Face>

    /** The body to work on. */
    val round: Body

    init {
        val within = maxOf(fit.linear, minOf(body.fit, LOOSEST_FIT))
        val sides = edges.flatMap(body::facesOn).distinct()
        val beside = sides.flatMap(Face::edges).flatMap(body::facesOn).distinct().filter { it !in sides }
        val picked = edges.singleOrNull()?.takeUnless(Edge::isClosed)
        val fitted = beside.filter { face -> face.surface is BSplineSurface && edges.any { it.bounds.overlaps(face.bounds, 2 * size) } }
            .mapNotNull { face -> face.fittedWall(fit.linear, within, flat)?.let { face to it } }
            .toMap()
        val ends = picked?.takeIf { throughEnds }?.let { ChamferEnds(body, it, fitted.keys, size, fit) }
        written = fitted.entries.associate { (face, wall) -> (ends?.through(face, wall) ?: wall) to face }
        previous = if (written.any { (wall, face) -> wall !== fitted.getValue(face) }) {
            { PlainWalls(body, edges, size, fit, flat, throughEnds = false) }
        } else {
            null
        }
        round = body.withFaces(written.entries.associate { (floor, face) -> face to listOf(floor) })
    }

    fun cut(make: (PlainWalls) -> Body?): Body? = make(this) ?: previous?.invoke()?.let(make)

    /** How many faces it reads so. */
    val count: Int get() = written.size

    /** [made] of [round], each such face it leaves as it was the one the file wrote. */
    fun written(made: Body): Body = made.withFaces(written.filterKeys(made::holds).mapValues { listOf(it.value) })
}

/** This face on the cylinder or plane (when [flat]) that its edges and middle lie within; samples the surface at most once. */
private fun Face.fittedWall(cylinderWithin: Double, planeWithin: Double, flat: Boolean): Face? {
    val normal = edges.fold(Vec3.ZERO) { sum, edge -> sum + normalAt(edge.midpoint) }.normalized()
    val spread = normalSpread(normal)
    var cachedPoints: List<Vec3>? = null
    val sampled = { cachedPoints ?: points().also { cachedPoints = it } }
    val tightPlane = spread <= 2.0 * cylinderWithin && onItsPlane(normal, sampled(), cylinderWithin) != null
    val cylinder = if (tightPlane) null else onItsCylinder(cylinderWithin, sampled)
    return when {
        cylinder != null -> cylinder
        flat && spread <= 2.0 * planeWithin -> onItsPlane(normal, sampled(), planeWithin)
        else -> null
    }
}

/** Span of the exact edge-end and edge-midpoint samples along [normal]: a necessary bound for every sampled point to lie near one plane. */
private fun Face.normalSpread(normal: Vec3): Double {
    var low = Double.POSITIVE_INFINITY
    var high = Double.NEGATIVE_INFINITY
    edges.forEach { edge ->
        val a = edge.curve.point(edge.start) dot normal
        val b = edge.midpoint dot normal
        val c = edge.curve.point(edge.end) dot normal
        val min = minOf(a, b, c)
        val max = maxOf(a, b, c)
        if (min < low) low = min
        if (max > high) high = max
    }
    return high - low
}

/** This face on the cylinder that its edges and its middle lie [within] of; null where there is none or bending rules one out. */
private fun Face.onItsCylinder(within: Double, sampled: () -> List<Vec3>): Face? {
    val bends = runningBends() ?: return null
    val points = sampled()
    return on(cylinderRound(points, bends), points, within)
}

private fun Face.runningBends(): List<Bending>? {
    val bends = ArrayList<Bending>(edges.size)
    for (edge in edges) {
        val bend = surface.bending(edge.midpoint)
        if (!bend.runs) return null
        bends += bend
    }
    return bends
}

/** This face on the plane of [normal] that [points] lie [within] of; null where there is none. */
private fun Face.onItsPlane(normal: Vec3, points: List<Vec3>, within: Double): Face? =
    on(Plane(Frame.fromZ(points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble(), normal)), points, within)

private fun Face.on(plain: Surface?, points: List<Vec3>, within: Double): Face? {
    if (plain == null || points.any { abs(plain.signedDistance(it)) > within }) return null
    val at = points.first()
    return Face(plain, (normalAt(at) dot plain.normal(plain.parameters(at))) > 0.0, loops, name, origins)
}

/** Points all along the edges of this face, and halfway across it between them. */
private fun Face.points(): List<Vec3> {
    PlainWallsWork.samples++
    val rim = edges.flatMap(Edge::sampled)
    val at = rim.map(surface::parameters)
    return rim + at.indices.map { surface.point((at[it] + at[(it + at.size / 2) % at.size]) * (1.0 / 2.0)) }
}

/** The cylinder that [points] lie nearest to, by least squares of its section's equation, its axis the way the surface runs straight. */
private fun cylinderRound(points: List<Vec3>, bends: List<Bending>): Cylinder {
    val lead = bends.first().along
    val axis = bends.fold(Vec3.ZERO) { sum, bend -> sum + bend.along * (if ((bend.along dot lead) < 0.0) -1.0 else 1.0) }.normalized()
    val middle = points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble()
    val frame = Frame.fromZ(middle, axis)
    val flat = points.map { frame.toLocal(it).let { at -> Vec2(at.x, at.y) } }
    val sum = { term: (Vec2) -> Double -> flat.sumOf(term) }
    val square = { p: Vec2 -> p.x * p.x + p.y * p.y }
    val (xx, xy, yy) = Triple(sum { it.x * it.x }, sum { it.x * it.y }, sum { it.y * it.y })
    val (xs, ys) = sum { it.x * square(it) } / 2.0 to sum { it.y * square(it) } / 2.0
    val spread = xx * yy - xy * xy
    val centre = Vec2((xs * yy - ys * xy) / spread, (ys * xx - xs * xy) / spread)
    val radius = sqrt(square(centre) + sum(square) / flat.size)
    return Cylinder(Frame(middle + frame.x * centre.x + frame.y * centre.y, frame.x, frame.y), radius)
}

/** Counted surface sampling work in [PlainWalls], deterministic on every machine. */
internal object PlainWallsWork {
    @Volatile
    var samples = 0L
}

/** Points all along this edge, its ends among them. */
internal fun Edge.sampled(): List<Vec3> = listOf(start, end).halved().halved().halved().map(curve::point)

/** These and what lies halfway between each two next to each other. */
private fun List<Double>.halved(): List<Double> = take(1) + zipWithNext { one, next -> listOf((one + next) / 2.0, next) }.flatten()

// A wall reaching both ends of a pick can meet a new edge of the cut at either of the original vertices.
private class ChamferEnds(
    private val body: Body,
    private val pick: Edge,
    private val changed: Set<Face>,
    private val size: Double,
    private val fit: Tolerance,
) {
    private val tips = listOf(pick.startVertex, pick.endVertex)
    private val held = minOf(body.fit, fit.linear)

    fun through(face: Face, fitted: Face): Face? {
        val old = fitted.surface as? Cylinder ?: return null
        val reaches = tips.all { tip -> face.edges.any { it.startVertex === tip || it.endVertex === tip } }
        val accurate = tips.all { abs(old.signedDistance(it.position)) <= Tolerance.DEFAULT.linear }
        if (!reaches || accurate || held <= Tolerance.DEFAULT.linear) return null
        val samples = face.points()
        return old.through(pick, samples, fit)?.let { cylinder ->
            face.on(cylinder, samples, fit.linear)?.takeIf { wall ->
                tips.all { abs(cylinder.signedDistance(it.position)) <= Tolerance.DEFAULT.linear } &&
                    (face.surface as BSplineSurface).liesOn(cylinder, fit, near = face.bounds) &&
                    face.edges.all { edge -> sharp(edge, listOf(face, fitted, wall)) && edge.fits(cylinder, held) }
            }
        }
    }

    private fun sharp(edge: Edge, walls: List<Face>): Boolean {
        val other = body.facesOn(edge).singleOrNull { it !in changed } ?: return false
        if (walls.any { smoothAlong(edge, it, other, fit) }) return false
        return listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { point ->
            val normal = other.normalAt(point)
            val way = walls.first().normalAt(point) cross normal
            walls.all { wall ->
                !touchingAt(wall, other, point, size, fit) && (way dot (wall.normalAt(point) cross normal)) > 0.0
            }
        }
    }
}

// In section the centre lies on the chord's perpendicular bisector, where squared distance minus squared radius is linear.
private fun Cylinder.through(pick: Edge, samples: List<Vec3>, fit: Tolerance): Cylinder? {
    val middle = (pick.startVertex.position + pick.endVertex.position) / 2.0
    val normal = (pick.startVertex.position - middle) cross frame.z
    if (normal.length <= fit.linear) return null
    val direction = normal.normalized()
    val halfSquared = normal dot normal
    val offsets = samples.map { it - middle }
    val twice = 2 * offsets.sumOf { point -> (point dot direction).let { it * it } }
    if (twice == 0.0) return null
    val shift = offsets.sumOf { point ->
        val radial = point cross frame.z
        (point dot direction) * ((radial dot radial) - halfSquared)
    } / twice
    val axis = Frame(middle + direction * shift, frame.x, frame.y)
    val next = Cylinder(axis, sqrt(halfSquared + shift * shift))
    val drift = ((axis.origin - frame.origin) cross frame.z).length + abs(radius - next.radius)
    return next.takeIf { drift <= fit.linear }
}

private fun Edge.fits(cylinder: Cylinder, held: Double): Boolean = when (val border = curve) {
    is Line, is Circle -> border.asSpline(start, end, held).fits(cylinder, held)
    is BSplineCurve -> start >= border.from && end <= border.to && border.asSpline(start, end, held).fits(cylinder, held)
    else -> false
}

// A positive-weight control hull inside the outer cylinder and outside a tangent plane of the inner one fits throughout.
private fun BSplineCurve.fits(cylinder: Cylinder, held: Double): Boolean {
    val middle = (from + to) / 2.0
    val p = point(middle)
    if (abs(cylinder.signedDistance(p)) > held || weights?.any { it <= 0.0 } == true) return false
    val normal = cylinder.normal(cylinder.parameters(p))
    val floor = cylinder.radius - held
    val inside = points.all { ((it - cylinder.frame.origin) dot normal) >= floor && cylinder.signedDistance(it) <= held }
    return when {
        inside -> true
        middle <= from || middle >= to || points.all { it.distanceTo(p) <= Tolerance.DEFAULT.linear } -> false
        else -> {
            val (left, right) = splitAt(middle)
            left.fits(cylinder, held) && right.fits(cylinder, held)
        }
    }
}
