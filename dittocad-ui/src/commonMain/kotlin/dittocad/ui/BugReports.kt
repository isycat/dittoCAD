package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import dittocad.model.document.DocumentFormat
import dittocad.model.document.PartId
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.assembliesHolding
import dittocad.model.evaluation.assembly
import kotlinx.coroutines.channels.Channel
import toolkit.appshell.keys.KeyRecording
import toolkit.appshell.keys.MarkupKeyBindings
import toolkit.bugs.BugFiler
import toolkit.bugs.BugFiling
import toolkit.bugs.BugSource
import toolkit.bugs.FeedbackDocument
import toolkit.ui.BugReporter
import toolkit.ui.LocalBugReporter
import toolkit.ui.MarkupKeys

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
    /** What was in front and what it held, a line each, as a report lists it. */
    val lines: List<String> get() = listOf("Showing: $tab", "Document: ${described()}") + state

    /** The document in front: its title, where it is kept and whether it has changes not saved. */
    private fun described(): String = documentTitle?.let { title ->
        val changes = if (unsaved) ", with changes not saved" else ""
        "$title (${documentPlace ?: "never saved"}$changes)"
    } ?: "none in front"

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

/** A failure the app reports itself: what it [description] says, and what the app held ([context]). */
class FailureReport(val description: String, val context: ReportContext)

/** What the platform does for bug reports: takes the window's own pixels, and writes reports where it keeps them. */
interface BugReportPlace {
    /** Where reports go unless the user chose elsewhere in Settings. */
    val defaultFolder: String

    /** Which build is running. */
    val version: String

    /** The window's own pixels as they are now, never the screen's; a failure saying why where it cannot take them. */
    suspend fun capture(): Result<ImageBitmap>

    /** What this run of the app wrote to its error log, null where there is none. */
    suspend fun logged(): String?

    /** Writes [report] in [folder] under the next number there, with the window as it is. */
    suspend fun write(report: FailureReport, folder: String)

    /** Keeps what the user files from the feedback card in the folder [folder] names, under the next number there. */
    fun filer(folder: () -> String): BugFiler
}

/**
 * Bug reports, filed from inside the app (F12 unless rebound) on the host's feedback card ([card]): what the app held and
 * logged goes with each, the document where the user ticks it, and one saved is kept, numbered, in [folder].
 */
class BugReporting(private val place: BugReportPlace, private val preferences: Preferences) {
    /** The feedback card of the window dittoCAD is in, while it is open. */
    var card: BugReporter? by mutableStateOf(null)
        internal set

    /** What the error log held as the card was last asked for. */
    private var logged: String? = null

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
        data object Card : Ask

        class Failure(val report: FailureReport) : Ask
    }

    /** The window's own pixels as they are now; fails saying why where it cannot take them. */
    suspend fun pixels(): ImageBitmap = place.capture().getOrThrow()

    /** Opens the feedback card on the window as it is; nothing while it is open. */
    fun start() {
        if (card?.takesKeys == false) asks.trySend(Ask.Card)
    }

    /** Has the card's reports come from [workspace] and be kept in [folder], until [release]. */
    internal fun serveCard(workspace: Workspace) {
        BugFiling.source = BugSource(
            app = PROGRAM,
            version = place.version,
            name = APP_NAME,
            reportsTo = APP_NAME,
            attachments = {
                listOfNotNull(STATE_NAME to ReportContext.of(workspace).lines.joinToString("\n"), logged?.let { ERRORS_NAME to it })
                    .associate { (name, text) -> name to text.encodeToByteArray() }
            },
            document = { workspace.document?.let(::documentOf) },
            project = { workspace.document?.title },
        )
        BugFiling.filer = place.filer { folder }
        MarkupKeys.installed = MarkupKeyBindings.of(workspace.keymap.keymap)
    }

    /** Leaves the feedback card with nothing to report. */
    internal fun release() {
        BugFiling.source = null
        BugFiling.filer = null
        MarkupKeys.installed = MarkupKeys.Defaults
    }

    /** [session]'s document as it stands when it is sent, written as a .dittocad file away from the window's thread. */
    private fun documentOf(session: Session) = FeedbackDocument {
        val document = session.saving()
        suspend { mapOf(DOCUMENT_NAME to DocumentFormat.encode(document).encodeToByteArray()) }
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
        asks.trySend(Ask.Failure(FailureReport(description, ReportContext.ofFailure(session, before, after))))
    }

    /** Does what is asked, in turn, until the composition that serves it goes; [told] says what could not be kept. */
    suspend fun serve(told: (Notice) -> Unit) {
        for (ask in asks) {
            when (ask) {
                Ask.Card -> {
                    logged = place.logged()
                    card?.start()
                }
                // Kept quietly, the failure itself being shown already; said only where it could not be kept.
                is Ask.Failure -> runCatching { place.write(ask.report, folder) }.onFailure {
                    val why = it.message ?: it::class.simpleName
                    told(Notice(Language.spoken.theFailureReportCouldNotBe(folder, why.toString()), failed = true))
                }
            }
        }
    }

    companion object {
        const val FOLDER = "reports.folder"

        /** The file a report keeps the document before a failing edit in. */
        const val BEFORE_NAME = "before.dittocad"

        /** The file a report keeps the document in front in. */
        const val DOCUMENT_NAME = "document.dittocad"

        /** The file what the app held goes with a report in, a line each. */
        const val STATE_NAME = "state.txt"

        /** The file what this run of the app logged goes with a report in. */
        const val ERRORS_NAME = "errors.log"

        /** dittoCAD as its reports name it. */
        private const val PROGRAM = "dittocad"
    }
}

/** Has the window's feedback card ([LocalBugReporter]) report dittoCAD, as [reporting] says, while [workspace] shows in it. */
@Composable
internal fun ServesCard(workspace: Workspace, reporting: BugReporting) {
    val card = LocalBugReporter.current
    DisposableEffect(workspace, card) {
        reporting.card = card
        reporting.serveCard(workspace)
        onDispose {
            reporting.card = null
            reporting.release()
        }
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

/** The words of the command that files a bug report. */
val REPORT_TITLE: String get() = Language.spoken.reportABug()

/** The command that files a bug report: F12 unless rebound, in the menu and the palette. */
object ReportCommands {
    const val REPORT_BUG = "app.report-bug"
    private val FILE: String get() = Language.spoken.file()

    val ALL: List<Command> get() = listOf(
        // A screenshot of the window and what it held, described and cropped, kept where the user chose.
        Command(REPORT_BUG, "$REPORT_TITLE…", FILE, Icons.Outlined.BugReport, available = { it.reporting != null }) { workspace ->
            workspace.reporting?.start()
        },
    )
}
