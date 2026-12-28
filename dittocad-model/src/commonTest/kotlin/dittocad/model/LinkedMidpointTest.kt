package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.edgePointAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Regression case 532: a point at a midpoint is linked to the corners it lies between, and follows them. */
class LinkedMidpointTest {
    private val body = BodyId("F1")

    private fun block(height: String) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), height)).first

    /** A 40 × 30 block [height] tall, with a point midway between two of its opposite corners as a 10 mm block has them. */
    private fun part(height: String, ends: (Part) -> ConstructionPick.Between): Document = block("10 mm").let { initial ->
        initial.constructing(ends(initial)).updatingPart(initial.id) { part ->
            part.updating(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = height)) }
        }
    }

    private fun corners(part: Part): ConstructionPick.Between {
        val bodies = Evaluator().evaluate(part).solids
        val bounds = bodies.getValue(body).bounds
        val ends = listOf(bounds.min, bounds.max).map { assertNotNull(cornerAt(part.id, body, it, bodies), "corner at $it") }
        return ConstructionPick.Between(ends)
    }

    private fun pointOf(part: Document): Vec3 {
        val evaluation = part.evaluated()
        val point = evaluation.datums.values.single()
        return assertNotNull((point as? DatumGeometry.Point)?.at, "the point is placed: ${evaluation.outcomes}")
    }

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue((expected - actual).length <= 1e-9, "$what: expected $expected, got $actual")

    @Test
    fun theMidpointOfTwoCornersFollowsThemAsTheBlockGrows() {
        val bounds = Evaluator().evaluate(block("10 mm")).solids.getValue(body).bounds
        val centre = (bounds.min + bounds.max) / 2.0
        assertNear(centre, pointOf(part("10 mm", ::corners)), "midway between the corners")
        assertNear(Vec3(centre.x, centre.y, 10.0), pointOf(part("20 mm", ::corners)), "the top corner rose 10 mm, so the point rose 5")
    }

    @Test
    fun theMiddleOfAnEdgeFollowsTheEdge() {
        val ends = { part: Part ->
            val bodies = Evaluator().evaluate(part).solids
            val bounds = bodies.getValue(body).bounds
            val middle = Vec3(bounds.maxX, bounds.maxY, (bounds.minZ + bounds.maxZ) / 2.0)
            ConstructionPick.Between(listOf(assertNotNull(edgePointAt(part.id, body, middle, 1e-6, bodies)).copy(along = 0.5)))
        }
        val top = Evaluator().evaluate(block("20 mm")).bodies.getValue(body).bounds.max
        assertNear(Vec3(top.x, top.y, 10.0), pointOf(part("20 mm", ends)), "half way up the upright edge, now 20 mm long")
    }

    @Test
    fun aParameterSetsTheShareBetweenTwoCornersAfterReopening() {
        val block = block("20 mm").withParameter("share", "0.25")
        val linked = block.constructing(corners(block).copy(along = "share"))
        val read = DocumentFormat.decode(DocumentFormat.encode(linked))
        assertEquals(ConstructionFeature(Datum.Point(share = "share")), read.parts.single().features.last().definition)
        assertEquals("", read.snapLinks.single().offset)
        assertNear(Vec3(10.0, 7.5, 5.0), pointOf(read), "a quarter of the way")
        val changed = read.updatingPart(block.id) { it.withParameter("share", "0.75") }
        assertNear(Vec3(30.0, 22.5, 15.0), pointOf(changed), "three quarters of the way")
    }

    @Test
    fun unlinkedItStaysWhereItLastLayAndTheFileKeepsIt() {
        val linked = part("20 mm", ::corners)
        assertEquals(linked, DocumentFormat.decode(DocumentFormat.encode(linked)))
        val unlinked = linked.detached()
        assertTrue(unlinked.snapLinks.isEmpty())
        assertNear(pointOf(linked), pointOf(unlinked), "where it lay")
    }

    @Test
    fun aCentroidOfFacesFollowsThemKeepsInTheFileAndUnlinksWhereItLay() {
        val faces = listOf("F1.top", "F1.side0").map { FaceLink(body, it) }
        val linked = block("20 mm").constructing(ConstructionPick.Centroid(faces))
        val at = pointOf(linked)
        assertEquals(16.0, at.z, 1e-9, "a 40 × 20 side about 10 mm up and a 40 × 30 top at 20 mm, by area: $at")
        val taller = linked.updatingPart(linked.parts.single().id) { part ->
            part.updating(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "40 mm")) }
        }
        assertTrue(pointOf(taller).z > at.z, "the faces rose, and the point with them")
        assertEquals(linked, DocumentFormat.decode(DocumentFormat.encode(linked)))
        val unlinked = linked.detached()
        assertTrue(unlinked.snapLinks.isEmpty())
        assertNear(at, pointOf(unlinked), "where it lay")
    }
}
