package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import com.isycat.compose.components.outerShadow
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The bug report's dialog, over the window: the screenshot taken as it was asked for, marked up and cropped with the
 * markup's tools over it (ported from moonshine's report), and what went wrong, typed at once. Ctrl+Enter or Save
 * report files it; Escape takes back a drag, then lets go of the mark picked, then closes it, as Cancel and the close
 * button do.
 */
@Composable
fun BugReportDialog(reporting: BugReporting, draft: ReportDraft, keys: (String) -> Boolean) {
    var description by remember { mutableStateOf("") }
    val save = { reporting.file(description) }
    val focus = remember { FocusRequester() }
    // The picture's keyboard focus, where the markup's keys are heard; it takes the keyboard back as a text mark ends.
    val pictureFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val colors = MaterialTheme.colorScheme
    val markup = draft.markup
    val escape = { if (markup == null || !endEscape(markup, pictureFocus)) reporting.cancel() }
    // Every key goes to the dialog while it is open: the markup's own commands take theirs, Escape steps back as below.
    ModalSurface(escape, keys)
    BoxWithConstraints(
        Modifier.fillMaxSize().background(colors.scrim.copy(alpha = SCRIM))
            .taps(Unit) {}
            // Enter types a new line in the description: Ctrl with it files the report.
            .dialogKeys(
                LocalKeys.current,
                cancel = escape,
                confirm = { save() },
                confirmWith = "Ctrl+",
            ),
        contentAlignment = Alignment.Center,
    ) {
        // The picture takes what the window leaves, so the bar, the picture and the description all show without scrolling.
        val pictureHeight = (maxHeight - DIALOG_CHROME).coerceIn(MIN_PICTURE, MAX_PICTURE)
        Surface(
            shape = MaterialTheme.shapes.medium,
            // Opaque, unlike a panel over the model: it may stand over Preferences, whose words would show through.
            color = floatingColour().compositeOver(colors.background),
            modifier = Modifier.widthIn(
                max = WIDTH,
            ).padding(24.dp).testTag(BUG_REPORT_DIALOG).outerShadow(8.dp, MaterialTheme.shapes.medium),
        ) {
            DialogFrame(
                REPORT_TITLE,
                close = reporting::cancel,
                closeTitle = CANCEL,
                buttons = {
                    // Each button its word alone; the keys that do it in its tooltip (owner, 2026-11-20).
                    HoverTooltip(tooltip = { Tip(withKeys(CANCEL, "Escape")) }) { DialogButton(CANCEL, reporting::cancel) }
                    HoverTooltip(tooltip = { Tip(withKeys(SAVE_REPORT, "Ctrl+Enter")) }) {
                        DialogButton(SAVE_REPORT, save, Modifier.testTag(BUG_REPORT_SAVE), primary = true)
                    }
                },
            ) {
                val screenshot = draft.screenshot
                if (screenshot == null || markup == null) {
                    Caption(Language.spoken.noScreenshot(draft.noScreenshot.toString()))
                } else {
                    val measurer = rememberTextMeasurer()
                    val density = LocalDensity.current
                    val painter = remember(draft) {
                        MarkupPainter(screenshot, measurer, (PIXEL_BLOCK * density.density).roundToInt().coerceAtLeast(4)).also {
                            draft.painter =
                                it
                        }
                    }
                    val keys = LocalKeys.current
                    MarkupBar(markup, reporting.style, painter, density.density, keys) { pictureFocus.requestFocus() }
                    MarkupPicture(screenshot, markup, painter, reporting.style, pictureFocus, pictureHeight)
                    Row(Modifier.fillMaxWidth().heightIn(min = CAPTION_ROW), verticalAlignment = Alignment.CenterVertically) {
                        Caption(cropCaption(screenshot, markup.crop), Modifier.weight(1f).testTag(BUG_REPORT_CROP))
                        // Shown, not offered, while nothing is cropped, so nothing moves as a crop is made.
                        TextButton(onClick = { markup.cropTo(null) }, enabled = markup.crop != null) { Text(Language.spoken.keepAllOfIt()) }
                    }
                }
                Field(
                    description,
                    { description = it },
                    Modifier.fillMaxWidth().heightIn(min = DESCRIPTION_HEIGHT).padding(top = 8.dp).focusRequester(focus)
                        .testTag(BUG_REPORT_DESCRIPTION),
                    singleLine = false,
                    placeholder = Language.spoken.whatWentWrongAndWhatYou(),
                )
                Caption(
                    Language.spoken.savedInWithTheDocumentThe(reporting.folder),
                    Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/** What the crop keeps, in the screenshot's pixels, or how to crop where it keeps all of it. */
private fun cropCaption(screenshot: ImageBitmap, crop: Crop?): String = if (crop == null) {
    Language.spoken.theWholeWindowPx(screenshot.width, screenshot.height)
} else {
    Language.spoken.croppedToPxOf(crop.width, crop.height, screenshot.width, screenshot.height)
}

/** What the dialog and its command are called. */
val REPORT_TITLE: String get() = Language.spoken.reportABug()

/** Mark the bug report's dialog, its screenshot, what its crop keeps, its description and its save button. */
const val BUG_REPORT_DIALOG = "bug-report-dialog"
const val BUG_REPORT_SCREENSHOT = "bug-report-screenshot"
const val BUG_REPORT_CROP = "bug-report-crop"
const val BUG_REPORT_DESCRIPTION = "bug-report-description"
const val BUG_REPORT_SAVE = "bug-report-save"

private val WIDTH = 1100.dp
private val DESCRIPTION_HEIGHT = 96.dp
private val CAPTION_ROW = 36.dp

/** Everything in the dialog but its picture, with the dialog's margin; the picture's least and most height. */
private val DIALOG_CHROME = 440.dp
private val MIN_PICTURE = 160.dp
private val MAX_PICTURE = 520.dp
private const val SCRIM = 0.4f

/** A pixelated square's side, in dp. */
private const val PIXEL_BLOCK = 8

private val SAVE_REPORT: String get() = Language.spoken.saveReport()
