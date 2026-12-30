package dittocad.ui

import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Initializes git in a newly saved project's directory and configures its `origin` remote when requested, running off
 * the interface thread ([offWindowFiles]).
 */
internal object ProjectGitRunner {
    /**
     * Ensures the directory holding [projectFile] is a git repository and sets `origin` when [setup] carries a
     * [ProjectGitSetup.remoteUrl]. Throws [FileFailure] naming the reason if git cannot run or exits non-zero.
     */
    suspend fun setup(projectFile: Path, setup: ProjectGitSetup, git: String = "git") = withContext(offWindowFiles) {
        val directory = projectFile.toAbsolutePath().parent
        val inRepo = DesktopGitBackend(git).findRepoRoot(directory.toString()) != null
        if (!inRepo) {
            runRequired(directory, listOf(git, "init"))
        }
        ensureWritingIgnored(directory)
        val remote = setup.remoteUrl?.takeIf(String::isNotBlank) ?: return@withContext
        val existing = run(directory, listOf(git, "remote", "get-url", ORIGIN))
        val action = if (existing.code == 0) "set-url" else "add"
        runRequired(directory, listOf(git, "remote", action, ORIGIN, remote))
    }

    private fun ensureWritingIgnored(directory: Path) {
        try {
            val ignoreFile = directory.resolve(GITIGNORE)
            val existing = if (Files.exists(ignoreFile)) Files.readString(ignoreFile) else ""
            if (existing.lineSequence().any { it.trim() == WRITING_IGNORE }) return
            val next = when {
                existing.isEmpty() -> "$WRITING_IGNORE\n"
                existing.endsWith("\n") -> "$existing$WRITING_IGNORE\n"
                else -> "$existing\n$WRITING_IGNORE\n"
            }
            Files.writeString(ignoreFile, next)
        } catch (failed: IOException) {
            throw FileFailure(Language.spoken.pickerGitSetupFailed(failed.message ?: GITIGNORE), failed)
        }
    }

    private fun runRequired(directory: Path, command: List<String>) {
        val result = run(directory, command)
        if (result.code != 0) {
            val detail = result.output.ifBlank { "exit ${result.code}" }
            throw FileFailure(Language.spoken.pickerGitSetupFailed(detail))
        }
    }

    private fun run(directory: Path, command: List<String>): CommandResult = try {
        val builder = ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true)
        builder.environment()["GIT_TERMINAL_PROMPT"] = "0"
        val process = builder.start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        CommandResult(process.waitFor(), output)
    } catch (failed: IOException) {
        throw FileFailure(Language.spoken.pickerGitSetupFailed(failed.message ?: command.first()), failed)
    } catch (interrupted: InterruptedException) {
        Thread.currentThread().interrupt()
        throw FileFailure(Language.spoken.pickerGitSetupFailed(interrupted.message.orEmpty()), interrupted)
    }

    private class CommandResult(val code: Int, val output: String)

    private const val GITIGNORE = ".gitignore"
    private const val WRITING_IGNORE = "*.writing"
    private const val ORIGIN = "origin"
}
