// Renders solids where they stand ([InPart]) for file manager preview thumbnails.
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.isycat.editormodule.extension.EditorDocument
import dittocad.render.Offscreen
import dittocad.render.ReadbackImage
import dittocad.ui.BoardEditor
import dittocad.ui.DesktopFiles
import dittocad.ui.FileForm
import dittocad.ui.PlacedFiles
import dittocad.ui.SavedFile
import dittocad.viewport.Backdrop
import dittocad.viewport.Camera
import dittocad.viewport.Framing
import dittocad.viewport.InPart
import dittocad.viewport.Look
import dittocad.viewport.ModelFrame
import dittocad.viewport.Rgb
import dittotrace.app.DesignDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.Executors
import kotlin.system.exitProcess

private val THUMBNAIL_BACKDROP = Rgb(26, 26, 36)
private val THUMBNAIL_EDGE_COLOR = Rgb(30, 32, 36)
private const val THUMBNAIL_EDGE_WIDTH = 1.5
private const val MIN_THUMB_SIZE = 64
private const val MAX_THUMB_SIZE = 512

/**
 * Per-user SHA-256 thumbnail cache, at most [MOST_KEPT] pictures: the one the native shell providers read on Linux
 * (`toolkit-thumbnailer`) and macOS (`DittoThumbnailProvider.appex`); on Windows dittoCAD's own, in `~/.dittocad`, for
 * its file dialogs, while Explorer's provider asks for its pictures with `--thumbnail`.
 */
object CadThumbnailCache {
    /** Per-user cache directory on [os]. */
    fun directory(
        os: String = System.getProperty("os.name").orEmpty(),
        env: (String) -> String? = System::getenv,
        userHome: String = System.getProperty("user.home"),
    ): Path = when {
        os.startsWith("Windows") -> appHome(false, userHome).resolve("cache").resolve("thumbnails")
        os.startsWith("Mac") -> Path.of(userHome, "Library", "Caches", "ditto", "thumbnails")
        else -> {
            val base = env("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }?.let(Path::of)
                ?: Path.of(userHome, ".cache")
            base.resolve("ditto").resolve("thumbnails")
        }
    }

    /** Normalizes [file] identically to the native shell providers on [os]. */
    fun canonicalKeyPath(file: Path, os: String = System.getProperty("os.name").orEmpty()): String {
        val real = runCatching { file.toRealPath() }.getOrElse { file.toAbsolutePath().normalize() }.toString()
        return if (os.startsWith("Windows")) {
            real.removePrefix("\\\\?\\").replace('/', '\\').lowercase()
        } else {
            real
        }
    }

    /** Lowercase SHA-256 hex key for `canonicalPath\nsizeBytes\nmtimeSeconds`. */
    fun key(canonicalPath: String, sizeBytes: Long, mtimeSeconds: Long): String {
        val payload = "$canonicalPath\n$sizeBytes\n$mtimeSeconds"
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** Deterministic cache PNG path for an existing [file], or null when absent. */
    fun entryFor(file: Path, cacheDir: Path = directory(), os: String = System.getProperty("os.name").orEmpty()): Path? {
        if (!Files.isRegularFile(file)) return null
        val size = Files.size(file)
        val mtime = Files.getLastModifiedTime(file).toInstant().epochSecond
        return cacheDir.resolve("${key(canonicalKeyPath(file, os), size, mtime)}.png")
    }

    /** Atomically writes [pngBytes] into the cache entry for [file]. */
    fun put(file: Path, pngBytes: ByteArray, cacheDir: Path = directory(), os: String = System.getProperty("os.name").orEmpty()): Path? {
        val target = entryFor(file, cacheDir, os) ?: return null
        Files.createDirectories(cacheDir)
        val tmp = Files.createTempFile(cacheDir, "dittocad-thumb-", ".tmp")
        try {
            Files.write(tmp, pngBytes)
            val moved = runCatching {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
            if (moved.isFailure) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
        if (os.startsWith("Windows")) prune(cacheDir)
        return target
    }

    /** Removes the oldest of dittoCAD's own pictures past [most]; a folder other programs share is theirs to keep in bounds. */
    internal fun prune(cacheDir: Path, most: Int = MOST_KEPT) {
        val kept = Files.list(cacheDir).use { files -> files.filter { it.toString().endsWith(".png") }.toList() }
        if (kept.size <= most) return
        kept.map { it to runCatching { Files.getLastModifiedTime(it).toMillis() }.getOrDefault(0L) }
            .sortedByDescending { it.second }.drop(most).forEach { (picture, _) -> runCatching { Files.deleteIfExists(picture) } }
    }

    private const val MOST_KEPT = 1000
}

/** Renders a clean square 3D model preview PNG for [inputFile] at [size]×[size] pixels, or null if it has no bodies. */
fun renderModelThumbnailPng(inputFile: Path, size: Int = Launch.DEFAULT_THUMBNAIL_SIZE): ByteArray? {
    val px = size.coerceIn(MIN_THUMB_SIZE, MAX_THUMB_SIZE)
    Offscreen.start()
    val scene = openedWorkspace(listOf(inputFile.toAbsolutePath().toString())).front?.scene ?: return null
    if (scene.bodies.isEmpty()) return null
    val bounds = scene.bodies.map { it.body.bounds }.reduce { a, b -> a.union(b) }
    val camera = Camera.framing(bounds)
    val look = Look(List(scene.faceCount + 1) { null }, THUMBNAIL_EDGE_COLOR, THUMBNAIL_EDGE_WIDTH)
    val frame = ModelFrame(scene, emptyList(), look, Framing(camera, px, px), Backdrop(THUMBNAIL_BACKDROP, null), emptyList())
    val image = ReadbackImage().pictureOf(frame)
    return image.encodeToData(EncodedImageFormat.PNG)?.bytes
}

/**
 * `--thumbnail <input> <output.png> [size]`: opens [request.input] headlessly, renders a clean square 3D preview PNG
 * without UI chrome, writes it to [request.output] (and warms [CadThumbnailCache]), and exits 0 on success or 1 on
 * empty/unreadable input so the file manager falls back to the light folded-page document icon.
 */
fun writeThumbnail(request: Launch.Thumbnail): Nothing {
    val code = try {
        val input = Path.of(request.input)
        val png = renderModelThumbnailPng(input, request.size)
        if (png == null) {
            1
        } else {
            val out = Path.of(request.output).toAbsolutePath()
            out.parent?.let { Files.createDirectories(it) }
            Files.write(out, png)
            runCatching { CadThumbnailCache.put(input, png) }
            0
        }
    } catch (failed: IOException) {
        System.err.println("thumbnail failed: ${failed.message ?: failed::class.simpleName}")
        1
    } catch (failed: IllegalStateException) {
        System.err.println("thumbnail failed: ${failed.message ?: failed::class.simpleName}")
        1
    } catch (failed: LinkageError) {
        System.err.println("thumbnail failed: ${failed.message ?: failed::class.simpleName}")
        1
    }
    exitProcess(code)
}

/**
 * Wraps [DesktopFiles] so every saved `.dittocad`, `.step`, `.stp`, or `.stepx` file asynchronously warms
 * [CadThumbnailCache] in the background for instant Explorer/Finder/Nautilus thumbnails.
 */
internal class ThumbnailCachingFiles(private val delegate: DesktopFiles = DesktopFiles()) : PlacedFiles by delegate, BoardEditor {
    override val boards = TraceLinks()

    override fun showBoard(document: EditorDocument, board: String): Boolean = (document as? DesignDocument)?.showBoard(board) == true

    override fun changes(places: Set<String>) = boards.changes(delegate, places)

    override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? {
        val saved = delegate.write(bytes, name, place, form) ?: return null
        if (form in THUMBNAIL_FORMS) {
            val savedPath = Path.of(saved.place)
            THUMBNAIL_WARMER.execute {
                runCatching {
                    renderModelThumbnailPng(savedPath)?.let { png -> CadThumbnailCache.put(savedPath, png) }
                }
            }
        }
        return saved
    }

    override suspend fun picture(place: String): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            CadThumbnailCache.entryFor(Path.of(place))?.takeIf(Files::isRegularFile)
                ?.let { Image.makeFromEncoded(Files.readAllBytes(it)).toComposeImageBitmap() }
        }.getOrNull()
    }

    private companion object {
        val THUMBNAIL_FORMS = setOf(FileForm.PART, FileForm.STEP, FileForm.STEPX)
        val THUMBNAIL_WARMER = Executors.newSingleThreadExecutor { task ->
            Thread(task, "dittocad-thumbnail-cache").apply { isDaemon = true }
        }
    }
}
