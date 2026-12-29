package dittocad.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import com.isycat.compose.ditto.DarkColors
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoColors
import toolkit.ui.EditorTheme
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * dittoCAD draws in the shared design's look, as the editor module host's own parts do: one theme for what the host draws
 * and what dittoCAD does (docs/ux-standards.md, "One look with the host").
 */
@OptIn(ExperimentalTestApi::class)
class OwnLookOnHostTest {
    @Test
    fun materialsPartsWearTheDesignsColours() = uiTest {
        var shown = emptyList<Color>()
        setContent { DittoTheme { with(MaterialTheme.colorScheme) { shown = listOf(primary, surface, onSurface) } } }
        waitForIdle()
        assertEquals(listOf(DarkColors.primary, DarkColors.surface, DarkColors.onSurface), shown)
    }

    @Test
    fun dittoCadKeepsTheHostsColoursAndTypeWithinItsTheme() = uiTest {
        var host: Pair<DittoColors, Any>? = null
        var within: Pair<DittoColors, Any>? = null
        setContent {
            EditorTheme {
                host = Ditto.colors to Ditto.type
                DittoOnHost { within = Ditto.colors to Ditto.type }
            }
        }
        waitForIdle()
        assertEquals(host, within)
    }

    /** The desktop's window, the test screen and the browser's page each show the host's editor ([HOST_SCREENS]) in [DittoOnHost]. */
    @Test
    fun everyHostScreenGivesMaterialTheLook() {
        val roots = listOf("src/jvmMain", "src/commonMain", "../dittocad-desktop/src/main", "../dittocad-web/src/wasmJsMain").map(::File)
        val sources = roots.flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
        val shown = sources.filter { file -> (HOST_SCREENS + HOST_RUNNERS).any { Regex("\\b$it\\(").containsMatchIn(file.readText()) } }
        assertTrue(shown.size >= 3, "the desktop window, the test screen and the browser page all show the host's editor: $shown")
        val bare = shown.filter { file ->
            val text = file.readText()
            "DittoOnHost {" !in text || HOST_RUNNERS.any { Regex("\\b$it\\(").containsMatchIn(text) }
        }
        assertEquals(emptyList(), bare.map { it.path }, "shows the host's editor without the look on Material's parts")
    }
}

/** The host's composables that draw its editor: each place dittoCAD uses one wraps it in [DittoOnHost]. */
private val HOST_SCREENS = listOf("EditorWindow", "BrowserEditor")

/** The host's own runners, which leave Material's parts as they come: dittoCAD runs its own instead. */
private val HOST_RUNNERS = listOf("runEditor", "runBrowserEditor")
