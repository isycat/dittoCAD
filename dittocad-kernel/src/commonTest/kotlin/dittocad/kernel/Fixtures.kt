package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.abs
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

/** Asserts the body is a valid closed solid and returns its mass properties. */
fun checkedProperties(body: Body): MassProperties {
    val findings = BodyCheck.findings(body)
    if (findings.isNotEmpty()) fail("invalid body: ${findings.joinToString("; ")}")
    return MassProperties.of(body)
}

fun assertSolid(body: Body, volume: Double, area: Double, faces: Int? = null, shells: Int = 1, centroid: Vec3? = null) {
    val properties = checkedProperties(body)
    assertNear(volume, properties.volume, what = "volume")
    assertNear(area, properties.area, what = "area")
    faces?.let { assertEquals(it, body.faces.size, "face count: ${body.faces.map { face -> face.name }}") }
    assertEquals(shells, body.shells.size, "shell count")
    centroid?.let { assertNear(it, properties.centroid, what = "centroid") }
}
