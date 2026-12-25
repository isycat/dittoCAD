package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import com.isycat.editormodule.frame.FrameWindows
import com.isycat.editormodule.frame.LayerWindows
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.assembliesHolding
import dittocad.model.evaluation.assembly
import kotlinx.coroutines.channels.Channel
import toolkit.appshell.keys.KeyRecording

/** A part of a screenshot, in its pixels, from [left] and [top] up to but not including [right] and [bottom]. */
data class Crop(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    companion object {
        /** The whole of a screenshot [width] by [height] pixels. */
        fun whole(width: Int, height: Int) = Crop(0, 0, width, height)

        /**
         * The part between two corners dragged across a screenshot [width] by [height] pixels, in either order, kept
         * within it; null where it is too small to show anything, as a click without a drag is.
         */
        fun between(from: Pair<Int, Int>, to: Pair<Int, Int>, width: Int, height: Int): Crop? {
            val (left, right) = listOf(from.first, to.first).map { it.coerceIn(0, width) }.sorted()
            val (top, bottom) = listOf(from.second, to.second).map { it.coerceIn(0, height) }.sorted()
            return Crop(left, top, right, bottom).takeIf { it.width >= LEAST_CROP && it.height >= LEAST_CROP }
        }
    }
}

/** The fewest pixels across and down a crop keeps: anything less is a click, not a drag. */
const val LEAST_CROP = 8

/** What the window showed and held when a bug report was asked for, taken before the report's dialog opens. */
class ReportDraft(
    /** The window's own pixels, or null where the platform cannot take them, with why in [noScreenshot]. */
    val screenshot: ImageBitmap?,
    val noScreenshot: String?,
    val context: ReportContext,
) {
    /** The marks drawn on the screenshot and the part of it kept, with their own undo history; null with no screenshot. */
    val markup: Markup? = screenshot?.let { Markup(it.width, it.height) }

    /** How the dialog draws the marks, made as it first shows (it lays text out as the window does); null until then. */
    internal var painter: MarkupPainter? = null
}

/** What a report says of the app as it was: what was in front and what was open, picked and showing. */
class ReportContext(
    val tab: String,
    val documentTitle: String?,
    val documentPlace: String?,
    val unsaved: Boolean,
    /** The document as it was, written as a .dittocad file is; null where no document was in front. */
    val document: Document?,
    val state: List<String>,
    /** For a failure the app reported itself: the document before the edit that made it fail; [document] is after it. */
    val before: Document? = null,
    /**
     * Every step undo and redo walk, and where the user was, as a recovery keeps them; for a replay of the edit. Written
     * as text where the report is written, never on the window's thread.
     */
    val history: RecoveryKept? = null,
) {
    companion object {
        /** What [workspace] shows and holds now. */
        fun of(workspace: Workspace): ReportContext {
            val session = workspace.document
            return ReportContext(
                tab = tabName(workspace.shown),
                documentTitle = session?.title,
                documentPlace = session?.place,
                unsaved = session?.dirty == true,
                document = session?.saving(),
                state = session?.let(::stateOf).orEmpty(),
            )
        }

        /** What [session] held as the edit from [before] to [after] made something fail. */
        fun ofFailure(session: Session, before: Document, after: Document): ReportContext = ReportContext(
            tab = "Document ${session.title}",
            documentTitle = session.title,
            documentPlace = session.place,
            unsaved = session.dirty,
            document = after,
            state = stateOf(session),
            before = before,
            history = session.recoveryKept(),
        )

        private fun tabName(tab: Tab): String = when (tab) {
            is Tab.Part -> "Document ${tab.session.title}"
            is Tab.Drawing -> Language.spoken.drawing()
            Tab.Start -> Language.spoken.startPage()
            is Tab.Reading -> "Reading ${tab.name}"
        }

        private fun stateOf(session: Session): List<String> {
            val view = session.view
            return listOfNotNull(
                "Part: ${session.part.name}",
                "Selection: ${view.selection}",
                view.editing?.let { Language.spoken.editingElement(session.part.element(it).name) },
                view.sketch.feature?.let { Language.spoken.sketchOpenTool(session.part.featureOrNull(it)?.name ?: it, view.sketch.tool) },
                view.operation?.let { Language.spoken.toolOpen(it) },
                "Problems: ${session.evaluation.problems.size}",
            ) + session.evaluation.problems.map { problem ->
                // All of what was found, the kernel's own working and its numbers too, which no failure shows the user.
                "Problem in ${problem.feature?.let { id -> session.part.featureOrNull(id)?.name } ?: "the part"}: ${problem.message}"
            } + session.evaluation.problems.mapNotNull { problem ->
                // What a fault of dittoCAD's own said, which no failure shows the user as the reason.
                problem.fault?.let { "Fault in ${problem.feature?.let { id -> session.part.featureOrNull(id)?.name } ?: "the part"}: $it" }
            }
        }
    }
}

/** A report as the user files it: what they wrote, and the part of the screenshot they kept. */
class BugReport(
    val description: String,
    val crop: Crop?,
    val draft: ReportDraft,
    /** The screenshot with the marks drawn on it, where any were: what the report's picture shows. */
    val marked: ImageBitmap? = null,
    /** The marks drawn, bottom first, for the report to list. */
    val marks: List<Mark> = emptyList(),
)

/** Where a report was written, and its number there. */
class FiledReport(val number: Int, val place: String)

/** What the platform does for bug reports: takes the window's own pixels, and writes reports where it keeps them. */
interface BugReportPlace {
    /** Where reports go unless the user chose elsewhere in Settings. */
    val defaultFolder: String

    /** The window's own pixels as they are now, never the screen's; null with the reason where it cannot take them. */
    suspend fun capture(): Result<ImageBitmap>

    /** Writes [report] in [folder] under the next number there. */
    suspend fun write(report: BugReport, folder: String): FiledReport
}

/**
 * Bug reports, filed from inside the app (report bug report command, F12 unless rebound): the window's own pixels are
 * taken first, then the dialog opens on them to crop and describe, and the report is written, numbered, in [folder]
 * with what the app held, for the threads working on dittoCAD to pick up.
 */
class BugReporting(private val place: BugReportPlace, private val preferences: Preferences) {
    /** The report being written, while its dialog is open. */
    var draft: ReportDraft? by mutableStateOf(null)
        private set

    /** Whether a report is being taken or written, while nothing else is asked. */
    var busy: Boolean by mutableStateOf(false)
        private set

    private var folderChosen: String? by mutableStateOf(preferences[FOLDER])

    /** Where reports are written. */
    val folder: String get() = folderChosen?.takeIf { it.isNotBlank() } ?: place.defaultFolder

    /** Writes reports in [chosen] from now on; blank goes back to the default. */
    fun choose(chosen: String) {
        folderChosen = chosen.trim().takeIf { it.isNotEmpty() && it != place.defaultFolder }
        preferences[FOLDER] = folderChosen
    }

    private val asks = Channel<Ask>(Channel.UNLIMITED)

    private sealed interface Ask {
        class Take(val context: ReportContext) : Ask

        class Write(val report: BugReport) : Ask

        class Failure(val description: String, val context: ReportContext) : Ask
    }

    /** Takes the window's pixels and what [workspace] holds now, then opens the dialog; nothing while one is open. */
    fun start(workspace: Workspace) {
        if (draft != null || busy) return
        busy = true
        asks.trySend(Ask.Take(ReportContext.of(workspace)))
    }

    /** The markup's tool, colour and width, kept from one report to the next. */
    val style = MarkupStyle()

    /**
     * Files the report open, as [description] says, with the part of its screenshot its markup keeps (all of it where
     * none) and the marks drawn on it, drawn into the picture here as the dialog drew them.
     */
    fun file(description: String) {
        val open = draft ?: return
        val markup = open.markup
        markup?.finishText()
        val marks = markup?.marks.orEmpty()
        val marked = open.painter?.takeIf { marks.isNotEmpty() }?.flatten(marks)
        draft = null
        busy = true
        asks.trySend(Ask.Write(BugReport(description.trim(), markup?.crop, open, marked, marks)))
    }

    /**
     * Keeps a report of the edit from [before] to [after] in [session], which made [problems] newly fail, with no dialog:
     * the window as it is, both documents and the history, so the failure can be replayed without asking anyone for it.
     */
    fun fileFailure(session: Session, before: Document, after: Document, problems: List<Pair<PartId, Problem>>) {
        val said = problems.joinToString("\n") { (part, problem) ->
            // Named in the part that failed, by its path through its assemblies, never in the part on screen (reports 95, 106).
            val failed = after.partsById[part]
            val path = after.assembliesHolding(part).reversed().map { after.assembly(it).name } + (failed?.name ?: part.value)
            val feature = problem.feature?.let { failed?.featureOrNull(it)?.name ?: it.value }
            val where = (path + listOfNotNull(feature)).joinToString(" / ")
            "- $where: ${problem.message}${problem.fault?.let { " (fault: $it)" }.orEmpty()}"
        }
        val description = "The app filed this itself: the edit from $BEFORE_NAME to the document made these newly fail.\n\n$said"
        asks.trySend(Ask.Failure(description, ReportContext.ofFailure(session, before, after)))
    }

    /** Closes the dialog, writing nothing. */
    fun cancel() {
        draft = null
    }

    /** Does what is asked, in turn, until the composition that serves it goes; [told] says how filing went. */
    suspend fun serve(told: (Notice) -> Unit) {
        for (ask in asks) {
            when (ask) {
                is Ask.Take -> {
                    val taken = place.capture()
                    draft = ReportDraft(taken.getOrNull(), taken.exceptionOrNull()?.let { it.message ?: "it failed" }, ask.context)
                }
                is Ask.Failure -> {
                    val taken = place.capture()
                    val draft = ReportDraft(taken.getOrNull(), taken.exceptionOrNull()?.let { it.message ?: "it failed" }, ask.context)
                    // Kept quietly, the failure itself being shown already; said only where it could not be kept.
                    runCatching { place.write(BugReport(ask.description, null, draft), folder) }.onFailure {
                        val why = it.message ?: it::class.simpleName
                        told(Notice(Language.spoken.theFailureReportCouldNotBe(folder, why.toString()), failed = true))
                    }
                }
                is Ask.Write -> told(
                    runCatching { place.write(ask.report, folder) }.fold(
                        { Notice(Language.spoken.bugReportSavedIn(it.number, it.place), failed = false) },
                        {
                            Notice(
                                Language.spoken.theBugReportCouldNotBe(folder, (it.message ?: it::class.simpleName).toString()),
                                failed = true,
                            )
                        },
                    ),
                )
            }
            if (ask !is Ask.Failure) busy = false
        }
    }

    companion object {
        const val FOLDER = "reports.folder"

        /** The file a report keeps the document before a failing edit in. */
        const val BEFORE_NAME = "before.dittocad"
    }
}

/**
 * Files a bug report where [event] presses the report command's keys, from anywhere in any window: whatever has the
 * keyboard, a field being typed in too, and over any dialog, since the report is of what is on screen and changes
 * nothing behind it (docs/ux-standards.md §10). A keys page recording a new key hears it instead. Whether it was taken.
 */
fun Workspace.reportKey(event: KeyEvent): Boolean {
    if (event.type != KeyEventType.KeyDown || KeyRecording.active) return false
    val keys = keysOf(event) ?: return false
    return keymap.commandFor(keys) == ReportCommands.REPORT_BUG && runCommand(ReportCommands.REPORT_BUG)
}

/**
 * The host's dialogs, Preferences, the keyboard shortcuts and the save prompt, as [shown] shows them, the report's keys
 * working in each as in the window under it ([reportKey]).
 */
class DittoWindows(private val workspace: Workspace, private val shown: FrameWindows = LayerWindows) : FrameWindows by shown {
    @Composable
    override fun Dialog(
        title: String,
        size: DpSize,
        titleColor: Color,
        resizable: Boolean,
        onClose: () -> Unit,
        onPreviewKey: (KeyEvent) -> Boolean,
        content: @Composable (Modifier) -> Unit,
    ) = shown.Dialog(title, size, titleColor, resizable, onClose, { workspace.reportKey(it) || onPreviewKey(it) }, content)
}

/** The command that files a bug report: F12 unless rebound, in the menu and the palette. */
object ReportCommands {
    const val REPORT_BUG = "app.report-bug"
    private val FILE: String get() = Language.spoken.file()

    val ALL: List<Command> get() = listOf(
        // A screenshot of the window and what it held, described and cropped, kept where the user chose.
        Command(REPORT_BUG, "$REPORT_TITLE…", FILE, Icons.Outlined.BugReport, available = { it.reporting != null }) { workspace ->
            workspace.reporting?.start(workspace)
        },
    )
}
