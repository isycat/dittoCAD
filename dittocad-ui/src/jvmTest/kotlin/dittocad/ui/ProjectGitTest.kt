package dittocad.ui

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Git remote URL parsing and local repository setup for Save as project. */
class ProjectGitTest {
    @Test
    fun parsesGitUrlsAndNormalHttpsWebLinks() {
        assertEquals(RemoteInput.None, ProjectGit.parseRemote(""))
        assertEquals(RemoteInput.None, ProjectGit.parseRemote("   "))
        assertEquals(
            RemoteInput.Valid("https://github.com/isycat/cat-handle.git"),
            ProjectGit.parseRemote("https://github.com/isycat/cat-handle"),
        )
        assertEquals(
            RemoteInput.Valid("https://github.com/isycat/cat-handle.git"),
            ProjectGit.parseRemote("https://github.com/isycat/cat-handle/"),
        )
        assertEquals(
            RemoteInput.Valid("https://github.com/isycat/cat-handle.git"),
            ProjectGit.parseRemote("https://github.com/isycat/cat-handle.git"),
        )
        assertEquals(
            RemoteInput.Valid("http://localhost:3000/org/part.git"),
            ProjectGit.parseRemote("http://localhost:3000/org/part"),
        )
        assertEquals(
            RemoteInput.Valid("git@github.com:isycat/cat-handle.git"),
            ProjectGit.parseRemote("git@github.com:isycat/cat-handle.git"),
        )
        assertEquals(
            RemoteInput.Valid("git@github.com:isycat/cat-handle.git"),
            ProjectGit.parseRemote("git@github.com:isycat/cat-handle"),
        )
        assertEquals(
            RemoteInput.Valid("ssh://git@github.com/isycat/cat-handle.git"),
            ProjectGit.parseRemote("ssh://git@github.com/isycat/cat-handle"),
        )
    }

    @Test
    fun rejectsMalformedRemoteUrls() {
        listOf(
            "not a url",
            "https://github.com",
            "https://github.com/",
            "https://github.com/org/my repo",
            "ftp://example.com/org/repo.git",
            "git@:org/repo.git",
        ).forEach { bad ->
            assertEquals(RemoteInput.Invalid, ProjectGit.parseRemote(bad), "expected invalid: $bad")
        }
    }

    @Test
    fun initializesGitAndConfiguresOriginRemote() = runBlocking {
        val dir = Files.createTempDirectory("dittocad-project-git")
        try {
            val projectFile = dir.resolve("project.dittocad")
            Files.writeString(projectFile, "project: true\n")
            ProjectGitRunner.setup(projectFile, ProjectGitSetup(remoteUrl = null))
            assertTrue(dir.resolve(".git").let { it.exists() && it.isDirectory() }, ".git created")

            val first = "https://github.com/isycat/cat-handle.git"
            ProjectGitRunner.setup(projectFile, ProjectGitSetup(remoteUrl = first))
            assertEquals(first, gitOrigin(dir))

            val updated = "https://github.com/isycat/cat-handle-v2.git"
            ProjectGitRunner.setup(projectFile, ProjectGitSetup(remoteUrl = updated))
            assertEquals(updated, gitOrigin(dir))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun gitOrigin(dir: java.nio.file.Path): String {
        val process = ProcessBuilder("git", "remote", "get-url", "origin").directory(dir.toFile()).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        assertEquals(0, process.waitFor(), "git remote get-url origin failed: $output")
        return output
    }
}
