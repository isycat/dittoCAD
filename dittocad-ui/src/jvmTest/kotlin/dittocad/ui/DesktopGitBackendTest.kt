package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ProjectFiles
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Integration tests for [DesktopGitBackend] against real temporary git repositories in `build/tmp`. */
class DesktopGitBackendTest {
    private val backend = DesktopGitBackend()
    private lateinit var tempRoot: Path

    @BeforeTest
    fun createTempRoot() {
        val base = File("build/tmp/desktop-git-backend-test").canonicalFile.apply { mkdirs() }.toPath()
        tempRoot = Files.createTempDirectory(base, "repo-")
    }

    @AfterTest
    fun deleteTempRoot() {
        tempRoot.toFile().deleteRecursively()
    }

    private fun git(dir: Path, vararg args: String): String {
        val builder = ProcessBuilder(listOf("git") + args).directory(dir.toFile()).redirectErrorStream(true)
        builder.environment()["GIT_TERMINAL_PROMPT"] = "0"
        val process = builder.start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        assertEquals(0, process.waitFor(), "git ${args.joinToString(" ")} failed: $output")
        return output
    }

    private fun initRepo(dir: Path) {
        Files.createDirectories(dir)
        git(dir, "init", "-b", "main")
        git(dir, "config", "user.name", "Test Engineer")
        git(dir, "config", "user.email", "engineer@example.com")
    }

    private fun writeProject(dir: Path, depth: String) {
        val doc = Document.of(
            Part(name = "Plate").adding(
                "Base",
                ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), depth),
            ).first,
        )
        ProjectFiles.write(doc).forEach { (rel, text) ->
            val file = dir.resolve(rel).toFile()
            file.parentFile.mkdirs()
            file.writeText(text)
        }
    }

    @Test
    fun findsRepoRootAndProjectGitRunnerWritesGitignoreForWritingFiles() = runBlocking {
        val nonGit = tempRoot.resolve("plain").also { Files.createDirectories(it) }
        assertNull(backend.findRepoRoot(nonGit.toString()))

        val projDir = tempRoot.resolve("proj").also { Files.createDirectories(it) }
        val projFile = projDir.resolve(ProjectFiles.ROOT)
        Files.writeString(projFile, "project: true\n")
        ProjectGitRunner.setup(projFile, ProjectGitSetup(remoteUrl = null))

        val ignoreText = Files.readString(projDir.resolve(".gitignore"))
        assertTrue("*.writing" in ignoreText.lines().map(String::trim), ".gitignore should ignore *.writing: $ignoreText")
        assertEquals(projDir.toFile().canonicalPath, backend.findRepoRoot(projDir.toString()))

        val subProject = projDir.resolve("cad/bracket").also { Files.createDirectories(it) }
        assertEquals(projDir.toFile().canonicalPath, backend.findRepoRoot(subProject.toString()))
    }

    @Test
    fun stagesUnstagesCommitsDiffsAndDiscardsChanges() = runBlocking {
        val repo = tempRoot.resolve("work")
        initRepo(repo)
        writeProject(repo, "10 mm")

        val initial = backend.snapshot(repo.toString(), repo.toString(), commitLimit = 20)
        assertTrue(initial.changes.any { it.path == ProjectFiles.ROOT && it.kind == ChangeKind.UNTRACKED })
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Stage(listOf(ProjectFiles.ROOT))))
        val stagedUnborn = backend.snapshot(repo.toString(), repo.toString(), commitLimit = 20)
        assertTrue(stagedUnborn.changes.any { it.path == ProjectFiles.ROOT && it.staged })
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Unstage(listOf(ProjectFiles.ROOT))))
        val unstagedUnborn = backend.snapshot(repo.toString(), repo.toString(), commitLimit = 20)
        assertTrue(unstagedUnborn.changes.none { it.staged })

        val allPaths = unstagedUnborn.changes.map { it.path }.distinct()
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Stage(allPaths)))
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Commit("Initial bracket")))

        val afterCommit = backend.snapshot(repo.toString(), repo.toString(), commitLimit = 20)
        assertEquals("main", afterCommit.branch)
        assertTrue(afterCommit.changes.isEmpty())
        assertEquals(1, afterCommit.commits.size)
        assertEquals("Initial bracket", afterCommit.commits.single().subject)
        val firstHash = afterCommit.commits.single().hash
        val firstFiles = backend.commitFiles(repo.toString(), firstHash)
        assertTrue(firstFiles.any { it.path == ProjectFiles.ROOT && it.kind == ChangeKind.ADDED })

        writeProject(repo, "18 mm")
        val modified = backend.snapshot(repo.toString(), repo.toString(), commitLimit = 20)
        val featureFile = modified.changes.first { "base_" in it.path }
        val headText = backend.readFile(repo.toString(), featureFile.path, "HEAD")
        val diskText = backend.readFile(repo.toString(), featureFile.path, null)
        val propDiff = CadGitMapper.diffCadYaml(headText, diskText)
        assertTrue(propDiff.any { it.before == "10 mm" && it.after == "18 mm" }, "$propDiff")

        Files.writeString(repo.resolve("scratch.txt"), "temp")
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Discard(listOf(featureFile.path), listOf("scratch.txt"))))
        val clean = backend.snapshot(repo.toString(), repo.toString(), commitLimit = 20)
        assertTrue(clean.changes.isEmpty())
        assertFalse(Files.exists(repo.resolve("scratch.txt")))
    }

    @Test
    fun supportsBranchesTagsMergesConflictsAndRevert() = runBlocking {
        val repo = tempRoot.resolve("branches")
        initRepo(repo)
        writeProject(repo, "10 mm")
        val firstPaths = backend.snapshot(repo.toString(), repo.toString(), 20).changes.map { it.path }
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Stage(firstPaths)))
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Commit("Base 10 mm")))

        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.CreateBranch("thick", startPoint = null, checkout = true)))
        writeProject(repo, "20 mm")
        val thickPaths = backend.snapshot(repo.toString(), repo.toString(), 20).changes.map { it.path }
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Stage(thickPaths)))
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Commit("Thick 20 mm")))

        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.CreateTag("v1.0")))
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.RenameBranch("thick", "thick-plate")))
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.SwitchBranch("main")))

        writeProject(repo, "15 mm")
        val mainPaths = backend.snapshot(repo.toString(), repo.toString(), 20).changes.map { it.path }
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Stage(mainPaths)))
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Commit("Main 15 mm")))

        val mergeFail = backend.run(repo.toString(), GitOp.MergeBranch("thick-plate"))
        assertIs<GitActionResult.Failed>(mergeFail)
        val conflicted = backend.snapshot(repo.toString(), repo.toString(), 20)
        assertTrue(conflicted.merging)
        val conflictFile = conflicted.changes.first { it.kind == ChangeKind.CONFLICTED }
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.AbortMerge))
        assertFalse(backend.snapshot(repo.toString(), repo.toString(), 20).merging)

        assertIs<GitActionResult.Failed>(backend.run(repo.toString(), GitOp.MergeBranch("thick-plate")))
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.ResolveConflict(conflictFile.path, ConflictResolution.THEIRS)))
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Commit("Resolve conflict keeping theirs")))

        val merged = backend.snapshot(repo.toString(), repo.toString(), 20)
        assertFalse(merged.merging)
        assertTrue(merged.tags.any { it.name == "v1.0" })
        assertTrue(merged.branches.any { it.name == "thick-plate" })
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.DeleteBranch("thick-plate")))
        assertFalse(backend.snapshot(repo.toString(), repo.toString(), 20).branches.any { it.name == "thick-plate" })

        writeProject(repo, "25 mm")
        val revPaths = backend.snapshot(repo.toString(), repo.toString(), 20).changes.map { it.path }
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Stage(revPaths)))
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Commit("Jump to 25 mm")))
        val topHash = backend.snapshot(repo.toString(), repo.toString(), 20).commits.first().hash
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.RevertCommit(topHash)))
        val revertedText = backend.readFile(repo.toString(), conflictFile.path, null)
        assertNotNull(revertedText)
        assertTrue("20 mm" in revertedText, "reverted back to 20 mm: $revertedText")

        assertIs<GitActionResult.Failed>(backend.run(repo.toString(), GitOp.RevertCommit(merged.commits.first().hash + "^")))
        assertTrue(backend.snapshot(repo.toString(), repo.toString(), 20).reverting)
        val before = backend.readFile(repo.toString(), conflictFile.path, THEIRS_REVERTED)
        assertTrue("10 mm" in before.orEmpty(), "the side of a revert is the file before the commit taken back: $before")
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.AbortRevert))
        assertFalse(backend.snapshot(repo.toString(), repo.toString(), 20).reverting)
    }

    @Test
    fun supportsRemotePushFetchPullAndPagedHistory() = runBlocking {
        val bare = tempRoot.resolve("origin.git").also { Files.createDirectories(it) }
        git(bare, "init", "--bare")

        val local = tempRoot.resolve("local")
        initRepo(local)
        assertIs<GitActionResult.Ok>(backend.run(local.toString(), GitOp.SetRemote(bare.toUri().toString())))
        repeat(5) { idx ->
            writeProject(local, "${10 + idx} mm")
            val paths = backend.snapshot(local.toString(), local.toString(), 10).changes.map { it.path }
            assertIs<GitActionResult.Ok>(backend.run(local.toString(), GitOp.Stage(paths)))
            assertIs<GitActionResult.Ok>(backend.run(local.toString(), GitOp.Commit("Rev ${idx + 1}")))
        }
        val paged = backend.snapshot(local.toString(), local.toString(), commitLimit = 2)
        assertEquals(2, paged.commits.size)
        assertTrue(paged.hasMoreCommits)

        assertIs<GitActionResult.Ok>(backend.run(local.toString(), GitOp.Push))
        assertIs<GitActionResult.Ok>(backend.run(local.toString(), GitOp.Fetch))
        val synced = backend.snapshot(local.toString(), local.toString(), commitLimit = 10)
        assertEquals(0, synced.ahead)
        assertEquals(0, synced.behind)
        assertTrue(synced.branches.any { it.isRemote && it.name == "origin/main" })
        assertIs<GitActionResult.Ok>(backend.run(local.toString(), GitOp.Pull))
    }

    @Test
    fun watchesGitDirectoryAndEmitsSettledSignalOnCommit() = runBlocking {
        val repo = tempRoot.resolve("watched")
        initRepo(repo)
        writeProject(repo, "10 mm")
        val initial = backend.snapshot(repo.toString(), repo.toString(), 10).changes.map { it.path }
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Stage(initial)))
        assertIs<GitActionResult.Ok>(backend.run(repo.toString(), GitOp.Commit("First")))

        val ready = CompletableDeferred<Unit>()
        val trigger = launch(Dispatchers.IO) {
            ready.await()
            writeProject(repo, "12 mm")
            git(repo, "add", "-A")
            git(repo, "commit", "-m", "External commit")
        }
        backend.watchRepo(repo.toString()) { ready.complete(Unit) }.first()
        trigger.join()
    }
}
