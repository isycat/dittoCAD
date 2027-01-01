package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.utf16CodePoint
import dittocad.code.units.Dimension

/**
 * What [event] does to the length typed for the line before its end is placed: a digit, a point or a bracket opens its
 * field, Enter ends the line at the pointer at that length and applies, Escape stops typing; true where it did one.
 */
internal fun Session.scaleTyped(event: KeyEvent): Boolean {
    val tool = view.images.scaling?.takeIf { it.start != null && it.drawing && !event.isCtrlPressed && !event.isAltPressed } ?: return false
    val current = tool.typing?.current
    val typed = event.utf16CodePoint.takeIf { it > 0 }?.toChar()
    when {
        current == null -> if (typed?.startsLength() == true) typeScaleLength("$typed") else return false
        event.key == Key.Enter || event.key == Key.NumPadEnter ->
            tool.pointer?.takeIf { tool.typing?.ready == true }?.let { endScaleLine(it, applies = true) }
        event.key == Key.Escape || (event.key == Key.Backspace && current.isEmpty()) -> tool.typing = null
        else -> return false
    }
    return true
}

private fun Char.startsLength() = isDigit() || this in ".("

private fun Session.typeScaleLength(text: String) {
    // Read as a circle's radius is as it is drawn: one length alone, no second field.
    view.images.scaling?.typing = DrawingInput(SketchTool.CIRCLE, text, 0, evaluation.parameters.inScope)
}

/** The field the line's length is typed in before its end is placed. */
@Composable
internal fun ScaleLengthField(session: Session) {
    val tool = session.view.images.scaling ?: return
    val input = tool.typing ?: return
    TypedSizeField(input, Language.spoken.length(), session::typeScaleLength, session::scaleTyped) { tool.typing == null }
}

/** What Scale by dimension's panel shows: the image it scales, and the line's length once it is drawn. */
@Composable
internal fun ScaleLineRows(session: Session, tool: ImageScaleTool) {
    ReadRow(SCALING, session.nameOf(tool.image))
    val written = watched(session) { session.scaleLineLength().takeUnless { tool.drawing } } ?: return
    val values = parametersInScope(session)
    val check = neverNegative(expressionCheck(values, Dimension.LENGTH), values)
    NumberField(Language.spoken.length(), written, check, session::scaleLineTo)
}
