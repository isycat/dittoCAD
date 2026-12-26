package dittocad.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.code.units.Dimension
import dittocad.kernel.math.Vec2
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchText
import dittocad.model.evaluation.SolvedSketch
import dittocad.model.evaluation.loopPoints
import dittocad.model.evaluation.textProfiles

/** What a new text says until it is written over. */
val NEW_TEXT: String get() = Language.spoken.text()

/** How tall a new text's capitals are written. */
const val NEW_TEXT_HEIGHT = "5 mm"

/** What the text field of a picked text is tagged, for tests. */
const val TEXT_FIELD = "sketch-text"

/** The outlines of [text] as [solved] places it, each letter's loops as the points they run through (report 509). */
fun textOutlines(text: SketchText, solved: SolvedSketch): List<List<Vec2>> {
    val place = solved.geometry.texts[text.id] ?: return emptyList()
    return textProfiles(text.text, place).flatMap { profile -> (listOf(profile.outer) + profile.holes).map(::loopPoints) }
}

/** [this] sketch with a text written from the point [placed]; returns the sketch and the text's id. */
fun SketchDefinition.withText(placed: Placed, height: String): Pair<SketchDefinition, String> {
    val (withAnchor, anchor) = pointAt(placed)
    return withAnchor.addingText(anchor, NEW_TEXT, height)
}

/** The text of [this] sketch with [id], or null. */
fun SketchDefinition.textOf(id: String): SketchText? = textsById[id]

/**
 * A picked text in the inspector: what it says, its capitals' height and its turn, and whether it is a thickness
 * profile whose letters bound regions to sweep, or a note only written on the sketch.
 */
@Composable
fun TextSection(session: Session, feature: FeatureId, text: SketchText) {
    val parameters = session.evaluation.parameters.inScope
    val edit = { change: (SketchText) -> SketchText ->
        session.editSketch(feature) { sketch -> sketch.copy(texts = sketch.texts.map { if (it.id == text.id) change(it) else it }) }
    }
    Heading(Language.spoken.text())
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        FieldLabel(Language.spoken.says())
        Field(text.text, { said -> edit { it.copy(text = said) } }, Modifier.weight(1f).testTag(TEXT_FIELD), singleLine = false)
    }
    NumberField(Language.spoken.height(), text.height, expressionCheck(parameters, Dimension.LENGTH), { height ->
        edit { it.copy(height = height) }
    })
    NumberField(Language.spoken.angle(), text.angle, expressionCheck(parameters, Dimension.ANGLE), { angle ->
        edit { it.copy(angle = angle) }
    })
    Choice(Language.spoken.use(), listOf(false, true), text.note, {
        if (it) Language.spoken.note() else Language.spoken.profile()
    }) { note -> edit { it.copy(note = note) } }
}
