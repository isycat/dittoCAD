package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.sketchLinksOf
import dittocad.viewport.Camera
import dittocad.viewport.FaceKey
import java.util.concurrent.Executor
import kotlin.math.PI
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A drag step in an open sketch is solved at once, before the engine runs: a point of the sketch linked to a face is held
 * there in that step as in the full evaluation, the face's maker evaluated with it (SK-13).
 */
class SketchLinkDragStepTest {
    // The engine's work not yet run, and what it hands to the UI thread: each runs when the test says.
    private val waiting = ArrayDeque<Runnable>()
    private val handed = ArrayDeque<() -> Unit>()
    private val engine = EngineThread(deliver = handed::addLast, engine = Executor(waiting::addLast))

    @AfterTest
    fun closeEngine() = engine.close()

    private fun runEngine() {
        while (waiting.isNotEmpty() || handed.isNotEmpty()) {
            while (waiting.isNotEmpty()) waiting.removeFirst().run()
            while (handed.isNotEmpty()) handed.removeFirst()()
        }
    }

    private val part = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "10 mm"), "10 mm")).first,
        "bracket",
        evaluations = engine,
    ).also { runEngine() }

    // Looking down at the block from above and to the side.
    private val camera = Camera(Vec3.ZERO, 200.0, -PI / 3, PI / 4)
    private val size = 800 to 600

    private fun pixel(at: Vec3): Offset = camera.project(at, size.first, size.second)!!.pixel.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private val top get() = part.evaluation.solids.getValue(BodyId("F1")).faces.first { it.name == FaceName("F1.top") }

    @Test
    fun aPointLinkedToAFaceStaysOnItInEachLiveStepOfADrag() {
        val sketch = part.sketchIn3D()
        runEngine()
        // A point on the block's top, linked there; a line 15 long from it out into space, its length held.
        val onTop = Vec3(3.0, 2.0, 10.0)
        SketchPointer(part, sketch, camera, size, reach = 8f) {
            ModelHit.OnFace(onTop, FaceKey("F1", top))
        }.click(pixel(onTop), adding = false)
        runEngine()
        val foot = checkNotNull(part.view.sketch.chainedFrom)
        assertIs<Anchor.OnFace>(part.document.sketchLinksOf(part.active, sketch).single().to)
        SketchPointer(part, sketch, camera, size, reach = 8f) { null }.hover(pixel(Vec3(15.0, 9.0, 18.0)))
        "15".forEach { assertTrue(part.typeSize(it)) }
        assertTrue(part.placeTyped())
        runEngine()
        val drawn = checkNotNull(sketchOf(part, sketch))
        val head = drawn.points.single { it.id != foot }.id
        assertIs<SketchConstraint.Distance>(drawn.constraints.last())
        val at = { pointsInModel(part.evaluation.sketches[sketch]) }
        val start = at()
        assertTrue(start.getValue(foot).distanceTo(onTop) < 1e-6, "the foot on the top: ${start.getValue(foot)}")
        Workspace(part).runKeys("Escape")
        part.view.sketch.use(SketchTool.SELECT)
        // The head dragged about: each step solved at once, the engine not yet run, the foot held where its link puts it.
        val pointer = SketchPointer(part, sketch, camera, size, reach = 8f) { null }
        assertTrue(pointer.grab(pixel(start.getValue(head))), "the head can move, so it is grabbed")
        repeat(STEPS) { step ->
            pointer.dragTo(pixel(start.getValue(head) + Vec3(2.0 * (step + 1), -1.5 * (step + 1), 0.0)))
            val now = at()
            assertTrue(now.getValue(foot).distanceTo(onTop) < 1e-6, "held on the top at step $step: ${now.getValue(foot)}")
            assertEquals(15.0, now.getValue(head).distanceTo(now.getValue(foot)), 1e-6, "its length held at step $step")
        }
        pointer.drop()
        runEngine()
        assertTrue(at().getValue(foot).distanceTo(onTop) < 1e-6, "and once the engine has run")
    }

    private companion object {
        const val STEPS = 4
    }
}
