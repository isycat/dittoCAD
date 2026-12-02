package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The frames' thread is given only scenes whose meshes are made ready for the GPU: a scene new to it stands in, until
 * its meshes are packed aside, as the last one ready seen with the camera asked for, so a turn goes on at full pace
 * while a result arrives; a view shown anew stands in as nothing. Counted, never timed.
 */
class ReadyFramesTest {
    private val box = Solids.box(Vec3(60.0, 40.0, 20.0), "box").orThrow()
    private fun scene(size: Double) = Solids.box(Vec3(size, 40.0, 20.0), "box").orThrow().let {
        Scene(listOf(SceneBody("box", it, Tessellator(0.01).mesh(it).orThrow(), Rgb(205, 109, 138))))
    }
    private val camera = Camera.framing(box.bounds)

    private fun frame(scene: Scene, turned: Double = 0.0, owner: Any? = OWNER) = ModelFrame(
        scene,
        emptyList(),
        Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0),
        Framing(camera.orbited(turned, 0.0), 320, 200),
        Backdrop(BACKGROUND, null),
        emptyList(),
        owner = owner,
    )

    private val tasks = ArrayDeque<Runnable>()
    private var readies = 0
    private val packs = RunsAhead(kept = 2)
    private val ready = ReadyFrames(packs, tasks::addLast, 2) { readies++ }

    private fun runTasks() {
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
    }

    @Test
    fun aNewSceneStandsInAsTheLastReadyOneUntilItsMeshesArePacked() {
        val first = scene(60.0)
        assertTrue(ready.pass(frame(first)).scene.bodies.isEmpty(), "nothing ready yet: a view shown anew stands in as nothing")
        runTasks()
        val opened = frame(first, 0.1)
        assertSame(opened, ready.pass(opened), "its meshes packed, the frame is drawn as asked")

        val edited = scene(70.0)
        val asked = frame(edited, 0.2)
        val standing = ready.pass(asked)
        assertSame(first, standing.scene, "an edit's scene stands in as the last ready until packed")
        assertEquals(asked.framing, standing.framing, "seen with the camera asked for")
        val turnedOn = ready.pass(frame(edited, 0.3))
        assertSame(first, turnedOn.scene, "turning meanwhile turns the last ready scene")
        assertEquals(1, tasks.size, "the edit's one mesh is being packed, once")
        val told = readies
        runTasks()
        assertEquals(told + 1, readies, "told once they are packed")
        assertEquals(emptyList(), packs.outsideRuns(meshesDrawnFor(edited)), "and joined: the frames' thread joins none of them")
        val shown = frame(edited, 0.4)
        assertSame(shown, ready.pass(shown), "then the edit is drawn")
        assertEquals(3, ready.stoodIn)
        assertEquals(0, packs.madeOnUse)
    }

    @Test
    fun aViewShownAnewStandsInAsNothingAndNeverAsAnotherViewsScene() {
        ready.pass(frame(scene(60.0)))
        runTasks()
        ready.pass(frame(scene(60.0)))
        val other = frame(scene(80.0), owner = "another document")
        val standing = ready.pass(other)
        assertTrue(standing.scene.bodies.isEmpty(), "another view's frame stands in as nothing until packed")
        assertSame(other.owner, standing.owner)
    }

    @Test
    fun aSceneThatCouldNotBePackedAheadIsLetThrough() {
        val failing = ReadyFrames(packs, { throw IllegalStateException("no thread to pack on") }, 1) { readies++ }
        val asked = frame(scene(90.0))
        assertSame(asked, failing.pass(asked), "the frames' thread makes what could not be made ahead")
        assertSame(asked, failing.pass(asked), "and is never asked to wait for it")
    }

    private companion object {
        val OWNER = Any()
    }
}
