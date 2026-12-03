package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.facePointAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Owner, 2026-11-25 (Model: links): a part moved onto another part's top and linked there follows the top as the top
 * itself is pushed and pulled, not only as the other part moves.
 */
class PartLinkedToFaceTest {
    private val plate = PartId("P1")

    private val session = Session(
        Document().updatingPart(plate) { part ->
            part.withParameter(
                "thickness",
                "10 mm",
            ).adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("100 mm", "100 mm"), "thickness")).first
        }.addingPart("Block").let { (document, block) ->
            document.updatingPart(block) { part ->
                part.adding(
                    "block",
                    ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "30 mm", origin = listOf("150 mm", "0 mm", "0 mm")),
                ).first
            }
        },
        "parts",
    ).also { it.view.enterPart(null) }
    private val block = session.document.parts.last().id

    private fun blockBottom(): Double =
        (session.placing?.joined?.placements?.get(block) ?: Joining.placementOf(session.document, block)).point(Vec3(150.0, 0.0, 0.0)).z

    @Test
    fun aPartLinkedToAnotherPartsTopFollowsTheTopAsItThickens() {
        val bodies = session.resultOf(plate).evaluation.solids
        val top = bodies.getValue(BodyId("F1")).faces.single { it.name.value == "F1.top" }
        val corner = Vec3(150.0, 0.0, 0.0)
        val link = SnapLink(
            SnappedHandle(block, HandleOwner.Part, HandleNames.LOCATION, from = listOf(corner.x, corner.y, corner.z)),
            assertNotNull(facePointAt(plate, BodyId("F1"), top, Vec3(50.0, 50.0, 10.0), bodies)),
        )
        session.changeDocument(session.document.copy(snapLinks = listOf(link)))
        assertEquals(10.0, blockBottom(), 1e-6, "on the top")
        session.changeDocument(session.document.updatingPart(plate) { it.withParameter("thickness", "16 mm") })
        assertEquals(16.0, blockBottom(), 1e-6, "on the thickened top")
    }
}
