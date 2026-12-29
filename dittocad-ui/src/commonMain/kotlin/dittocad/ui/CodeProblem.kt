package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.Tooltip
import dittocad.code.Span
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.SourceEdit
import kotlin.math.roundToInt

/**
 * A problem found running [source], shown where it is in the code (regression case 605): [span] underlined, what [says]
 * and how to fix it in a tooltip on a mark at the end of its line, and the [edit] that fixes it, where one is known,
 * offered from a bulb beside it or with Alt+Enter.
 */
class CodeProblem(val source: String, val span: Span, val says: String, val edit: SourceEdit?)

/** [problem] of the code [source] as the editor shows it; null where it says nothing of where in the code it is. */
fun codeProblemOf(problem: Problem, source: String): CodeProblem? = problem.source?.let { span ->
    CodeProblem(
        source,
        span,
        listOfNotNull(
            FailureWords.said(problem.message),
            problem.remedy?.let {
                Language.spoken.toFixIt(FailureWords.said(it))
            },
        ).joinToString(". "),
        problem.edit,
    )
}

/** Marks the mark of a problem in the code. */
const val CODE_PROBLEM = "code-problem"

/** Marks the fix offered at a problem in the code. */
const val CODE_FIX = "code-fix"

/** Underlines [span] of the text [layout] lays out, in [colour], a line under each row it covers. */
internal fun DrawScope.drawProblemLine(layout: TextLayoutResult, span: Span, colour: Color) {
    val length = layout.layoutInput.text.length
    val start = span.start.coerceIn(0, length)
    val end = span.end.coerceIn(start, length)
    val thickness = UNDERLINE.toPx()
    for (row in layout.getLineForOffset(start)..layout.getLineForOffset(end)) {
        val from = maxOf(start, layout.getLineStart(row))
        val to = minOf(end, layout.getLineEnd(row, visibleEnd = true))
        if (to <= from) continue
        val y = layout.getLineBottom(row) - thickness
        drawLine(colour, Offset(layout.getHorizontalPosition(from, true), y), Offset(layout.getHorizontalPosition(to, true), y), thickness)
    }
}

/** The mark at the end of [problem]'s last line in the code [layout] lays out, with a bulb where something mends it, which [offers] says. */
@Composable
internal fun ProblemMark(problem: CodeProblem, layout: TextLayoutResult, offers: () -> Unit) {
    val length = layout.layoutInput.text.length
    val row = layout.getLineForOffset(problem.span.end.coerceIn(0, length))
    val at = IntOffset(layout.getLineRight(row).roundToInt(), layout.getLineTop(row).roundToInt())
    Row(Modifier.offset { at }.padding(start = MARK_GAP), verticalAlignment = Alignment.CenterVertically) {
        if (problem.edit != null) {
            val shows = Language.spoken.showIntentions()
            Tooltip(shows, keys = listOf("Alt", "Enter")) {
                Icon(
                    Icons.Outlined.Lightbulb,
                    shows,
                    Modifier.padding(end = MARK_GAP).testTag(CODE_FIX).clickable(onClick = offers),
                    size = MARK,
                    tint = Ditto.colors.onSurfaceVariant,
                )
            }
        }
        Tooltip(problem.says) {
            Icon(
                Icons.Outlined.ErrorOutline,
                problem.says,
                Modifier.testTag(CODE_PROBLEM),
                size = MARK,
                tint = Ditto.colors.error,
            )
        }
    }
}

private val UNDERLINE = 1.5.dp
private val MARK = 14.dp
private val MARK_GAP = 4.dp
