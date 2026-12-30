package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/** A fillet as a ball corner sees it: its edge, its two faces, its ball's radius and the surface the ball sweeps. */
internal class Rolled(val edge: Edge, val faces: Pair<Face, Face>, val radius: Double, val surface: Surface)

/**
 * Three fillets of one radius at a corner of three faces, planar or curved: the ball touching all three faces sits where
 * the fillets' paths meet, each fillet ends on the great circle of that ball square to its own path there, and the
 * sphere's patch between the three circles fills the corner. The ball's centre is a radius from each face, found by
 * Newton's method on the three distances from the corner moved in along the faces' normals.
 */
internal class BallCorner(
    private val vertex: Vertex,
    private val blends: List<Rolled>,
    private val faces: List<Face>,
    private val name: String,
    private val tolerance: Tolerance,
) {
    fun joint(): Joint {
        val names = faces.map(Face::name)
        if (blends.map { it.radius }.distinct().size > 1) unequal(vertex, names)
        val radius = blends.first().radius
        // The ball sits inside all three faces at a convex corner and outside them at a concave one, on every fillet's path.
        val onPaths = { centre: Vec3 -> blends.all { abs(abs(it.surface.signedDistance(centre)) - radius) <= tolerance.linear } }
        val (centre, convex) = listOf(true, false).firstNotNullOfOrNull { convex ->
            ballCentre(vertex.position, faces, radius, convex, tolerance)?.takeIf(onPaths)?.let { it to convex }
        } ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "fillets at a corner whose balls do not meet in one ball touching all three faces are not built yet",
            listOf(vertex.position),
            names,
        )
        val touch = faces.associateWith { face -> Vertex(face.surface.point(face.surface.parameters(centre))) }
        val arcs = blends.associate { blend ->
            val greatCircle = Circle(Frame.fromZ(centre, pathDirection(blend.surface, centre)), radius)
            blend.edge to along(greatCircle, touch.getValue(blend.faces.first), touch.getValue(blend.faces.second), vertex.position)
        }
        val middle = (touch.values.map(Vertex::position).reduce(Vec3::plus) / touch.size.toDouble() - centre).normalized()
        val sphere = Sphere(Frame.fromZ(centre, middle.anyPerpendicular(), -middle), radius)
        val cornerName = FaceName(faces.map { it.name.value }.sorted().joinToString("|", "$name[", "]"))
        val patch = Face(sphere, convex, listOf(closedLoop(arcs.values.toList(), sphere, convex)), cornerName)
        return Joint(
            contacts = blends.flatMap { blend -> blend.faces.toList().map { (blend.edge to it) to touch.getValue(it) } }.toMap(),
            blendEnds = arcs.mapValues { listOf(it.value) },
            corners = listOf(patch),
        )
    }

    /** The direction of the path a ball sweeping [surface] takes through [centre]. */
    private fun pathDirection(surface: Surface, centre: Vec3): Vec3 = when (surface) {
        is Cylinder -> surface.frame.z
        is Torus -> (surface.frame.z cross (centre - surface.frame.origin)).normalized()
        is Pipe -> surface.spine.derivative(surface.spine.parameter(centre)).normalized()
        else -> fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "a ball corner of blends sweeping a ${surface::class.simpleName} is not built yet",
            listOf(centre),
        )
    }
}

/**
 * The point a [radius] from each of [faces], inside all of them for convex fillets and outside for concave ones, by
 * Newton's method from [from], a corner or an edge between them, moved in along the faces' normals; null where it does
 * not settle near there.
 */
internal fun ballCentre(from: Vec3, faces: List<Face>, radius: Double, convex: Boolean, tolerance: Tolerance): Vec3? {
    val side = if (convex) -1.0 else 1.0
    val f0 = faces[0]
    val f1 = faces[1]
    val f2 = faces[2]
    val s0 = if (f0.forward) 1.0 else -1.0
    val s1 = if (f1.forward) 1.0 else -1.0
    val s2 = if (f2.forward) 1.0 else -1.0
    val target = side * radius
    var p = from + (f0.surface.gradient(from) * s0 + f1.surface.gradient(from) * s1 + f2.surface.gradient(from) * s2) * target
    var steps = 0
    while (steps++ < CENTRE_STEPS) {
        val a = f0.surface.gradient(p) * s0
        val b = f1.surface.gradient(p) * s1
        val c = f2.surface.gradient(p) * s2
        val m0 = f0.surface.signedDistance(p) * s0 - target
        val m1 = f1.surface.signedDistance(p) * s1 - target
        val m2 = f2.surface.signedDistance(p) * s2 - target
        val bc = b cross c
        val determinant = a dot bc
        if (abs(determinant) <= tolerance.angular) return null
        val next = p - (bc * m0 + (c cross a) * m1 + (a cross b) * m2) / determinant
        if (next == p) break
        p = next
    }
    val fits = abs(f0.surface.signedDistance(p) * s0 - target) <= tolerance.linear &&
        abs(f1.surface.signedDistance(p) * s1 - target) <= tolerance.linear &&
        abs(f2.surface.signedDistance(p) * s2 - target) <= tolerance.linear
    return p.takeIf { fits && it.distanceTo(from) <= radius * CENTRE_REACH }
}

private const val CENTRE_STEPS = 40
private const val CENTRE_REACH = 8.0
