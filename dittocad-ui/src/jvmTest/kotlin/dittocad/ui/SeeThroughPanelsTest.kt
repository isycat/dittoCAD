package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import toolkit.ui.interfaceFonts
import kotlin.test.Test
import kotlin.test.assertTrue
import com.isycat.compose.ditto.DittoTheme as SharedTheme

/**
 * A card floating over the model is see-through while Preferences' "See-through panels" is on, and solid once it is
 * off: what stands behind it no longer shows through.
 */
@OptIn(ExperimentalTestApi::class)
class SeeThroughPanelsTest {
    /** How much redder than green the card's ground is, floating over red. */
    private fun redThrough(seeThrough: Boolean): Float {
        var red = 0f
        uiTest {
            setContent {
                SharedTheme(fonts = interfaceFonts, seeThroughPanels = seeThrough) {
                    DittoOnHost {
                        Box(Modifier.background(Color.Red).padding(24.dp)) {
                            FailureCard(Failure("Fillet failed", null, fixes = listOf(Fix("fix") {})))
                        }
                    }
                }
            }
            val pixels = onNodeWithTag(FAILURE_CARD).captureToImage().toPixelMap()
            // Inside its right edge, in the space under its buttons: its ground alone.
            val ground = pixels[pixels.width - INSIDE, pixels.height - INSIDE]
            red = ground.red - ground.green
        }
        return red
    }

    @Test
    fun aFloatingCardIsSolidWithSeeThroughPanelsOff() {
        val (through, solid) = redThrough(seeThrough = true) to redThrough(seeThrough = false)
        assertTrue(through > TINT, "see-through, the red behind shows: $through")
        assertTrue(solid < TINT, "solid, none of it does: $solid")
    }

    private companion object {
        const val INSIDE = 4
        const val TINT = 0.05f
    }
}
