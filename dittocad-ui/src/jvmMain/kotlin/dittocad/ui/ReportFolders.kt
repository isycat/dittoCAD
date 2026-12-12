package dittocad.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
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
import kotlin.io.path.readBytes
import kotlin.io.path.readLines
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.math.roundToInt

/**
 * Bug reports kept in folders on this machine, one a report, numbered: `report-007` holds `report.md` (what the user
 * wrote and what the app held), `screenshot.png` (the part of the window they kept), `document.dittocad` (the document
 * in front as it was; for a failure the app filed itself, `before.dittocad` and `history.yaml` too, the document
 * before the edit and the undo history) and `errors.log` (what this run of the app wrote to its errors). `report.md` is
 * written last, so a folder with it is whole. A document file the same, byte for byte, as one already kept, in this
 * report or another, is a link to that one, never a second copy on the disk: reports of one large model filed one
 * after another held the same 17 MB file over and over (6.8 GB in 188 reports, 2026-12-02). The window's pixels are taken by [take], off the window's thread; [version] says which
 * build is running, and [errors] is the app's error log. Both run in [io]: the IO threads, or a test's own thread, so
 * a test knows they are done once its interface is idle.
 */
class ReportFolders(
    override val defaultFolder: String,
    private val version: String,
    private val errors: Path?,
    private val io: CoroutineContext = offWindowFiles,
    private val take: () -> Result<ImageBitmap>,
) : BugReportPlace {
    override suspend fun capture(): Result<ImageBitmap> = withContext(io) { take() }

    override suspend fun write(report: BugReport, folder: String): FiledReport = withContext(io) {
        val root = Path.of(folder).also { Files.createDirectories(it) }
        val (number, place) = claim(root)
        val draft = report.draft
        // Each part kept on its own: one that cannot be written is named in the report, never takes the others with it.
        val shot = draft.screenshot?.let { image ->
            image to tried(SCREENSHOT) {
                place.resolve(SCREENSHOT).writeBytes(png(report.marked ?: image, report.crop))
                // The window as it was, unmarked, beside the marked one; never where a mark hides something in it.
                if (report.marked != null && report.marks.none { it.kind in HIDING }) {
                    place.resolve(ORIGINAL).writeBytes(png(image, report.crop))
                }
            }
        }
        val document = draft.context.document?.let { keptAs(root, place, DOCUMENT, it) }
        val before = draft.context.before?.let { keptAs(root, place, BEFORE, it) }
        val history = draft.context.history?.let { tried(HISTORY) { place.resolve(HISTORY).writeText(it.text()) } }
        val logged = errors?.takeIf(Files::exists)?.let { log ->
            runCatching {
                thisRun(log).also { lines -> place.resolve(ERRORS).writeText(lines.joinToString("\n", postfix = "\n")) }
            }
        }
        val lost = listOfNotNull(shot?.second, document, before, history, logged?.exceptionOrNull()?.let { "$ERRORS: ${whyOf(it)}" })
        val screenshot = shot?.takeIf { it.second == null }?.first
        // Written whole and then put in place, so a folder with the report in it is whole.
        val writing = place.resolve("$REPORT.part")
        writing.writeText(text(number, report, screenshot, logged?.getOrNull(), lost))
        Files.move(writing, place.resolve(REPORT), StandardCopyOption.ATOMIC_MOVE)
        FiledReport(number, place.toString())
    }

    /** Null where [write] wrote the part [name], else that part and why it could not be written. */
    private fun tried(name: String, write: () -> Unit): String? = runCatching(write).exceptionOrNull()?.let { "$name: ${whyOf(it)}" }

    /** [document] kept as file [name] of report folder [place] in [root] ([keep]): null, or why it could not be. */
    private fun keptAs(root: Path, place: Path, name: String, document: Document): String? =
        tried(name) { keep(root, place.resolve(name), DocumentFormat.encode(document).encodeToByteArray()) }

    private fun whyOf(failure: Throwable): String = failure.message ?: failure::class.simpleName.orEmpty()

    /**
     * [bytes] kept at [file]: a link to a document file of [root]'s reports holding the same bytes where there is one, so
     * the disk holds them once, else written. Only files of the same size are read to compare.
     */
    internal fun keep(root: Path, file: Path, bytes: ByteArray) {
        val same = root.listDirectoryEntries().filter { it.isDirectory() && NUMBERED.matches(it.name) }.asSequence()
            .flatMap { report -> sequenceOf(report.resolve(DOCUMENT), report.resolve(BEFORE)) }
            .filter { it != file && Files.isRegularFile(it) && Files.size(it) == bytes.size.toLong() }
            .firstOrNull { it.readBytes().contentEquals(bytes) }
        if (same == null || runCatching { Files.createLink(file, same) }.isFailure) file.writeBytes(bytes)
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

    private fun text(number: Int, report: BugReport, screenshot: ImageBitmap?, logged: List<String>?, lost: List<String>): String {
        val context = report.draft.context
        val kept = screenshot?.let { image ->
            val crop = report.crop ?: Crop.whole(image.width, image.height)
            val part = if (report.crop == null) "the whole window" else "${crop.width} × ${crop.height} from (${crop.left}, ${crop.top})"
            "$SCREENSHOT: $part of the window's ${image.width} × ${image.height} pixels"
        } ?: "No screenshot: ${report.draft.noScreenshot ?: lost.firstOrNull { it.startsWith(SCREENSHOT) }}"
        return buildString {
            appendLine("# Bug report $number")
            appendLine()
            appendLine("- Filed: ${ZonedDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)}")
            appendLine("- dittoCAD: $version")
            appendLine("- Showing: ${context.tab}")
            appendLine("- Document: ${documentOf(context)}")
            context.state.forEach { appendLine("- $it") }
            appendLine("- $kept")
            markedUp(report.marks)?.let { appendLine("- $it") }
            appendLine("- Errors: ${logged?.let { "${it.size} lines of this run in $ERRORS" } ?: "no error log"}")
            context.before?.let { appendLine("- Before the edit: $BEFORE; open it and make the edit to $DOCUMENT to replay it") }
            context.history?.let { appendLine("- Undo and redo history, as a recovery keeps it: $HISTORY") }
            if (lost.isNotEmpty()) appendLine("- Not kept: ${lost.joinToString("; ")}")
            appendLine()
            appendLine("## What went wrong")
            appendLine()
            appendLine(report.description.ifEmpty { "(nothing written)" })
        }
    }

    /** The document in front as the report was made: its title, where it is kept and whether it has changes not saved. */
    private fun documentOf(context: ReportContext): String = context.documentTitle?.let { title ->
        val where = context.documentPlace ?: "never saved"
        val changes = if (context.unsaved) ", with changes not saved" else ""
        "$title ($where$changes); as it was in $DOCUMENT"
    } ?: "none in front"

    /** Where the marks were drawn in, and each of them; null where there are none. */
    private fun markedUp(marks: List<Mark>): String? {
        if (marks.isEmpty()) return null
        val unmarked = if (marks.any { it.kind in HIDING }) "" else "; $ORIGINAL is it without them"
        return "Marked up in $SCREENSHOT$unmarked: " + marks.joinToString("; ", transform = ::noteOf)
    }

    companion object {
        const val REPORT = "report.md"
        const val SCREENSHOT = "screenshot.png"
        const val ORIGINAL = "original.png"

        /** The marks that hide what is under them, so the unmarked picture is never kept beside them. */
        private val HIDING = setOf(MarkKind.PIXELATE, MarkKind.REDACT)
        const val DOCUMENT = "document.dittocad"
        const val ERRORS = "errors.log"
        const val BEFORE = BugReporting.BEFORE_NAME
        const val HISTORY = "history.yaml"

        /** The line the app's error log starts each run with. */
        const val RUN_STARTED = "--- dittoCAD started"
        private const val ERROR_LINES = 400
        private const val NAME = "report-%03d"
        private val NUMBERED = Regex("report-(\\d+)")
    }
}

/** What [mark] is and where, in the window's pixels, as a report lists it. */
private fun noteOf(mark: Mark): String {
    val b = mark.bounds
    val area = "${b.width.roundToInt()} × ${b.height.roundToInt()} at (${b.left.roundToInt()}, ${b.top.roundToInt()})"
    return mark.kind.title.lowercase() + " " + area + ((mark as? TextMark)?.let { " \"${it.text}\"" }.orEmpty())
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
