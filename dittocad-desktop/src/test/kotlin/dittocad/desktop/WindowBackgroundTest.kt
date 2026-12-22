package dittocad.desktop

import java.awt.Color
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Which windows are given the app's background as they are made. */
class WindowBackgroundTest {
    private val app = Color(0x111118)

    @Test
    fun aSeeThroughWindowKeepsItsOwnSoTheOpeningCardsCornersStayClear() = assertFalse(takesBackground(Color(0, 0, 0, 0), app))

    @Test
    fun anOpaqueWindowOrOneWithNoneIsGivenTheApps() {
        assertTrue(takesBackground(Color.WHITE, app))
        assertTrue(takesBackground(null, app))
        assertFalse(takesBackground(app, app), "already given")
    }
}
