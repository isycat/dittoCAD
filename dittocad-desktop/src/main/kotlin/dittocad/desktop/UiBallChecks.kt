// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.model.document.sphere
import dittocad.ui.Selection
import dittocad.ui.StandardView
import dittocad.ui.change
import dittocad.ui.frame
import dittocad.ui.newDocument
import dittocad.viewport.InPart
import dittocad.viewport.Picking

internal const val BALL_ONE_FACE_CHECK = "ball-one-face"

/**
 * `ball-one-face`: a new document's ball,
 * seen from the iso view. It is one face with no edge, and a click on it near its top, its middle and its bottom picks
 * that one face each time.
 */
internal fun UiRun.ballOneFace(): String {
    val session = step("a new document with a ball") {
        workspace.newDocument()
        val session = workspace.front ?: fail("$name: a new document opened no part")
        session.change(session.part.adding(BALL, sphere("$RADIUS mm")).first)
        session
    }
    settled(session, "the ball made").takeIf { it.isNotEmpty() }?.let { fail("$name: ${it.joinToString("; ")}") }
    val ball = step("the ball's volume") { session.evaluation.bodies.entries.singleOrNull()?.value }
        ?: fail("$name: the ball made no one volume")
    if (ball.faces.size != 1 || ball.edges.isNotEmpty()) {
        fail("$name: the ball has ${ball.faces.size} faces and ${ball.edges.size} edges, not one face and none")
    }
    step("looking from the iso view, framed") {
        session.view.select(Selection.Empty)
        session.view.camera = session.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
        session.view.frame()
    }
    val until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(TURN_SECONDS)
    while (!drawn(pictured("the frame of the ball"))) {
        if (System.nanoTime() > until) fail("$name: the ball is not drawn within ${TURN_SECONDS}s")
        Thread.sleep(FRAME_MILLIS)
    }
    val bounds = modelViewBounds()
    val places = step("places on the ball in view") {
        val camera = session.view.camera
        val picking = Picking(session.view.drawing.scene)
        val toward = (camera.eye - Vec3.ZERO).normalized()
        listOf(UP, 0.0, -UP).map { height -> (toward + Vec3.Z * height).normalized() * RADIUS.toDouble() }
            .filter { seen(picking, camera, it) }
            .mapNotNull { point ->
                camera.project(point, bounds.width.toInt(), bounds.height.toInt())?.pixel
                    ?.let { point to bounds.topLeft + Offset(it.x.toFloat(), it.y.toFloat()) }
            }
    }
    if (places.size < PLACES) fail("$name: only ${places.size} of $PLACES places on the ball are in view")
    val picked = places.map { (point, at) ->
        step("clearing the pick") { session.view.select(Selection.Empty) }
        clickAt(at, "the ball at $point")
        val faces = step("what the click on the ball at $point picked") { (session.view.selection as? Selection.Faces)?.faces }
        if (faces?.size != 1) fail("$name: a click on the ball at $point picked ${faces?.size ?: 0} faces: ${session.view.selection}")
        faces.single().face.name
    }
    if (picked.distinct().size != 1) fail("$name: clicks on the ball picked different faces: $picked")
    return "a ball is one face with no edge; clicks near its top, middle and bottom each pick it, ${picked.first().value}"
}

private const val BALL = "ball"
private const val RADIUS = 20
private const val UP = 0.6
private const val PLACES = 3
