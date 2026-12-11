package dittocad.desktop

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** What the window check counts as work grown with the pointer's rate, weighed phase by phase as its runs on the PC land. */
class PointerRateCheckTest {
    private fun phase(work: Map<String, Long>, handed: Long = HANDED, frames: Long = FRAMES) = Phase(work, handed, emptyMap(), frames)

    /** A motion of one phase that turned the view. */
    private fun motion(compositions: Long, cameraChanges: Long, hoverLooks: Long = HOVER, handed: Long = HANDED) =
        turned(compositions, cameraChanges, hoverLooks, handed, emptyMap())

    private fun turned(compositions: Long, cameraChanges: Long, hoverLooks: Long, handed: Long, turned: Map<String, Long>) = Motion(
        mapOf(
            PANNING to
                phase(
                    mapOf("hover looks" to hoverLooks, "camera changes" to cameraChanges, "compositions" to compositions) + turned,
                    handed,
                ),
        ),
        came = handed,
    )

    @Test
    fun aFasterRunThatTurnedTheViewInMoreFramesComposedNoMoreForEachOfThem() {
        // Support Wabeco on 32eee8c, its picked face's sizes composing as each frame turned the view.
        assertNull(grewWithRate(motion(1260, 400), motion(1395, 445)))
    }

    @Test
    fun aSlowerRunHeldBackTurnedTheViewInFewerFramesAndComposedAsMuchForEach() {
        // ed649af's install, trained for its start: the slower run turned the view in 126 frames, the faster in 330, and
        // each turn composed the picked face's sizes, its handles and the two together once (124 and 327 each).
        assertNull(grewWithRate(motion(380, 126, hoverLooks = 149, handed = 543), motion(981, 330, hoverLooks = 181, handed = 596)))
    }

    @Test
    fun aSlowerRunThatSetTheCameraTwiceInSomeFramesComposedOnceForEachTurnedFrame() {
        // The smoke model on 7adb229's deploy: the slower run, its window held back, set the camera 76 times in 63 frames
        // drawn turned and composed the sizes, their handles and the two together 63 times each; the faster set it 266
        // times in 264 and composed them 264 times each, as many for each frame.
        val slow = turned(195, 76, hoverLooks = 56, handed = 548, mapOf(TURNED to 63))
        val fast = turned(792, 266, hoverLooks = 13, handed = 355, mapOf(TURNED to 264))
        assertNull(grewWithRate(slow, fast))
    }

    @Test
    fun compositionsForEachEventAreGrowthWhateverTheFramesTurned() {
        assertNotNull(grewWithRate(motion(1260, 400), motion(1260 * 2, 410)))
        val (slow, fast) = turned(1260, 400, HOVER, HANDED, mapOf(TURNED to 390)) to turned(2520, 410, HOVER, HANDED, mapOf(TURNED to 400))
        assertNotNull(grewWithRate(slow, fast))
    }

    @Test
    fun theViewTurnedMoreThanOnceAFrameIsGrowth() {
        assertNotNull(grewWithRate(motion(1260, 400), motion(1260, 400 * 3)))
    }

    @Test
    fun aWindowThatDrewOnWhileItTookTheEventsIsWeighedByTheFramesItDrew() {
        // Support Wabeco on acf81ff: 733 hand-ons, over the 724 of the screen's 3 seconds, as the window drew on.
        val fast = Motion(mapOf(PANNING to phase(mapOf("hover looks" to HOVER), handed = 733, frames = 735)), came = 120_000)
        assertNull(grewWithRate(motion(1260, 400), fast))
        val over = Motion(mapOf(PANNING to phase(mapOf("hover looks" to HOVER), handed = 733, frames = 700)), came = 120_000)
        assertNotNull(grewWithRate(motion(1260, 400), over))
    }

    /**
     * smoke-model on 5712e03 (2026-12-11) looked under the pointer 48 times at 500 Hz and 266 at 40,000 Hz, the faster
     * motion drawing 730 frames against 155: weighed by the seconds the motion was meant to take, it failed. Here its
     * hovering is given a share of those frames, one look in each.
     */
    @Test
    fun aPhaseTheWindowTookLongerOverLooksOnceInEachFrameItDrew() {
        val slow = Motion(mapOf(HOVERING to phase(mapOf("hover looks" to 48L), handed = 50, frames = 52)), came = 500)
        val fast = Motion(mapOf(HOVERING to phase(mapOf("hover looks" to 266L), handed = 270, frames = 280)), came = 25_000)
        assertNull(grewWithRate(slow, fast))
    }

    @Test
    fun twoLooksUnderThePointerAFrameAreGrowthHoweverLongThePhaseTook() {
        val slow = Motion(mapOf(HOVERING to phase(mapOf("hover looks" to 48L), handed = 50, frames = 52)), came = 500)
        val fast = Motion(mapOf(HOVERING to phase(mapOf("hover looks" to 532L), handed = 270, frames = 280)), came = 25_000)
        assertNotNull(grewWithRate(slow, fast))
    }

    @Test
    fun eachPhaseIsWeighedByItsOwnFrames() {
        // Looks under the pointer come from hovering: frames the wheel drew do not make room for more of them.
        val slow = Motion(
            mapOf(
                HOVERING to phase(mapOf("hover looks" to 48L), handed = 50, frames = 52),
                WHEEL to phase(emptyMap(), handed = 50, frames = 52),
            ),
            came = 1_000,
        )
        val fast = Motion(
            mapOf(
                HOVERING to phase(mapOf("hover looks" to 266L), handed = 60, frames = 60),
                WHEEL to phase(emptyMap(), handed = 600, frames = 600),
            ),
            came = 80_000,
        )
        assertNotNull(grewWithRate(slow, fast))
    }

    private companion object {
        const val FRAMES = 724L
        const val HOVER = 230L
        const val HANDED = 720L
        const val TURNED = "turned draws"
        const val HOVERING = "hovering"
        const val PANNING = "panning"
        const val WHEEL = "the wheel"
    }
}
