package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.bending
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * [body] with each B-spline face beside the two of one of [edges], within a chamfer of [size]'s reach, on the cylinder it
 * follows, as a file writes the root of a thread, or [flat] too, on the plane it follows, so that a wedge can stop at the
 * whole of it. Every other face stays.
 */
internal class PlainWalls(body: Body, edges: List<Edge>, size: Double, fit: Tolerance, flat: Boolean = false) {
    private val written: Map<Face, Face>

    /** The body to work on. */
    val round: Body

    init {
        val within = maxOf(fit.linear, minOf(body.fit, LOOSEST_FIT))
        val sides = edges.flatMap(body::facesOn).distinct()
        val beside = sides.flatMap(Face::edges).flatMap(body::facesOn).distinct().filter { it !in sides }
        written = beside.filter { face -> face.surface is BSplineSurface && edges.any { it.bounds.overlaps(face.bounds, 2 * size) } }
            .mapNotNull { face ->
                (face.onItsCylinder(fit.linear) ?: if (flat) face.onItsPlane(within) else null)?.let { it to face }
            }.toMap()
        val floors = written.entries.associate { (floor, face) -> face to floor }
        round = if (floors.isEmpty()) body else Body(body.faces.map { floors[it] ?: it })
    }

    /** How many faces it reads so. */
    val count: Int get() = written.size

    /** [made] of [round], each such face it leaves as it was the one the file wrote. */
    fun written(made: Body): Body = if (made.faces.none(written::containsKey)) made else Body(made.faces.map { written[it] ?: it })
}

/** This face on the cylinder that its edges and its middle lie [within] of; null where there is none, or it is flat. */
private fun Face.onItsCylinder(within: Double): Face? =
    if (onItsPlane(within) != null) null else points().let { points -> on(cylinderRound(points), points, within) }

/** This face on the plane that its edges and its middle lie [within] of; null where there is none. */
private fun Face.onItsPlane(within: Double): Face? {
    val points = points()
    val normal = edges.fold(Vec3.ZERO) { sum, edge -> sum + normalAt(edge.midpoint) }.normalized()
    return on(Plane(Frame.fromZ(points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble(), normal)), points, within)
}

private fun Face.on(plain: Surface?, points: List<Vec3>, within: Double): Face? {
    if (plain == null || points.any { abs(plain.signedDistance(it)) > within }) return null
    val at = points.first()
    return Face(plain, (normalAt(at) dot plain.normal(plain.parameters(at))) > 0.0, loops, name, origins)
}

/** Points all along the edges of this face, and halfway across it between them. */
private fun Face.points(): List<Vec3> {
    val rim = edges.flatMap(Edge::sampled)
    val at = rim.map(surface::parameters)
    return rim + at.indices.map { surface.point((at[it] + at[(it + at.size / 2) % at.size]) * (1.0 / 2.0)) }
}

/** The cylinder that [points] lie nearest to, by least squares of its section's equation, its axis the way the surface runs straight. */
private fun Face.cylinderRound(points: List<Vec3>): Cylinder? {
    val bends = edges.map { surface.bending(it.midpoint) }
    if (!bends.all { it.runs }) return null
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

/** Points all along this edge, its ends among them. */
internal fun Edge.sampled(): List<Vec3> = listOf(start, end).halved().halved().halved().map(curve::point)

/** These and what lies halfway between each two next to each other. */
private fun List<Double>.halved(): List<Double> = take(1) + zipWithNext { one, next -> listOf((one + next) / 2.0, next) }.flatten()
