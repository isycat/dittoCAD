package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A frame whose scene would join many meshes into batches on the frames' thread has them joined aside, the scene shown
 * last standing in meanwhile, seen as the frame asks: the RC buggy's first turn had model frames of 538-668 ms joining
 * its parts' meshes on that thread (2026-11-26). Asked of what the view holds as the frame is shown, it joins each scene
 * once however many frames ask for it; a small join, as an edit step's, is the frames' thread's, at once.
 */
class JoinsAsideTest {
    private val owner = Any()
    private val bodies = (0 until BODIES).map { index ->
        val solid = Solids.cylinder(12.0, 40.0, "part $index", Frame(Vec3(index * 30.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
    }
    private val meshes = bodies.map { it.mesh }

    private fun frame(scene: Scene, turned: Double = 0.0) = ModelFrame(
        scene,
        emptyList(),
        Look(List(bodies.sumOf { it.mesh.faces.size } + 1) { null }, Rgb(14, 15, 18), 1.0),
        Framing(Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }).orbited(turned, 0.0), 64, 48),
        Backdrop(Rgb(0, 0, 0), null),
        emptyList(),
        owner = owner,
    )

    /** Work given to the workers, run when the test says. */
    private class Held : Executor {
        val waiting = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            waiting += command
        }

        fun runAll() {
            while (waiting.isNotEmpty()) waiting.removeFirst().run()
        }
    }

    private fun packed() = KeptPacks().also { packs -> meshes.forEach(packs::prepare) }

    @Test
    fun aBigJoinIsJoinedAsideOnceWhileTheSceneShownLastStandsIn() {
        val packs = packed()
        val workers = Held()
        var readied = 0
        val joins = JoinsAside(packs, workers, most = packs.weightOf(meshes.take(1))) { readied++ }
        val shownFirst = frame(Scene(bodies.take(1)))
        assertSame(shownFirst, joins.pass(shownFirst) { meshes.take(1) }, "a join of one body's mesh is the frames' thread's")

        val whole = Scene(bodies)
        var asked: (Scene) -> List<BodyMesh> = { meshes }
        val standing = joins.pass(frame(whole, turned = 0.3)) { asked(it) }
        assertSame(shownFirst.scene, standing.scene, "the scene shown last stands in")
        assertEquals(frame(whole, turned = 0.3).framing, standing.framing, "seen as the frame asks")
        repeat(FRAMES) { turn -> joins.pass(frame(whole, turned = turn * 0.1)) { asked(it) } }
        assertEquals(1, workers.waiting.size, "joined once, however many frames ask for the scene")

        workers.runAll()
        assertEquals(1, readied, "the frame asked for last is shown again once it is joined")
        asked = { scene -> packs.outsideRuns(meshesDrawnFor(scene)) }
        val asNow = frame(whole, turned = 0.5)
        assertSame(asNow, joins.pass(asNow) { asked(it) }, "joined, the scene is shown")
        assertEquals(FRAMES + 1, joins.stoodIn)
        assertEquals(1, joins.joinedAside)
        assertTrue(packs.runsWithin(meshes).isNotEmpty(), "the run waits for the batch that takes it")
    }

    @Test
    fun aJoinTheWorkersFailIsLeftToTheFramesThread() {
        val packs = packed()
        val joins = JoinsAside(packs, { throw IllegalStateException("no workers") }, most = 0) {}
        val asked = frame(Scene(bodies))
        assertSame(asked, joins.pass(asked) { meshes }, "nothing stands in for a scene nobody will join")
    }

    private companion object {
        const val BODIES = 6
        const val FRAMES = 5
    }
}
