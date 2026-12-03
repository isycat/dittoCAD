package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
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
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A file opened is told on the screen only once a frame of its model is: the frame the window presented while its
 * batches were joined aside drew the empty scene standing in, and the opening bar went with nothing to see
 * (2026-12-03, the Wabeco opened in the window).
 */
class FirstShownTest {
    private val owner = Any()
    private val bodies = (0 until BODIES).map { index ->
        val solid = Solids.cylinder(12.0, 40.0, "part $index", Frame(Vec3(index * 30.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
    }

    private fun frame(scene: Scene) = ModelFrame(
        scene,
        emptyList(),
        Look(List(bodies.sumOf { it.mesh.faces.size } + 1) { null }, Rgb(14, 15, 18), 1.0),
        Framing(Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }), 64, 48),
        Backdrop(Rgb(0, 0, 0), null),
        emptyList(),
        owner = owner,
    )

    private class Held : Executor {
        val waiting = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            waiting += command
        }
    }

    @Test
    fun aSceneJoinedAsideIsToldShownOnlyOnceAFrameOfItIsDrawn() {
        val workers = Held()
        val packs = RunsAhead()
        val joins = JoinsAside(packs, workers, most = 0L) {}
        val shown = FirstShown()
        var told = 0
        fun present(asked: ModelFrame) {
            val drawn = joins.pass(asked) { packs.outsideRuns(meshesDrawnFor(it)) }
            shown.presented(drawn.scene, asked.scene) { told++ }
        }

        val empty = frame(Scene(emptyList()))
        present(empty)
        assertEquals(1, told, "the empty scene drawn")
        val opened = frame(Scene(bodies))
        present(opened)
        assertEquals(1, told, "the empty scene stood in while the model's batches were joined aside: nothing of it is drawn")
        workers.waiting.removeFirst().run()
        present(opened)
        assertEquals(2, told, "the model drawn once joined")
        present(opened)
        assertEquals(2, told, "told once")
    }
}

private const val BODIES = 6
