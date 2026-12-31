package dittocad.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import dittocad.model.document.DocumentFormat
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import toolkit.bugs.BugFiler
import toolkit.bugs.BugMark
import toolkit.bugs.PixelArea
import toolkit.ui.MarkKind
import java.io.ByteArrayOutputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPOutputStream
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.readLines
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

/**
 * Bug reports kept in folders on this machine, one a report, numbered: `report-007` holds `report.md` (what the user
 * wrote and what the app held), `screenshot.png` (the part of the window they kept), `errors.log` (what this run of the
 * app wrote to its errors), the files they attached and, where they ticked it, `document.dittocad` (the document in
 * front as it was). A failure the app filed itself has `before.dittocad` and `history.yaml` too, the document before
 * the edit and the undo history. `report.md` is
 * written last, so a folder with it is whole. A document file the same, byte for byte, as one already kept, in this
 * report or another, is a link to that one, never a second copy on the disk: reports of one large model filed one
 * after another held the same 17 MB file over and over (6.8 GB in 188 reports, 2026-12-02). The documents of failures the
 * app filed itself are kept up to a [limit]; nothing the user filed is ever removed. The window's pixels are taken by [take], off the window's thread; [version] says which
 * build is running, and [errors] is the app's error log. Both run in [io]: the IO threads, or a test's own thread, so
 * a test knows they are done once its interface is idle.
 */
class ReportFolders(
    override val defaultFolder: String,
    override val version: String,
    private val errors: Path?,
    private val io: CoroutineContext = offWindowFiles,
    private val limit: OwnReportLimit = OwnReportLimit(),
    private val take: () -> Result<ImageBitmap>,
) : KeptReportPlace {
    override suspend fun capture(): Result<ImageBitmap> = withContext(io) { take() }

    override suspend fun logged(): String? = withContext(io) {
        errors?.takeIf(Files::exists)?.let { log ->
            runCatching { thisRun(log) }.getOrElse { "The error log could not be read: ${whyOf(it)}" }
        }
    }

    override suspend fun write(report: FailureReport, folder: String) {
        val screenshot = capture()
        val logged = logged()
        val history = report.context.history
        withContext(io) {
            val documents = mapOf(DOCUMENT to report.context.document, BEFORE to report.context.before)
                .mapNotNull { (name, document) ->
                    document?.let { Part(name, packs = true) { DocumentFormat.encode(it).encodeToByteArray() } }
                }
            kept(
                folder,
                report.description,
                listOf(BY_ITSELF) + report.context.lines + listOfNotNull(
                    screenshot.exceptionOrNull()?.let { "No screenshot: ${whyOf(it)}" },
                    report.context.before?.let { "Before the edit: $BEFORE; open it and make the edit to $DOCUMENT to replay it" },
                    history?.let { "Undo and redo history, as a recovery keeps it: $HISTORY" },
                ),
                documents + listOfNotNull(
                    screenshot.getOrNull()?.let { Part(SCREENSHOT) { png(Image.makeFromBitmap(it.asSkiaBitmap()), null) } },
                    history?.let { Part(HISTORY, packs = true) { it.text().encodeToByteArray() } },
                    logged?.let { Part(ERRORS) { it.encodeToByteArray() } },
                ),
            )
            limit.keep(Path.of(folder))
        }
    }

    /** What the user files is kept as the card hands it over, the picture without its marks cut to the part they kept too. */
    override fun filer(folder: () -> String) = BugFiler { description, source, window, crop, _, screenshot, original, marks, feedback ->
        val attached = source.attachments()
        val state = attached[BugReporting.STATE_NAME]?.decodeToString()?.lines().orEmpty()
        val part = if (crop == window) "the whole window" else "${crop.width} × ${crop.height} from (${crop.x}, ${crop.y})"
        // The window as it was, unmarked, beside the marked one; never where a mark hides something in it.
        val unmarked = original?.takeIf { marks.none { it.kind in HIDING } }
        kept(
            folder(),
            description.trim(),
            state + listOfNotNull(
                "Kind: ${feedback.type.label}",
                feedback.vibe?.let { "Vibe: ${it.label}" },
                "$SCREENSHOT: $part of the window's ${window.width} × ${window.height} pixels",
                markedUp(marks, unmarked != null),
            ),
            listOfNotNull(Part(SCREENSHOT) { screenshot }, unmarked?.let { Part(ORIGINAL) { png(Image.makeFromEncoded(it), crop) } }) +
                // The report's own file is never one the user attached under its name.
                (attached - BugReporting.STATE_NAME).map { (name, bytes) ->
                    Part(
                        if (name ==
                            REPORT
                        ) {
                            "attached-$name"
                        } else {
                            name
                        },
                    ) { bytes }
                },
        )
    }

    /** A file of a report: its [name] and its [bytes], made as it is written, packed where it is large and [packs]. */
    private class Part(val name: String, val packs: Boolean = false, val bytes: () -> ByteArray)

    /** Keeps a report of [description], [lines] and [parts] in [folder] under the next number there: where it is. */
    private fun kept(folder: String, description: String, lines: List<String>, parts: List<Part>): String {
        val root = Path.of(folder).also { Files.createDirectories(it) }
        val (number, place) = claim(root)
        // Each part kept on its own: one that cannot be written is named in the report, never takes the others with it.
        val packed = ArrayList<String>()
        val lost = parts.mapNotNull { part ->
            runCatching {
                val bytes = part.bytes()
                val large = part.packs && bytes.size > PACKED_OVER
                val name = if (large) (part.name + PACKED).also(packed::add) else part.name
                val file = place.resolve(name)
                val written = if (large) gzip(bytes) else bytes
                if (part.name in DOCUMENTS) keep(root, file, written) else file.writeBytes(written)
            }.exceptionOrNull()?.let { "${part.name}: ${whyOf(it)}" }
        }
        val listed = listOf("Filed: ${ZonedDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)}", "dittoCAD: $version") +
            lines + listOfNotNull(
                packed.takeIf { it.isNotEmpty() }?.joinToString(", ", "Packed with gzip: "),
                lost.takeIf { it.isNotEmpty() }?.joinToString("; ", "Not kept: "),
            )
        // Written whole and then put in place, so a folder with the report in it is whole.
        val writing = place.resolve("$REPORT.part")
        writing.writeText(
            listed.joinToString("\n", "# Bug report $number\n\n", "\n\n## What went wrong\n\n$description\n") { "- $it" },
        )
        Files.move(writing, place.resolve(REPORT), StandardCopyOption.ATOMIC_MOVE)
        return place.toString()
    }

    private fun whyOf(failure: Throwable): String = failure.message ?: failure::class.simpleName.orEmpty()

    /**
     * [bytes] kept at [file]: a link to a document file of [root]'s reports holding the same bytes where there is one, so
     * the disk holds them once, else written. Only files of the same size are read to compare.
     */
    internal fun keep(root: Path, file: Path, bytes: ByteArray) {
        val same = root.listDirectoryEntries().filter { it.isDirectory() && NUMBERED.matches(it.name) }.asSequence()
            .flatMap { report -> DOCUMENTS.asSequence().flatMap { sequenceOf(report.resolve(it), report.resolve(it + PACKED)) } }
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
    private fun thisRun(log: Path): String {
        val lines = log.readLines()
        val started = lines.indexOfLast { it.startsWith(RUN_STARTED) }.coerceAtLeast(0)
        return lines.drop(started).takeLast(ERROR_LINES).joinToString("\n", postfix = "\n")
    }

    /** Where the marks were drawn in, and each of them; null where there are none. */
    private fun markedUp(marks: List<BugMark>, unmarkedToo: Boolean): String? {
        if (marks.isEmpty()) return null
        val unmarked = if (unmarkedToo) "; $ORIGINAL is it without them" else ""
        return "Marked up in $SCREENSHOT$unmarked: " + marks.joinToString("; ", transform = ::noteOf)
    }

    companion object {
        const val REPORT = "report.md"
        const val SCREENSHOT = "screenshot.png"
        const val ORIGINAL = "original.png"

        /** The marks that hide what is under them, so the unmarked picture is never kept beside them. */
        private val HIDING = setOf(MarkKind.PIXELATE.id, MarkKind.REDACT.id)
        const val DOCUMENT = BugReporting.DOCUMENT_NAME
        const val ERRORS = BugReporting.ERRORS_NAME
        const val BEFORE = BugReporting.BEFORE_NAME
        const val HISTORY = "history.yaml"
        private val DOCUMENTS = setOf(DOCUMENT, BEFORE)

        /** What a file packed with gzip has after its name. */
        const val PACKED = ".gz"

        /**
         * The bytes past which a document or history in a report the app filed itself is packed: each holds the text of
         * every file imported, so a report of one large STEP file took 110 to 150 MB.
         */
        private const val PACKED_OVER = 1024 * 1024

        /** The line of a report the app filed itself, which no report a person wrote has. */
        const val BY_ITSELF = "Filed by: dittoCAD itself"

        /** The line the app's error log starts each run with. */
        const val RUN_STARTED = "--- dittoCAD started"
        private const val ERROR_LINES = 400
        private const val NAME = "report-%03d"
        internal val NUMBERED = Regex("report-(\\d+)")
    }
}

/** What [mark] is and where, in the window's pixels, as a report lists it. */
private fun noteOf(mark: BugMark): String {
    val area = "${mark.area.width} × ${mark.area.height} at (${mark.area.x}, ${mark.area.y})"
    return "${mark.kind} $area" + mark.text?.let { " \"$it\"" }.orEmpty()
}

private fun gzip(bytes: ByteArray): ByteArray =
    ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

/** [image] as a PNG file, cut to [crop] where it is cropped; [image] is closed. */
private fun png(image: Image, crop: PixelArea?): ByteArray = image.use { whole ->
    val part = crop ?: PixelArea(0, 0, whole.width, whole.height)
    Surface.makeRasterN32Premul(part.width, part.height).use { surface ->
        val from = Rect.makeXYWH(part.x.toFloat(), part.y.toFloat(), part.width.toFloat(), part.height.toFloat())
        surface.canvas.drawImageRect(whole, from, Rect.makeWH(part.width.toFloat(), part.height.toFloat()))
        surface.makeImageSnapshot().use { checkNotNull(it.encodeToData(EncodedImageFormat.PNG)).bytes }
    }
}
