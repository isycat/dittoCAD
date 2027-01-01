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

    /**
     * The desktop's window and the test screen each show the host's editor ([HOST_WINDOWS]) in [DittoOnHost]; the browser's page
     * gives the host its own theme, and dittoCAD's look goes on only inside it, where its editor module is drawn ([DittoLocals]).
     */
    @Test
    fun everyHostScreenGivesMaterialTheLookWithinTheHostsTheme() {
        val roots = listOf("src/jvmMain", "src/commonMain", "../dittocad-desktop/src/main", "../dittocad-web/src/wasmJsMain").map(::File)
        val sources = roots.flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
        fun showing(names: List<String>) = sources.filter { file -> names.any { Regex("\\b$it\\(").containsMatchIn(file.readText()) } }
        val windows = showing(HOST_WINDOWS)
        val pages = showing(HOST_PAGES)
        assertTrue(windows.size >= 2, "the desktop window and the test screen show the host's editor: $windows")
        assertTrue(pages.isNotEmpty(), "the browser page shows the host's editor")
        val wrapper = Regex("""\bDittoOnHost(?:\(state\))?\s*\{""")
        val bare = windows.filterNot { wrapper.containsMatchIn(it.readText()) } + showing(HOST_RUNNERS)
        assertEquals(emptyList(), bare.map { it.path }, "shows the host's editor without the look on Material's parts")
        val outside = pages.filter { "DittoOnHost" in it.readText() }
        assertEquals(
            emptyList(),
            outside.map { it.path },
            "gives Material the look outside the host's theme, where it stays in the browser's font",
        )
        assertTrue(sources.any { it.name == "HostModule.kt" && "DittoLocals(" in it.readText() }, "the editor module draws within the look")
    }
}

/** The host's window: each place dittoCAD uses one wraps it in [DittoOnHost]. */
private val HOST_WINDOWS = listOf("EditorWindow")

/** The host's page for the browser, which gives Material the look only inside its own theme. */
private val HOST_PAGES = listOf("BrowserEditor")

/** The host's own runners, which leave Material's parts as they come: dittoCAD runs its own instead. */
private val HOST_RUNNERS = listOf("runEditor", "runBrowserEditor")
