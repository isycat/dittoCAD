package dittocad.desktop

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.ui.SIZE_EDITOR
import dittocad.ui.Session
import dittocad.ui.SketchCommands
import dittocad.ui.SketchItem
import dittocad.ui.SketchTool
import dittocad.ui.newSketch
import dittocad.ui.sketchOf
import java.awt.event.KeyEvent

internal const val MADE_TYPING_CHECK = "made-typing"

/**
 * `made-typing`: a rectangle's corner filleted, its loop offset and a circle patterned, each size typed a key at a time:
 * the sketch follows each key, in a field near what it sizes.
 */
internal fun UiRun.madeTyping(): String {
    val (session, _) = boxDocument()
    step("a new sketch") { session.newSketch() }
    val sketch = step("the sketch open") { session.view.sketch.feature } ?: fail("$name: a new sketch opened no sketch")
    settles("the view turned to the sketch") { session.view.turning == null }
    val typing = MadeTyping(this, session, sketch)
    typing.fillet()
    typing.offset()
    typing.pattern()
    step("closing the sketch") { session.view.sketch.open(null) }
    return "a fillet, an offset and a pattern typed each in a field on the sketch, following every key"
}

private class MadeTyping(val run: UiRun, val session: Session, val sketch: FeatureId) {
    private val unit = run.step("a length in view") { session.view.camera.distance / VIEW_SHARE }

    private fun drawn() = run.step("the sketch") { checkNotNull(sketchOf(session, sketch)) }

    private inline fun <reified C : SketchConstraint> held() = drawn().constraints.filterIsInstance<C>()

    private fun at(x: Double, y: Double): Offset =
        run.pixelOf(session, Vec3(x * unit, y * unit, 0.0)) ?: fail("${run.name}: $x, $y is out of view")

    private fun type(text: String, near: Vec2, what: String) {
        text.forEach { run.key(KeyEvent.getExtendedKeyCodeForChar(it.code), it, "$it") }
        val field = run.step("the field for $what") { run.nodesTagged(SIZE_EDITOR).firstOrNull()?.boundsInRoot }
            ?: fail("${run.name}: $what typed shows no field")
        if ((field.center - at(near.x, near.y)).getDistance() > (at(2.0, 0.0) - at(0.0, 0.0)).getDistance()) {
            fail("${run.name}: the field for $what stands at $field, away from it")
        }
        run.pictured(what)
    }

    private fun enter() {
        run.key(KeyEvent.VK_ENTER, '\n', "Enter")
        if (!run.settles("the field closed") { run.nodesTagged(SIZE_EDITOR).isEmpty() }) fail("${run.name}: Enter left the field open")
    }

    fun fillet() {
        run.step("the rectangle tool") { session.view.sketch.use(SketchTool.RECTANGLE) }
        run.clickAt(at(-1.0, -1.0), "one corner")
        run.clickAt(at(1.0, 1.0), "the corner across")
        run.step("the fillet tool") { session.view.sketch.use(SketchTool.FILLET) }
        run.clickAt(at(1.0, 1.0), "the corner to round")
        type(RADIUS, Vec2(1.0, 1.0), "a fillet's radius")
        if (held<SketchConstraint.Radius>().map { it.value } !=
            listOf("$RADIUS mm")
        ) {
            fail("${run.name}: the fillet did not follow the keys")
        }
        enter()
    }

    fun offset() {
        run.step("the offset tool") { session.view.sketch.use(SketchTool.OFFSET) }
        run.clickAt(at(0.0, -1.0), "the side to offset")
        run.clickAt(at(0.0, -OUT), "outside it, the copy following", clicks = 0)
        type(DISTANCE, Vec2(0.0, -OUT), "an offset's distance")
        val offsets = held<SketchConstraint.Offset>().map { it.value }.distinct()
        if (offsets != listOf("$DISTANCE mm")) fail("${run.name}: $DISTANCE typed holds the offset at $offsets")
        enter()
    }

    fun pattern() {
        run.step("the circle tool") { session.view.sketch.use(SketchTool.CIRCLE) }
        run.clickAt(at(ASIDE, ASIDE), "a circle's centre")
        run.clickAt(at(ASIDE + SMALL, ASIDE), "its edge")
        if (!run.settles("the circle drawn") { sketchOf(session, sketch)?.curves?.any { it is SketchCurve.Circle } == true }) {
            fail("${run.name}: two clicks drew no circle")
        }
        run.step("the circle patterned") {
            val circle = checkNotNull(sketchOf(session, sketch)).curves.filterIsInstance<SketchCurve.Circle>().last()
            session.view.sketch.use(SketchTool.SELECT)
            session.view.sketch.picked = listOf(SketchItem.Curve(circle.id))
            run.workspace.runCommand(SketchCommands.LINEAR_PATTERN)
        }
        run.settled(session, "the pattern made")
        type(COUNT, Vec2(ASIDE, ASIDE), "a pattern's count")
        val circles = drawn().curves.filterIsInstance<SketchCurve.Circle>().size
        if ("$circles" != COUNT) fail("${run.name}: $COUNT typed made $circles circles")
        enter()
    }
}

private const val RADIUS = "3.5"
private const val DISTANCE = "2.5"
private const val COUNT = "4"
private const val OUT = 1.3
private const val ASIDE = 2.0
private const val SMALL = 0.2
private const val VIEW_SHARE = 10
