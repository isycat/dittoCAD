package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.HandleNames
import dittocad.model.document.HandleOwner
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.document.SnapLink
import dittocad.model.document.SnappedHandle
import dittocad.model.evaluation.facePointAt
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

    /**
     * Report 133: a plate whose side a through hole splits in two, a block held along X to the piece picked, then that
     * piece cut back 6.5 mm: the block follows the piece it was linked to, not the side's other piece.
     */
    @Test
    fun aBlockLinkedToAPieceOfASplitSideFollowsThatPieceCutBack() {
        val part = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "20 mm")).first
            .adding(
                "block",
                ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm", origin = listOf("90 mm", "0 mm", "0 mm")),
            )
            .first
            .adding(
                "through hole",
                ExtrudeFeature(
                    ProfileDefinition.Circle("8 mm"),
                    "-40 mm",
                    origin = listOf("70 mm", "20 mm", "30 mm"),
                    operation = Operation.Cut(),
                ),
            ).first
        val session = Session(part, "smoke")
        val plateBody = session.evaluation.bodies.getValue(plate)
        val pieces = plateBody.faces.filter { it.name.value.startsWith("F1.side1") }
        assertEquals(2, pieces.size, "the hole splits the side in two: ${plateBody.faces.map { it.name }}")
        val piece = pieces.maxBy { it.bounds.max.y }
        val at = Vec3(70.0, (piece.bounds.min.y + piece.bounds.max.y) / 2, 10.0)
        val anchor = assertNotNull(facePointAt(session.active, plate, piece, at, session.evaluation.bodies))
        val link = SnapLink(SnappedHandle(session.active, HandleOwner.Feature(block.creator), listOf(HandleNames.LOCATION[0])), anchor)
        session.changeDocument(session.document.copy(snapLinks = listOf(link)))
        val before = session.evaluation.bodies.getValue(block).bounds.min.x
        val cut = session.part.adding("cut", FaceMoveFeature(FaceReference(piece.name.value), "-6.5 mm")).first
        session.change(cut)
        assertEquals(
            63.5,
            session.evaluation.bodies.getValue(plate).faces.single {
                it.name == piece.name
            }.bounds.min.x,
            1e-6,
            "the piece cut back",
        )
        assertEquals(before - 6.5, session.evaluation.bodies.getValue(block).bounds.min.x, 1e-6, "the block follows the piece")
    }
}
