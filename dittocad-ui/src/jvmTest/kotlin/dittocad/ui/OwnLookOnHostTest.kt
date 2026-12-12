package dittocad.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The editor module host gives the base its widgets are drawn from, and dittoCAD's look goes on top of it: none of the
 * host's own colours shows anywhere in dittoCAD's window, on the start page, with a part in front, or with
 * Preferences open (docs/ux-standards.md, "The app's look is its own").
 */
@OptIn(ExperimentalTestApi::class)
class OwnLookOnHostTest {
    @Test
    fun theHostsAccentIsDittoCadsLavender() = assertEquals(DittoColorScheme.primary, DittoHostColors.accent)

    /**
     * The window above is the desktop's; the browser's page and any other place that shows the host's editor ([HOST_SCREENS])
     * puts dittoCAD's look on top the same way, inside [DittoOnHost], and never calls the host's own runner, which would not.
     */
    @Test
    fun everyHostScreenHasDittoCadsLookOnTop() {
        val roots = listOf("src/jvmMain", "src/commonMain", "../dittocad-desktop/src/main", "../dittocad-web/src/wasmJsMain").map(::File)
        val sources = roots.flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
        val shown = sources.filter { file -> (HOST_SCREENS + HOST_RUNNERS).any { Regex("\\b$it\\(").containsMatchIn(file.readText()) } }
        assertTrue(shown.size >= 3, "the desktop window, the test screen and the browser page all show the host's editor: $shown")
        val bare = shown.filter { file ->
            val text = file.readText()
            "DittoOnHost {" !in text || HOST_RUNNERS.any { Regex("\\b$it\\(").containsMatchIn(text) }
        }
        assertEquals(emptyList(), bare.map { it.path }, "shows the host's editor without dittoCAD's look on top")
    }

    @Test
    fun noHostColourShowsInTheWindow() = uiTest {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE))
        setContent { DittoScreen(workspace) }
        waitForIdle()
        assertNoHostColour("with a part in front")
        workspace.openStart()
        waitForIdle()
        assertNoHostColour("on the start page")
        workspace.openSettings()
        waitForIdle()
        assertNoHostColour("with Preferences open")
    }

    private fun androidx.compose.ui.test.ComposeUiTest.assertNoHostColour(where: String) {
        val forbidden = hostOnly(toolkit.ui.EditorColors()).map { it.toArgb() }.toSet()
        val found = HashMap<Int, Int>()
        // The window and every layer over it, as Preferences and menus open in layers of their own.
        val roots = onAllNodes(isRoot())
        for (at in roots.fetchSemanticsNodes().indices) {
            val picture = roots[at].captureToImage().toPixelMap()
            val pixels = (0 until picture.height).asSequence().flatMap { y ->
                (0 until picture.width).asSequence().map { x -> picture[x, y].toArgb() }
            }
            pixels.filter { it in forbidden }.forEach { argb -> found[argb] = (found[argb] ?: 0) + 1 }
        }
        val shown = found.entries.joinToString { "#%08X x %d".format(it.key, it.value) }
        assertTrue(found.isEmpty(), "the host's own colours show $where: $shown")
    }

    /** The host's own colours that dittoCAD's look never uses: its accents, selection and focus. */
    private fun hostOnly(base: toolkit.ui.EditorColors): Set<Color> =
        setOf(base.accent, base.accentStrong, base.selection, base.selectionInactive, base.focus, base.prefab) - dittoColours()

    private fun dittoColours(): Set<Color> = roles(DittoHostColors).values.toSet()

    private fun roles(colours: toolkit.ui.EditorColors): Map<String, Color> = mapOf(
        "window" to colours.window, "panel" to colours.panel, "panelRaised" to colours.panelRaised, "header" to colours.header,
        "field" to colours.field, "fieldHover" to colours.fieldHover, "border" to colours.border,
        "borderStrong" to colours.borderStrong, "hover" to colours.hover, "pressed" to colours.pressed, "text" to colours.text,
        "textSecondary" to colours.textSecondary, "textMuted" to colours.textMuted, "textDisabled" to colours.textDisabled,
        "accent" to colours.accent, "accentStrong" to colours.accentStrong, "selection" to colours.selection,
        "selectionInactive" to colours.selectionInactive, "focus" to colours.focus,
    )
}

/** The host's composables that draw its editor: each place dittoCAD uses one wraps it in [DittoOnHost]. */
private val HOST_SCREENS = listOf("EditorWindow", "BrowserEditor")

/** The host's own runners, which draw the editor in the host's look alone: dittoCAD runs its own instead. */
private val HOST_RUNNERS = listOf("runEditor", "runBrowserEditor")
