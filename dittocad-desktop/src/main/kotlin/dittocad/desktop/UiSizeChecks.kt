// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.geometry.Plane
import dittocad.model.document.PartId
import dittocad.model.evaluation.assembly
import dittocad.model.evaluation.patternHolding
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.Picking
import java.awt.event.KeyEvent
import kotlin.math.abs

private const val UPRIGHT = 1e-6

/**
 * `face-sizes`: a new document, a box made in it, and its upright side most turned towards the viewer clicked: the
 * frame left is the side's sizes as the window draws them, their extension lines and text, to be judged by eye.
 */
internal fun UiRun.faceSizes(): String {
    val (session, box) = boxDocument()
    val sides = step("finding the box's upright sides") {
        session.view.drawing.scene.faces
            .filter { it.body == box.value && it.face.surface is Plane }
            .filter { abs((it.face.surface as Plane).frame.z.normalized().z) < UPRIGHT }
    }
    // The first side whose middle is in view.
    val (side, at) = sides.firstNotNullOfOrNull { face: FaceKey -> faceMiddle(session, face)?.let { face to it } }
        ?: fail("$name: no side of the box is in view")
    clickAt(at, "the box's side")
    if (!settles("the side picked") { (session.view.selection as? Selection.Faces)?.faces == listOf(side) }) {
        fail("$name: a click on the box's side did not pick it")
    }
    return "picked the side ${side.face.name.value} of a box: its sizes drawn"
}

/**
 * `part-drag`: the document looked at whole, a part not picked pressed on and dragged turns the view and moves nothing;
 * picked whole, it is grabbed and dragged; Escape while the button is still down takes it back and leaves nothing to
 * undo; dragged again and let go, one step, which undo takes back (report 578).
 */
internal fun UiRun.partDrag(session: Session): String {
    step("looking at the document whole, parts let pass through each other") {
        session.view.enterPart(null)
        session.view.select(Selection.Empty)
        // Parts of an assembly touch: dragged into one, a part stops there, which is not what this checks.
        session.view.dragThrough = true
    }
    val (part, at) = grabPoint(session)
    // Not picked, a part pressed on and dragged is the view's: it orbits, and nothing moves.
    val untouched = session.document
    val camera = session.view.camera
    clickAt(at, "a part not picked, to orbit", dragTo = at + Offset(DRAG_PIXELS, 0f))
    if (session.document != untouched) fail("$name: a drag on a part not picked moved it")
    if (session.view.camera == camera) fail("$name: a drag on a part not picked did not turn the view")
    // Picked whole, as its row picks it, it is grabbed where it is pressed.
    step("picking the part whole") { session.view.select(Selection.Part(part)) }
    // Its handles drawn before a point off them is looked for: on a large model they come a few frames after the pick.
    settled(session, "the part picked whole")
    // Pressed off its handles: the move handle a part picked whole shows on it opens the move tool, whose drag is
    // applied with the tool, not let go as a step (the RC buggy's part had it where the check pressed, 2026-12-03).
    val grabbedAt = offHandles(session, part) ?: fail("$name: no point of the part in view off its handles once the view turned")
    val before = session.document
    val history = session.undoSteps.size
    val away = grabbedAt + Offset(DRAG_PIXELS, DRAG_PIXELS / 2)
    clickAt(grabbedAt, "a part, taken back by Escape", dragTo = away) {
        if (session.document == before) {
            val says = session.view.partDragSays
            fail("$name: a part pressed on and dragged did not move: picked ${session.view.selection}, it says $says")
        }
        if (session.view.selection != Selection.Part(part)) fail("$name: the part dragged is no longer picked: ${session.view.selection}")
        key(KeyEvent.VK_ESCAPE, what = "Escape mid-drag")
    }
    settled(session, "the drag taken back")
    if (session.document != before || session.undoSteps.size != history) fail("$name: Escape mid-drag did not take the part back")
    clickAt(grabbedAt, "a part, let go", dragTo = away)
    settled(session, "the part moved")
    if (session.document == before || session.undoSteps.size != history + 1) {
        fail(
            "$name: a part dragged is not one step: moved ${session.document != before}, ${session.undoSteps.size - history} steps to undo",
        )
    }
    step("undoing the drag") { session.undo() }
    settled(session, "the drag undone")
    if (session.document != before) fail("$name: undo did not put the part back")
    return "orbited over ${session.document.part(
        part,
    ).name} unpicked; picked, dragged it, Escape took it back, dragged again as one step, undone"
}

/** The point of the model view over [part] nearest its middle with no handle under the pointer; null where none is. */
private fun UiRun.offHandles(session: Session, part: PartId): Offset? {
    val bounds = modelViewBounds()
    return step("finding points of the part") { grabIn(session, bounds, part, HANDLE_TRIES) }.map { it.second }.firstOrNull { at ->
        clickAt(at, "the part at $at", clicks = 0)
        frame("a frame more pointing at $at")
        step("what is under $at") { session.view.overHandle } == null
    }
}

/**
 * A point of the model view nearest its middle where a part, or [only] that part, is under the pointer, and that part:
 * looked for by casting the view's rays over its middle half, every [GRAB_STEP] pixels, nearest the middle first.
 */
internal fun UiRun.grabPoint(session: Session, only: PartId? = null): Pair<PartId, Offset> {
    val bounds = modelViewBounds()
    return step("finding a part to grab") { grabIn(session, bounds, only, 1).firstOrNull() }
        ?: fail("$name: no part under the model view's middle half to grab")
}

/** Up to [count] points of the model view, each over a part, nearest its middle first, and those parts. */
internal fun UiRun.grabPoints(session: Session, count: Int): List<Pair<PartId, Offset>> {
    val bounds = modelViewBounds()
    return step("finding parts to click") { grabIn(session, bounds, null, count) }
}

private fun grabIn(session: Session, bounds: androidx.compose.ui.geometry.Rect, only: PartId?, count: Int): List<Pair<PartId, Offset>> {
    val (width, height) = bounds.width.toInt() to bounds.height.toInt()
    val picking = Picking(session.view.drawing.scene)
    val camera = session.view.camera
    val points = (height / 4 until height - height / 4 step GRAB_STEP).flatMap { y ->
        (width / 4 until width - width / 4 step GRAB_STEP).map { x -> x to y }
    }.sortedBy { (x, y) -> Offset((x - width / 2).toFloat(), (y - height / 2).toFloat()).getDistance() }
    return points.asSequence().mapNotNull { (x, y) ->
        picking.faceAt(camera.ray(x.toDouble(), y.toDouble(), width, height))?.let { face -> session.view.drawing.partOf(face.body) }
            ?.takeIf { part -> (only == null || part == only) && session.document.patternHolding(part) == null }
            ?.let { part -> part to bounds.topLeft + Offset(x.toFloat(), y.toFloat()) }
    }
        .take(count).toList()
}

private const val DRAG_PIXELS = 80f
private const val GRAB_STEP = 24
