package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchFeature

/** Marks a code feature's slot for each sketch input, followed by the input's name. */
const val SKETCH_INPUT = "sketch-input"

/**
 * The sketches [feature]'s code extrudes, each sketch input it declares a slot: the sketch bound to it, or none yet, and
 * the part's sketches to bind it to, so the sketch stays drawn in the window and the code follows it.
 */
@Composable
internal fun SketchInputs(session: Session, feature: FeatureId, definition: CodeFeature) {
    val inputs = session.scripts.sketchNames(definition.source)
    if (inputs.isEmpty()) return
    val sketches = session.part.features.filter { it.definition is SketchFeature }
    Heading("Sketches")
    inputs.forEach { input ->
        var open by remember(input) { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().testTag("$SKETCH_INPUT:$input"), verticalAlignment = Alignment.CenterVertically) {
            Text(input, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(LABEL_WIDTH))
            val bound = definition.sketches[input]?.let { id -> sketches.firstOrNull { it.id == id }?.name }
            Caption(bound ?: "No sketch is picked", Modifier.weight(1f))
            Box {
                TextButton(onClick = { open = true }, enabled = sketches.isNotEmpty()) { Text("Pick a sketch") }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    ClosesOnEscape { open = false }
                    sketches.forEach { sketch ->
                        MenuRow(sketch.name, {
                            open = false
                            session.bindSketch(feature, input, sketch.id)
                        })
                    }
                }
            }
        }
    }
}

/** Binds code feature [feature]'s sketch input [input] to [sketch], as one step. */
fun Session.bindSketch(feature: FeatureId, input: String, sketch: FeatureId) = update(feature) { current ->
    val definition = current.definition as? CodeFeature ?: return@update current
    current.copy(definition = definition.copy(sketches = definition.sketches + (input to sketch)))
}
