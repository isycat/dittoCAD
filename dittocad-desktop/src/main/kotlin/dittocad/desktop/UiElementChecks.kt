// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.ui.ELEMENTS_LIST
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.ToolHandle
import dittocad.ui.dragMoveArrow
import dittocad.ui.turnPickedFace
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import java.awt.event.KeyEvent
import kotlin.math.abs

/** The element the box is made in. */
private const val ELEMENT = "element 1"

/** The face's rotation by its first ring, in degrees. */
private const val TILT = 8.0

/** How far the element is moved along X, in millimetres. */
private const val SHIFT = 30.0

/**
 * `move-element-with-rotated-face`: a new document, a box made in an element; the box's top clicked, R pressed and a
 * ring turned; then the element's row clicked, M pressed, its arrow along X dragged and Enter. The top's rotation goes
 * with the element (report 653): the top keeps its tilt, and stands moved as far as the element moved.
 */
internal fun UiRun.moveElementWithRotatedFace(): String {
    val (session, box) = boxDocument(ELEMENT)
    val top = step("finding the box's top") { topOf(session, box) } ?: fail("$name: the box has no flat face on top")
    clickAt(faceMiddle(session, top) ?: fail("$name: the box's top is not in view"), "the box's top")
    key(KeyEvent.VK_R, 'r', "R, Rotate on the face")
    if (!step("turning the top by its ring") { session.turnPickedFace(0, TILT) }) fail("$name: R on the box's top showed no ring")
    settled(session, "the top rotated").takeIf { it.isNotEmpty() }?.let { fail("$name: rotating the top: ${it.joinToString("; ")}") }
    step("letting go of the face") { session.view.select(Selection.Empty) }
    val (normal, middle) = tiltOf(session, top) ?: fail("$name: the box's top is not tilted after its ring turned")
    val row = step("finding the element's row") { boundsOfText(ELEMENTS_LIST, ELEMENT) }
        ?: fail("$name: the tree shows no row $ELEMENT: ${step("reading the tree") { textsUnder(ELEMENTS_LIST) }}")
    clickAt(row.center, "the element's row")
    key(KeyEvent.VK_M, 'm', "M, Move")
    if (step("Move open") { session.view.tool?.handle } !=
        ToolHandle.MOVE
    ) {
        fail("$name: M on the element opened ${session.view.tool?.handle}")
    }
    if (!step("dragging the arrow along X") { session.dragMoveArrow(Vec3.X, SHIFT) }) fail("$name: Move shows no arrow along X")
    key(KeyEvent.VK_ENTER, '\n', "Enter, Apply")
    settled(session, "the element moved").takeIf { it.isNotEmpty() }?.let { fail("$name: moving the element: ${it.joinToString("; ")}") }
    val (after, at) = tiltOf(session, top) ?: fail("$name: the box's top is not tilted after the element moved")
    if ((after - normal).length > NEAR) fail("$name: the top's tilt changed as the element moved: $normal to $after")
    val moved = at - middle
    if ((moved - Vec3(SHIFT, 0.0, 0.0)).length > NEAR) fail("$name: the element moved $SHIFT mm along X, its rotated top moved $moved")
    return "rotated a box's top $TILT° in $ELEMENT, then moved the element $SHIFT mm along X: the top kept its tilt and moved $moved"
}

/** The normal and the middle of the box's top as it stands now, found as the face [top] was; null where it is not tilted. */
private fun UiRun.tiltOf(session: Session, top: FaceKey): Pair<Vec3, Vec3>? = step("the box's top") {
    val face = session.view.drawing.scene.keyNamed(top.body, top.face.name)?.face
    val normal = (face?.surface as? Plane)?.frame?.z?.normalized()?.takeIf { abs(it.z) < 1 - ALONG }
    val corners = face?.edges?.flatMap { listOf(it.startVertex.position, it.endVertex.position) }?.distinct().orEmpty()
    normal?.takeIf { corners.isNotEmpty() }?.let { it to corners.fold(Vec3.ZERO) { sum, corner -> sum + corner } * (1.0 / corners.size) }
}

/** The texts shown under the node tagged [tag], to be read within a [UiRun.step]: on the tree's list, its rows' names. */
internal fun UiRun.textsUnder(tag: String): List<String> =
    nodesTagged(tag).flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }

/** Where the row [row] of the menu whose rows are tagged from [tag] is, to be read within a [UiRun.step]; null while none is. */
internal fun UiRun.menuRow(tag: String, row: String): Rect? = nodesTagged(tag, prefix = true).flatMap(::nodesUnder)
    .firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { shown -> shown.text == row } }?.boundsInRoot

/** Where the control of the inspector named [called] is, by its text or by the name an icon alone is read by; null where none is. */
internal fun UiRun.controlNamed(called: String): Rect? = inspectorNodes().firstOrNull { node ->
    called in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() ||
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == called }
}?.boundsInRoot

/** Where the first node under the node tagged [tag] that shows [text] is, to be read within a [UiRun.step]; null where none does. */
internal fun UiRun.boundsOfText(tag: String, text: String) = nodesTagged(tag)
    .firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { shown -> shown.text == text } }
    ?.boundsInRoot
