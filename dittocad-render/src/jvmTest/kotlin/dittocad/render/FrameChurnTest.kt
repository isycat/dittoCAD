package dittocad.render

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.GridLine
import dittocad.viewport.GridLines
import dittocad.viewport.HiddenLayer
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import dittocad.viewport.Smoothing
import kotlin.test.Test
import kotlin.test.assertEquals

/** Frames the churn draws. */
private const val FRAMES = 60

/** The colour of a hidden layer's outline. */
private const val BLUE = 0xff4c8dff.toInt()

/**
 * One view drawing frame after frame while everything a session changes between frames changes: the hidden layers (a
 * selection, entering a composite), marks, a solid dragged, the size (down to one pixel and back), the grid and the
 * smoothing. No frame uses anything an earlier change released: draws bind pipelines straight from what a mesh holds,
 * so one bound after its pipeline was released would end the process.
 */
class FrameChurnTest {
    private val plate: Body = Booleans.subtract(
        Solids.box(Vec3(60.0, 40.0, 20.0), "plate").orThrow(),
        Solids.cylinder(6.0, 40.0, "drill", Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y)).orThrow(),
    ).orThrow()
    private val block: Body = Solids.box(Vec3(20.0, 20.0, 30.0), "block", Frame(Vec3(70.0, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
    private val plateMesh = Tessellator(0.02).mesh(plate).orThrow()
    private val blockMesh = Tessellator(0.02).mesh(block).orThrow()
    private val camera = Camera.framing(plate.bounds.union(block.bounds))

    private fun scene(blockAt: Body, blockMeshAt: BodyMesh) = Scene(
        listOf(
            SceneBody("plate", plate, plateMesh, Rgb(150, 160, 175)),
            SceneBody("block", blockAt, blockMeshAt, Rgb(190, 150, 110)),
        ),
    )

    private fun grid(step: Double) = GridLines(
        (-5..5).map { GridLine(Vec3(it * step, -5 * step, 0.0), Vec3(it * step, 5 * step, 0.0), 0x60ffffff) },
        Vec3.ZERO,
        5 * step,
        1f,
    )

    private fun layers(scene: Scene, frame: Int): List<HiddenLayer> {
        val faces = scene.faces
        return when (frame % 4) {
            0 -> emptyList()
            1 -> listOf(HiddenLayer(faces.filter { it.body == "plate" }.take(3), BLUE, 0.08f, 0.3f, 7f, 2f))
            2 -> listOf(HiddenLayer(faces.filter { it.body == "block" }, BLUE, 0.08f, 0.3f, 7f, 2f))
            else -> listOf(
                HiddenLayer(faces.take(2), BLUE, 0.08f, 0.3f, 7f, 2f),
                HiddenLayer(faces.takeLast(2), 0xffffa040.toInt(), 0.08f, 0.3f, 7f, 2f),
            )
        }
    }

    @Test
    fun framesDrawWhileEverythingChangesBetweenThem() {
        val view = OffscreenView()
        var scene = scene(block, blockMesh)
        var drawn = 0
        repeat(FRAMES) { frame ->
            if (frame % 5 == 4) {
                val moved = Solids.box(Vec3(20.0, 20.0, 30.0), "block", Frame(Vec3(70.0 + frame, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
                scene = scene(moved, Tessellator(0.02).mesh(moved).orThrow())
            }
            val faces = scene.faces
            val marks = List(faces.size + 1) { id ->
                if (frame % 3 == 1 && id > 0 && faces[id - 1].body == "block") Mark(Rgb(80, 140, 230), 0.0, 0.35) else null
            }
            val size = when (frame % 7) {
                3 -> 1 to 1
                5 -> 1920 to 1080
                else -> 480 to 320
            }
            view.drawOnly(
                ModelFrame(
                    scene,
                    emptyList(),
                    Look(marks, Rgb(14, 15, 18), 1.5),
                    Framing(camera.orbited(0.05 * frame, 0.0), size.first, size.second),
                    Backdrop(Rgb(30, 32, 36), if (frame % 2 == 0) grid(10.0 + frame) else null),
                    layers(scene, frame),
                    Smoothing.entries[frame / 3 % Smoothing.entries.size],
                ),
            )
            drawn++
        }
        assertEquals(FRAMES, drawn)
    }
}
