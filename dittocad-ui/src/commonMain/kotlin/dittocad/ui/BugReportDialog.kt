package dittocad.ui

import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.AnswerRow
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.DialogFrame
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.Keycaps
import com.isycat.compose.ditto.ScrollColumn
import com.isycat.compose.ditto.TextArea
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
    val markup = draft.markup
    val escape = { if (markup == null || !endEscape(markup, pictureFocus)) reporting.cancel() }
    // Every key goes to the dialog while it is open: the markup's own commands take theirs, Escape steps back as below.
    WindowDialog(escape, keys) {
        BoxWithConstraints {
            // The picture takes what the window leaves, so the bar, the picture and the description all show without scrolling.
            val pictureHeight = (maxHeight - DIALOG_CHROME).coerceIn(MIN_PICTURE, MAX_PICTURE)
            DialogFrame(
                REPORT_TITLE,
                escape,
                // Enter types a new line in the description: Ctrl with it files the report.
                Modifier.width(WIDTH).testTag(BUG_REPORT_DIALOG)
                    .dialogKeys(LocalKeys.current, cancel = escape, confirm = { save() }, confirmWith = "Ctrl+"),
                heading = { IconButton(DittoIcons.Close, CANCEL, reporting::cancel) },
                foot = {
                    AnswerRow(SAVE_REPORT, save, onCancel = reporting::cancel, cancel = CANCEL, gap = 8.dp) {
                        Keycaps(listOf("Ctrl", "Enter"))
                    }
                },
            ) {
                ScrollColumn(Modifier.weight(1f, fill = false)) {
                    Column(Modifier.padding(horizontal = 24.dp)) {
                        // After the dialog has taken the keyboard, which its description then has.
                        LaunchedEffect(Unit) { focus.requestFocus() }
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
                            Spacer(Modifier.height(8.dp))
                            MarkupPicture(screenshot, markup, painter, reporting.style, pictureFocus, pictureHeight)
                            Row(Modifier.fillMaxWidth().heightIn(min = CAPTION_ROW), verticalAlignment = Alignment.CenterVertically) {
                                Caption(cropCaption(screenshot, markup.crop), Modifier.weight(1f).testTag(BUG_REPORT_CROP))
                                // Shown, not offered, while nothing is cropped, so nothing moves as a crop is made.
                                Button(
                                    Language.spoken.keepAllOfIt(),
                                    { markup.cropTo(null) },
                                    kind = ButtonKind.Text,
                                    enabled = markup.crop != null,
                                )
                            }
                        }
                        TextArea(
                            description,
                            { description = it },
                            Language.spoken.whatWentWrongAndWhatYou(),
                            Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(focus)
                                .typingField { it.hasFocus }.testTag(BUG_REPORT_DESCRIPTION),
                            placeholder = Language.spoken.whatWentWrongAndWhatYou(),
                            onDraft = { typed -> if (typed != null) description = typed },
                        )
                        Caption(
                            Language.spoken.savedInWithTheDocumentThe(reporting.folder),
                            Modifier.padding(top = 8.dp),
                        )
                    }
                }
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

/** Mark the bug report's dialog, its screenshot, what its crop keeps and its description. */
const val BUG_REPORT_DIALOG = "bug-report-dialog"
const val BUG_REPORT_SCREENSHOT = "bug-report-screenshot"
const val BUG_REPORT_CROP = "bug-report-crop"
const val BUG_REPORT_DESCRIPTION = "bug-report-description"

private val WIDTH = 960.dp
private val CAPTION_ROW = 36.dp

/** Everything in the dialog but its picture, with the dialog's margin; the picture's least and most height. */
private val DIALOG_CHROME = 440.dp
private val MIN_PICTURE = 160.dp
private val MAX_PICTURE = 520.dp

/** A pixelated square's side, in dp. */
private const val PIXEL_BLOCK = 8

private val SAVE_REPORT: String get() = Language.spoken.saveReport()
