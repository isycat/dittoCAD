package dittocad.ui

import dittocad.github.Connection
import dittocad.github.DesktopHttp
import dittocad.github.DesktopPages
import dittocad.github.DesktopRandomness
import dittocad.github.KeptCopy
import dittocad.github.WorkingCopy
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.URI
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.io.path.readText

/** GitHub on the desktop, signed in to through [signIn]: its pages open in the system's browser, as [browse] does. */
fun desktopGitHub(signIn: String, kept: Path, browse: (URI) -> Unit): GitHub {
    val http = DesktopHttp()
    return GitHub(http, Connection(http, signIn, DesktopPages(browse), DesktopRandomness)) { FolderCopy(kept.resolve("github"), it) }
}

/** The working copy of the repository [name] in a directory of its own in [folder], and the files read of it, each by its content's name. */
internal class FolderCopy(folder: Path, name: String) : KeptCopy {
    private val own = folder.resolve(name)
    private val file = own.resolve("copy.json")

    override suspend fun copy(): WorkingCopy? = readOrNull(file)?.let { Json.decodeFromString(it) }

    override suspend fun keep(copy: WorkingCopy) = write(file, Json.encodeToString(copy))

    override suspend fun text(blob: String): String? = readOrNull(textOf(blob))

    override suspend fun keep(blob: String, text: String) = write(textOf(blob), text)

    @OptIn(ExperimentalPathApi::class)
    override suspend fun forget() = withContext(offWindowFiles) { own.deleteRecursively() }

    private fun textOf(blob: String): Path {
        require(blob.all(Char::isLetterOrDigit)) { "$blob names no content" }
        return own.resolve("texts").resolve(blob)
    }

    private suspend fun readOrNull(at: Path): String? = withContext(offWindowFiles) {
        try {
            at.readText()
        } catch (_: NoSuchFileException) {
            null
        }
    }

    private suspend fun write(at: Path, text: String) = withContext(offWindowFiles) {
        Files.createDirectories(at.parent)
        writeWhole(at, text.encodeToByteArray())
    }
}
