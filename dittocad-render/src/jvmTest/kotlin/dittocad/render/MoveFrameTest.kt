package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.mesh.movedTo
import dittocad.kernel.topology.transformed
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.Look
import dittocad.viewport.Mark
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody
import kotlin.test.Test
import kotlin.test.assertEquals

private const val WIDTH = 640
private const val HEIGHT = 400
private const val BODIES = 12
private const val MOVES = 10

/**
 * What a frame of moving one solid among others gives the GPU, counted: a frame, and nothing else. No mesh is
 * uploaded, no shader made and no face state written again, since the moved body is its own mesh under another
 * matrix and no face changed colour or mark.
 */
class MoveFrameTest {
    private val bodies = (0 until BODIES).map { index ->
        val at = Frame(Vec3((index % 4) * 70.0, (index / 4) * 50.0, 0.0), Vec3.X, Vec3.Y)
        val solid = Solids.cylinder(12.0, 40.0, "part $index", at).orThrow()
        SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
    }
    private val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
    private val look = Look(List(bodies.sumOf { it.mesh.faces.size } + 1) { null }, Rgb(14, 15, 18), 1.0)

    private fun frame(scene: Scene, with: Look = look) =
        ModelFrame(scene, emptyList(), with, Framing(camera, WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList())

    /** The scene with its first body moved [step] steps up: another scene, another body, its mesh the first one's moved. */
    private fun moved(step: Int): Scene {
        val first = bodies.first()
        val body = first.body.transformed(Transform.translation(Vec3(0.0, 0.0, step * 0.5)))
        return Scene(listOf(SceneBody(first.id, body, first.mesh.movedTo(body), first.color)) + bodies.drop(1))
    }

    @Test
    fun movingASolidUploadsNothingButTheFrame() {
        val view = ReadbackImage()
        view.imageOf(frame(Scene(bodies)))
        val (meshes, shaders, states, frames) = listOf(view.uploads, view.bodyShaders, view.stateUploads, view.frames)
        assertEquals(BODIES, meshes, "each body's mesh is uploaded once")
        assertEquals(1, states, "the faces' states are given once")
        (1..MOVES).forEach { view.imageOf(frame(moved(it))) }
        assertEquals(frames + MOVES, view.frames, "a frame is drawn for each move")
        assertEquals(meshes, view.uploads, "moving uploads no mesh")
        assertEquals(shaders, view.bodyShaders, "moving makes no shader")
        assertEquals(states, view.stateUploads, "moving gives the GPU no face state")

        val lit = Look(List(look.marks.size) { if (it == 1) Mark(Rgb(80, 140, 230), 0.4) else null }, Rgb(14, 15, 18), 1.0)
        view.imageOf(frame(moved(MOVES), lit))
        assertEquals(states + 1, view.stateUploads, "lighting a face gives the states once")
        assertEquals(meshes, view.uploads, "and uploads no mesh")
    }
}
