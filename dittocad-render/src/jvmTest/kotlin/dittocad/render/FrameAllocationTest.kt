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
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

private const val WIDTH = 1920
private const val HEIGHT = 1080
private const val BODIES = 58
private const val FRAMES = 20

/**
 * The most a frame may allocate on the heap, on every thread together: under a sixth of the 1.3 MB a frame once took,
 * and near twice the 111 KB measured when this was written.
 */
private const val FRAME_BYTES = 200_000L

/**
 * What a frame costs the garbage collector: the bytes every thread allocates while the view is turned, a frame a
 * step. The pixels and the GPU's buffers are kept from frame to frame, so a frame allocates little.
 */
class FrameAllocationTest {
    private val bodies = (0 until BODIES).map { index ->
        val at = Frame(Vec3((index % 8) * 70.0, (index / 8) * 50.0, 0.0), Vec3.X, Vec3.Y)
        val solid = Solids.cylinder(12.0, 40.0, "part $index", at).orThrow()
        SceneBody("body $index", solid, Tessellator(0.01).mesh(solid).orThrow(), Rgb(205, 209, 238))
    }
    private val scene = Scene(bodies)
    private val camera = Camera.framing(bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) })
    private val plain = Look(List(scene.faces.size + 1) { null }, Rgb(14, 15, 18), 1.0)

    private fun frame(camera: Camera) =
        ModelFrame(scene, emptyList(), plain, Framing(camera, WIDTH, HEIGHT), Backdrop(BACKGROUND, null), emptyList())

    /** The bytes allocated so far by every live thread. */
    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(threads.allThreadIds).filter { it > 0 }.sum()
    }

    @Test
    fun turningTheViewAllocatesLittleAFrame() {
        val view = ReadbackImage()
        // The first frames make what is kept: meshes, pipelines, the pixels of each frame kept.
        repeat(FRAMES) { view.imageOf(frame(camera.orbited(0.001 * it, 0.0))) }
        val frames = (1..FRAMES).map { frame(camera.orbited(0.01 * it, 0.0)) }
        val before = allocated()
        frames.forEach { view.imageOf(it) }
        val each = (allocated() - before) / FRAMES
        println("a ${WIDTH}x$HEIGHT frame of $BODIES bodies allocates $each bytes")
        assertTrue(each < FRAME_BYTES, "a frame allocates $each bytes, over $FRAME_BYTES")
    }
}
