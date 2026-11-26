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
import kotlin.test.assertTrue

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

    private fun pixelsOf(view: OffscreenView, vararg scenes: Scene): ByteArray {
        val pixels = Bitmap().apply { check(allocPixels(ImageInfo(WIDTH, HEIGHT, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))) }
        val into = checkNotNull(pixels.peekPixels()).addr
        scenes.forEach { view.draw(frame(it), into, pixels.rowBytes) }
        return checkNotNull(pixels.readPixels())
    }

    /**
     * A batch's meshes are joined ahead, off the frames' thread, into what the batch gives the GPU, each corner with its
     * body's place among them: the frames' thread joined all 642 of the RC buggy's parts' meshes into one batch itself,
     * a 376 ms frame on its first turn (2026-11-26). Joined ahead, the frames' thread joins none.
     */
    @Test
    fun aBatchJoinedAheadIsJoinedByNoneOnTheFramesThread() {
        val packs = KeptPacks()
        val scene = Scene(bodies)
        thread(name = "joining aside") { packs.prepareRun(meshesDrawnFor(scene)) }.join()
        OffscreenView(packs = packs).drawOnly(frame(scene))
        assertEquals(0, packs.joinedOnUse, "joined ahead")
        assertEquals(0, packs.madeOnUse, "packed as it was joined")

        val unprepared = KeptPacks()
        OffscreenView(packs = unprepared).drawOnly(frame(scene))
        assertEquals(1, unprepared.joinedOnUse, "a batch nobody joined ahead is joined by the frames' thread")
    }

    /**
     * A batch made after another counts its bodies' slots on from the first one's, culling lines or drawing them all:
     * the picture of an edit drawn after the scene, two batches, is the picture of the edit drawn alone, one.
     */
    @Test
    fun aSecondBatchDrawsItsBodiesAsTheFirstDraws() = listOf(true, false).forEach { culled ->
        val edited = Scene(listOf(body(0, height = 55.0)) + bodies.drop(1))
        assertContentEquals(
            pixelsOf(OffscreenView(cullLines = culled), edited),
            pixelsOf(OffscreenView(cullLines = culled), Scene(bodies), edited),
            "lines culled: $culled",
        )
    }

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

    /**
     * A run joined ahead for a scene serves the scene after it, edited meanwhile: only the edited body's mesh is joined
     * on the frames' thread, the run's mesh it replaced held unshown, and the picture is the edit's drawn alone.
     */
    @Test
    fun aRunJoinedForASceneEditedSinceJoinsOnlyTheEditOnTheFramesThread() {
        val scene = Scene(bodies)
        val edited = Scene(listOf(body(0, height = 55.0)) + bodies.drop(1))
        val packs = KeptPacks()
        thread(name = "joining aside") { packs.prepareRun(meshesDrawnFor(scene)) }.join()
        val view = OffscreenView(packs = packs)
        assertEquals(listOf(edited.bodies[0].mesh), view.toJoin(edited), "what the frames' thread would join")
        assertContentEquals(pixelsOf(OffscreenView(), edited), pixelsOf(view, edited), "the picture of the edit")
        assertEquals(1, packs.joinedOnUse, "the edit's own batch alone")
    }

    /**
     * Where an edit makes the batches over again, the view says it joins every mesh: what the frames' thread must not
     * do itself for a big model. Each edit step before it joins only its own body.
     */
    @Test
    fun aViewSaysItJoinsEveryMeshWhereItMakesItsBatchesAgain() {
        val view = OffscreenView()
        view.drawOnly(frame(Scene(bodies)))
        var remade = false
        var scene = bodies
        for (step in 1..BATCHES_ONCE_REMADE) {
            // Each step edits another body, so each step's batch keeps its body shown.
            scene = scene.toMutableList().also { it[step] = body(step, height = 55.0) }
            val edited = Scene(scene)
            val joins = view.toJoin(edited).size
            if (joins == BODIES) remade = true else assertEquals(1, joins, "edit step $step")
            view.drawOnly(frame(edited))
        }
        assertTrue(remade, "the batches were made again within $BATCHES_ONCE_REMADE steps")
    }

    /**
     * A batch whose lines are drawn as instances, too many to cull, is placed by its own line shader's first slot: no
     * line's slot is written as it is made. The frames' thread wrote each of the RC buggy's lines' a frame of 304 ms on
     * its first turn (2026-11-26).
     */
    @Test
    fun aBatchOfLinesDrawnAsInstancesWritesNoneOfTheirSlots() {
        val run = BatchRun.of(bodies.map { it.mesh }, PacksMadeHere())
        val lines = run.lines.single()
        val floats = lines.numInstances * LineCorner.structSize / Float.SIZE_BYTES
        fun read() = FloatArray(floats) { lines.instanceData.buffer.getFloat32(it * Float.SIZE_BYTES) }
        val before = read()
        Offscreen.on { Batch(run, base = BODIES, culling = null) }
        assertContentEquals(before, read(), "the lines as joined")
    }
}

/** More edit steps than a view keeps batches for before it makes them into one. */
private const val BATCHES_ONCE_REMADE = 12
