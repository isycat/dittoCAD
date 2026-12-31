package dittocad.ui

import dittocad.github.Connection
import dittocad.github.DesktopHttp
import dittocad.github.DesktopPages
import dittocad.github.DesktopRandomness
import dittocad.github.KeptCopy
import dittocad.github.SystemCredentials
import dittocad.github.WorkingCopy
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.URI
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.io.path.readBytes

/** GitHub on the desktop, signed in to through [signIn]: its pages open in the system's browser, as
 * [browse] does, and the system keeps who is signed in. */
fun desktopGitHub(signIn: String, kept: Path, browse: (URI) -> Unit): GitHub {
    val http = DesktopHttp()
    return GitHub(http, Connection(http, signIn, DesktopPages(browse), DesktopRandomness, SystemCredentials("$APP_NAME GitHub", signIn))) {
        FolderCopy(kept.resolve("github"), it)
    }
}

/** The working copy of the repository [name] in a directory of its own in [folder], and the files read of it, each by its content's name. */
internal class FolderCopy(folder: Path, name: String) : KeptCopy {
    private val own = folder.resolve(name)
    private val file = own.resolve("copy.json")

    override suspend fun copy(): WorkingCopy? = readOrNull(file)?.let { Json.decodeFromString(it.decodeToString()) }

    override suspend fun keep(copy: WorkingCopy) = write(file, Json.encodeToString(copy).encodeToByteArray())

    override suspend fun content(blob: String): ByteArray? = readOrNull(contentOf(blob))

    override suspend fun keep(blob: String, content: ByteArray) = write(contentOf(blob), content)

    override suspend fun drop(blobs: Set<String>) = withContext(offWindowFiles) { blobs.forEach { Files.deleteIfExists(contentOf(it)) } }

    @OptIn(ExperimentalPathApi::class)
    override suspend fun forget() = withContext(offWindowFiles) { own.deleteRecursively() }

    private fun contentOf(blob: String): Path {
        require(blob.all(Char::isLetterOrDigit)) { "$blob names no content" }
        return own.resolve("contents").resolve(blob)
    }

    private suspend fun readOrNull(at: Path): ByteArray? = withContext(offWindowFiles) {
        try {
            at.readBytes()
        } catch (_: NoSuchFileException) {
            null
        }
    }

    private suspend fun write(at: Path, content: ByteArray) = withContext(offWindowFiles) {
        Files.createDirectories(at.parent)
        writeWhole(at, content)
    }
}
