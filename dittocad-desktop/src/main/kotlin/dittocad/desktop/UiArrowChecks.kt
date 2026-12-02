// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.unit.Density
import dittocad.kernel.math.Vec3
import dittocad.ui.Selection
import dittocad.ui.StandardView
import dittocad.ui.pickedFaceArrowLength
import dittocad.viewport.InPart

internal const val FACE_ARROW_CHECK = "face-arrow-foreshortened"

/**
 * `face-arrow-foreshortened`: a new document's box, its top face picked. Seen from the front, the top's arrow, pointing
 * up, lies across the screen at its full length; seen from high above, it points nearly at the eye and is drawn much
 * shorter, as a thing that long in the model would be (owner, 2026-11-19).
 */
internal fun UiRun.faceArrowForeshortened(): String {
    val (session, box) = boxDocument()
    step("picking the box's top face") {
        val top = session.scene.faces.firstOrNull { it.body == box.value && it.face.name.value == "${box.creator.value}.top" }
            ?: fail("$name: the box has no top face")
        session.view.select(Selection.Faces(listOf(top)))
    }
    val density = Density(1f)
    fun lengthFrom(direction: Vec3, what: String): Float = step("the top's arrow seen $what") {
        session.view.camera = session.view.camera.turnedTo(direction)
        frame("the box seen $what")
        session.pickedFaceArrowLength(WIDTH, HEIGHT, density) ?: fail("$name: no arrow on the top seen $what")
    }
    val front = lengthFrom(StandardView.FRONT.direction, "from the front")
    val above = lengthFrom(Vec3(0.0, -1.0, 4.0).normalized(), "from high above")
    if (front < SQUARE_ON_PIXELS) fail("$name: seen square on, the arrow is only $front px")
    if (above > front * SHORTER) fail("$name: seen from high above the arrow is $above px, against $front px square on")
    return "the top's arrow is $front px seen square on and $above px seen from high above"
}

private const val WIDTH = 1200
private const val HEIGHT = 800
private const val SQUARE_ON_PIXELS = 30f
private const val SHORTER = 0.5f
