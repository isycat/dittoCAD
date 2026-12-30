package dittocad.desktop

import de.fabmax.kool.platform.headless.SharedFrames
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.render.DrawnFrame
import dittocad.render.FrameTarget
import dittocad.viewport.Camera
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * [Pictures] takes each finished picture as the window's frame starts ([Pictures.takeForFrame]), publishes that
 * picture's camera to overlays before layout, and hands that exact picture to [SharedView]'s draw pass
 * ([Pictures.takeNewer]) even if the GPU finishes a newer picture mid-frame (CAD-143).
 */
class SharedPicturesCameraTest {
    private class FakePicture(override val width: Int = 640, override val height: Int = 480) : SharedFrames.Picture {
        override val memorySize: Long = 1024L
        override var retired: Boolean = false

        override fun takeHandles(): LongArray = longArrayOf(1L, 2L, 3L)
    }

    private class FakeSource : PictureSource {
        override var finished: Long = 0L
            private set
        private var newest: FrameTarget.Taken? = null
        var takeCalls = 0
            private set
        val released = mutableListOf<SharedFrames.Picture>()

        fun finish(picture: SharedFrames.Picture, drawn: DrawnFrame?) {
            newest = FrameTarget.Taken(picture, drawn)
            finished++
        }

        override fun resize(width: Int, height: Int) = Unit

        override fun takeNewer(): FrameTarget.Taken? {
            takeCalls++
            return newest.also { newest = null }
        }

        override fun release(picture: SharedFrames.Picture) {
            released += picture
        }
    }

    private val owner = Any()
    private val c1 = Camera(Vec3.ZERO, 100.0, yaw = 0.2, pitch = 0.4)
    private val c2 = Camera(Vec3.ZERO, 100.0, yaw = 0.8, pitch = 0.4)

    @Test
    fun pictureTakenAtFrameStartMatchesPublishedCameraEvenWhenANewerPictureFinishesMidFrame() {
        val source = FakeSource()
        var tookCount = 0
        var nextRequested = 0
        val pictures = Pictures(
            source,
            again = {},
            took = { tookCount++ },
            requestNext = { nextRequested++ },
        )

        val p1 = FakePicture()
        val d1 = DrawnFrame(owner, c1, Transform.IDENTITY)
        source.finish(p1, d1)
        assertTrue(pictures.hasNewer())
        assertEquals(0L, pictures.finished, "SharedView is notified only once takeForFrame prepares a picture")
        assertNull(pictures.shownFrame)

        // Window frame 1 starts: takeForFrame takes P1 and publishes C1 before Compose layout.
        pictures.takeForFrame()
        assertEquals(d1, pictures.shownFrame)
        assertEquals(1L, pictures.finished)
        assertEquals(1, tookCount)
        assertFalse(pictures.hasNewer())

        // GPU finishes P2 (C2) mid-frame while Compose lays out C1's overlays: SharedView's draw must still receive P1.
        val p2 = FakePicture()
        val d2 = DrawnFrame(owner, c2, Transform.IDENTITY)
        source.finish(p2, d2)
        assertEquals(1L, pictures.finished, "mid-frame GPU completion does not advance finished ahead of P1's draw")

        val drawn1 = pictures.takeNewer()
        assertEquals(d1, pictures.shownFrame, "shown camera stays C1 for P1's draw")
        assertEquals(1, nextRequested, "mid-frame P2 scheduled the next frame start")
        assertTrue(drawn1 != null, "SharedView received P1")

        // Window frame 2 starts: takeForFrame now takes P2 and publishes C2.
        pictures.takeForFrame()
        assertEquals(d2, pictures.shownFrame)
        assertEquals(2L, pictures.finished)
        assertEquals(2, tookCount)
        val drawn2 = pictures.takeNewer()
        assertTrue(drawn2 != null && drawn2 !== drawn1, "SharedView received P2 for frame 2")
        assertNull(pictures.takeNewer(), "no third picture waiting")
        assertSame(d2, pictures.shownFrame)
    }

    @Test
    fun unconsumedPictureIsKeptUntilDrawConsumesIt() {
        val source = FakeSource()
        val pictures = Pictures(source, again = {}, took = {})

        val p1 = FakePicture()
        val d1 = DrawnFrame(owner, c1)
        source.finish(p1, d1)
        pictures.takeForFrame()
        assertEquals(1, source.takeCalls)

        // A second frame starts before SharedView drew P1 (e.g. hidden/minimized): P1 stays pending without dropping semaphores.
        source.finish(FakePicture(), DrawnFrame(owner, c2))
        pictures.takeForFrame()
        assertEquals(1, source.takeCalls, "source was not polled again while P1 was still pending")
        assertEquals(d1, pictures.shownFrame)
        assertTrue(source.released.isEmpty(), "P1 was not released before OpenGL waited on its ready semaphore")
    }

    @Test
    fun warmUpPictureDoesNotOverwriteRealViewsCamera() {
        val source = FakeSource()
        val pictures = Pictures(source, again = {}, took = {})

        val d1 = DrawnFrame(owner, c1)
        source.finish(FakePicture(), d1)
        pictures.takeForFrame()
        pictures.takeNewer()

        source.finish(FakePicture(), null)
        pictures.takeForFrame()
        assertEquals(d1, pictures.shownFrame, "warm-up picture with no owner left the real view's camera intact")
    }
}
