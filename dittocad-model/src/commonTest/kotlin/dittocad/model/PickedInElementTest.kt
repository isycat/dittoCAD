package dittocad.model

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Element
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Locating
import dittocad.model.evaluation.inCoordinatesOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A construction point, line or plane made from picks on the model inside a placed element is kept in that element's
 * coordinates, as every place is: it lies where it was picked, and goes where its element goes after. Numbers that are
 * not plain lengths were typed, and are kept as they are.
 */
class PickedInElementTest {
    private val moved = listOf("10 mm", "-5 mm", "3 mm")
    private val turned = listOf("0 deg", "20 deg", "90 deg")

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { assertEquals(emptyList(), it.problems) }

    private fun mm(vararg values: Double) = values.map { "$it mm" }

    /** Element E1, placed by [place], and [datum], picked where the part's coordinates are, made in it as picks are kept. */
    private fun pickedIn(datum: Datum, place: (Element) -> Element): Pair<Part, FeatureId> {
        val (held, element) = Part().addingElement("held")
        val part = held.copy(elements = held.elements.map(place))
        val frame = evaluate(part).frames[element] ?: Transform.IDENTITY
        return part.adding("picked", ConstructionFeature(inCoordinatesOf(datum, frame)), element = element)
    }

    private fun Part.geometryOf(feature: FeatureId): DatumGeometry = evaluate(this).datums.getValue(feature)

    private fun Part.placedAgain() = copy(
        elements = elements.map {
            it.copy(location = listOf("-7 mm", "4 mm", "0 mm"), rotation = turned)
        },
    )

    private fun near(a: Vec3, b: Vec3) = a.distanceTo(b) <= 1e-6

    private fun assertSamePlane(expected: Frame, actual: DatumGeometry, what: String) {
        val frame = (actual as DatumGeometry.Plane).frame
        assertTrue(
            near(expected.origin, frame.origin) && near(expected.x, frame.x) && near(expected.y, frame.y),
            "$what: expected $expected, got $frame",
        )
    }

    private fun DatumGeometry.carried(by: Transform): DatumGeometry = when (this) {
        is DatumGeometry.Point -> DatumGeometry.Point(by.point(at))
        is DatumGeometry.Line -> copy(origin = by.point(origin), direction = by.direction(direction))
        is DatumGeometry.Plane -> DatumGeometry.Plane(frame.transformed(by))
    }

    /** Where [feature] lies in [part] carried from where it stood to where its element stands placed again. */
    private fun assertGoesWithItsElement(part: Part, feature: FeatureId) {
        val before = Locating.transformOf(part.elements.single(), emptyMap())
        val again = part.placedAgain()
        val after = Locating.transformOf(again.elements.single(), emptyMap())
        val expected = part.geometryOf(feature).carried(after after before.inverse())
        val actual = again.geometryOf(feature)
        when (expected) {
            is DatumGeometry.Point -> assertTrue(near(expected.at, (actual as DatumGeometry.Point).at), "went with it: $expected, $actual")
            is DatumGeometry.Line -> (actual as DatumGeometry.Line).let {
                assertTrue(near(expected.origin, it.origin) && near(expected.direction, it.direction), "went with it: $expected, $it")
            }
            is DatumGeometry.Plane -> assertSamePlane(expected.frame, actual, "went with it")
        }
    }

    @Test
    fun aPointPickedInAMovedTurnedElementLiesWhereItWasPicked() {
        val (part, point) = pickedIn(Datum.Point(mm(12.0, 3.5, -4.0))) { it.copy(location = moved, rotation = turned) }
        val at = (part.geometryOf(point) as DatumGeometry.Point).at
        assertTrue(near(Vec3(12.0, 3.5, -4.0), at), "where it was picked, got $at")
        assertGoesWithItsElement(part, point)
    }

    @Test
    fun aPlaneThroughThreePickedPointsInAMovedTurnedElementLiesWhereItWasPicked() {
        val (a, b, c) = Triple(Vec3(1.0, 2.0, 3.0), Vec3(6.0, 2.0, 3.0), Vec3(1.0, 9.0, 4.0))
        val picked = Datum.ThroughPoints(listOf(a, b, c).map { mm(it.x, it.y, it.z) })
        val (part, plane) = pickedIn(picked) { it.copy(location = moved, rotation = turned) }
        val x = (b - a).normalized()
        val normal = ((b - a) cross (c - a)).normalized()
        assertSamePlane(Frame(a, x, normal cross x), part.geometryOf(plane), "where it was picked")
        assertGoesWithItsElement(part, plane)
    }

    @Test
    fun aPlaneOnAPickedFaceInAMovedElementLiesWhereItWasPicked() {
        val (part, plane) = pickedIn(Datum.Plane(SketchPlane.XZ, mm(4.0, 7.0, 2.0))) { it.copy(location = moved) }
        assertSamePlane(Frame(Vec3(4.0, 7.0, 2.0), Vec3.X, Vec3.Z), part.geometryOf(plane), "where it was picked")
        assertGoesWithItsElement(part, plane)
    }

    @Test
    fun aPlaneOnAPickedFaceInATurnedElementLiesWhereItWasPicked() {
        val (part, plane) = pickedIn(Datum.Plane(SketchPlane.XZ, mm(4.0, 7.0, 2.0))) { it.copy(location = moved, rotation = turned) }
        assertSamePlane(Frame(Vec3(4.0, 7.0, 2.0), Vec3.X, Vec3.Z), part.geometryOf(plane), "where it was picked")
        assertGoesWithItsElement(part, plane)
    }

    @Test
    fun aLineThroughAPickedPointInATurnedElementLiesWhereItWasPicked() {
        val (part, line) = pickedIn(Datum.Line(Axis.Y, mm(4.0, 7.0, 2.0), Direction.ALONG)) { it.copy(location = moved, rotation = turned) }
        val placed = part.geometryOf(line) as DatumGeometry.Line
        assertTrue(
            near(Vec3(4.0, 7.0, 2.0), placed.origin) && near(Vec3.Y, placed.direction) && placed.ray,
            "where it was picked, got $placed",
        )
        assertGoesWithItsElement(part, line)
    }

    @Test
    fun aPointPickedInAnElementThatStandsWhereThePartDoesIsKeptAsPicked() {
        val picked = Datum.Point(mm(12.0, 3.5, -4.0))
        val (part, point) = pickedIn(picked) { it }
        assertEquals(picked, (part.feature(point).definition as ConstructionFeature).datum)
    }

    @Test
    fun numbersTypedAsExpressionsAreKeptAsTheyAre() {
        val typed = Datum.Point(listOf("width / 2", "3 mm", "0 mm"))
        val place = Transform.translation(Vec3(10.0, -5.0, 3.0))
        assertEquals(typed, inCoordinatesOf(typed, place))
    }
}
