package dittocad.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dittocad.github.Answer
import dittocad.github.Connection
import dittocad.github.DesktopRandomness
import dittocad.github.GitHubPages
import dittocad.github.Http
import dittocad.github.Returned
import dittocad.github.SignIn
import dittocad.github.SignedInMeanwhile
import dittocad.github.StandInGitHub
import dittocad.github.Unreachable
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ProjectFiles
import kotlinx.coroutines.runBlocking
import toolkit.files.FilePath
import toolkit.files.shown
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A project in a repository on GitHub, stood in for: connected, opened, saved and committed in the window, without git. */
@OptIn(ExperimentalTestApi::class)
class GitHubUiTest {
    private val kept: Path = Files.createTempDirectory("github-ui")
    private val gitHub = StandInGitHub()
    private val visited = mutableListOf<String>()

    @AfterTest
    fun removeFiles() {
        kept.toFile().deleteRecursively()
    }

    /** The repositories the person has given access to on GitHub. */
    private var given = """[{"id":1,"full_name":"somebody/part","default_branch":"main","private":true}]"""

    /** Whether GitHub still takes who signed in before. */
    private var stays = true

    private val http = Http { method, url, headers, body ->
        when (url) {
            "https://sign.example/cad/app" -> Answer(
                200,
                """{"client":"c","slug":"s","callback":"https://sign.example/cad/callback","connected":""}""",
            )
            "https://sign.example/cad/repositories" -> {
                stays = true
                Answer(200, """{"repositories":$given,"pass":"sealed"}""")
            }
            "https://sign.example/cad/token" -> when {
                "\"code\":{" in body.orEmpty() || (stays && "sealed" in body.orEmpty()) -> {
                    gitHub.signedIn = true
                    Answer(200, """{"token":"only-1","seconds":28800,"pass":"sealed"}""")
                }
                else -> Answer(403, """{"reason":"SIGN_IN"}""")
            }
            "https://sign.example/cad/leave" -> if (gitHub.away) throw Unreachable() else Answer(200, "{}")
            else -> gitHub.send(method, url, headers, body)
        }
    }

    /** A person who says yes on GitHub's page at once. */
    private inner class SaysYes : GitHubPages {
        override suspend fun visit(signIn: SignIn, at: (String, String?) -> String): Returned {
            val address = at(signIn.callback, null).also(visited::add)
            return Returned(signIn.callback, mapOf("code" to "good", "state" to address.substringAfter("state=").substringBefore('&')))
        }

        override fun open(address: String) {
            visited += address
        }

        override fun done() = Unit
    }

    private val signedIn = SignedInMeanwhile()

    /** dittoCAD started anew: what it kept is there, and the system knows who is signed in. */
    private fun started() = Workspace(
        documentFiles = DesktopFiles(),
        gitHub = GitHub(http, Connection(http, "https://sign.example/cad/", SaysYes(), DesktopRandomness, signedIn)) {
            FolderCopy(kept, it)
        },
    )

    private fun plate(depth: String) = Document.of(
        Part(name = "Plate").adding("Base Block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), depth)).first,
    )

    private fun ComposeUiTest.shows(workspace: Workspace) {
        setContent { DittoScreen(workspace) }
        settle(workspace)
        assertTrue(workspace.gitHubOffered)
    }

    private fun ComposeUiTest.settle(workspace: Workspace) {
        while (true) {
            val before = OffWindow.endings
            waitForIdle()
            mainClock.advanceTimeByFrame()
            OffWindow.awaitQuiet()
            waitForIdle()
            if (!workspace.git.busy && workspace.gitHubConnecting?.step != GitHubConnecting.Step.Waiting &&
                OffWindow.endings == before
            ) {
                break
            }
        }
    }

    private fun ComposeUiTest.press(text: String, within: String) =
        onNode(hasText(text) and hasAnyAncestor(hasTestTag(within))).performClick()

    private fun ComposeUiTest.connect(workspace: Workspace, command: String) {
        workspace.runCommand(command)
        settle(workspace)
        press(Language.spoken.githubContinue(), GITHUB_DIALOG)
        settle(workspace)
        press(Language.spoken.githubConnect(), GITHUB_DIALOG)
        settle(workspace)
    }

    private fun deepen(session: Session, depth: String) =
        session.update(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = depth)) }

    private fun ComposeUiTest.commit(workspace: Workspace, session: Session, message: String) {
        runBlocking { checkNotNull(workspace.files).perform(FileRequest.Save(session, ask = false)) }
        settle(workspace)
        workspace.git.stageAllChanges(stage = true)
        settle(workspace)
        workspace.git.commitStaged(message)
        settle(workspace)
    }

    private fun depths() = gitHub.files().values.joinToString()

    @Test
    fun aProjectOpensIsSavedAndIsCommittedAndTheNextStartStaysSignedIn() = uiTest {
        gitHub.commit(ProjectFiles.write(plate("10 mm")))
        val workspace = started()
        shows(workspace)
        connect(workspace, GitHubCommands.OPEN)
        val session = checkNotNull(workspace.front) { "the one project in the repository opens" }
        assertEquals("github://somebody/part/project.dittocad", session.place)
        onNodeWithTag(GIT_PANEL_CONTENT).assertExists()

        deepen(session, "16 mm")
        runBlocking { checkNotNull(workspace.files).perform(FileRequest.Save(session, ask = false)) }
        assertFalse(session.dirty)
        assertFalse("16 mm" in depths(), "a save is no commit")
        commit(workspace, session, "Thicker")
        assertNull(workspace.git.problem)
        assertContains(depths(), "16 mm")
        assertEquals("Thicker", gitHub.message())

        // The next start reads what was kept, GitHub away, and needs it only for the next commit.
        gitHub.away = true
        val asked = visited.size
        val again = started()
        runBlocking { checkNotNull(again.files).perform(FileRequest.OpenAt(checkNotNull(session.place))) }
        val reopened = checkNotNull(again.front)
        deepen(reopened, "18 mm")
        runBlocking { checkNotNull(again.files).perform(FileRequest.Save(reopened, ask = false)) }
        assertFalse(reopened.dirty)
        assertEquals(asked, visited.size)
        gitHub.away = false
        runBlocking { again.git.syncNow(reopened) }
        assertEquals(1, checkNotNull(again.git.snapshot).changes.size)
        val changed = checkNotNull(again.git.snapshot).changes.map { it.path }
        listOf(GitOp.Stage(changed), GitOp.Commit("Thicker still")).forEach { op ->
            assertIs<GitActionResult.Ok>(runBlocking { GitHubBackend(checkNotNull(again.gitHub)).run("github://somebody/part/", op) })
        }
        assertContains(depths(), "18 mm")
        assertEquals(asked, visited.size, "who is signed in stays so")
        assertTrue(
            kept.toFile().walkTopDown().filter {
                it.isFile
            }.none { it.readText().let { text -> "only-1" in text || "sealed" in text } },
            "no access is in a file",
        )
    }

    @Test
    fun aCommitWhereSigningInHasEndedAsksGitHubFirstAndThenGoesOn() = uiTest {
        gitHub.commit(ProjectFiles.write(plate("10 mm")))
        runBlocking { checkNotNull(started().gitHub).run { connect(connection.repositories().single()) } }
        stays = false
        val workspace = started()
        shows(workspace)
        runBlocking { checkNotNull(workspace.files).perform(FileRequest.OpenAt("github://somebody/part/project.dittocad")) }
        settle(workspace)
        // Never read here, the project's files need GitHub: that is said, and nothing opens.
        assertNull(workspace.front)
        connect(workspace, GitHubCommands.OPEN)
        val session = checkNotNull(workspace.front)
        stays = false
        gitHub.signedIn = false
        deepen(session, "16 mm")
        commit(workspace, session, "Thicker")
        assertIs<GitDialogState.SignIn>(workspace.git.pendingDialog)
        press(Language.spoken.githubContinue(), GIT_DIALOG)
        settle(workspace)
        assertNull(workspace.git.pendingDialog)
        assertContains(depths(), "16 mm")
        assertEquals("", workspace.git.commitDraft)
    }

    @Test
    fun theOneRepositoryJustChosenOnGitHubIsNotAskedForAgain() = uiTest {
        gitHub.commit(ProjectFiles.write(plate("10 mm")))
        val one = given
        given = "[]"
        val workspace = started()
        shows(workspace)
        workspace.runCommand(GitHubCommands.OPEN)
        settle(workspace)
        press(Language.spoken.githubContinue(), GITHUB_DIALOG)
        settle(workspace)
        press(Language.spoken.githubChooseOnGithub(), GITHUB_DIALOG)
        settle(workspace)
        given = one
        press(Language.spoken.githubChosen(), GITHUB_DIALOG)
        settle(workspace)
        assertEquals("github://somebody/part/project.dittocad", workspace.front?.place)
    }

    @Test
    fun aNewDocumentGoesIntoTheRepositoryBesideTheProjectThere() = uiTest {
        gitHub.commit(ProjectFiles.write(plate("10 mm")) + ("README.md" to "mine"))
        val workspace = started()
        workspace.open(Session(plate("12 mm"), "Bracket"))
        shows(workspace)
        connect(workspace, GitHubCommands.CONNECT)
        assertEquals("Bracket", checkNotNull(workspace.gitHubConnecting).directory)
        press(Language.spoken.save(), GITHUB_DIALOG)
        settle(workspace)
        val session = checkNotNull(workspace.front)
        assertEquals("github://somebody/part/Bracket/project.dittocad", session.place)
        assertTrue(checkNotNull(workspace.git.snapshot).changes.all { it.kind == ChangeKind.UNTRACKED && it.path.startsWith("Bracket/") })
        commit(workspace, session, "A bracket")
        assertContains(gitHub.files().keys, "Bracket/project.dittocad")
        assertEquals("mine", gitHub.files()["README.md"])
        assertFalse(workspace.commandsById.getValue(GitHubCommands.CONNECT).available(workspace), "it is in a repository now")
    }

    @Test
    fun whereBothSidesChangedOneIsChosen() = uiTest {
        gitHub.commit(ProjectFiles.write(plate("10 mm")))
        val workspace = started()
        shows(workspace)
        connect(workspace, GitHubCommands.OPEN)
        val session = checkNotNull(workspace.front)
        gitHub.commit(ProjectFiles.write(plate("30 mm")))
        deepen(session, "16 mm")
        commit(workspace, session, "Thicker")
        assertEquals(Language.spoken.githubMoved(), workspace.git.problem)
        workspace.git.performOp(GitOp.Pull, reloadAfter = true)
        settle(workspace)
        val change = checkNotNull(workspace.git.snapshot).changes.single { it.kind == ChangeKind.CONFLICTED }
        workspace.git.performOp(GitOp.ResolveConflict(change.path, ConflictResolution.THEIRS), reloadAfter = true)
        settle(workspace)
        assertEquals("30 mm", (checkNotNull(session.part.featureOrNull(FeatureId("F1"))).definition as ExtrudeFeature).distance)
        assertTrue(checkNotNull(workspace.git.snapshot).changes.isEmpty())
    }

    @Test
    fun aBranchIsMadeGoneToAndMergedWithASideChosen() = uiTest {
        fun depth(session: Session): String {
            val base = checkNotNull(session.part.featureOrNull(FeatureId("F1")))
            return (base.definition as ExtrudeFeature).distance
        }
        gitHub.commit(ProjectFiles.write(plate("10 mm")))
        val workspace = started()
        shows(workspace)
        connect(workspace, GitHubCommands.OPEN)
        val session = checkNotNull(workspace.front)
        val git = workspace.git
        git.selectedTab = GitTab.BRANCHES
        git.performOp(GitOp.CreateBranch("deep"), reloadAfter = true)
        settle(workspace)
        deepen(session, "16 mm")
        commit(workspace, session, "Thicker")
        assertTrue("16 mm" in gitHub.files("deep").values.joinToString() && "10 mm" in depths())

        onNodeWithText("main").performClick()
        settle(workspace)
        assertEquals("main" to "10 mm", git.snapshot?.branch to depth(session))
        deepen(session, "30 mm")
        commit(workspace, session, "Thickest")
        git.performOp(GitOp.MergeBranch("deep"), reloadAfter = true)
        settle(workspace)
        val merging = checkNotNull(git.snapshot)
        val change = merging.changes.single()
        assertTrue(merging.merging && change.kind == ChangeKind.CONFLICTED)
        git.selectedTab = GitTab.CHANGES
        git.toggleChangeDiff(change)
        settle(workspace)
        val sides = git.diffsByKey.getValue(GitController.worktreeDiffKey(change.path)).single()
        assertEquals("16 mm" to "30 mm", sides.before to sides.after)

        git.performOp(GitOp.ResolveConflict(change.path, ConflictResolution.OURS), reloadAfter = true)
        settle(workspace)
        git.commitStaged("Merge deep")
        settle(workspace)
        assertNull(git.problem)
        assertTrue("30 mm" in depths())
        assertEquals(2, gitHub.parents().size)
        assertFalse(checkNotNull(git.snapshot).merging)

        git.performOp(GitOp.RevertCommit(checkNotNull(git.snapshot).commits.first { it.subject == "Thicker" }.hash), reloadAfter = true)
        settle(workspace)
        assertTrue(checkNotNull(git.snapshot).reverting)
        onNodeWithText(Language.spoken.gitCommitButton()).assertExists()
        onNodeWithText(Language.spoken.gitAbortRevert()).performClick()
        settle(workspace)
        assertTrue(checkNotNull(git.snapshot).run { !reverting && changes.isEmpty() })
        assertEquals("main", git.snapshot?.mainBranch)
        git.performOp(GitOp.DeleteBranch("deep"))
        settle(workspace)
        assertEquals(listOf("main"), checkNotNull(git.snapshot).branches.map(GitBranch::name))
    }

    @Test
    fun theHistoryIsReadFromGitHubAndNeedsAccess() = uiTest {
        gitHub.commit(ProjectFiles.write(plate("10 mm")))
        gitHub.commit(ProjectFiles.write(plate("12 mm")))
        val workspace = started()
        shows(workspace)
        connect(workspace, GitHubCommands.OPEN)
        workspace.git.selectedTab = GitTab.HISTORY
        settle(workspace)
        val snapshot = checkNotNull(workspace.git.snapshot)
        assertEquals(2, snapshot.commits.size)
        assertEquals(listOf("main"), snapshot.commits.first().refs.map(GitRef::name))
        assertFalse(snapshot.hasMoreCommits)
        workspace.git.toggleCommit(snapshot.commits.first().hash)
        settle(workspace)
        val file = workspace.git.commitFilesBySha.getValue(snapshot.commits.first().hash).single()
        workspace.git.toggleCommitFileDiff(snapshot.commits.first(), file)
        settle(workspace)
        val change = workspace.git.diffsByKey.values.single().single()
        assertEquals("10 mm" to "12 mm", change.before to change.after)

        // Without access the kept files open as ever, and the history says what it needs.
        stays = false
        val again = started()
        runBlocking { checkNotNull(again.files).perform(FileRequest.OpenAt("github://somebody/part/project.dittocad")) }
        runBlocking { again.git.syncNow(checkNotNull(again.front)) }
        assertFalse(checkNotNull(again.git.snapshot).run { historyRead || branchesRead })
    }

    @Test
    fun disconnectingKeepsWhatIsOpenAndForgetsTheRest() = uiTest {
        gitHub.commit(ProjectFiles.write(plate("10 mm")))
        val workspace = started()
        shows(workspace)
        connect(workspace, GitHubCommands.OPEN)
        val session = checkNotNull(workspace.front)
        val held = session.document
        assertTrue(kept.toFile().walkTopDown().any { it.isFile })
        workspace.runCommand(GitHubCommands.DISCONNECT)
        settle(workspace)
        press(Language.spoken.githubDisconnectNow(), GIT_DIALOG)
        settle(workspace)
        assertNull(session.place)
        assertTrue(session.dirty)
        assertEquals(held, session.document)
        assertNull(checkNotNull(workspace.gitHub).connection.token(1))
        assertTrue(kept.toFile().walkTopDown().none { it.isFile }, "nothing of the repository is kept")
        assertTrue(checkNotNull(workspace.files).recent.isEmpty())
        assertTrue(workspace.commandsById.getValue(GitHubCommands.CONNECT).available(workspace))
        assertFalse(workspace.commandsById.getValue(GitHubCommands.DISCONNECT).available(workspace))
    }

    @Test
    fun savesTypeMenuPutsTheDocumentIntoARepositoryWithoutASave() = uiTest {
        gitHub.commit(mapOf("README.md" to "mine"))
        val files = DesktopFiles()
        val workspace = Workspace(
            documentFiles = files,
            gitHub = GitHub(http, Connection(http, "https://sign.example/cad/", SaysYes(), DesktopRandomness, signedIn)) {
                FolderCopy(kept, it)
            },
        )
        shows(workspace)
        workspace.open(Session(plate("10 mm"), "Bracket"))
        checkNotNull(workspace.files).request(FileRequest.Save(checkNotNull(workspace.front), ask = false))
        waitUntil { files.dialog.state != null }
        onNode(hasText("${FileForm.PART.kind} (.dittocad)") and hasAnyAncestor(hasTestTag(FILE_DIALOG))).performClick()
        waitForIdle()
        onNodeWithText(Language.spoken.githubProjectOnGithub()).performClick()
        waitUntil { workspace.gitHubConnecting != null }
        assertNull(files.dialog.state)
        assertEquals(workspace.front, workspace.gitHubConnecting?.saving)
    }

    @Test
    fun theCommitMessageKeepsTheKeyboard() = uiTest {
        gitHub.commit(ProjectFiles.write(plate("10 mm")))
        val workspace = started()
        shows(workspace)
        connect(workspace, GitHubCommands.OPEN)
        onNodeWithTag(GIT_COMMIT_FIELD).performClick()
        waitForIdle()
        assertTrue(workspace.typing, "the window hears that a field has the keyboard, and leaves it there")
    }

    @Test
    fun aPlaceOnGitHubIsKnownAgainFromThePathTheHostKeeps() {
        val place = "github://somebody/part/parts/project.dittocad"
        assertEquals(place, GitHubPlace.of(FilePath.of(place).shown).toString())
        assertNotNull(GitHubPlace.of("github:\\somebody\\part\\project.dittocad"))
        listOf("/home/github/part.dittocad", "C:\\github\\part.dittocad", "github:/somebody").forEach { assertNull(GitHubPlace.of(it), it) }
    }
}
