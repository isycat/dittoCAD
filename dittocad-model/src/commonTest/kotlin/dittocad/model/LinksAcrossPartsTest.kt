package dittocad.model

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.linksAcross
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Links between parts (CON-08; Model: links, one link mechanism): construction of one part held to a corner of another
 * part's volume is solved by the model as a link within a part is, where the two parts stand, and follows the other part
 * as it changes.
 */
class LinksAcrossPartsTest {
    private val plate = Part(id = PartId("A"), name = "plate").withParameter("thickness", "20 mm")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "thickness")).first
    private val marker = Part(id = PartId("B"), name = "marker").adding("point", ConstructionFeature(Datum.Point())).first
    private val point = marker.features.single().id

    // The plate stands 5 mm up; the marker part 100 mm along X.
    private val places = mapOf(
        PartId("A") to Transform.translation(Vec3(0.0, 0.0, 5.0)),
        PartId("B") to Transform.translation(Vec3(100.0, 0.0, 0.0)),
    )

    /** The two parts, the marker's point held to the plate's top corner at its far end, the plate [thickness] thick. */
    private fun document(thickness: String): Pair<Document, SnapLink> {
        val bodies = Evaluator().evaluate(plate).solids
        val corner = checkNotNull(cornerAt(plate.id, BodyId(FeatureId("F1").value), Vec3(40.0, 30.0, 20.0), bodies))
        val link = SnapLink(SnappedHandle(marker.id, HandleOwner.Feature(point), HandleNames.LOCATION), corner)
        val parts = listOf(plate.withParameter("thickness", thickness), marker)
        return Joining.placing(Document(parts = parts), places).copy(snapLinks = listOf(link)) to link
    }

    @Test
    fun aPointHeldToAnotherPartsCornerStandsThereAndFollowsIt() {
        listOf("20 mm" to 25.0, "26 mm" to 31.0).forEach { (thickness, top) ->
            val (document, link) = document(thickness)
            val evaluator = Evaluator()
            val across = document.linksAcross(marker.id) { if (it == plate.id) evaluator.evaluateAsMade(document, it) else null }
            assertEquals(setOf(link), across.keys, "the link to the plate read where the plate stands")
            val evaluation = checkNotNull(evaluator.evaluateAsMade(document, marker.id, across = across))
            val at = assertIs<DatumGeometry.Point>(evaluation.datums[point]).at
            // In the marker's own coordinates: the corner at (40, 30, top) less the marker's 100 mm along X.
            assertTrue((at - Vec3(-60.0, 30.0, top)).length <= WRITTEN, "at the corner at $thickness: $at")
            assertTrue(link in evaluation.links.held, "held as it is written, so the window does not follow it again")
        }
    }

    @Test
    fun aLinkToAPartNotEvaluatedYetIsLeftToTheWindow() {
        val (document, _) = document("20 mm")
        assertEquals(emptyMap(), document.linksAcross(marker.id) { null })
    }

    private companion object {
        // Locations a link solves are written to a tenth of a micrometre.
        const val WRITTEN = 1e-4
    }
}
