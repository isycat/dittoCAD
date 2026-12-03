package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchFeature
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Report 509: text written in a sketch with the text tool, picked to be typed, and moved by its anchor. */
class SketchTextToolTest {
    private val part = Session(Part(), "plate")
    private val sketch = FeatureId("F1")

    // Looking straight down at the XY plane, 800 by 600 pixels.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 2, PI / 2)
    private val size = 800 to 600

    private fun pointer() = SketchPointer(part, sketch, camera, size, reach = 8f)

    private fun pixel(x: Double, y: Double) =
        camera.project(Vec3(x, y, 0.0), size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private fun definition() = (part.part.feature(sketch).definition as SketchFeature).sketch

    private fun anchor(): Vec2 = part.evaluation.sketches.getValue(sketch).geometry.points.getValue(definition().texts.single().anchor)

    private fun write(x: Double, y: Double) {
        part.newSketch()
        part.view.sketch.use(SketchTool.TEXT)
        pointer().hover(pixel(x, y))
        pointer().click(pixel(x, y), adding = false)
    }

    @Test
    fun aClickWritesATextThereAndPicksIt() {
        write(10.0, 20.0)
        val text = definition().texts.single()
        assertEquals(NEW_TEXT, text.text)
        assertTrue(abs(anchor().x - 10.0) < 0.5 && abs(anchor().y - 20.0) < 0.5, "anchor at ${anchor()}")
        assertEquals(listOf<SketchItem>(SketchItem.Text(text.id)), part.view.sketch.picked)
    }

    /**
     * A click as soon as a new sketch opened, before the evaluation that first solves it came, writes its text once it
     * comes (the deploy check's click wrote nothing, at random, as the evaluation came later).
     */
    @Test
    fun aClickBeforeTheNewSketchIsSolvedWritesItsTextWhenItIs() {
        val waiting = ArrayDeque<() -> Unit>()
        val later = object : Evaluations {
            override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
                waiting.addLast { done(runCatching(work)) }
            }
        }
        val slow = Session(Part(), "slow", evaluations = later)
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        slow.newSketch()
        slow.view.sketch.use(SketchTool.TEXT)
        assertTrue(slow.evaluating && sketch !in slow.evaluation.sketches, "the new sketch not solved yet")
        SketchPointer(slow, sketch, camera, size, reach = 8f).click(pixel(10.0, 20.0), adding = false)
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        val text = (slow.part.feature(sketch).definition as SketchFeature).sketch.texts.single()
        val anchor = slow.evaluation.sketches.getValue(sketch).geometry.points.getValue(text.anchor)
        assertTrue(abs(anchor.x - 10.0) < 0.5 && abs(anchor.y - 20.0) < 0.5, "anchor at $anchor")
        assertEquals(listOf<SketchItem>(SketchItem.Text(text.id)), slow.view.sketch.picked)
    }

    @Test
    fun aClickOverAVolumeWritesATextThere() {
        val (boxed, _) = part.part.adding("Box", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
        part.change(boxed)
        val made = FeatureId("F2")
        part.newSketch()
        part.view.sketch.use(SketchTool.TEXT)
        val looking = part.view.camera
        val at = looking.project(looking.target, size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        val pointer = SketchPointer(part, made, looking, size, reach = 8f)
        pointer.hover(at)
        pointer.click(at, adding = false)
        assertEquals(1, (part.part.feature(made).definition as SketchFeature).sketch.texts.size, "a text written over the box")
    }

    @Test
    fun theLettersArePickedAndDraggedByTheirAnchor() {
        write(10.0, 20.0)
        part.view.sketch.use(SketchTool.SELECT)
        val id = definition().texts.single().id
        // Halfway up the capitals of the first letter, off the anchor point itself.
        val onLetters = pixel(11.5, 22.5)
        assertEquals(SketchItem.Text(id), pointer().itemAt(onLetters))
        assertTrue(pointer().grab(onLetters), "the text is grabbed")
        pointer().dragTo(pixel(21.5, 22.5))
        pointer().drop()
        assertTrue(abs(anchor().x - 20.0) < 0.5, "anchor moved to ${anchor()}")
    }
}
