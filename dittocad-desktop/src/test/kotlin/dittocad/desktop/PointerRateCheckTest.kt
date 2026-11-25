package dittocad.desktop

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** What the window check counts as work grown with the pointer's rate, weighed as its runs on the PC land. */
class PointerRateCheckTest {
    private fun motion(compositions: Long, cameraChanges: Long, hoverLooks: Long = HOVER, handed: Long = HANDED) =
        turned(compositions, cameraChanges, hoverLooks, handed, emptyMap())

    private fun turned(compositions: Long, cameraChanges: Long, hoverLooks: Long, handed: Long, turned: Map<String, Long>) = Motion(
        mapOf("hover looks" to hoverLooks, "camera changes" to cameraChanges, "compositions" to compositions) + turned,
        came = handed,
        handed = handed,
        composed = emptyMap(),
    )

    @Test
    fun aFasterRunThatTurnedTheViewInMoreFramesComposedNoMoreForEachOfThem() {
        // Support Wabeco on 32eee8c, its picked face's sizes composing as each frame turned the view.
        assertNull(grewWithRate(motion(1260, 400), motion(1395, 445), SCREEN))
    }

    @Test
    fun aSlowerRunHeldBackTurnedTheViewInFewerFramesAndComposedAsMuchForEach() {
        // ed649af's install, trained for its start: the slower run turned the view in 126 frames, the faster in 330, and
        // each turn composed the picked face's sizes, its handles and the two together once (124 and 327 each).
        assertNull(grewWithRate(motion(380, 126, hoverLooks = 149, handed = 543), motion(981, 330, hoverLooks = 181, handed = 596), SCREEN))
    }

    @Test
    fun aSlowerRunThatSetTheCameraTwiceInSomeFramesComposedOnceForEachTurnedFrame() {
        // The smoke model on 7adb229's deploy: the slower run, its window held back, set the camera 76 times in 63 frames
        // drawn turned and composed the sizes, their handles and the two together 63 times each; the faster set it 266
        // times in 264 and composed them 264 times each, as many for each frame.
        val slow = turned(195, 76, hoverLooks = 56, handed = 548, mapOf(TURNED to 63))
        val fast = turned(792, 266, hoverLooks = 13, handed = 355, mapOf(TURNED to 264))
        assertNull(grewWithRate(slow, fast, SCREEN))
    }

    @Test
    fun compositionsForEachEventAreGrowthWhateverTheFramesTurned() {
        assertNotNull(grewWithRate(motion(1260, 400), motion(1260 * 2, 410), SCREEN))
        val (slow, fast) = turned(1260, 400, HOVER, HANDED, mapOf(TURNED to 390)) to turned(2520, 410, HOVER, HANDED, mapOf(TURNED to 400))
        assertNotNull(grewWithRate(slow, fast, SCREEN))
    }

    @Test
    fun theViewTurnedMoreThanOnceAFrameIsGrowth() {
        assertNotNull(grewWithRate(motion(1260, 400), motion(1260, 400 * 3), SCREEN))
    }

    private companion object {
        const val SCREEN = 240L
        const val HOVER = 230L
        const val HANDED = 720L
        const val TURNED = "turned draws"
    }
}
