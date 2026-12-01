package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Owner, 2026-12-01, of a failure's fix. The main
 * action is filled in the one accent every main button has, a dialog's too, and what a floating card says is in the
 * theme's text colour, never dark on its dark surface.
 */
@OptIn(ExperimentalTestApi::class)
class OneButtonLookTest {
    @Test
    fun aMainActionIsFilledAsADialogsMainButtonIs() = uiTest {
        var accent = Color.Unspecified
        setContent {
            DittoTheme {
                accent = MaterialTheme.colorScheme.primary
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    InspectorAction("Make it as large as fits", null, main = true, modifier = Modifier.testTag("fix")) {}
                    DialogButton("Export", {}, Modifier.testTag("dialog"), primary = true)
                }
            }
        }
        listOf("fix", "dialog").forEach { tag ->
            val pixels = onNodeWithTag(tag).captureToImage().toPixelMap()
            // Just inside its left edge, half way down: its fill, clear of its corner and its words.
            val fill = pixels[EDGE, pixels.height / 2]
            assertTrue(near(fill, accent), "$tag filled $fill, not the accent $accent")
        }
    }

    @Test
    fun aFloatingCardSpeaksInTheThemesTextColour() = uiTest {
        var said = Color.Unspecified
        var text = Color.Unspecified
        setContent {
            DittoTheme {
                text = MaterialTheme.colorScheme.onSurface
                FloatingSurface { said = LocalContentColor.current }
            }
        }
        waitForIdle()
        assertEquals(text, said)
    }

    private fun near(a: Color, b: Color) = listOf(a.red - b.red, a.green - b.green, a.blue - b.blue).all { abs(it) < CLOSE }

    private companion object {
        const val EDGE = 3
        const val CLOSE = 0.02f
    }
}
