package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Owner report 625. Adding to parts picked whole adds parts: what is picked keeps its level.
 */
class SelectionLevelTest {
    private val ids = listOf(PartId("P1"), PartId("P2"), PartId("P3"))

    // Three cubes, the second face to face with the first, the third apart.
    private val session = run {
        val cube = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")
        val document = (2..3).fold(Document().updatingPart(ids[0]) { it.adding("cube", cube).first }) { built, _ ->
            built.addingPart("Cube").let { (next, id) -> next.updatingPart(id) { it.adding("cube", cube).first } }
        }.let {
            Joining.placing(
                it,
                mapOf(
                    ids[1] to Transform.translation(Vec3(10.0, 0.0, 0.0)),
                    ids[2] to Transform.translation(Vec3(40.0, 0.0, 0.0)),
                ),
            )
        }
        Session(document, "level").also { it.view.enterPart(null) }
    }

    private fun faceOf(part: PartId) = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == part }

    @Test
    fun ctrlClickingFacesOfThreePartsPicksThreePartsAndAgainTakesOneOut() {
        session.view.select(faceOf(ids[0]))
        assertEquals(Selection.Part(ids[0]), session.view.selection)
        session.view.select(faceOf(ids[1]), adding = true)
        assertEquals(Selection.Rows(ids.take(2).map(Selection::Part)), session.view.selection)
        session.view.select(faceOf(ids[2]), adding = true)
        assertEquals(Selection.Rows(ids.map(Selection::Part)), session.view.selection)
        session.view.select(faceOf(ids[1]), adding = true)
        assertEquals(
            Selection.Rows(listOf(ids[0], ids[2]).map(Selection::Part)),
            session.view.selection,
            "a part picked, clicked again, taken out",
        )
    }

    @Test
    fun twoPartsPickedByTheirFacesOfferTheJointOfThoseFaces() {
        session.view.select(faceOf(ids[0]))
        session.view.select(faceOf(ids[1]), adding = true)
        val offer = assertNotNull(session.view.jointOffer, "the joint the two faces suggest, offered")
        assertEquals(setOf(ids[0], ids[1]), setOf(offer.a.part, offer.b.part))
    }
}
