package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.SlimDialog
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A raised surface's shadow falls only outside it (docs/ux-standards.md, "A raised surface is one colour to its edge"):
 * one that is partly see-through shows no shadow through it, so its fill is the same from its middle to its edge.
 */
@OptIn(ExperimentalTestApi::class)
class RaisedSurfacesTest {
    /** compose-lib's own dialog keeps Material's shadow, drawn under it too, unless the app's theme turns it off. */
    @Test
    fun composeLibsDialogIsOneColourToItsEdgeInTheAppsTheme() = uiTestV1 {
        setContent {
            DittoTheme {
                Box(Modifier.background(Color(0xFFAFAFEA))) {
                    SlimDialog("Title", "Question", null, emptyList(), {}, Modifier.testTag(SCENE), Color.White.copy(alpha = 0.3f))
                }
            }
        }
        val pixels = onNodeWithTag(SCENE).captureToImage().toPixelMap()
        val clear = with(density) { 14.dp.toPx() }.toInt()
        // All within the margin left of the text, from the dialog's edge inwards.
        val margin = (2..clear).map { pixels[it, pixels.height / 2] }.distinct()
        assertEquals(1, margin.size, "the dialog's margin is drawn in several colours: $margin")
    }

    @Test
    fun everyRaisedSurfaceTakesItsShadowFromOuterShadow() {
        val root = File("..").canonicalFile
        val faults = listOf("dittocad-ui/src/commonMain", "dittocad-desktop/src").flatMap { dir ->
            root.resolve(dir).walk().filter { it.extension == "kt" }.flatMap { file ->
                file.readLines().withIndex().filter { RAISED.containsMatchIn(it.value) }.map { "${file.name}:${it.index + 1}" }
            }
        }
        assertEquals(emptyList(), faults, "a shadow drawn under the surface shows through one that is see-through")
    }

    private companion object {
        const val SCENE = "scene"
        val RAISED = Regex("""shadowElevation\s*=|\.shadow\(""")
    }
}
