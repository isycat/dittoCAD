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
        if (blends.map { it.radius }.distinct().size > 1) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "fillets of different radii meeting at a corner are not built yet",
                listOf(vertex.position),
                names,
            )
        }
        val radius = blends.first().radius
        // The ball sits inside all three faces at a convex corner and outside them at a concave one, on every fillet's path.
        val onPaths = { centre: Vec3 -> blends.all { abs(abs(it.surface.signedDistance(centre)) - radius) <= tolerance.linear } }
        val (centre, convex) = listOf(true, false).firstNotNullOfOrNull { convex ->
            ballCentre(vertex, faces, radius, convex)?.takeIf(onPaths)?.let { it to convex }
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

    /**
     * The point a [radius] from each of [faces], inside all of them for convex fillets and outside for concave ones, by
     * Newton's method from the corner moved in along the faces' normals; null where it does not settle there.
     */
    private fun ballCentre(vertex: Vertex, faces: List<Face>, radius: Double, convex: Boolean): Vec3? {
        val side = if (convex) -1.0 else 1.0
        val outward = { face: Face, p: Vec3 -> face.surface.gradient(p) * (if (face.forward) 1.0 else -1.0) }
        val distance = { face: Face, p: Vec3 -> face.surface.signedDistance(p) * (if (face.forward) 1.0 else -1.0) }
        val start = vertex.position + faces.fold(Vec3.ZERO) { sum, face -> sum + outward(face, vertex.position) } * (side * radius)
        val settled = (0 until CENTRE_STEPS).fold(start) { p, _ ->
            val (a, b, c) = faces.map { outward(it, p) }
            val miss = Vec3(
                distance(faces[0], p) - side * radius,
                distance(faces[1], p) - side * radius,
                distance(faces[2], p) - side * radius,
            )
            val determinant = a dot (b cross c)
            if (abs(determinant) <= tolerance.angular) return null
            p - ((b cross c) * miss.x + (c cross a) * miss.y + (a cross b) * miss.z) / determinant
        }
        val fits = faces.all { abs(distance(it, settled) - side * radius) <= tolerance.linear }
        return settled.takeIf { fits && it.distanceTo(vertex.position) <= radius * CENTRE_REACH }
    }

    private companion object {
        const val CENTRE_STEPS = 40
        const val CENTRE_REACH = 8.0
    }
}
