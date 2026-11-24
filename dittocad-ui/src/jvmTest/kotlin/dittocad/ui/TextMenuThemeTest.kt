package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A text field's right-click menu (Cut, Copy, Paste, Select all) works as the platform's does, drawn in the app's menu
 * colours: dark, never the platform's bright white (owner, 2026-11-24).
 */
@OptIn(ExperimentalTestApi::class)
class TextMenuThemeTest {
    @Test
    fun theMenuColoursAreTheAppsDarkMenus() {
        assertTrue(DittoMenuColours.background.luminance() < DARK, "a dark menu")
        assertTrue(DittoMenuColours.text.luminance() > LIGHT, "light words on it")
        assertTrue(DittoMenuColours.hover.luminance() < LIGHT, "a hover that keeps the words readable")
    }

    @Test
    fun aTextFieldsRightClickMenuIsDark() = uiTest {
        setContent {
            DittoTheme {
                Box(Modifier.size(300.dp, 300.dp)) {
                    BasicTextField(value = "12 mm", onValueChange = {}, modifier = Modifier.testTag(FIELD).size(200.dp, 40.dp))
                }
            }
        }
        onNodeWithTag(FIELD).performMouseInput { rightClick() }
        waitForIdle()
        val item = onAllNodesWithText("Select all")[0]
        val pixels = item.captureToImage().toPixelMap()
        // Its edge, clear of the words: the menu's own ground.
        val ground = pixels[1, pixels.height / 2]
        assertTrue(ground.luminance() < DARK, "the menu's ground is dark, not white: $ground")
    }

    private companion object {
        const val FIELD = "text-menu-field"
        const val DARK = 0.1f
        const val LIGHT = 0.5f
    }
}
