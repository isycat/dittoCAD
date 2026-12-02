// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import dittocad.ui.Selection
import dittocad.ui.StandardView
import dittocad.ui.pickedFaceArrowHead
import dittocad.viewport.InPart
import org.jetbrains.skia.Bitmap
import kotlin.math.roundToInt

internal const val ARROW_OUTLINE_CHECK = "face-arrow-outlined"

/**
 * `face-arrow-outlined`: a new document's box, its top face picked, seen from the side at an angle. Along each side of
 * the top's arrowhead, as the window draws it, a pixel just outside the head is darker than both the head and what lies
 * a few pixels beyond it: the black outline the face's arrow is drawn with, which the move handle has not.
 */
internal fun UiRun.faceArrowOutlined(): String {
    val (session, box) = boxDocument()
    step("picking the box's top face, seen at an angle") {
        session.view.camera = session.view.camera.turnedTo(StandardView.ISOMETRIC.direction)
        val top = session.scene.faces.firstOrNull { it.body == box.value && it.face.name.value == "${box.creator.value}.top" }
            ?: fail("$name: the box has no top face")
        session.view.select(Selection.Faces(listOf(top)))
    }
    frame("the top's arrow drawn")
    val image = frame("the top's arrow drawn again")
    val bounds = modelViewBounds()
    val head = step("finding the top's arrowhead") {
        session.pickedFaceArrowHead(bounds.width.toInt(), bounds.height.toInt(), Density(1f))
    }?.map { it + bounds.topLeft } ?: fail("$name: no arrow on the top")
    val pixels = Bitmap.makeFromImage(image)
    fun luma(at: Offset): Int {
        val argb = pixels.getColor(at.x.roundToInt(), at.y.roundToInt())
        val red = (argb shr OUTLINE_RED and OUTLINE_BYTE) * OUTLINE_RED_SHARE
        val green = (argb shr OUTLINE_GREEN and OUTLINE_BYTE) * OUTLINE_GREEN_SHARE
        return (red + green + (argb and OUTLINE_BYTE) * OUTLINE_BLUE_SHARE) / OUTLINE_SHARES
    }
    val middle = Offset(head.sumOf { it.x.toDouble() }.toFloat(), head.sumOf { it.y.toDouble() }.toFloat()) / head.size.toFloat()
    val fill = luma(middle)
    val sides = listOf(head[0] to head[1], head[0] to head[2]).map { (a, b) ->
        val along = b - a
        val normal = Offset(-along.y, along.x) / along.getDistance()
        val out = if ((((a + b) / 2f) - middle).let { it.x * normal.x + it.y * normal.y } < 0) -normal else normal
        val rim = OUTLINE_ALONG.flatMap { t -> OUTLINE_RIM.map { d -> luma(a + along * t + out * d) } }.min()
        val beyond = OUTLINE_ALONG.map { t -> luma(a + along * t + out * OUTLINE_BEYOND) }.min()
        Triple(rim, beyond, fill)
    }
    val bare = sides.filter { (rim, beyond, fill) -> rim > minOf(beyond, fill) - OUTLINE_DARKER }
    if (bare.isNotEmpty()) fail("$name: the arrowhead has no dark rim: rim, beyond and head lightness $sides")
    return "each side of the top's arrowhead has a dark rim: rim, beyond and head lightness $sides"
}

// Where along a side of the head, and how far out of it, the rim and what lies beyond are read, in pixels.
private val OUTLINE_ALONG = listOf(0.3f, 0.5f, 0.7f)
private val OUTLINE_RIM = listOf(0.5f, 1f, 1.5f)
private const val OUTLINE_BEYOND = 5f
private const val OUTLINE_DARKER = 8
private const val OUTLINE_RED = 16
private const val OUTLINE_GREEN = 8
private const val OUTLINE_BYTE = 0xFF
private const val OUTLINE_RED_SHARE = 299
private const val OUTLINE_GREEN_SHARE = 587
private const val OUTLINE_BLUE_SHARE = 114
private const val OUTLINE_SHARES = 1000
