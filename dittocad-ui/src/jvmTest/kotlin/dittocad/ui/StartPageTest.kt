package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import kotlin.test.Test

/** The start page's one column: the app's name over what it makes, then its choices, Recent and Samples. */
@OptIn(ExperimentalTestApi::class)
class StartPageTest {
    /** Files that are never there: the start page reads only which were opened lately, from the preferences. */
    private object NoFiles : PlacedFiles {
        override suspend fun pick(): OpenedFile? = null

        override suspend fun read(place: String): OpenedFile = throw FileFailure("$place is not there")

        override suspend fun choose(name: String, forms: List<FileForm>): SaveChoice? = null

        override suspend fun chooseFolder(title: String): String? = null

        override fun placeIn(folder: String, name: String, form: FileForm): String = "$folder/$name.${form.extension}"

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? = null
    }

    @Test
    fun withNothingOpenedYetRecentSaysSoUnderTheAppsNameAndChoices() = uiTestV1 {
        val workspace = Workspace(preferences = RunPreferences(), documentFiles = NoFiles)
        setContent { DittoScreen(workspace) }
        onNodeWithText(APP_NAME).assertExists()
        onNodeWithText(Language.spoken.partsAssembliesAndDrawingsMade()).assertExists()
        onNodeWithText(Language.spoken.recent()).assertExists()
        onNodeWithTag(START_RECENT_EMPTY).assertExists()
        // New document, Open… and the two samples.
        onAllNodesWithTag(START_CHOICE).assertCountEquals(4)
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
        onAllNodesWithTag(START_RECENT_EMPTY).assertCountEquals(0)
        onAllNodesWithTag(START_CHOICE).assertCountEquals(5)
    }
}
