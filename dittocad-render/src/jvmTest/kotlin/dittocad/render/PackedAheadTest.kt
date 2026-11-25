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
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

private const val WIDTH = 480
private const val HEIGHT = 300
private const val BODIES = 24

/**
 * A body's faces and lines as the GPU takes them are worked out once, ahead, off the frames' thread: a scene of new
 * meshes costs the frames' thread copies alone, counted, where it found every outline and wrote every corner itself
 * (the RC buggy's model frames of 500-600 ms while turning, 2026-11-25). Copied in, they draw as made in place.
 */
class PackedAheadTest {
    private fun body(index: Int, height: Double = 40.0): SceneBody {
        val at = Frame(Vec3((index % 6) * 70.0, (index / 6) * 50.0, 0.0), Vec3.X, Vec3.Y)
        val solid = Solids.cylinder(12.0, height, "part $index", at).orThrow()
        return SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
    }

    private val bodies = (0 until BODIES).map { body(it) }
    private val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
    private val look = Look(List(bodies.sumOf { it.mesh.faces.size } + 1) { null }, Rgb(14, 15, 18), 1.0)

    private fun frame(scene: Scene) =
        ModelFrame(scene, emptyList(), look, Framing(camera.orbited(0.4, 0.3), WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList())

    private fun prepareAside(packs: KeptPacks, scene: Scene) =
        thread(name = "packing aside") { meshesDrawnFor(scene).forEach(packs::prepare) }.join()

    @Test
    fun aSceneOfMeshesPackedAheadMakesNoneOnTheFramesThread() {
        val packs = KeptPacks()
        val scene = Scene(bodies)
        prepareAside(packs, scene)
        OffscreenView(packs = packs).drawOnly(frame(scene))
        assertEquals(0, packs.madeOnUse, "meshes packed ahead are only copied by the frames' thread")

        // An edit: one new mesh, and the rest kept.
        val edited = Scene(listOf(body(0, height = 55.0)) + bodies.drop(1))
        val unprepared = KeptPacks()
        OffscreenView(packs = unprepared).drawOnly(frame(edited))
        assertEquals(BODIES, unprepared.madeOnUse, "meshes nobody packed ahead are packed by the frames' thread, one each")
    }

    @Test
    fun meshesCopiedFromPacksDrawAsMeshesMadeInPlace() {
        val scene = Scene(bodies)
        val packs = KeptPacks()
        prepareAside(packs, scene)
        // Drawn twice from the same packs, with an edit between that makes a second batch: every copy is whole.
        val edited = Scene(listOf(body(0, height = 55.0)) + bodies.drop(1))
        prepareAside(packs, edited)
        fun drawn(view: OffscreenView): ByteArray {
            val pixels = Bitmap().apply { check(allocPixels(ImageInfo(WIDTH, HEIGHT, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))) }
            val into = checkNotNull(pixels.peekPixels()).addr
            view.draw(frame(scene), into, pixels.rowBytes)
            view.draw(frame(edited), into, pixels.rowBytes)
            return checkNotNull(pixels.readPixels())
        }
        assertContentEquals(drawn(OffscreenView()), drawn(OffscreenView(packs = packs)), "the picture from packs")
        assertEquals(0, packs.madeOnUse)
    }
}
