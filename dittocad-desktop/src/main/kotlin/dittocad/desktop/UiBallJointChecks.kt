// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.Sphere
import dittocad.model.document.Document
import dittocad.model.document.JointKind
import dittocad.model.document.PartId
import dittocad.model.document.sphere
import dittocad.ui.Commands
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.StandardView
import dittocad.ui.frame
import dittocad.ui.open
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart

internal const val BALL_JOINT_CHECK = "ball-joint"

/**
 * `ball-joint` (milestone M6, joints): a ball and a socket's ball standing apart, the document looked at whole. Both
 * balls picked, Join: one ball joint, the socket's centre on the ball's. The socket grabbed on the window and dragged
 * aside never leaves that centre, as one step, which one undo takes back.
 */
internal fun UiRun.ballJoint(): String {
    val session = step("a ball and a socket apart") {
        val document = Document().updatingPart(PartId("P1")) { it.adding("ball", sphere("5 mm")).first }
            .addingPart("Socket").let { (document, socket) ->
                if (socket != SOCKET) fail("$name: the socket's part is $socket, not $SOCKET")
                document.updatingPart(socket) { it.adding("ball", sphere("8 mm", listOf("50 mm", "0 mm", "0 mm"))).first }
            }
        Session(document, "balls").also { workspace.open(it) }
    }
    settled(session, "the balls made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    step("the document looked at whole, from the iso view") {
        session.view.enterPart(null)
        session.view.camera = session.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
        session.view.frame()
    }
    if (!settles("the balls drawn") { drawn(pictured("the frame of the balls")) }) fail("$name: the balls are not drawn")
    step("both balls picked") {
        session.view.select(ball(session, PartId("P1")))
        session.view.select(ball(session, SOCKET), adding = true)
    }
    if (!step("Join") { workspace.runCommand(Commands.JOIN) }) fail("$name: Join is not offered for two balls")
    settled(session, "the balls joined")
    val holds = step("the joints") { session.document.joints.map { it.holds } }
    if (holds != listOf(JointKind.BALL)) fail("$name: Join made $holds, not one ball joint")
    fun centre() = step("the socket's centre") { (session.drawnSurface(ball(session, SOCKET)) as Sphere).frame.origin }
    if (centre().length > ON_CENTRE) fail("$name: joined, the socket's centre is at ${centre()}, not the ball's")
    step("picking the socket") { session.view.select(Selection.Part(SOCKET)) }
    val history = step("the undo steps") { session.undoSteps.size }
    val (_, at) = grabPoint(session, SOCKET)
    clickAt(at, "the socket, dragged aside", dragTo = at + Offset(DRAG_ASIDE, 0f))
    settled(session, "the socket dragged")
    if (centre().length > ON_CENTRE) fail("$name: dragged, the socket's centre left the ball's for ${centre()}")
    if (session.undoSteps.size != history + 1) fail("$name: the drag made ${session.undoSteps.size - history} steps, not one")
    step("one undo") { session.undo() }
    settled(session, "the drag undone")
    if (centre().length > ON_CENTRE) fail("$name: one undo left the socket's centre at ${centre()}")
    return "two balls joined by Join as a ball joint, one centre; the socket dragged kept its centre there, one step undone"
}

private fun UiRun.ball(session: Session, part: PartId): FaceKey = step("the ball of ${part.value}") {
    session.view.drawing.scene.faces.firstOrNull { it.face.surface is Sphere && session.view.drawing.partOf(it.body) == part }
} ?: fail("$name: ${part.value} has no ball")

private val SOCKET = PartId("P2")
private const val ON_CENTRE = 1e-4
private const val DRAG_ASIDE = 60f
