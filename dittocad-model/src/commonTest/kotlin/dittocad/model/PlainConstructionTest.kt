package dittocad.model

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Part
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.pickedGeometry
import dittocad.model.evaluation.plainStanding
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Construction standing where it was placed, written as a plain plane, line or point with its own location and rotation
 * (Model: attributes): a plane is its own XY, a line its own Z, a point its own origin. Read back, it stands where it was.
 */
class PlainConstructionTest {
    private fun madeBack(geometry: DatumGeometry): DatumGeometry {
        val plain = plainStanding(geometry, Transform.IDENTITY)
        val (part, id) = Part().adding("made", ConstructionFeature(plain.datum))
        val placed = part.updating(id) { it.copy(location = plain.location, rotation = plain.rotation) }
        return assertIs<DatumGeometry>(Evaluator().evaluate(placed).datums[id])
    }

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue((expected - actual).length <= NEAR, "$what: expected $expected, got $actual")

    @Test
    fun aSlantedPlaneStandsWhereItWasWithItsAxes() {
        val x = Vec3(1.0, 1.0, 0.0).normalized()
        val y = Vec3(0.0, 0.0, 0.8) + Vec3(-1.0, 1.0, 0.0).normalized() * 0.6
        val square = Frame(Vec3(3.0, -4.0, 7.5), x, y)
        val back = assertIs<DatumGeometry.Plane>(madeBack(DatumGeometry.Plane(square))).frame
        assertNear(square.origin, back.origin, "its origin")
        assertNear(square.x, back.x, "its x axis")
        assertNear(square.z, back.z, "its normal")
    }

    @Test
    fun aLineAndARayStandWhereTheyWere() {
        val way = Vec3(-1.0, 2.0, 2.0).normalized()
        val line = assertIs<DatumGeometry.Line>(madeBack(DatumGeometry.Line(Vec3(1.0, 2.0, 3.0), way)))
        assertNear(Vec3(1.0, 2.0, 3.0), line.origin, "its origin")
        assertNear(way, line.direction, "its way")
        val ray = assertIs<DatumGeometry.Line>(madeBack(DatumGeometry.Line(Vec3.ZERO, -Vec3.Z, ray = true)))
        assertEquals(true, ray.ray, "a ray stays a ray")
        assertNear(-Vec3.Z, ray.direction, "running the way it ran")
    }

    @Test
    fun aPlaneAtAnAngleIsReadWhereItEvaluates() {
        val datum = ConstructionPick.AtAngle(listOf(1.0, 2.0, 3.0), listOf(0.0, 0.0, 1.0), listOf(1.0, 0.0, 0.0), "30 deg")
        val (part, id) = Part().placing("made", datum)
        val evaluated = assertIs<DatumGeometry.Plane>(Evaluator().evaluate(part).datums[id]).frame
        val read = assertIs<DatumGeometry.Plane>(pickedGeometry(datum)).frame
        assertNear(evaluated.origin, read.origin, "its origin")
        assertNear(evaluated.x, read.x, "its x axis")
        assertNear(evaluated.z, read.z, "its normal")
        assertEquals(null, pickedGeometry(datum.copy(angle = "tilt")), "an angle a parameter gives is not a picked number")
    }

    @Test
    fun aPointStandsWhereItWas() {
        assertNear(Vec3(1.5, -2.0, 9.0), assertIs<DatumGeometry.Point>(madeBack(DatumGeometry.Point(Vec3(1.5, -2.0, 9.0)))).at, "there")
    }

    private companion object {
        const val NEAR = 1e-9
    }
}
