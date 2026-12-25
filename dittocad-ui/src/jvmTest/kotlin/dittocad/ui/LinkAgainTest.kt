package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * CON-04 (Model: links): a link part is linked again by a new pick. Link again waits for a click on the model, the
 * heads-up naming what waits; the click ties the part there instead, and it follows its new place from then on.
 */
class LinkAgainTest {
    private val withPlate = Part().withParameter("thickness", "20 mm")
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "thickness"))
    private val made = withPlate.first.adding("marker", ConstructionFeature(Datum.Point()))
    private val session = Session(made.first, "plate")
    private val plate = BodyId(withPlate.second.value)

    private fun corner(at: Vec3) = assertNotNull(cornerAt(session.active, plate, at, session.evaluation.solids))

    private val link =
        SnapLink(SnappedHandle(session.active, HandleOwner.Feature(made.second), HandleNames.LOCATION), corner(Vec3(0.0, 0.0, 20.0)))

    private fun markerAt(): Vec3 = assertIs<DatumGeometry.Point>(session.evaluation.datums[made.second]).at

    @Test
    fun linkAgainTiesThePartWhereTheClickPicks() {
        session.changeDocument(session.document.copy(snapLinks = listOf(link)))
        assertTrue((markerAt() - Vec3(0.0, 0.0, 20.0)).length <= WRITTEN, "at the first corner: ${markerAt()}")
        session.linkAgain(link)
        val waiting = assertNotNull(session.view.reaching, "it waits for a click on the model")
        assertEquals("Click where marker is to be located", session.linkAgainPrompt(link), "the heads-up names what waits")
        val far = Vec3(40.0, 30.0, 20.0)
        session.bringTo(waiting, Reach(far, Offset.Zero, 0.0, Snapped.VERTEX, reachable = true))
        val again = session.document.snapLinks.single()
        assertEquals(link.handle, again.handle, "the same part, holding the same")
        assertEquals(0.0, assertNotNull(again.to.point(session.evaluation.solids)).distanceTo(far), WRITTEN, "tied to the corner picked")
        assertTrue((markerAt() - far).length <= WRITTEN, "brought there: ${markerAt()}")
        session.changeDocument(session.document.updatingPart(session.active) { it.withParameter("thickness", "26 mm") })
        assertTrue((markerAt() - Vec3(40.0, 30.0, 26.0)).length <= WRITTEN, "and follows it: ${markerAt()}")
    }

    @Test
    fun aFacingIsLinkedAgainToTheFaceClicked() {
        val (withPlane, plane) = made.first.adding("flat", ConstructionFeature(Datum.Plane()))
        session.change(withPlane)
        val top = session.evaluation.solids.getValue(plate).faces.first { it.normalAt(Vec3(20.0, 15.0, 20.0)).z > 0.99 }
        val facing = SnapLink(
            SnappedHandle(session.active, HandleOwner.Feature(plane), listOf(HandleNames.FACING)),
            assertNotNull(facePointAt(session.active, plate, top, Vec3(20.0, 15.0, 20.0), session.evaluation.solids)),
        )
        session.changeDocument(session.document.copy(snapLinks = listOf(facing)))
        session.linkAgain(facing)
        assertEquals("Click what flat is to face", session.linkAgainPrompt(facing), "the heads-up names what waits")
        val side = Vec3(40.0, 15.0, 10.0)
        session.bringTo(
            assertNotNull(session.view.reaching, "it waits for a click"),
            Reach(side, Offset.Zero, 0.0, Snapped.FACE, reachable = true),
        )
        assertEquals(facing.handle, session.document.snapLinks.single().handle, "the same part, holding the same")
        val normal = assertIs<DatumGeometry.Plane>(session.evaluation.datums[plane]).frame.z.normalized()
        assertEquals(1.0, kotlin.math.abs(normal.x), 1e-6, "facing the side clicked: $normal")
    }

    private companion object {
        // Locations a link solves are written to a tenth of a micrometre.
        const val WRITTEN = 1e-4
    }
}
