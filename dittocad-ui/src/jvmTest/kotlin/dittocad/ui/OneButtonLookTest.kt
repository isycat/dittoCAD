package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A failure's fix looks like every other button of the app. The main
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
                accent = Ditto.colors.primary
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    FailureCard(Failure("Fillet failed", null, fixes = listOf(Fix("fix") {})), inline = true)
                    Button("Export", {}, Modifier.testTag("dialog"), kind = ButtonKind.Main)
                }
            }
        }
        listOf(hasText("fix") and hasClickAction(), hasTestTag("dialog")).forEach { button ->
            val pixels = onNode(button).captureToImage().toPixelMap()
            // Just inside its left edge, half way down: its fill, clear of its corner and its words.
            val fill = pixels[EDGE, pixels.height / 2]
            assertTrue(near(fill, accent), "${button.description} filled $fill, not the accent $accent")
        }
    }

    private fun near(a: Color, b: Color) = listOf(a.red - b.red, a.green - b.green, a.blue - b.blue).all { abs(it) < CLOSE }

    private companion object {
        const val EDGE = 3
        const val CLOSE = 0.02f
    }
}
