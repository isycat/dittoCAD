package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A window whose content makes the part it shows composes that content once: the view made there, framing the model and
 * taking the view settings as it opens, does not have the window compose again. Its camera read the frame the model is
 * drawn in through a derived state made in that same composition, so the window composed every frame, a new part each
 * time, until the tests that open a part so ran out of memory (LinkMarkTest, WindowContentTest, 2026-11-26).
 */
@OptIn(ExperimentalTestApi::class)
class ViewMadeAsWindowComposesTest {
    @Test
    fun aPartMadeAsTheWindowComposesIsMadeOnce() = uiTest {
        val part = Part().adding("plain", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
        var made = 0
        mainClock.autoAdvance = false
        Workspace(Session(part, "once").also { made++ }).let { made -> setContent { DittoScreen(made) } }
        repeat(FRAMES) { mainClock.advanceTimeByFrame() }
        assertEquals(1, made, "the window's content is composed once, not each frame")
    }
}

private const val FRAMES = 30
