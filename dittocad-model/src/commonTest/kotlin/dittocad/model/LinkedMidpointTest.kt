package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.Link
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.edgePointAt
import dittocad.model.evaluation.unlinking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Owner report 532: a point at a midpoint is linked to the corners it lies between, and follows them. */
class LinkedMidpointTest {
    private val body = BodyId("F1")

    private fun block(height: String) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), height)).first

    /** A 40 × 30 block [height] tall, with a point midway between two of its opposite corners as a 10 mm block has them. */
    private fun part(height: String, ends: (Part) -> Datum.Between): Part =
        block(height).let { it.adding("point", ConstructionFeature(ends(block("10 mm")))).first }

    private fun corners(part: Part): Datum.Between {
        val bodies = Evaluator().evaluate(part).bodies
        val bounds = bodies.getValue(body).bounds
        return Datum.Between(listOf(bounds.min, bounds.max).map { assertNotNull(cornerAt(part.id, body, it, bodies), "corner at $it") })
    }

    private fun pointOf(part: Part): Vec3 {
        val evaluation = Evaluator().evaluate(part)
        val point = evaluation.datums.values.single()
        return assertNotNull((point as? DatumGeometry.Point)?.at, "the point is placed: ${evaluation.outcomes}")
    }

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue((expected - actual).length <= 1e-9, "$what: expected $expected, got $actual")

    @Test
    fun theMidpointOfTwoCornersFollowsThemAsTheBlockGrows() {
        val bounds = Evaluator().evaluate(block("10 mm")).bodies.getValue(body).bounds
        val centre = (bounds.min + bounds.max) / 2.0
        assertNear(centre, pointOf(part("10 mm", ::corners)), "midway between the corners")
        assertNear(Vec3(centre.x, centre.y, 10.0), pointOf(part("20 mm", ::corners)), "the top corner rose 10 mm, so the point rose 5")
    }

    @Test
    fun theMiddleOfAnEdgeFollowsTheEdge() {
        val ends = { part: Part ->
            val bodies = Evaluator().evaluate(part).bodies
            val bounds = bodies.getValue(body).bounds
            val middle = Vec3(bounds.max.x, bounds.max.y, (bounds.min.z + bounds.max.z) / 2.0)
            Datum.Between(listOf(assertNotNull(edgePointAt(part.id, body, middle, 1e-6, bodies)).copy(along = 0.5)))
        }
        val top = Evaluator().evaluate(block("20 mm")).bodies.getValue(body).bounds.max
        assertNear(Vec3(top.x, top.y, 10.0), pointOf(part("20 mm", ends)), "half way up the upright edge, now 20 mm long")
    }

    @Test
    fun unlinkedItStaysWhereItLastLayAndTheFileKeepsIt() {
        val linked = part("20 mm", ::corners)
        val point = linked.features.last()
        val datum = (point.definition as ConstructionFeature).datum
        assertEquals(
            linked,
            DocumentFormat.decode(DocumentFormat.encode(dittocad.model.document.Document(parts = listOf(linked)))).parts.single(),
        )
        val unlinked = assertNotNull(linked.unlinking(point.id, Link.Face(assertNotNull(datum.lyingOn)), Evaluator().evaluate(linked)))
        assertTrue((unlinked.feature(point.id).definition as ConstructionFeature).datum is Datum.Point, "fixed where it lay")
        assertNear(pointOf(linked), pointOf(unlinked), "where it lay")
    }

    @Test
    fun aCentroidOfFacesFollowsThemKeepsInTheFileAndUnlinksWhereItLay() {
        val faces = listOf("F1.top", "F1.side0").map { FaceLink(body, it) }
        val linked = block("20 mm").adding("point", ConstructionFeature(Datum.Centroid(faces))).first
        val point = linked.features.last()
        val at = pointOf(linked)
        assertEquals(16.0, at.z, 1e-9, "a 40 × 20 side about 10 mm up and a 40 × 30 top at 20 mm, by area: $at")
        val taller = linked.copy(
            features = linked.features.map {
                if (it.id ==
                    FeatureId("F1")
                ) {
                    it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "40 mm"))
                } else {
                    it
                }
            },
        )
        assertTrue(pointOf(taller).z > at.z, "the faces rose, and the point with them")
        assertEquals(
            linked,
            DocumentFormat.decode(DocumentFormat.encode(dittocad.model.document.Document(parts = listOf(linked)))).parts.single(),
        )
        val unlinked = assertNotNull(linked.unlinking(point.id, Link.Face(faces.first()), Evaluator().evaluate(linked)))
        assertTrue((unlinked.feature(point.id).definition as ConstructionFeature).datum is Datum.Point, "fixed where it lay")
        assertNear(at, pointOf(unlinked), "where it lay")
    }
}
