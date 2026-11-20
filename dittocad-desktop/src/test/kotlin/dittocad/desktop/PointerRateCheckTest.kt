package dittocad.desktop

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** What the window check counts as work grown with the pointer's rate, weighed as its runs on the PC land. */
class PointerRateCheckTest {
    private fun motion(compositions: Long, cameraChanges: Long, hoverLooks: Long = HOVER, handed: Long = HANDED) = Motion(
        mapOf("hover looks" to hoverLooks, "camera changes" to cameraChanges, "compositions" to compositions),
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
    fun compositionsForEachEventAreGrowthWhateverTheFramesTurned() {
        assertNotNull(grewWithRate(motion(1260, 400), motion(1260 * 2, 410), SCREEN))
    }

    @Test
    fun theViewTurnedMoreThanOnceAFrameIsGrowth() {
        assertNotNull(grewWithRate(motion(1260, 400), motion(1260, 400 * 3), SCREEN))
    }

    private companion object {
        const val SCREEN = 240L
        const val HOVER = 230L
        const val HANDED = 720L
    }
}
