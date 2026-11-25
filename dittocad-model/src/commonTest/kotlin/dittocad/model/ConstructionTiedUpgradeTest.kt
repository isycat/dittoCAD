package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Upgrades
import dittocad.model.evaluation.cornerAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Format 140 (CON-08; Model: links, non-destructive): construction that found its own place on the model, read from an
 * older file, is a plain plane, line or point held there by link parts. It stands where it stood, and follows the model
 * as it did when the model changes.
 */
class ConstructionTiedUpgradeTest {
    private val plate = Part().withParameter("thickness", "20 mm")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")).first
        .adding(
            "hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("4 mm"),
                "-40 mm",
                origin = listOf("20 mm", "20 mm", "30 mm"),
                operation = Operation.Cut(),
            ),
        ).first
    private val body = BodyId("F1")
    private val bodies = Evaluator().evaluate(plate).bodies
    private fun face(name: String) = FaceLink(body, name)
    private fun corner(x: Double, y: Double, z: Double): Anchor = checkNotNull(cornerAt(plate.id, body, Vec3(x, y, z), bodies))

    /** [datum] made in the plate as a file before 140 has it, then read as now: the part, the made one and the document. */
    private fun upgraded(datum: Datum): Triple<Part, FeatureId, Document> {
        val (part, id) = plate.adding("made", ConstructionFeature(datum))
        val evaluation = Evaluator().evaluate(part)
        val (tied, links) = Upgrades.tyingConstruction(part, evaluation, FORMAT_BEFORE)
        return Triple(tied, id, Document.of(tied).copy(snapLinks = links))
    }

    private fun geometry(document: Document, id: FeatureId, thickness: String = "20 mm"): DatumGeometry {
        val part = document.parts.single().withParameter("thickness", thickness)
        val evaluation = Evaluator().evaluate(document.copy(parts = listOf(part)), part.id)
        return checkNotNull(evaluation.datums[id]) { "${evaluation.outcomes[id]}" }
    }

    private fun before(datum: Datum, thickness: String): DatumGeometry {
        val (part, id) = plate.withParameter("thickness", thickness).adding("made", ConstructionFeature(datum))
        return checkNotNull(Evaluator().evaluate(part).datums[id])
    }

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue((expected - actual).length <= WRITTEN, "$what: expected $expected, got $actual")

    private fun assertSamePlane(expected: DatumGeometry, actual: DatumGeometry, what: String) {
        val (was, now) = assertIs<DatumGeometry.Plane>(expected).frame to assertIs<DatumGeometry.Plane>(actual).frame
        assertNear(was.origin, now.origin, "$what: its origin")
        assertNear(was.x, now.x, "$what: its x axis")
        assertNear(was.z, now.z, "$what: its normal")
    }

    private fun assertMadePlain(document: Document, id: FeatureId) {
        val datum = (document.parts.single().feature(id).definition as ConstructionFeature).datum
        assertTrue(datum is Datum.Plane || datum is Datum.Line || datum is Datum.Point, "made plain: $datum")
        assertTrue(document.snapLinks.isNotEmpty(), "and tied by links")
    }

    @Test
    fun aPlaneOnAFaceIsAPlainPlaneOnItItsOffsetOnItsLink() {
        val datum = Datum.OnFace(face("F1.top"), listOf("10 mm", "5 mm", "3 mm"))
        val (_, id, document) = upgraded(datum)
        assertMadePlain(document, id)
        assertEquals(listOf("3 mm"), document.snapLinks.filter { it.offset.isNotBlank() }.map { it.offset }, "its offset kept as written")
        listOf("20 mm", "26 mm").forEach { assertSamePlane(before(datum, it), geometry(document, id, it), "thickness $it") }
    }

    @Test
    fun aLineOnAHolesAxisIsAPlainLineAlongIt() {
        val wall = bodies.getValue(body).faces.first { it.name.value.startsWith("F2.") && it.surface is dittocad.kernel.geometry.Cylinder }
        val datum = Datum.OnAxis(FaceLink(body, wall.name.value))
        val (_, id, document) = upgraded(datum)
        assertMadePlain(document, id)
        val was = assertIs<DatumGeometry.Line>(before(datum, "20 mm"))
        val now = assertIs<DatumGeometry.Line>(geometry(document, id))
        assertTrue((was.direction.normalized() cross now.direction.normalized()).length <= WRITTEN, "along the axis")
        assertTrue(((now.origin - was.origin) cross was.direction.normalized()).length <= WRITTEN, "through it")
    }

    @Test
    fun aPointMidwayAndAtACentroidStandWhereTheyDidAndFollow() {
        val midway = Datum.Between(listOf(corner(0.0, 0.0, 20.0), corner(70.0, 40.0, 20.0)))
        // The top, which the hole cuts: the point waits for the hole, as the centroid of the top it was did.
        val centroid = Datum.Centroid(listOf(face("F1.top")))
        listOf(midway, centroid).forEach { datum ->
            val (_, id, document) = upgraded(datum)
            assertMadePlain(document, id)
            listOf("20 mm", "26 mm").forEach { thickness ->
                val was = assertIs<DatumGeometry.Point>(before(datum, thickness)).at
                assertNear(was, assertIs<DatumGeometry.Point>(geometry(document, id, thickness)).at, "$datum at $thickness")
            }
        }
    }

    @Test
    fun aLineAndAPlaneThroughCornersFollowThem() {
        val line = Datum.Through(listOf(corner(0.0, 0.0, 20.0), corner(70.0, 40.0, 0.0)))
        val (_, lineId, lined) = upgraded(line)
        assertMadePlain(lined, lineId)
        val was = assertIs<DatumGeometry.Line>(before(line, "26 mm"))
        val now = assertIs<DatumGeometry.Line>(geometry(lined, lineId, "26 mm"))
        assertTrue((was.direction.normalized() cross now.direction.normalized()).length <= WRITTEN, "along the corners: $now")
        assertNear(was.origin, now.origin, "from the first")
        val plane = Datum.Through(listOf(corner(0.0, 0.0, 20.0), corner(70.0, 0.0, 0.0), corner(0.0, 40.0, 20.0)))
        val (_, planeId, planed) = upgraded(plane)
        assertMadePlain(planed, planeId)
        listOf("20 mm", "26 mm").forEach { assertSamePlane(before(plane, it), geometry(planed, planeId, it), "thickness $it") }
    }

    @Test
    fun aPointPartWayAlongStaysAsItWas() {
        val along = Datum.Between(listOf(corner(0.0, 0.0, 20.0), corner(70.0, 0.0, 20.0)), along = "0.25")
        val (part, id, document) = upgraded(along)
        assertEquals(
            along,
            (part.feature(id).definition as ConstructionFeature).datum,
            "its portion is typed: it waits for a link to take it",
        )
        assertTrue(document.snapLinks.isEmpty())
    }

    private companion object {
        // The format before construction was held by links.
        const val FORMAT_BEFORE = 139

        // Locations a link solves are written to the micrometre.
        const val WRITTEN = 1e-4
    }
}
