package dittocad.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import dittocad.model.document.DocumentFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readLines
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

/**
 * Bug reports kept in folders on this machine, one a report, numbered: `report-007` holds `report.md` (what the user
 * wrote and what the app held), `screenshot.png` (the part of the window they kept), `document.dittocad` (the document
 * in front as it was; for a failure the app filed itself, `before.dittocad` and `history.json` too, the document
 * before the edit and the undo history) and `errors.log` (what this run of the app wrote to its errors). `report.md` is
 * written last, so a folder with it is whole. The window's pixels are taken by [take], off the window's thread; [version] says which
 * build is running, and [errors] is the app's error log. Both run in [io]: the IO threads, or a test's own thread, so
 * a test knows they are done once its interface is idle.
 */
class ReportFolders(
    override val defaultFolder: String,
    private val version: String,
    private val errors: Path?,
    private val io: CoroutineContext = Dispatchers.IO,
    private val take: () -> Result<ImageBitmap>,
) : BugReportPlace {
    override suspend fun capture(): Result<ImageBitmap> = withContext(io) { take() }

    override suspend fun write(report: BugReport, folder: String): FiledReport = withContext(io) {
        val root = Path.of(folder).also { Files.createDirectories(it) }
        val (number, place) = claim(root)
        val draft = report.draft
        val screenshot = draft.screenshot?.let { image ->
            place.resolve(SCREENSHOT).writeBytes(png(image, report.crop))
            image
        }
        draft.context.document?.let { place.resolve(DOCUMENT).writeText(DocumentFormat.encode(it)) }
        draft.context.before?.let { place.resolve(BEFORE).writeText(DocumentFormat.encode(it)) }
        draft.context.history?.let { place.resolve(HISTORY).writeText(it.text()) }
        val logged = errors?.takeIf(Files::exists)?.let(::thisRun)?.also { lines ->
            place.resolve(ERRORS).writeText(lines.joinToString("\n", postfix = "\n"))
        }
        // Written whole and then put in place, so a folder with the report in it is whole.
        val writing = place.resolve("$REPORT.part")
        writing.writeText(text(number, report, screenshot, logged))
        Files.move(writing, place.resolve(REPORT), StandardCopyOption.ATOMIC_MOVE)
        FiledReport(number, place.toString())
    }

    /** The next number in [root] and its folder, made there, as no other report has it. */
    private fun claim(root: Path): Pair<Int, Path> {
        val taken = root.listDirectoryEntries().filter { it.isDirectory() }
            .mapNotNull { NUMBERED.matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
        return generateSequence(taken + 1) { it + 1 }.firstNotNullOf { number ->
            val place = root.resolve(NAME.format(number))
            try {
                number to Files.createDirectory(place)
            } catch (_: FileAlreadyExistsException) {
                null
            }
        }
    }

    /** What the error log holds of this run: from the line it started with, at most [ERROR_LINES] lines from its end. */
    private fun thisRun(log: Path): List<String> {
        val lines = log.readLines()
        val started = lines.indexOfLast { it.startsWith(RUN_STARTED) }.coerceAtLeast(0)
        return lines.drop(started).takeLast(ERROR_LINES)
    }

    private fun text(number: Int, report: BugReport, screenshot: ImageBitmap?, logged: List<String>?): String {
        val context = report.draft.context
        val kept = screenshot?.let { image ->
            val crop = report.crop ?: Crop.whole(image.width, image.height)
            val part = if (report.crop == null) "the whole window" else "${crop.width} × ${crop.height} from (${crop.left}, ${crop.top})"
            "$SCREENSHOT: $part of the window's ${image.width} × ${image.height} pixels"
        } ?: "No screenshot: ${report.draft.noScreenshot}"
        val document = context.documentTitle?.let { title ->
            val where = context.documentPlace ?: "never saved"
            val changes = if (context.unsaved) ", with changes not saved" else ""
            "$title ($where$changes); as it was in $DOCUMENT"
        } ?: "none in front"
        return buildString {
            appendLine("# Bug report $number")
            appendLine()
            appendLine("- Filed: ${ZonedDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)}")
            appendLine("- dittoCAD: $version")
            appendLine("- Showing: ${context.tab}")
            appendLine("- Document: $document")
            context.state.forEach { appendLine("- $it") }
            appendLine("- $kept")
            appendLine("- Errors: ${logged?.let { "${it.size} lines of this run in $ERRORS" } ?: "no error log"}")
            context.before?.let { appendLine("- Before the edit: $BEFORE; open it and make the edit to $DOCUMENT to replay it") }
            context.history?.let { appendLine("- Undo and redo history, as a recovery keeps it: $HISTORY") }
            appendLine()
            appendLine("## What went wrong")
            appendLine()
            appendLine(report.description.ifEmpty { "(nothing written)" })
        }
    }

    companion object {
        const val REPORT = "report.md"
        const val SCREENSHOT = "screenshot.png"
        const val DOCUMENT = "document.dittocad"
        const val ERRORS = "errors.log"
        const val BEFORE = BugReporting.BEFORE_NAME
        const val HISTORY = "history.json"

        /** The line the app's error log starts each run with. */
        const val RUN_STARTED = "--- dittoCAD started"
        private const val ERROR_LINES = 400
        private const val NAME = "report-%03d"
        private val NUMBERED = Regex("report-(\\d+)")
    }
}

/** [image] as a PNG file, cut to [crop] where it is cropped. */
fun png(image: ImageBitmap, crop: Crop?): ByteArray {
    val part = crop ?: Crop.whole(image.width, image.height)
    val whole = Image.makeFromBitmap(image.asSkiaBitmap())
    return Surface.makeRasterN32Premul(part.width, part.height).use { surface ->
        val from = Rect.makeLTRB(part.left.toFloat(), part.top.toFloat(), part.right.toFloat(), part.bottom.toFloat())
        surface.canvas.drawImageRect(whole, from, Rect.makeWH(part.width.toFloat(), part.height.toFloat()))
        surface.makeImageSnapshot().use { checkNotNull(it.encodeToData(EncodedImageFormat.PNG)).bytes }
    }
}
