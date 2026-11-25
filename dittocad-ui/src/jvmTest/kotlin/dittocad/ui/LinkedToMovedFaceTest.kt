package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Owner, 2026-11-25 (Model: links): a block moved onto a plate's top and linked there follows the top as the top itself is
 * pushed and pulled, not only as the plate moves; on a top already split off by a plane as well.
 */
class LinkedToMovedFaceTest {
    private val plate = BodyId("F1")
    private val block = BodyId("F2")

    private fun model(split: Boolean): Session {
        val part = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("100 mm", "100 mm"), "10 mm")).first
            .adding(
                "block",
                ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "30 mm", origin = listOf("150 mm", "0 mm", "0 mm")),
            ).first
        val session = Session(part, "linked")
        if (split) splitPlate(session)
        return session
    }

    /** The plate cut in two by a construction plane 4 mm up, as Cut with the plate and the plane picked does. */
    private fun splitPlate(session: Session) {
        val (withPlane, plane) = session.part.adding(
            "middle",
            ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "4 mm"))),
        )
        session.change(withPlane)
        session.view.select(Selection.Rows(listOf(Selection.Feature(plate.creator), Selection.Feature(plane))))
        Workspace(session).runCommand(Commands.CUT)
        session.applyTool()
    }

    private fun topOf(session: Session): Pair<BodyId, String> = session.evaluation.bodies.entries.firstNotNullOf { (id, body) ->
        body.faces.firstOrNull { face -> face.bounds.min.z > 9.999 && face.bounds.max.z < 10.001 && face.bounds.max.x > 99.0 }
            ?.let { id to it.name.value }
    }

    private fun linkedOntoTop(session: Session) {
        val (on, _) = topOf(session)
        session.view.select(Selection.Body(block))
        session.openMove(ToolHandle.MOVE)
        checkNotNull(session.view.tool).waitingFor = Waiting.POINTS
        session.pointPicked(Vec3(150.0, 0.0, 0.0) to Snapped.VERTEX, block)
        session.pointPicked(Vec3(50.0, 50.0, 10.0) to Snapped.FACE, on)
        assertNotNull(session.linkOffer, "a link to the top is offered")
        session.answerLink(LinkAnswer.YES)
        assertEquals(1, session.document.snapLinks.size, "linked")
        assertEquals(10.0, session.evaluation.bodies.getValue(block).bounds.min.z, 1e-9, "on the top")
    }

    private fun pushedUp(session: Session, by: Double) {
        val (on, face) = topOf(session)
        val moved: Document = session.faceMoved(session.document, Mover.Face(FaceReference(face), on), Vec3(0.0, 0.0, by))
        session.changeDocument(moved)
    }

    /** The top dragged [by] up by its arrow, as the window does. */
    private fun draggedUp(session: Session, by: Double) {
        val (on, face) = topOf(session)
        val key = session.scene.faces.first { it.body == on.value && it.face.name.value == face }
        session.view.select(Selection.Faces(listOf(key)))
        val (feature, handles) = assertNotNull(handlesShown(session), "the top has handles")
        // A face of a volume made as it is has its distance; one split off a volume is extended or cut back.
        val handle = handles.single()
        val point = Vec3(50.0, 50.0, 10.0 + by)
        session.bringTo(Reaching(feature, handle), Reach(point, Offset.Zero, handle.lengthReaching(point), Snapped.FACE, free = true))
        assertEquals(10.0 + by, session.evaluation.bodies.getValue(on).bounds.max.z, 1e-6, "the top dragged up")
    }

    @Test
    fun aBlockLinkedToASplitTopFollowsTheTopDraggedUpByItsArrow() {
        val session = model(split = true)
        linkedOntoTop(session)
        draggedUp(session, 5.0)
        assertEquals(15.0, session.evaluation.bodies.getValue(block).bounds.min.z, 1e-6, "on the split top dragged 5 mm up")
    }

    @Test
    fun aBlockLinkedToATopFollowsTheTopDraggedUpByItsArrow() {
        val session = model(split = false)
        linkedOntoTop(session)
        draggedUp(session, 5.0)
        assertEquals(15.0, session.evaluation.bodies.getValue(block).bounds.min.z, 1e-6, "on the top dragged 5 mm up")
    }

    @Test
    fun aBlockLinkedToATopFollowsTheTopPulledUp() {
        val session = model(split = false)
        linkedOntoTop(session)
        pushedUp(session, 5.0)
        assertEquals(15.0, session.evaluation.bodies.getValue(block).bounds.min.z, 1e-6, "on the top pulled 5 mm up")
    }

    @Test
    fun aBlockLinkedToASplitTopFollowsTheTopPulledUp() {
        val session = model(split = true)
        val faces = session.evaluation.bodies.values.sumOf { it.faces.size }
        linkedOntoTop(session)
        pushedUp(session, 5.0)
        assertEquals(faces, session.evaluation.bodies.values.sumOf { it.faces.size }, "no face more or less")
        assertEquals(15.0, session.evaluation.bodies.getValue(block).bounds.min.z, 1e-6, "on the split top pulled 5 mm up")
    }
}
