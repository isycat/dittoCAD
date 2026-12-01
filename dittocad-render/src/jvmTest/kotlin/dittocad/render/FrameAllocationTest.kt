package dittocad.render

import de.fabmax.kool.scene.MeshInstanceList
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
 * Frames drawn before any is counted: the JIT compiles the frame's code over the first few hundred, and until it has, a
 * frame allocates twice what it does after (42 KB after 20 frames, 21 KB after 220, 2026-11-13).
 */
private const val WARM_UP = 300

/**
 * The most a frame may allocate on the heap, on every thread together, read back included, once warmed up: about 1.5
 * times the 21 KB measured on 2026-11-13. Before: 44 KB, 96 KB while the scene's bodies were looked over again for
 * every frame of a view being turned, and 1.3 MB before the bodies' shaders were shared. At 240 frames a second 96 KB a
 * frame is 23 MB of garbage a second, and the collections it brings are frames missed.
 */
private const val FRAME_BYTES = 32_000L

/**
 * The most building a body's meshes for the GPU may allocate on the heap for each of its triangles: over twice the
 * 22 bytes measured on 2026-11-13, where a Vec3f a corner and a list and pairs a triangle cost 160 and more.
 */
private const val TRIANGLE_BYTES = 60L

/**
 * The most a body's lines may take of the GPU's memory for each of its triangles: twice the 45 bytes measured when this
 * was written, each line one instance of 64 bytes (44 since its normals are a float each, [LineSizeTest]); as four
 * corners of 64 bytes and six indices a line they took four and a half times that.
 */
private const val LINE_BYTES = 90L

/**
 * The most a frame may allocate where nothing is read back, as a window's surface is drawn, once warmed up: about 1.5
 * times the 9 KB measured on 2026-11-13, from 30 KB before kool's draws stopped going through a suspending call each.
 * [GPU_ROUNDS] times [FRAMES] frames are counted.
 */
private const val GPU_FRAME_BYTES = 14_000L
private const val GPU_ROUNDS = 10

/**
 * The shaders a view makes for its bodies, however many it draws: a batch's faces, lines and seen faces, a body seen
 * through's, and the faded layer's depth, faces and lines, culled and not.
 */
private const val BODY_SHADERS = 8

/**
 * What a frame costs the garbage collector: the bytes every thread allocates while the view is turned, a frame a
 * step. The pixels and the GPU's buffers are kept from frame to frame, so a frame allocates little.
 */
@Alone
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

    /**
     * A body's meshes are built for the GPU with its corners, triangles and lines written straight into the vertex
     * buffers, so what building them allocates is counted against the triangles built.
     */
    @Test
    fun buildingTheBodiesAllocatesLittleATriangle() {
        val fine = (0 until BODIES).map { index ->
            val at = Frame(Vec3((index % 8) * 70.0, (index / 8) * 50.0, 0.0), Vec3.X, Vec3.Y)
            val solid = Solids.cylinder(12.0, 40.0, "fine $index", at).orThrow()
            SceneBody("fine $index", solid, Tessellator(0.0002).mesh(solid).orThrow(), Rgb(205, 209, 238))
        }
        val triangles = fine.sumOf { body -> body.mesh.faces.sumOf { it.triangles.size / 3 } }
        assertTrue(triangles > 100_000, "the model has only $triangles triangles")
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val me = Thread.currentThread().threadId()
        val start = threads.getThreadAllocatedBytes(me)
        fine.forEach { BodyGeometry.facesOf(it.mesh, MeshInstanceList(BodyInstance, 1)) }
        val faces = threads.getThreadAllocatedBytes(me)
        val scratch = OutlineScratch()
        val lines = fine.sumOf { BodyGeometry.linesOf(it.mesh, scratch).numInstances.toLong() }
        val edges = threads.getThreadAllocatedBytes(me)
        // What the GPU is given for the lines: each held once, where four corners a line held all of it four times.
        val lineBytes = lines * LineCorner.structSize / triangles
        println("lines $lineBytes bytes of vertex data a triangle")
        assertTrue(lineBytes < LINE_BYTES, "the lines are $lineBytes bytes a triangle for the GPU, over $LINE_BYTES")
        println("faces ${(faces - start) / triangles} bytes a triangle, edges ${(edges - faces) / triangles}")
        val each = (edges - start) / triangles
        println("building $BODIES bodies of $triangles triangles allocates $each bytes a triangle")
        assertTrue(each < TRIANGLE_BYTES, "building the bodies allocates $each bytes a triangle, over $TRIANGLE_BYTES")
    }

    @Test
    fun turningTheViewAllocatesLittleAFrame() {
        val view = ReadbackImage()
        // The first frames make what is kept: meshes, pipelines, the pixels of each frame kept.
        repeat(WARM_UP) { view.imageOf(frame(camera.orbited(0.001 * it, 0.0))) }
        val frames = (1..FRAMES).map { frame(camera.orbited(0.01 * it, 0.0)) }
        val before = allocated()
        frames.forEach { view.imageOf(it) }
        val each = (allocated() - before) / FRAMES
        println("a ${WIDTH}x$HEIGHT frame of $BODIES bodies allocates $each bytes")
        assertTrue(
            view.bodyShaders <= BODY_SHADERS,
            "$BODIES bodies are drawn by ${view.bodyShaders} shaders: a body brings none of its own",
        )
        assertTrue(each < FRAME_BYTES, "a frame allocates $each bytes, over $FRAME_BYTES")
    }

    /** The GPU's own frame, as a window's surface is given it, with nothing read back: what turning the view allocates. */
    @Test
    fun turningTheViewOnTheGpuAloneAllocatesLittleAFrame() {
        val view = OffscreenView()
        repeat(WARM_UP) { view.drawOnly(frame(camera.orbited(0.001 * it, 0.0))) }
        val frames = (1..FRAMES * GPU_ROUNDS).map { frame(camera.orbited(0.01 * it, 0.0)) }
        val before = allocated()
        frames.forEach { view.drawOnly(it) }
        val each = (allocated() - before) / frames.size
        println("a ${WIDTH}x$HEIGHT frame of $BODIES bodies on the GPU alone allocates $each bytes")
        assertTrue(each < GPU_FRAME_BYTES, "a frame on the GPU alone allocates $each bytes, over $GPU_FRAME_BYTES")
    }
}
