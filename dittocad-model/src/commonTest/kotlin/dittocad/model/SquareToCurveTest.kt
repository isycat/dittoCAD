package dittocad.model

import dittocad.kernel.geometry.Circle
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.edgePointAt
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * CON-05 (Model: links): a plane facing a place on a curved edge faces along the curve there, so a plane held so stands
 * square to the curve, and follows it as the curve grows.
 */
class SquareToCurveTest {
    private fun document(radius: String): Pair<Document, Part> {
        val (withBoss, boss) = Part().adding("boss", ExtrudeFeature(ProfileDefinition.Circle(radius), "20 mm"))
        val (part, plane) = withBoss.adding("square", ConstructionFeature(Datum.Plane()))
        val bodies = Evaluator().evaluate(withBoss).bodies
        val rim = bodies.getValue(BodyId(boss.value)).edges.first { (it.curve as? Circle)?.frame?.origin?.z == 20.0 }
        val (start, end) = rim.start to rim.end
        val quarter = rim.curve.point(start + (end - start) / 4)
        val on = assertNotNull(edgePointAt(part.id, BodyId(boss.value), quarter, 1e-6, bodies))
        val links = listOf(
            SnapLink(SnappedHandle(part.id, HandleOwner.Feature(plane), listOf(HandleNames.FACING)), on),
            SnapLink(SnappedHandle(part.id, HandleOwner.Feature(plane), HandleNames.LOCATION), on as Anchor),
        )
        return Document.of(part).copy(snapLinks = links) to part
    }

    @Test
    fun aPlaneFacingAPlaceOnACircleStandsSquareToIt() {
        listOf("10 mm", "14 mm").forEach { radius ->
            val (document, part) = document("10 mm")
            val grown = document.copy(
                parts = listOf(
                    part.updating(part.features.first().id) {
                        it.copy(definition = (it.definition as ExtrudeFeature).copy(profile = ProfileDefinition.Circle(radius)))
                    },
                ),
            )
            val evaluation = assertNotNull(Evaluator().evaluateAsMade(grown, part.id))
            val frame = assertIs<DatumGeometry.Plane>(evaluation.datums[part.features.last().id]).frame
            val centre = Vec3(0.0, 0.0, 20.0)
            val out = frame.origin - centre
            assertTrue(abs(out.length - radius.removeSuffix(" mm").toDouble()) <= 1e-4, "on the rim at $radius: ${frame.origin}")
            assertTrue(abs(frame.z.normalized() dot out.normalized()) <= 1e-6, "square to the rim, along it: ${frame.z}")
            assertTrue(abs(frame.z.normalized().z) <= 1e-6, "level with it: ${frame.z}")
        }
    }
}
