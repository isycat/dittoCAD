package dittocad.desktop

import dittocad.kernel.geometry.Plane
import dittocad.ui.Selection
import dittocad.viewport.FaceKey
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
