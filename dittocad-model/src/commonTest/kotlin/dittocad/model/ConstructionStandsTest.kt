package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Part
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A construction plane, line or point is a thing like any other (Model: attributes): it stands where its own location
 * and rotation put it, carried from where its numbers place it, then where its element stands.
 */
class ConstructionStandsTest {
    private fun made(datum: Datum, location: List<String>, rotation: List<String> = listOf("0 deg", "0 deg", "0 deg")): DatumGeometry {
        val (part, id) = Part().adding("construction", ConstructionFeature(datum))
        val standing = part.updating(id) { it.copy(location = location, rotation = rotation) }
        val evaluation = Evaluator().evaluate(standing)
        assertEquals(emptyList(), evaluation.problems)
        return evaluation.datums.getValue(id)
    }

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue((expected - actual).length <= 1e-9, "$what: expected $expected, got $actual")

    @Test
    fun aPointStandsWhereItsLocationCarriesIt() {
        val point = assertIs<DatumGeometry.Point>(made(Datum.Point(listOf("1 mm", "2 mm", "3 mm")), listOf("10 mm", "0 mm", "0 mm")))
        assertNear(Vec3(11.0, 2.0, 3.0), point.at, "the point")
    }

    @Test
    fun aLineStandsWhereItsLocationCarriesIt() {
        val line = assertIs<DatumGeometry.Line>(made(Datum.Line(Axis.X, listOf("0 mm", "10 mm", "0 mm")), listOf("0 mm", "0 mm", "3 mm")))
        assertNear(Vec3(0.0, 10.0, 3.0), line.origin, "the line's origin")
        assertNear(Vec3.X, line.direction, "the line's way")
    }

    @Test
    fun aPlaneTurnsByItsRotationAndStandsWhereItsLocationCarriesIt() {
        val plane = assertIs<DatumGeometry.Plane>(
            made(
                Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "15 mm")),
                listOf("5 mm", "0 mm", "0 mm"),
                listOf("90 deg", "0 deg", "0 deg"),
            ),
        )
        // Turned a quarter about X through its own origin, the part's zero: its normal Z runs along -Y, its point (0, 0, 15) to (0, -15, 0).
        assertNear(Vec3(0.0, -1.0, 0.0), plane.frame.z, "the plane's normal")
        assertTrue(
            abs(plane.frame.z dot (plane.frame.origin - Vec3(5.0, -15.0, 0.0))) <= 1e-9,
            "the plane passes through (5, -15, 0): ${plane.frame}",
        )
    }

    @Test
    fun aLineTurnsByItsRotation() {
        val line = assertIs<DatumGeometry.Line>(
            made(Datum.Line(Axis.X, listOf("0 mm", "0 mm", "0 mm")), listOf("0 mm", "0 mm", "0 mm"), listOf("0 deg", "0 deg", "90 deg")),
        )
        assertNear(Vec3.Y, line.direction, "a line along X turned a quarter about Z runs along Y")
    }
}
