package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.DittoSized
import com.isycat.compose.ditto.DittoSizes
import com.isycat.compose.ditto.Option
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.SelectField
import kotlinx.coroutines.CompletableDeferred

/** Where a document is saved from a page, which has no file dialog of its own. */
internal enum class SaveAnswer { FILE, GITHUB }

/** Test tag of the menu that says what a document is saved as. */
const val SAVE_TYPE = "save-type"

/** Asks what the document is saved as, and waits: null where that is cancelled. */
internal suspend fun Workspace.asksWhereToSave(): SaveAnswer? {
    val question = CompletableDeferred<SaveAnswer?>()
    saveQuestion = question
    return try {
        question.await()
    } finally {
        saveQuestion = null
    }
}

/** What a page that keeps no places saves as files, and what goes into a repository instead. */
internal class SavedInPage(private val workspace: Workspace) {
    /** The documents saved as a file here, which are saved as one again without a question. */
    private val downloaded = mutableSetOf<Session>()

    /**
     * Whether [session] is saved as a file, asked the first time and where [ask]ed; not where it goes into a repository
     * on GitHub or the user cancels.
     */
    suspend fun asFile(session: Session, ask: Boolean): Boolean {
        val asks = workspace.gitHubOffered && (ask || session !in downloaded)
        val answer = if (asks) workspace.asksWhereToSave() else SaveAnswer.FILE
        if (answer == SaveAnswer.GITHUB) workspace.connectGitHub(session)
        if (answer != SaveAnswer.FILE) return false
        downloaded.retainAll(workspace.documents.toSet())
        downloaded += session
        return true
    }
}

/** The types a page saves as, one file at first. A project on GitHub is gone on with as it is chosen, as no file is saved then. */
@Composable
internal fun SaveQuestionDialog(question: CompletableDeferred<SaveAnswer?>) = AnswerDialog(
    Language.spoken.pickerSaveAs(),
    { question.complete(null) },
    Language.spoken.save(),
    { question.complete(SaveAnswer.FILE) },
) {
    PropertyRow(Language.spoken.githubSaveType()) {
        // As high as the dialog's buttons, inside the row, which would make it one of a panel's.
        DittoSized(DittoSizes.Standard) {
            SelectField(
                listOf(Option(SaveAnswer.FILE, oneFile), Option(SaveAnswer.GITHUB, Language.spoken.githubProjectOnGithub())),
                SaveAnswer.FILE,
                { if (it == SaveAnswer.GITHUB) question.complete(it) },
                Language.spoken.githubSaveType(),
                Modifier.weight(1f).testTag(SAVE_TYPE),
            )
        }
    }
}

/** One file, named as the desktop's file dialog names it. */
private val oneFile get() = "${FileForm.PART.kind} (.${FileForm.PART.extension})"
