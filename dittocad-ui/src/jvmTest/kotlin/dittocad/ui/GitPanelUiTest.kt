package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.isycat.editormodule.extension.PanelSide
import com.isycat.editormodule.host.OverPlace
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ProjectFiles
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * UI and workflow tests for CAD-86: Decision 16 visibility, bottom-left dock default & persistence, click-to-select,
 * dirty-switch dialog + disk reload, tab switching, zero orbit/hover recompositions, and paged log work bounds.
 */
@OptIn(ExperimentalTestApi::class)
class GitPanelUiTest {
    private lateinit var tempRoot: Path

    @BeforeTest
    fun createTempRoot() {
        val base = File("build/tmp/git-panel-ui-test").canonicalFile.apply { mkdirs() }.toPath()
        tempRoot = Files.createTempDirectory(base, "ui-")
    }

    @AfterTest
    fun deleteTempRoot() {
        tempRoot.toFile().deleteRecursively()
    }

    private fun git(dir: Path, vararg args: String) {
        val builder = ProcessBuilder(listOf("git") + args).directory(dir.toFile()).redirectErrorStream(true)
        builder.environment()["GIT_TERMINAL_PROMPT"] = "0"
        val process = builder.start()
        val out = process.inputStream.bufferedReader().use { it.readText() }
        assertEquals(0, process.waitFor(), "git ${args.joinToString(" ")} failed: $out")
    }

    private fun partDoc(depth: String, partName: String = "Plate"): Document = Document.of(
        Part(name = partName).adding(
            "Base Block",
            ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), depth),
        ).first,
    )

    private fun createGitProject(name: String, depth: String = "10 mm"): Pair<Path, Path> {
        val dir = tempRoot.resolve(name).also { Files.createDirectories(it) }
        git(dir, "init", "-b", "main")
        git(dir, "config", "user.name", "Tester")
        git(dir, "config", "user.email", "tester@example.com")
        ProjectFiles.write(partDoc(depth)).forEach { (rel, text) ->
            val file = dir.resolve(rel).toFile()
            file.parentFile.mkdirs()
            file.writeText(text)
        }
        git(dir, "add", "-A")
        git(dir, "commit", "-m", "Initial $depth")
        return dir to dir.resolve(ProjectFiles.ROOT)
    }

    private fun ComposeUiTest.settle(git: GitController? = null) {
        while (true) {
            val before = OffWindow.endings
            waitForIdle()
            mainClock.advanceTimeByFrame()
            OffWindow.awaitQuiet()
            waitForIdle()
            val idle = git == null || (!git.busy && git.loadingKeys.isEmpty())
            if (idle && OffWindow.endings == before) break
        }
    }

    @Test
    fun panelShowsOnlyForGitProjectDirectoriesAndNeverForStandaloneFilesOrNonGitProjects() = uiTest {
        val (repoDir, projectFile) = createGitProject("git-proj")
        // Also place a standalone .dittocad file right inside the same git repo: Decision 16 forbids showing Git panel for it.
        val standalone = repoDir.resolve("solo.dittocad")
        Files.writeString(standalone, DocumentFormat.encode(partDoc("12 mm")))

        // And a non-git project directory outside any git repo.
        val nonGitDir = tempRoot.resolve("plain-proj").also { Files.createDirectories(it) }
        ProjectFiles.write(partDoc("10 mm")).forEach { (rel, text) ->
            val file = nonGitDir.resolve(rel).toFile()
            file.parentFile.mkdirs()
            file.writeText(text)
        }
        val nonGitProject = nonGitDir.resolve(ProjectFiles.ROOT)

        val workspace = Workspace(documentFiles = DesktopFiles(), gitBackend = DesktopGitBackend())
        val files = checkNotNull(workspace.files)
        setContent { DittoScreen(workspace) }

        // 1. Standalone file inside a git repo -> panel NOT shown.
        runBlocking { files.perform(FileRequest.OpenAt(standalone.toString())) }
        runBlocking { workspace.git.syncNow() }
        settle()
        assertNull(workspace.git.activeFor(workspace.front), "standalone file never activates Git panel")
        onNodeWithTag("$PANEL:${Panel.GIT.title}").assertDoesNotExist()

        // 2. Non-git project directory -> panel NOT shown.
        runBlocking { files.perform(FileRequest.OpenAt(nonGitProject.toString())) }
        runBlocking { workspace.git.syncNow() }
        settle()
        assertNull(workspace.git.activeFor(workspace.front), "non-git project never activates Git panel")
        onNodeWithTag("$PANEL:${Panel.GIT.title}").assertDoesNotExist()

        // 3. Git project directory -> panel IS shown, docked bottom-left by default.
        runBlocking { files.perform(FileRequest.OpenAt(projectFile.toString())) }
        runBlocking { workspace.git.syncNow() }
        settle()
        assertNotNull(workspace.git.activeFor(workspace.front), "Git project activates Git panel")
        onNodeWithTag("$PANEL:${Panel.GIT.title}").assertExists().assertIsDisplayed()
        onNodeWithTag(GIT_PANEL_CONTENT).assertExists()
    }

    @Test
    fun gitPanelDefaultsToBottomLeftDockAndPersistsPlacement() {
        val preferences = RunPreferences()
        val panels = dittoPanels(preferences)
        assertEquals(OverPlace(PanelSide.LEFT, collapsed = false, width = 272.dp, bottom = true), panels[Panel.GIT])
        panels[Panel.GIT] = panels[Panel.GIT].copy(collapsed = true, width = 240.dp)
        assertEquals(OverPlace(PanelSide.LEFT, collapsed = true, width = 240.dp, bottom = true), dittoPanels(preferences)[Panel.GIT])
    }

    @Test
    fun clickingChangedCadItemSelectsItInViewportAndExpandingShowsYamlDiff() = uiTest {
        val (_, projectFile) = createGitProject("select-proj", depth = "10 mm")
        val workspace = Workspace(documentFiles = DesktopFiles(), gitBackend = DesktopGitBackend())
        val files = checkNotNull(workspace.files)
        setContent { DittoScreen(workspace) }

        runBlocking { files.perform(FileRequest.OpenAt(projectFile.toString())) }
        val session = checkNotNull(workspace.front)
        session.update(FeatureId("F1")) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "16 mm"))
        }
        runBlocking { files.perform(FileRequest.Save(session, ask = false)) }
        runBlocking { workspace.git.syncNow(session) }
        settle()

        val change = checkNotNull(workspace.git.snapshot).changes.first { "base-block_" in it.path }
        onNodeWithTag("$GIT_CHANGE_ROW:${change.path}").assertExists().performClick()
        settle()
        assertEquals(Selection.Feature(FeatureId("F1")), session.view.selection, "clicking changed element selects it in 3D viewport")

        // Expand inline YAML property diff.
        onNodeWithTag("$GIT_DIFF_TOGGLE:${change.path}").performClick()
        settle(workspace.git)
        onNodeWithTag(GIT_DIFF_BOX).assertExists()
        onNode(hasText(drawn("10 mm → 16 mm"), substring = true) and hasAnyAncestor(hasTestTag(GIT_DIFF_BOX))).assertExists()
    }

    @Test
    fun dirtyBranchSwitchOpensDialogAndReloadsSessionPreservingCamera() = uiTest {
        val (repoDir, projectFile) = createGitProject("switch-proj", depth = "10 mm")
        // Create second branch with 24 mm plate.
        git(repoDir, "checkout", "-b", "tall")
        ProjectFiles.write(partDoc("24 mm")).forEach { (rel, text) ->
            val file = repoDir.resolve(rel).toFile()
            file.parentFile.mkdirs()
            file.writeText(text)
        }
        git(repoDir, "add", "-A")
        git(repoDir, "commit", "-m", "Tall 24 mm")
        git(repoDir, "checkout", "main")

        val workspace = Workspace(documentFiles = DesktopFiles(), gitBackend = DesktopGitBackend())
        val files = checkNotNull(workspace.files)
        setContent { DittoScreen(workspace) }

        runBlocking { files.perform(FileRequest.OpenAt(projectFile.toString())) }
        runBlocking { workspace.git.syncNow() }
        settle()

        val session = checkNotNull(workspace.front)
        val movedCamera = session.view.camera.orbited(0.35, 0.15)
        session.view.camera = movedCamera

        // Make unsaved edit in session -> dirty == true.
        session.update(FeatureId("F1")) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "99 mm"))
        }
        assertTrue(session.dirty)
        settle()
        onNodeWithTag(GIT_UNSAVED_BANNER).assertExists()

        // Switch to Branches tab and click `tall`.
        onNodeWithTag("$GIT_TAB_PREFIX:${GitTab.BRANCHES.name}").performClick()
        settle()
        onNodeWithTag("$GIT_BRANCH_ROW:tall").performClick()
        settle()

        // Dirty-switch confirmation dialog appears.
        onNodeWithTag(GIT_DIALOG).assertExists()
        onNodeWithText(Language.spoken.gitDiscardAndSwitch()).performClick()
        settle(workspace.git)

        assertEquals("tall", workspace.git.snapshot?.branch)
        assertFalse(session.dirty, "reloaded session is clean after branch switch")
        val reloadedDistance = (session.part.feature(FeatureId("F1")).definition as ExtrudeFeature).distance
        assertEquals("24 mm", reloadedDistance, "session reloaded the target branch's model from disk")
        assertEquals(movedCamera.yaw, session.view.camera.yaw, 1e-6, "camera framing preserved across reload")

        // Switch to History tab and verify commits render.
        onNodeWithTag("$GIT_TAB_PREFIX:${GitTab.HISTORY.name}").performClick()
        settle(workspace.git)
        val topShort = checkNotNull(workspace.git.snapshot?.commits?.firstOrNull()?.shortHash)
        onNodeWithTag("$GIT_COMMIT_ROW:$topShort").assertExists().performClick()
        settle(workspace.git)
        onNodeWithText(Language.spoken.gitCopyHash()).assertExists()
    }

    @Test
    fun orbitingAndHoveringNeverRecomposeGitPanel() = uiTest {
        val (_, projectFile) = createGitProject("orbit-proj")
        val workspace = Workspace(documentFiles = DesktopFiles(), gitBackend = DesktopGitBackend())
        val files = checkNotNull(workspace.files)
        setContent { DittoScreen(workspace) }

        runBlocking { files.perform(FileRequest.OpenAt(projectFile.toString())) }
        runBlocking { workspace.git.syncNow() }
        settle()

        val session = checkNotNull(workspace.front)
        onNodeWithTag(GIT_PANEL_CONTENT).assertExists()
        val camera = session.view.camera
        val face = session.scene.faces.first()
        PanelWork.by.clear()
        repeat(8) { step ->
            session.view.camera = camera.orbited(0.02 * (step + 1), 0.0)
            session.view.pointer = Offset(80f + step * 5f, 80f)
            session.view.pointing = Selection.Faces(listOf(face))
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        assertEquals(null, PanelWork.by["GitPanelContent"], "GitPanelContent must not recompose on orbit/hover: ${PanelWork.by}")
    }

    @Test
    fun pagedHistoryDoesBoundedWorkFor10And1000Commits() {
        val smallResult = measureHistoryWork(totalCommits = 10)
        val largeResult = measureHistoryWork(totalCommits = 1000)

        assertEquals(10, smallResult.loadedCommits)
        assertFalse(smallResult.hasMore)
        assertEquals(GitController.COMMIT_PAGE, largeResult.loadedCommits, "1000-commit repo loads only one page initially")
        assertTrue(largeResult.hasMore, "1000-commit repo offers Load more")
        assertEquals(smallResult.backendCalls, largeResult.backendCalls, "same backend snapshot work for 10 vs 1000 commits")
        assertTrue(
            largeResult.renderedRows <= GitController.COMMIT_PAGE,
            "lazy list composes bounded rows even for 1000 commits: ${largeResult.renderedRows}",
        )
    }

    private data class HistoryWork(val backendCalls: Int, val loadedCommits: Int, val hasMore: Boolean, val renderedRows: Int)

    private fun measureHistoryWork(totalCommits: Int): HistoryWork {
        lateinit var measured: HistoryWork
        uiTest {
            val dir = tempRoot.resolve("paged-$totalCommits").also { Files.createDirectories(it) }
            val rootFile = dir.resolve(ProjectFiles.ROOT)
            ProjectFiles.write(partDoc("10 mm")).forEach { (rel, text) ->
                val f = dir.resolve(rel).toFile()
                f.parentFile.mkdirs()
                f.writeText(text)
            }
            val fakeBackend = CountingHistoryBackend(dir.toString(), totalCommits)
            val workspace = Workspace(documentFiles = DesktopFiles(), gitBackend = fakeBackend)
            val files = checkNotNull(workspace.files)
            setContent { DittoScreen(workspace) }
            runBlocking { files.perform(FileRequest.OpenAt(rootFile.toString())) }
            settle()
            if (workspace.git.snapshot == null) {
                runBlocking { workspace.git.syncNow() }
                settle()
            }

            onNodeWithTag("$GIT_TAB_PREFIX:${GitTab.HISTORY.name}").performClick()
            settle()
            val snap = checkNotNull(workspace.git.snapshot)
            val rendered = onAllNodesWithTag(GIT_LOAD_MORE).fetchSemanticsNodes().size +
                snap.commits.count { commit ->
                    onAllNodesWithTag("$GIT_COMMIT_ROW:${commit.shortHash}").fetchSemanticsNodes().isNotEmpty()
                }
            measured = HistoryWork(
                backendCalls = fakeBackend.snapshotCalls,
                loadedCommits = snap.commits.size,
                hasMore = snap.hasMoreCommits,
                renderedRows = rendered,
            )
        }
        return measured
    }

    private class CountingHistoryBackend(private val repoRoot: String, private val totalCommits: Int) : GitBackend {
        var snapshotCalls = 0
        private val allCommits = (0 until totalCommits).map { i ->
            val hash = "a${i.toString().padStart(7, '0')}"
            val parent = if (i + 1 < totalCommits) listOf("a${(i + 1).toString().padStart(7, '0')}") else emptyList()
            GitCommit(hash, hash.take(7), parent, "Engineer", "2026-12-20T00:00:00Z", "Commit #$i")
        }

        override suspend fun findRepoRoot(directory: String): String = repoRoot

        override suspend fun snapshot(repoRoot: String, projectDir: String, commitLimit: Int): GitRepoSnapshot {
            snapshotCalls++
            val page = allCommits.take(commitLimit)
            return GitRepoSnapshot(
                repoRoot = repoRoot,
                projectSubdir = "",
                branch = "main",
                detachedHash = null,
                upstream = null,
                remoteUrl = null,
                ahead = 0,
                behind = 0,
                merging = false,
                changes = emptyList(),
                branches = listOf(GitBranch("main", isCurrent = true, isRemote = false)),
                tags = emptyList(),
                commits = page,
                hasMoreCommits = allCommits.size > commitLimit,
            )
        }

        override suspend fun readFile(repoRoot: String, repoRelativePath: String, revision: String?): String? = null

        override suspend fun commitFiles(repoRoot: String, hash: String): List<GitCommitFile> = emptyList()

        override suspend fun run(repoRoot: String, op: GitOp): GitActionResult = GitActionResult.Ok()

        override fun watchRepo(repoRoot: String): Flow<Unit> = emptyFlow()
    }
}
