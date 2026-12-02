package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

fun box(x: Double, y: Double, z: Double, at: Vec3 = Vec3.ZERO, name: String = "box"): Body =
    Solids.box(Vec3(x, y, z), name, Frame(at, Vec3.X, Vec3.Y)).orThrow()

fun cylinder(radius: Double, height: Double, frame: Frame = Frame.WORLD, name: String = "cylinder"): Body =
    Solids.cylinder(radius, height, name, frame).orThrow()

/** Asserts [actual] is within [relative] of [expected], scaled by the expected value's size. */
fun assertNear(expected: Double, actual: Double, relative: Double = 1e-9, what: String = "") {
    val scale = maxOf(1.0, abs(expected))
    assertTrue(
        abs(expected - actual) <= relative * scale,
        "$what expected $expected, got $actual (difference ${actual - expected})",
    )
}

fun assertNear(expected: Vec3, actual: Vec3, absolute: Double = 1e-7, what: String = "") {
    assertTrue(expected.distanceTo(actual) <= absolute, "$what expected $expected, got $actual")
}

/**
 * Asserts the body is a valid closed solid that reflects exactly, and returns its mass properties. The area each face
 * bounds, which the check reads by its surface's own formula, sums to the solid's area, which rules across each face give.
 */
fun checkedProperties(body: Body): MassProperties {
    val findings = BodyCheck.findings(body)
    if (findings.isNotEmpty()) fail("invalid body: ${findings.joinToString("; ")}")
    return MassProperties.of(body).also {
        if (!body.isEmpty) assertReflectsExactly(body, it)
        assertNear(it.area, body.faces.sumOf { face -> face.boundedArea() }, 1e-9, "the areas the faces bound:")
    }
}

/** A slanted plane to reflect bodies in, square to no axis, so no symmetry of a body hides a wrong reflection. */
private val MIRROR = Transform.reflection(Vec3(3.0, -2.0, 5.0), Vec3(1.0, 2.0, 2.0))

/**
 * Asserts [body] reflects exactly: every curve's points and tangents and every surface's points and normals move as the
 * mirror moves them, and the image is a valid solid of [properties]' volume and area, its centroid reflected. Every
 * body a test checks is checked so, every kind of curve and surface the kernel builds among them.
 */
fun assertReflectsExactly(body: Body, properties: MassProperties) {
    val scale = maxOf(1.0, body.bounds.size.length)
    body.edges.forEach { edge ->
        val image = edge.curve.transformed(MIRROR)
        listOf(0.0, 0.3, 1.0).map { edge.start + (edge.end - edge.start) * it }.forEach { t ->
            val what = "${edge.curve::class.simpleName} at $t"
            assertNear(MIRROR.point(edge.curve.point(t)), image.point(t), 1e-7 * scale, "$what: point")
            val velocity = edge.curve.derivative(t)
            assertNear(MIRROR.direction(velocity), image.derivative(t), 1e-6 * maxOf(1.0, velocity.length), "$what: tangent")
        }
    }
    body.faces.forEach { face ->
        val image = face.surface.transformed(MIRROR)
        (face.edges.map { it.midpoint } + face.interiorPoints().take(1)).forEach { p ->
            val what = "${face.surface::class.simpleName} ${face.name} at $p"
            val reflected = MIRROR.point(p)
            val uv = image.parameters(reflected)
            assertNear(reflected, image.point(uv), 1e-7 * scale, "$what: point")
            assertNear(MIRROR.direction(face.surface.normal(face.surface.parameters(p))), image.normal(uv), 1e-6, "$what: normal")
        }
    }
    val mirrored = body.transformed(MIRROR)
    val findings = BodyCheck.findings(mirrored)
    if (findings.isNotEmpty()) fail("invalid reflection: ${findings.joinToString("; ")}")
    val reflected = MassProperties.of(mirrored)
    assertNear(properties.volume, reflected.volume, 1e-7, "reflected volume")
    assertNear(properties.area, reflected.area, 1e-7, "reflected area")
    assertNear(MIRROR.point(properties.centroid), reflected.centroid, 1e-6 * scale, "reflected centroid")
}

fun assertSolid(body: Body, volume: Double, area: Double, faces: Int? = null, shells: Int = 1, centroid: Vec3? = null) {
    val properties = checkedProperties(body)
    assertNear(volume, properties.volume, what = "volume")
    assertNear(area, properties.area, what = "area")
    faces?.let { assertEquals(it, body.faces.size, "face count: ${body.faces.map { face -> face.name }}") }
    assertEquals(shells, body.shells.size, "shell count")
    centroid?.let { assertNear(it, properties.centroid, what = "centroid") }
}

/**
 * Asserts that [moved], [body] with [face] moved [by], is a move that holds: the face moved back by as much gives [body]
 * again, its faces named as they were, each corner within [near] of one of its own and as many, its volume within [relative].
 * A move can be wrong and still pass the body's check; there and back says whether it was the move asked for.
 */
fun assertMovesBack(body: Body, face: FaceName, by: Double, moved: Body, relative: Double = 1e-9, near: Double = 1e-7) {
    val again = Shells.moveFace(moved, face, -by).orThrow()
    val what = "${face.value} moved $by and back:"
    assertEquals(body.faces.map { it.name }.toSet(), again.faces.map { it.name }.toSet(), "$what its faces")
    assertEquals(body.vertices.size, again.vertices.size, "$what its corners")
    body.vertices.forEach { vertex ->
        val nearest = again.vertices.minOf { it.position.distanceTo(vertex.position) }
        assertTrue(nearest <= near, "$what a corner at ${vertex.position} is $nearest mm from the nearest it has")
    }
    assertNear(MassProperties.of(body).volume, MassProperties.of(again).volume, relative, "$what its volume")
}

/** [face], an arc of a cylinder between two straight rails, either running on as an edge along its line, on the same arc written as a rational B-spline spanning the face alone. */
fun splinedArc(face: Face): Face {
    val cylinder = face.surface as Cylinder
    val axis = cylinder.frame.z
    val along = { p: Vec3 -> (p - cylinder.frame.origin) dot axis }
    val rails = face.edges.filter { it.curve is Line }
    // From the axis to each rail: an edge along a rail's line, beyond where the rail ends, runs from the same spoke.
    val spokes = rails.map { rail -> rail.startVertex.position.let { it - cylinder.frame.origin - axis * along(it) } }
        .let { all -> listOf(all.first(), all.maxBy { it.distanceTo(all.first()) }) }
    val ends = rails.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.map(along)
    val cosine = (spokes[0] dot spokes[1]) / (spokes[0].length * spokes[1].length)
    val net = listOf(ends.min(), ends.max()).map { t ->
        val centre = cylinder.frame.origin + axis * t
        listOf(centre + spokes[0], centre + (spokes[0] + spokes[1]) / (1.0 + cosine), centre + spokes[1])
    }
    val weights = List(2) { listOf(1.0, sqrt((1.0 + cosine) / 2.0), 1.0) }
    val surface = BSplineSurface(1, 2, listOf(0.0, 0.0, 1.0, 1.0), listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0), net, weights)
    val middle = face.edges.first().midpoint
    val outward = (surface.normal(surface.parameters(middle)) dot face.normalAt(middle)) > 0.0
    return Face(surface, outward, face.loops, face.name)
}
