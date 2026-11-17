package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Link
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.edgePointAt
import dittocad.model.evaluation.point
import dittocad.model.evaluation.unlinking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The brief's stable references: a construction line along an edge, or a plane through three corners, is linked to the
 * places on the model it runs through, named by their faces, and follows them as edits move them.
 */
class ThroughPlacesTest {
    private val body = BodyId("F1")

    private fun block(height: String) = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), height)).first

    /** A 40 × 30 block [height] tall, with [datum] made as a 10 mm block has its places. */
    private fun part(height: String, datum: (Part) -> Datum.Through): Part =
        block(height).let { it.adding("through", ConstructionFeature(datum(block("10 mm")))).first }

    private fun geometryOf(part: Part): DatumGeometry {
        val evaluation = Evaluator().evaluate(part)
        return assertNotNull(evaluation.datums.values.singleOrNull(), "placed: ${evaluation.outcomes} ${evaluation.problems}")
    }

    /** The upright edge at the block's far corner, as a line from its foot up, running as [runs] says. */
    private fun upright(runs: Direction) = { part: Part ->
        val bodies = Evaluator().evaluate(part).bodies
        val top = bodies.getValue(body).bounds.max
        val on = assertNotNull(edgePointAt(part.id, body, Vec3(top.x, top.y, top.z / 2), 1e-6, bodies))
        val ends = listOf(on.copy(along = 0.0), on.copy(along = 1.0)).sortedBy { assertNotNull(it.point(bodies)).z }
        Datum.Through(ends, runs)
    }

    /** Three corners of the block's top. */
    private val top = { part: Part ->
        val bodies = Evaluator().evaluate(part).bodies
        val high = bodies.getValue(body).bounds.max
        Datum.Through(
            listOf(Vec3(0.0, 0.0, high.z), Vec3(high.x, 0.0, high.z), high).map {
                assertNotNull(cornerAt(part.id, body, it, bodies), "corner at $it")
            },
        )
    }

    @Test
    fun aRayAlongAnEdgeRunsFromItsFootUpWhereverTheEdgeGoes() {
        val ray = assertIs<DatumGeometry.Line>(geometryOf(part("20 mm", upright(Direction.ALONG))))
        assertTrue((ray.origin - Vec3(40.0, 30.0, 0.0)).length <= 1e-9, "from the foot: ${ray.origin}")
        assertTrue((ray.direction - Vec3.Z).length <= 1e-9, "up: ${ray.direction}")
        assertTrue(ray.ray)
    }

    @Test
    fun aPlaneThroughThreeCornersOfTheTopRisesWithIt() {
        assertEquals(10.0, assertIs<DatumGeometry.Plane>(geometryOf(part("10 mm", top))).frame.origin.z, 1e-9)
        val risen = assertIs<DatumGeometry.Plane>(geometryOf(part("25 mm", top))).frame
        assertEquals(25.0, risen.origin.z, 1e-9, "the top rose 15 mm, and the plane with it")
        assertTrue((risen.z - Vec3.Z).length <= 1e-9, "facing up: ${risen.z}")
    }

    @Test
    fun unlinkedItStaysWhereItLastLayAndTheFileKeepsIt() {
        for (linked in listOf(part("20 mm", upright(Direction.BOTH)), part("20 mm", top))) {
            val through = linked.features.last()
            assertEquals(linked, DocumentFormat.decode(DocumentFormat.encode(Document(parts = listOf(linked)))).parts.single())
            val datum = (through.definition as ConstructionFeature).datum
            val unlinked =
                assertNotNull(linked.unlinking(through.id, Link.Face(assertNotNull(datum.lyingOn)), Evaluator().evaluate(linked)))
            val fixed = (unlinked.feature(through.id).definition as ConstructionFeature).datum
            assertTrue(fixed is Datum.FixedLine || fixed is Datum.ThroughPoints, "fixed where it lay: $fixed")
            val (before, after) = geometryOf(linked) to geometryOf(unlinked)
            when (before) {
                is DatumGeometry.Line -> assertIs<DatumGeometry.Line>(after).let {
                    assertTrue(
                        (it.origin - before.origin).length <= 1e-9 && (it.direction - before.direction).length <= 1e-9,
                        "$before, $after",
                    )
                }
                is DatumGeometry.Plane -> assertIs<DatumGeometry.Plane>(after).let {
                    assertTrue(
                        (it.frame.origin - before.frame.origin).length <= 1e-9 && (it.frame.z - before.frame.z).length <= 1e-9,
                        "$before, $after",
                    )
                }
                is DatumGeometry.Point -> error("a line or a plane")
            }
        }
    }

    @Test
    fun placesThatFixNoPlaneAreSaid() {
        val part = part("10 mm", top)
        val datum = (part.features.last().definition as ConstructionFeature).datum as Datum.Through
        val inLine = part.updating(part.features.last().id) {
            it.copy(definition = ConstructionFeature(datum.copy(places = listOf(datum.places[0], datum.places[1], datum.places[0]))))
        }
        val problems = Evaluator().evaluate(inLine).problems.joinToString { it.message }
        assertTrue("two places it runs through are one" in problems || "one line" in problems, problems)
    }
}
