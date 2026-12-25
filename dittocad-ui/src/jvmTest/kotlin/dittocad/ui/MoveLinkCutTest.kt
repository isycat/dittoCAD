package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLink
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Smoke-model, 2026-11-18: block moved point to point onto a corner of "through hole", then the code block could no
 * longer be cut: the link made it build on the hole, which then could no longer cut it. A move never offers a link
 * to a place made by what cuts the volume it moves; to any other place it still does.
 */
class MoveLinkCutTest {
    private val plate = BodyId("F1")
    private val block = BodyId("F2")
    private val hole = FeatureId("F3")

    /** A plate, a block standing on it, and a hole cut down through both. */
    private fun model(): Session {
        val part = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("100 mm", "100 mm"), "10 mm")).first
            .adding(
                "block",
                ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "30 mm", origin = listOf("40 mm", "40 mm", "0 mm")),
            )
            .first
            .adding(
                "through hole",
                ExtrudeFeature(
                    ProfileDefinition.Rectangle("10 mm", "10 mm"),
                    "40 mm",
                    origin = listOf("45 mm", "45 mm", "-5 mm"),
                    operation = Operation.Cut(),
                ),
            ).first
        return Session(part, "smoke")
    }

    private fun Session.moveBlockCorner(to: Vec3) {
        view.select(Selection.Body(block))
        openMove(ToolHandle.MOVE)
        checkNotNull(view.tool).waitingFor = Waiting.POINTS
        pointPicked(Vec3(40.0, 40.0, 0.0) to Snapped.VERTEX, block)
        pointPicked(to to Snapped.VERTEX, plate)
    }

    @Test
    fun aMoveOffersNoLinkToAPlaceMadeByWhatCutsWhatMoves() {
        val session = model()
        assertTrue(block in checkNotNull(session.evaluation.targetsOf(hole)).targets, "the hole cuts the block")
        session.moveBlockCorner(Vec3(45.0, 45.0, 10.0))
        assertEquals(Vec3(45.0, 45.0, 10.0), session.evaluation.bodies.getValue(block).bounds.min, "moved")
        assertNull(session.linkOffer, "no link to the hole's corner")
        assertTrue(block in checkNotNull(session.evaluation.targetsOf(hole)).targets, "and the hole still cuts it")
    }

    @Test
    fun aMoveStillOffersALinkToAPlaceMadeByAnythingElse() {
        val session = model()
        session.moveBlockCorner(Vec3(100.0, 100.0, 10.0))
        assertNotNull(session.linkOffer, "the plate's own corner is offered")
    }

    /** Create link applies the move, as Yes and Always do. */
    @Test
    fun makingTheLinkConfirmsTheMove() {
        listOf(LinkAnswer.YES, LinkAnswer.ALWAYS).forEach { answer ->
            val session = model()
            session.moveBlockCorner(Vec3(100.0, 100.0, 10.0))
            session.answerLink(answer)
            assertNull(session.view.tool, "$answer closes the move")
            assertEquals(1, session.document.snapLinks.size, "$answer makes the link")
            assertEquals(Vec3(100.0, 100.0, 10.0), session.evaluation.bodies.getValue(block).bounds.min, "and keeps the move")
        }
    }

    /**
     * Smoke-model, 2026-11-18: moving the top failed. Block's top dragged level with a face made after
     * the hole, a raise of the plate's top, which waits for the hole: a link there would put block after the hole, which
     * would then no longer cut it. No link is offered, and the hole still cuts block with nothing wrong.
     */
    @Test
    fun aFaceDraggedOntoAPlaceMadeAfterWhatCutsItOffersNoLink() {
        val raised = model().part.adding("raise", ExtrudeFeature(ProfileDefinition.Face(FaceLink(plate, "F1.top")), "10 mm")).first
        val session = Session(raised, "smoke")
        val raise = session.part.features.last().id
        val top = session.scene.faces.first { face ->
            makerOf(face.face.name) == block.creator && face.face.surface is Plane &&
                face.face.normalAt(face.face.edges.first().startVertex.position).z > 0.99
        }
        session.view.select(Selection.Faces(listOf(top)))
        val (feature, handles) = assertNotNull(handlesShown(session), "block's top has handles")
        val handle = handles.first { it.name == HandleName.DISTANCE }
        val point = Vec3(10.0, 10.0, 20.0)
        session.bringTo(
            Reaching(feature, handle),
            Reach(point, Offset.Zero, handle.lengthReaching(point), Snapped.FACE, reachable = handle.canBe(handle.lengthReaching(point))),
        )
        assertEquals(20.0, session.evaluation.bodies.getValue(block).bounds.maxZ, 1e-9, "block's top level with the raise's")
        assertNull(session.linkOffer, "no link to the raise, which comes after the hole")
        assertTrue(session.document.snapLinks.isEmpty())
        assertTrue(block in checkNotNull(session.evaluation.targetsOf(hole)).targets, "the hole still cuts block")
        assertEquals(emptyList(), session.evaluation.problems, "and nothing is wrong")
        assertTrue(raise in session.evaluation.outcomes, "the raise is made")
    }
}
