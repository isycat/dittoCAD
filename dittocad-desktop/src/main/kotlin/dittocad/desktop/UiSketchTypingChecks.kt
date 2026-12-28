package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchPointId
import dittocad.ui.SIZE_EDITOR
import dittocad.ui.SketchTool
import dittocad.ui.newSketch
import dittocad.ui.sketchOf
import java.awt.event.KeyEvent

internal const val SKETCH_TYPING_CHECK = "sketch-typing"

/**
 * `sketch-typing`: in a new sketch beside a box, a circle whose edge is clicked on the origin is held on it; a second one's radius is
 * typed as it is drawn, a key at a time, in a field at its size, and Enter draws it at that radius.
 */
internal fun UiRun.sketchTyping(): String {
    val (session, _) = boxDocument()
    step("a new sketch") { session.newSketch() }
    val sketch = step("the sketch open") { session.view.sketch.feature } ?: fail("$name: a new sketch opened no sketch")
    settles("the view turned to the sketch") { session.view.turning == null }
    fun drawn() = step("the sketch") { checkNotNull(sketchOf(session, sketch)) }
    fun at(point: Vec2): Offset = pixelOf(session, Vec3(point.x, point.y, 0.0)) ?: fail("$name: $point is out of view")
    val unit = step("a length in view") { session.view.camera.distance / VIEW_SHARE }

    step("the circle tool") { session.view.sketch.use(SketchTool.CIRCLE) }
    clickAt(at(Vec2(-unit, unit)), "the first circle's centre")
    clickAt(at(Vec2(0.0, 0.0)), "the origin, with the circle's edge")
    val rim = drawn().curves.filterIsInstance<SketchCurve.Circle>().singleOrNull() ?: fail("$name: two clicks drew no circle")
    if (SketchConstraint.OnCurve(SketchPointId.ORIGIN, rim.id) !in drawn().constraints) {
        fail("$name: the circle's edge clicked on the origin is not held on it: ${drawn().constraints}")
    }

    clickAt(at(Vec2(unit, unit)), "the second circle's centre")
    clickAt(at(Vec2(2 * unit, unit)), "beside it, its radius following", clicks = 0)
    TYPED_RADIUS.forEach { key(KeyEvent.getExtendedKeyCodeForChar(it.code), it, "$it") }
    val field = step("the radius's field") { nodesTagged(SIZE_EDITOR).firstOrNull()?.boundsInRoot }
        ?: fail("$name: a radius typed as a circle is drawn shows no field")
    val centre = at(Vec2(unit, unit))
    if ((field.center - centre).getDistance() > (at(Vec2(2 * unit, unit)) - centre).getDistance()) {
        fail("$name: the radius's field stands at $field, away from the circle round $centre")
    }
    key(KeyEvent.VK_ENTER, '\n', "Enter")
    if (!settles("the circle drawn") { sketchOf(session, sketch)?.curves?.size == 2 }) fail("$name: Enter drew no second circle")
    val held = drawn().constraints.filterIsInstance<SketchConstraint.Radius>().map { it.value }
    if (held != listOf("$TYPED_RADIUS mm")) fail("$name: $TYPED_RADIUS typed as the circle was drawn holds it at $held")
    step("closing the sketch") { session.view.sketch.open(null) }
    return "a circle's edge clicked on the origin held there; another's radius typed in a field on it, $TYPED_RADIUS mm"
}

private const val TYPED_RADIUS = "12.5"
private const val VIEW_SHARE = 10
