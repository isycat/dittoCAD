package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import com.isycat.compose.components.outerShadow
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The bug report's dialog, over the window: the screenshot taken as it was asked for, cropped by dragging over it, and
 * what went wrong, typed at once. Ctrl+Enter or Save report files it; Escape, Cancel or the close button closes it.
 */
@Composable
fun BugReportDialog(reporting: BugReporting, draft: ReportDraft) {
    var description by remember { mutableStateOf("") }
    var crop by remember { mutableStateOf<Crop?>(null) }
    val save = { reporting.file(description, crop) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().background(colors.scrim.copy(alpha = SCRIM))
            .taps(Unit) {}
            // Enter types a new line in the description: Ctrl with it files the report.
            .dialogKeys(LocalKeys.current, cancel = { reporting.cancel() }, confirm = { save() }, confirmWith = "Ctrl+"),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = floatingColour(),
            modifier = Modifier.widthIn(
                max = WIDTH,
            ).padding(24.dp).testTag(BUG_REPORT_DIALOG).outerShadow(8.dp, MaterialTheme.shapes.medium),
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().height(TITLE_HEIGHT).padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        REPORT_TITLE,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    PanelButton(Icons.Outlined.Close, CANCEL, onClick = reporting::cancel)
                }
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
                    val screenshot = draft.screenshot
                    if (screenshot == null) {
                        Caption("No screenshot: ${draft.noScreenshot}")
                    } else {
                        Cropping(screenshot, crop) { crop = it }
                        Row(Modifier.fillMaxWidth().heightIn(min = CAPTION_ROW), verticalAlignment = Alignment.CenterVertically) {
                            Caption(cropCaption(screenshot, crop), Modifier.weight(1f).testTag(BUG_REPORT_CROP))
                            // Shown, not offered, while nothing is cropped, so nothing moves as a crop is made.
                            TextButton(onClick = { crop = null }, enabled = crop != null) { Text("Keep all of it") }
                        }
                    }
                    Field(
                        description,
                        { description = it },
                        Modifier.fillMaxWidth().heightIn(min = DESCRIPTION_HEIGHT).padding(top = 8.dp).focusRequester(focus)
                            .testTag(BUG_REPORT_DESCRIPTION),
                        singleLine = false,
                        placeholder = "What went wrong, and what you expected",
                    )
                    Caption(
                        "Saved in ${reporting.folder}, with the document, the app's version and what it logged this run",
                        Modifier.padding(top = 8.dp),
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        // Each button its word alone; the keys that do it in its tooltip (owner, 2026-11-20).
                        HoverTooltip(tooltip = { Tip(withKeys(CANCEL, "Escape")) }) {
                            OutlinedButton(onClick = reporting::cancel, modifier = Modifier.pointerTarget()) { Text(CANCEL) }
                        }
                        HoverTooltip(tooltip = { Tip(withKeys(SAVE_REPORT, "Ctrl+Enter")) }) {
                            Button(onClick = save, modifier = Modifier.pointerTarget().testTag(BUG_REPORT_SAVE)) { Text(SAVE_REPORT) }
                        }
                    }
                }
            }
        }
    }
}

/** What the crop keeps, in the screenshot's pixels, or how to crop where it keeps all of it. */
private fun cropCaption(screenshot: ImageBitmap, crop: Crop?): String = if (crop == null) {
    "Drag over the screenshot to crop it (${screenshot.width} × ${screenshot.height} px)"
} else {
    "Cropped to ${crop.width} × ${crop.height} px of ${screenshot.width} × ${screenshot.height}"
}

/**
 * [screenshot] drawn as large as fits, at most its own size, with what [crop] leaves out dimmed and its edge in the
 * accent; a drag across it crops to what it spans, [onCrop] told each step, and a click alone keeps all of it.
 */
@Composable
private fun Cropping(screenshot: ImageBitmap, crop: Crop?, onCrop: (Crop?) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val most = with(density) { Size(maxWidth.toPx(), PICTURE_HEIGHT.toPx()) }
        val scale = min(1f, min(most.width / screenshot.width, most.height / screenshot.height))
        val shown = IntSize((screenshot.width * scale).roundToInt(), (screenshot.height * scale).roundToInt())
        val accent = MaterialTheme.colorScheme.primary
        val dim = MaterialTheme.colorScheme.scrim.copy(alpha = OUTSIDE_CROP)
        fun pixel(at: Offset) = (at.x / scale).roundToInt() to (at.y / scale).roundToInt()
        // From where the button went down, while it is down, and the crop dragged out from it so far.
        val from = remember { arrayOfNulls<Pair<Int, Int>>(1) }
        val spanned = remember { arrayOfNulls<Crop>(1) }
        Canvas(
            Modifier.size(with(density) { shown.width.toDp() }, with(density) { shown.height.toDp() }).testTag(BUG_REPORT_SCREENSHOT)
                // From where the button went down, not where a drag is first told apart from a click.
                .pointerSteps(screenshot) { step ->
                    when (step.kind) {
                        StepKind.PRESS -> if (!step.consumed) {
                            from[0] = pixel(step.position)
                            spanned[0] = null
                            claim()
                        }
                        StepKind.MOVE -> from[0]?.let { start ->
                            spanned[0] = Crop.between(start, pixel(step.position), screenshot.width, screenshot.height)
                            spanned[0]?.let(onCrop)
                        }
                        StepKind.RELEASE -> from[0]?.let {
                            if (spanned[0] == null) onCrop(null)
                            from[0] = null
                        }
                        else -> Unit
                    }
                },
        ) {
            drawImage(screenshot, dstSize = shown, filterQuality = FilterQuality.Medium)
            crop ?: return@Canvas
            val left = crop.left * scale
            val top = crop.top * scale
            val right = crop.right * scale
            val bottom = crop.bottom * scale
            drawRect(dim, Offset.Zero, Size(size.width, top))
            drawRect(dim, Offset(0f, bottom), Size(size.width, size.height - bottom))
            drawRect(dim, Offset(0f, top), Size(left, bottom - top))
            drawRect(dim, Offset(right, top), Size(size.width - right, bottom - top))
            drawRect(accent, Offset(left, top), Size(right - left, bottom - top), style = Stroke(CROP_EDGE.toPx()))
        }
    }

/** What the dialog and its command are called. */
const val REPORT_TITLE = "Report a bug"

/** Mark the bug report's dialog, its screenshot, what its crop keeps, its description and its save button. */
const val BUG_REPORT_DIALOG = "bug-report-dialog"
const val BUG_REPORT_SCREENSHOT = "bug-report-screenshot"
const val BUG_REPORT_CROP = "bug-report-crop"
const val BUG_REPORT_DESCRIPTION = "bug-report-description"
const val BUG_REPORT_SAVE = "bug-report-save"

private val WIDTH = 1100.dp
private val PICTURE_HEIGHT = 520.dp
private val DESCRIPTION_HEIGHT = 96.dp
private val TITLE_HEIGHT = 30.dp
private val CAPTION_ROW = 36.dp
private val CROP_EDGE = 2.dp
private const val SCRIM = 0.4f
private const val OUTSIDE_CROP = 0.55f

private const val SAVE_REPORT = "Save report"
