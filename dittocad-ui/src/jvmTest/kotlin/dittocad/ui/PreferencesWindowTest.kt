package dittocad.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Preferences as the window shows it: every text on dittoCAD's pages reads in the theme's colours, never black on the
 * dark page, and the bug report's key works there as in the window under it (docs/ux-standards.md §10).
 */
@OptIn(ExperimentalTestApi::class)
class PreferencesWindowTest {
    private val folder = Files.createTempDirectory("prefs-reports")

    @AfterTest
    fun clear() {
        folder.toFile().deleteRecursively()
    }

    private fun workspace() = Workspace(
        Session(SampleModel.document(), SampleModel.TITLE),
        bugReports = ReportFolders(folder.toString(), "build", null, EmptyCoroutineContext) {
            Result.success(ImageBitmap(200, 100))
        },
    )

    @Test
    fun everyTextOnEveryPageReadsOnTheDarkBackground() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        waitForIdle()
        fun texts() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        // The document's, which Preferences covers.
        val under = texts().fetchSemanticsNodes().map { it.id }.toSet()
        for (page in SettingsPages.entries) {
            workspace.openSettings(page = page.id)
            waitForIdle()
            val texts = texts()
            val dim = mutableListOf<String>()
            var read = 0
            for (at in texts.fetchSemanticsNodes().indices) {
                val text = texts[at]
                val said = text.fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
                // Whole texts alone, not those the page still scrolls to; and what cannot be pressed now is dim on purpose.
                val node = text.fetchSemanticsNode()
                val dimmed = node.id in under || SemanticsProperties.Disabled in (node.parent?.config ?: node.config)
                val cut = node.boundsInRoot.height < node.size.height
                if (dimmed || cut || said.isBlank()) {
                    continue
                }
                read++
                if (lightest(text.captureToImage()) < READABLE) dim += said
            }
            assertTrue(read > 0, "${page.id} shows text")
            assertEquals(emptyList(), dim, "text on the ${page.id} page too dark to read")
        }
    }

    @Test
    fun f12ReportsABugFromPreferencesTheReportOverIt() = uiTest {
        val workspace = workspace()
        setContent { DittoScreen(workspace) }
        for (page in listOf(null, KEYBOARD_PAGE)) {
            workspace.openSettings(page = page)
            waitForIdle()
            settingsSearch().performClick()
            waitForIdle()
            val focused = SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)
            onAllNodes(focused)[0].performKeyInput { pressKey(Key.F12) }
            waitForIdle()
            assertNotNull(workspace.reporting?.draft, "F12 in Preferences, on ${page ?: "General"}")
            onNode(textOf(hasTestTag(BUG_REPORT_DESCRIPTION))).assertIsDisplayed()
            onNode(textOf(hasTestTag(BUG_REPORT_DESCRIPTION))).performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertNull(workspace.reporting?.draft, "Escape closes the report alone")
        }
    }

    private fun lightest(picture: ImageBitmap): Float {
        val pixels = picture.toPixelMap()
        var most = 0f
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) most = maxOf(most, pixels[x, y].luminance())
        return most
    }

    private companion object {
        /** Black on the dark page leaves only the background, far below this; the theme's text colours are well above. */
        const val READABLE = 0.15f
    }
}
