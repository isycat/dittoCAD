package dittocad.viewport

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.round

/** A fact about the selection, drawn next to [anchor] in the viewport rather than in a status bar. */
data class Measurement(val label: String, val value: String, val anchor: Vec3)

/** The nearest face a ray meets on exact geometry, independent of how the face is meshed. */
fun pickExact(scene: Scene, ray: Ray, tolerance: Tolerance = Tolerance.DEFAULT): FaceKey? {
    val line = Line(ray.origin, ray.direction)
    return scene.bodies.flatMap { body ->
        val reach = ray.origin.distanceTo(body.body.bounds.center) + body.body.bounds.size.length
        body.body.faces.mapNotNull { face ->
            nearestHit(face, line, reach, tolerance)?.let {
                it to
                    FaceKey(body.id, face)
            }
        }
    }.minByOrNull { it.first }?.second
}

/** How far along [line] it first meets [face], or null if it misses. */
private fun nearestHit(face: Face, line: Line, reach: Double, tolerance: Tolerance): Double? =
    curveSurfaceContact(line, 0.0, reach, face.surface, tolerance).parameters
        .filter { t -> face.locate(line.point(t), tolerance) != Containment.OUTSIDE }
        .minOrNull()

/** What selecting [key] shows: the face's kind, size, orientation and their angles to the model axes. */
fun inspect(key: FaceKey): List<Measurement> {
    val face = key.face
    val anchor = face.edges.first().midpoint
    val area = MassProperties.of(Body(listOf(face))).area
    val common = Measurement("area", "${round3(area)} mm²", anchor)
    return when (val surface = face.surface) {
        is Plane -> {
            val normal = face.normalAt(anchor)
            listOf(
                Measurement("plane", key.face.name.value, anchor),
                common,
                Measurement("normal", text(normal), anchor),
            ) +
                axisAngles("normal", normal, anchor)
        }
        is Cylinder -> listOf(
            Measurement("cylinder", key.face.name.value, anchor),
            Measurement("radius", "${round3(surface.radius)} mm", anchor),
            Measurement("diameter", "${round3(2 * surface.radius)} mm", anchor),
            Measurement("axis", text(surface.frame.z), anchor),
            common,
        ) +
            axisAngles("axis", surface.frame.z, anchor)
        is Sphere -> listOf(
            Measurement("sphere", key.face.name.value, anchor),
            Measurement("radius", "${round3(surface.radius)} mm", anchor),
            Measurement("diameter", "${round3(2 * surface.radius)} mm", anchor),
            Measurement("centre", text(surface.frame.origin), anchor),
            common,
        )
        is Torus -> listOf(
            Measurement("torus", key.face.name.value, anchor),
            Measurement("radius", "${round3(surface.minor)} mm", anchor),
            Measurement("radius to the axis", "${round3(surface.major)} mm", anchor),
            Measurement("axis", text(surface.frame.z), anchor),
            common,
        )
        is Cone -> listOf(
            Measurement("cone", key.face.name.value, anchor),
            Measurement("half angle", "${round3(atan(abs(surface.slope)) * DEGREES)}°", anchor),
            Measurement("axis", text(surface.frame.z), anchor),
            common,
        )
    }
}

private fun axisAngles(what: String, direction: Vec3, anchor: Vec3): List<Measurement> =
    listOf("X" to Vec3.X, "Y" to Vec3.Y, "Z" to Vec3.Z).map { (name, axis) ->
        Measurement("$what to $name", "${round3(acos((direction dot axis).coerceIn(-1.0, 1.0)) * DEGREES)}°", anchor)
    }

/**
 * The least distance between two bodies, measured between their display meshes: within the meshes' chord tolerance
 * of the exact distance, and labelled as such. Returns the distance and the two nearest points, from [a] to [b].
 */
fun meshClearance(a: BodyMesh, b: BodyMesh): Triple<Double, Vec3, Vec3> {
    val forward = nearestPair(a, b)
    val backward = nearestPair(b, a)
    return if (forward.first <= backward.first) forward else Triple(backward.first, backward.third, backward.second)
}

/** The vertex of [from] nearest any triangle of [to], with the point it is nearest. */
private fun nearestPair(from: BodyMesh, to: BodyMesh): Triple<Double, Vec3, Vec3> {
    val triangles = to.faces.flatMap { face ->
        (face.triangles.indices step 3).map { t ->
            Triple(
                face.positions[face.triangles[t]],
                face.positions[
                    face.triangles[
                        t +
                            1,
                    ],
                ],
                face.positions[face.triangles[t + 2]],
            )
        }
    }
    return from.faces.asSequence().flatMap { it.positions }.map { point ->
        val closest = triangles.map { (a, b, c) -> closestOnTriangle(point, a, b, c) }.minBy { it.distanceTo(point) }
        Triple(point.distanceTo(closest), point, closest)
    }.minBy { it.first }
}

/** The point of triangle (a, b, c) nearest [p]: its projection onto the plane when that falls inside, else the nearest edge point. */
private fun closestOnTriangle(p: Vec3, a: Vec3, b: Vec3, c: Vec3): Vec3 {
    val normal = (b - a) cross (c - a)
    val area = normal dot normal
    if (area > 0.0) {
        val projected = p - normal * (((p - a) dot normal) / area)
        val inside = listOf(a to b, b to c, c to a).all { (from, to) -> ((to - from) cross (projected - from)) dot normal >= 0.0 }
        if (inside) return projected
    }
    return listOf(closestOnSegment(p, a, b), closestOnSegment(p, b, c), closestOnSegment(p, c, a)).minBy { it.distanceTo(p) }
}

private fun closestOnSegment(p: Vec3, a: Vec3, b: Vec3): Vec3 {
    val along = b - a
    val length = along dot along
    if (length == 0.0) return a
    return a + along * (((p - a) dot along) / length).coerceIn(0.0, 1.0)
}

private fun round3(value: Double): String {
    val rounded = round(value * THOUSAND) / THOUSAND
    val text = rounded.toString()
    return if (text.endsWith(".0")) text.dropLast(2) else text
}

private fun text(v: Vec3) = "(${round3(clean(v.x))}, ${round3(clean(v.y))}, ${round3(clean(v.z))})"

private fun clean(value: Double) = if (abs(value) < NEGLIGIBLE) 0.0 else value

private const val DEGREES = 180.0 / PI
private const val THOUSAND = 1000.0
private const val NEGLIGIBLE = 1e-12
