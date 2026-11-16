package dittocad.ui

import dittocad.kernel.geometry.Sphere
import dittocad.model.document.Document
import dittocad.model.document.JointKind
import dittocad.model.document.PartId
import dittocad.model.document.sphere
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Two balls' faces picked with the document looked at whole are joined as a ball joint, one centre between them. */
class BallJoinTest {
    private val session = Session(
        Document().updatingPart(PartId("P1")) { it.adding("ball", sphere("5 mm")).first }
            .addingPart("Socket").let { (document, socket) ->
                document.updatingPart(socket) { it.adding("ball", sphere("8 mm", listOf("50 mm", "0 mm", "0 mm"))).first }
            },
        "balls",
    ).also { it.view.enterPart(null) }

    private fun ball(part: String): FaceKey =
        session.view.shown.faces.first { it.face.surface is Sphere && session.view.drawing.partOf(it.body).value == part }

    @Test
    fun twoBallsPickedAreJoinedAsABall() {
        session.view.select(ball("P1"))
        session.view.select(ball("P2"), adding = true)
        assertTrue(Workspace(session).runCommand(Commands.JOIN))
        assertEquals(JointKind.BALL, session.document.joints.single().holds)
        assertNull(session.joined().problems[0])
        val centre = session.joined().placements.getValue(PartId("P2")).point(dittocad.kernel.math.Vec3(50.0, 0.0, 0.0))
        assertTrue(centre.length < 1e-6, "the socket's centre on the ball's: $centre")
    }
}
