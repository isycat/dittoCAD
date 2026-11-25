package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.awayOf
import dittocad.viewport.sightTo
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The rays a turning view casts, whether a size's place is seen and what it is drawn over, make nothing of their own:
 * each ray's searches are kept and used again, so a frame of a selection's sizes costs what the sizes do. Counted,
 * never timed.
 */
@Alone
class TurnedViewRaysTest {
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
    private val session = Session(block, "block")
    private val scene = session.view.shown
    private val picking = Picking(scene).also { it.warm { true } }

    private fun turned(frame: Int) = Camera(Vec3(0.0, 0.0, 5.0), DISTANCE, frame * TURN, LOOKING_DOWN)

    private fun aimAt(camera: Camera) = Aim(scene, picking, camera, WIDTH to HEIGHT, SNAP)

    private fun allocated(): Long {
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return threads.getThreadAllocatedBytes(Thread.currentThread().threadId())
    }

    // What asking for the bytes allocated costs itself, taken off.
    private fun bytesOf(work: () -> Unit): Long {
        val asked = allocated().let { allocated() - it }
        val before = allocated()
        work()
        return allocated() - before - asked
    }

    @Test
    fun aRayMakesNothingButItself() {
        var seen = 0L
        var over = 0L
        repeat(WARM + FRAMES) { frame ->
            val aim = aimAt(turned(frame))
            val seenNow = bytesOf { POINTS.forEach { aim.visible(it) } }
            val overNow = bytesOf { POINTS.forEach { aim.drawnAt(it) } }
            if (frame >= WARM) {
                seen += seenNow
                over += overNow
            }
        }
        val rays = FRAMES * POINTS.size
        println("a ray whether a place is seen: ${seen / rays} bytes; what it is drawn over: ${over / rays} bytes")
        assertTrue(seen / rays < PER_RAY, "a ray whether a place is seen made ${seen / rays} bytes, over $PER_RAY")
        assertTrue(over / rays < PER_RAY, "a ray what a place is drawn over made ${over / rays} bytes, over $PER_RAY")
    }

    @Test
    fun aRayFindsWhatARayMadeAnewFinds() {
        repeat(FRAMES) { frame ->
            val camera = turned(frame * WIDE_TURN)
            val aim = aimAt(camera)
            POINTS.forEach { point ->
                val anew = Picking(scene)
                val sight = camera.sightOf(point)
                assertEquals(anew.hitAt(sight.first)?.first, aim.drawnAt(point), "frame $frame, what $point is drawn over")
                assertEquals(camera.sightOf(point).second, camera.awayOf(point), "frame $frame, how far $point is")
                assertEquals(sight.first, camera.sightTo(point), "frame $frame, the ray to $point")
            }
        }
    }

    @Test
    fun aSelectedBlocksSizesCostWhatTheSizesDoWithRaysThroughTheModel() {
        session.view.select(Selection.Feature(session.part.features.last().id))
        var bytes = 0L
        var asked = 0
        repeat(WARM + FRAMES) { frame ->
            val camera = turned(frame)
            session.view.camera = camera
            val aim = aimAt(camera)
            val over = overOf(session, aim)
            var rays = 0
            val seen = { point: Vec3 ->
                rays++
                aim.visible(point)
            }
            val drawnOver = { point: Vec3 ->
                rays++
                over(point)
            }
            val view = SizeView(camera, WIDTH to HEIGHT, seen, drawnOver, LABEL_PIXELS)
            val frameBytes = bytesOf { session.sizesKept.found.at(view) }
            if (frame >= WARM) {
                bytes += frameBytes
                asked += rays
            }
        }
        println("a block's sizes with rays: ${bytes / FRAMES} bytes a frame, ${asked / FRAMES} rays a frame")
        assertTrue(asked > 0, "no ray was cast")
        assertTrue(bytes / FRAMES < SIZES, "a frame's sizes with their rays cost ${bytes / FRAMES} bytes, over $SIZES")
    }

    private companion object {
        const val WARM = 20
        const val FRAMES = 200
        const val TURN = 0.01
        const val WIDE_TURN = 3
        const val DISTANCE = 100.0
        const val LOOKING_DOWN = 0.6
        const val WIDTH = 800
        const val HEIGHT = 600
        const val SNAP = 8f
        const val LABEL_PIXELS = 40f
        val POINTS = listOf(Vec3(0.0, 0.0, 20.0), Vec3(40.0, 0.0, 0.0), Vec3(20.0, 15.0, 10.0), Vec3(40.0, 30.0, 20.0))

        // The ray and its way, nothing else. Before, each ray made its searches, their stacks and the search of its
        // triangles anew, and a found face's key for each face met nearer: about 640 bytes a ray seen, 730 drawn over.
        const val PER_RAY = 160L

        // As without rays (TurnedViewSizesTest, 1.5 KB). Before, about 5.3 KB a frame, six rays of it 4 KB.
        const val SIZES = 2_000L
    }
}
