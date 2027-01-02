package dittocad.desktop

import dittotrace.project.Project
import dittotrace.project.ProjectDirectory
import dittotrace.project.SAVE_FILE
import dittotrace.project.isSafePath
import dittotrace.project.openSavedProject
import dittotrace.project.watchedFiles
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

/** Read on demand so the two checks of the save mark see the disk, even during a save. */
internal class TraceDirectory(private val folder: Path) : ProjectDirectory {
    private val root by lazy { folder.toRealPath() }
    private val requested = mutableSetOf<Path>()
    private var mark: String? = null

    override fun read(path: String): ByteArray? {
        val file = resolved(path)
        val first = requested.add(file)
        val bytes = file.takeIf { Files.isRegularFile(it, NOFOLLOW_LINKS) }?.let(Files::readAllBytes)
        if (first && path == SAVE_FILE) mark = bytes?.decodeToString()
        return bytes
    }

    override fun list(path: String): List<String> {
        val directory = if (path.isEmpty()) folder else resolved(path)
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) return emptyList()
        return Files.newDirectoryStream(directory).use { entries ->
            entries.map { file ->
                val name = file.fileName.toString()
                if (Files.isDirectory(file, NOFOLLOW_LINKS)) "$name/" else name
            }
        }
    }

    private fun resolved(path: String): Path {
        require(isSafePath(path)) { "Invalid project path: $path" }
        return path.split('/').fold(folder) { parent, name ->
            val file = parent.resolve(name)
            require(!Files.isSymbolicLink(file) && (!Files.exists(file) || file.toRealPath().startsWith(root))) {
                "Project file is linked outside the project: $path"
            }
            file
        }
    }

    fun snapshot(watch: (ProjectWatch) -> Unit): Project {
        var saved: Project? = null
        try {
            val opened = requireNotNull(openSavedProject(this)) { "The project save is incomplete" }
            require(opened.missing.isEmpty()) { "Missing project files: ${opened.missing.joinToString()}" }
            saved = opened.project
            return opened.project
        } catch (failed: IOException) {
            throw IllegalArgumentException(failed.message, failed)
        } catch (failed: DirectoryIteratorException) {
            throw IllegalArgumentException(failed.message, failed)
        } finally {
            watch(ProjectWatch(watches(saved), mark, saved != null))
        }
    }

    private fun watches(project: Project?): Set<Path> {
        val paths = project?.watchedFiles?.map { folder.resolve(it) } ?: requested
        return paths.mapTo(mutableSetOf()) { it.watchable() }
    }
}

internal data class ProjectWatch(val paths: Set<Path>, val mark: String?, val complete: Boolean) {
    fun changedIn(folder: Path): Boolean = try {
        TraceDirectory(folder).read(SAVE_FILE)?.decodeToString() != mark
    } catch (_: IOException) {
        true
    } catch (_: IllegalArgumentException) {
        true
    }
}

/** Watch creation of a missing directory too, including the first save mark after a checkout. */
private fun Path.watchable(): Path = generateSequence(this) { it.parent }.first { it.parent == null || Files.isDirectory(it.parent) }
