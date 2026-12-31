package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import kotlin.test.Test

/** The start page's one column: the app's name over what it makes, then its choices, Recent and Samples. */
@OptIn(ExperimentalTestApi::class)
class StartPageTest {
    /** Files that are never there: the start page reads only which were opened lately, from the preferences. */
    private object NoFiles : PlacedFiles {
        override suspend fun pick(): OpenedFile? = null

        override suspend fun read(place: String): OpenedFile = throw FileFailure("$place is not there")

        override suspend fun choose(name: String, forms: List<FileForm>, onGitHub: Boolean): SaveChoice? = null

        override suspend fun chooseFolder(title: String): String? = null

        override fun placeIn(folder: String, name: String, form: FileForm): String = "$folder/$name.${form.extension}"

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? = null
    }

    @Test
    fun withNothingOpenedYetRecentSaysSoUnderTheAppsNameAndChoices() = uiTestV1 {
        val workspace = Workspace(preferences = RunPreferences(), documentFiles = NoFiles)
        setContent { DittoScreen(workspace) }
        // The title bar names the app, and the page does.
        onAllNodesWithText(APP_NAME).assertCountEquals(2)
        onNodeWithText(Language.spoken.partsAssembliesAndDrawingsMade()).assertExists()
        onNodeWithText(Language.spoken.recent()).assertExists()
        onNodeWithText("New document").assertExists()
        onNodeWithText("Open…").assertExists()
        onNodeWithText(Language.spoken.samples()).assertExists()
        // All of it fits: nothing hints at more below.
        onAllNodesWithContentDescription(Language.spoken.scrollDown()).assertCountEquals(0)
    }

    @Test
    fun aFileOpenedLatelyIsACardNamedForItWithItsDirectoryUnder() = uiTestV1 {
        val preferences = RunPreferences().also { it["files.recent"] = "D:/parts/lid.$PART_EXTENSION" }
        val workspace = Workspace(preferences = preferences, documentFiles = NoFiles)
        setContent { DittoScreen(workspace) }
        onNodeWithText("lid").assertExists()
        onNodeWithText("D:/parts").assertExists()
    }
}
