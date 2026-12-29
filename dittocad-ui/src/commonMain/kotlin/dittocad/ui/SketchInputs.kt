package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Menu
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.PropertyRow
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
    Heading(Language.spoken.sketches())
    inputs.forEach { input ->
        var open by remember(input) { mutableStateOf(false) }
        PropertyRow(input, Modifier.testTag("$SKETCH_INPUT:$input")) {
            val bound = definition.sketches[input]?.let { session.part.featureOrNull(it) }?.takeIf { it.definition is SketchFeature }?.name
            Caption(bound ?: Language.spoken.noSketchIsPicked(), Modifier.weight(1f))
            Box {
                Button(Language.spoken.pickASketch(), { open = true }, kind = ButtonKind.Text, enabled = sketches.isNotEmpty())
                if (open) {
                    Menu({ open = false }) {
                        sketches.map { sketch -> MenuItem(sketch.name) { session.bindSketch(feature, input, sketch.id) } }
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
