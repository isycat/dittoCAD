// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import dittocad.model.document.ExtrudeFeature
import dittocad.ui.DRAG_HANDLE
import dittocad.ui.NUMBER_FIELD
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import java.awt.event.KeyEvent

internal const val TAP_TYPE_CHECK = "tap-type"

/**
 * `tap-type`: a new document's box, its top clicked on the model and then its arrow tapped, as a person does: the
 * arrow's size opens with the keyboard in it, 30 typed and Enter makes the box 30 mm tall.
 */
internal fun UiRun.tapType(): String {
    val (session, box) = boxDocument()
    val top = step("the box's top") {
        session.view.drawing.scene.faces.firstOrNull { it.body == box.value && it.face.name.value == "${box.creator.value}.top" }
    } ?: fail("$name: the box has no top")
    val at = faceMiddle(session, top as FaceKey) ?: fail("$name: the box's top is out of view")
    clickAt(at, "the box's top")
    if (!settles("the top's arrow") { nodesTagged(DRAG_HANDLE, prefix = true).isNotEmpty() }) fail("$name: the top picked shows no arrow")
    val arrow = step("finding the arrow") {
        nodesTagged(DRAG_HANDLE, prefix = true).map { it.boundsInRoot.center }.minByOrNull { (it - at).getDistance() }
    } ?: fail("$name: no arrow")
    clickAt(arrow + Offset(0f, -ARROW_UP), "the top's arrow")
    if (!settles("its size open to type") { session.view.editingSize != null && nodesTagged(NUMBER_FIELD, prefix = true).isNotEmpty() }) {
        val waiting = session.view.reaching != null
        fail("$name: tapping the arrow opened nothing to type (editing ${session.view.editingSize}, waiting $waiting)")
    }
    key(KeyEvent.VK_3, '3', "3")
    key(KeyEvent.VK_0, '0', "0")
    key(KeyEvent.VK_ENTER, '\n', "Enter")
    fun distance() = step("the box's distance") { (session.part.feature(box.creator).definition as ExtrudeFeature).distance }
    if (!settles("the box 30 mm tall") { distance().trim().startsWith("30") }) {
        fail("$name: 30 typed after tapping the arrow left the box's distance ${distance()} (editing ${session.view.editingSize})")
    }
    return "the box's top clicked, its arrow tapped, 30 typed: the box is ${distance()} tall"
}

// Pixels up the arrow's shaft from its centre, so the tap lands on the arrow and not its foot.
private const val ARROW_UP = 4f
