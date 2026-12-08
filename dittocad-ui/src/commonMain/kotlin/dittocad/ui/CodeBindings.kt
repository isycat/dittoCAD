package dittocad.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureId

/** What a code volume's code reads beside its values: the faces and sketches bound to it, and the controls it declares. */
@Composable
internal fun CodeBindings(session: Session, feature: FeatureId, definition: CodeFeature) {
    FaceInputs(session, feature, definition)
    SketchInputs(session, feature, definition)
    ControlsSection(session, feature)
}

/**
 * The faces [feature]'s code reads, each input it declares a slot: the face bound to it, or none yet, and a face picked
 * on the model to bind it to, linked as an extrusion from a face is, so the code follows the face.
 */
@Composable
private fun FaceInputs(session: Session, feature: FeatureId, definition: CodeFeature) {
    val inputs = session.scripts.inputNames(definition.source)
    if (inputs.isEmpty()) return
    Heading(Language.spoken.faces())
    inputs.forEach { input ->
        val picking = session.view.pickingFace == feature && session.view.pickingInput == input
        Row(Modifier.fillMaxWidth().testTag("$FACE_INPUT:$input"), verticalAlignment = Alignment.CenterVertically) {
            FieldLabel(input)
            Caption(definition.inputs[input]?.let(session::describe) ?: Language.spoken.noFaceIsPicked(), Modifier.weight(1f))
            TextButton(onClick = {
                session.view.pickingInput = input.takeIf { !picking }
                session.view.pickingFace = feature.takeIf { !picking }
            }) { Text(if (picking) Language.spoken.pickingAFace() else Language.spoken.pickAFace()) }
        }
    }
}

/** Marks a code feature's slot for each face input, followed by the input's name. */
const val FACE_INPUT = "face-input"

/** The controls [feature]'s code offers, each a value to set as what it holds is set. */
@Composable
private fun ControlsSection(session: Session, feature: FeatureId) {
    val controls = session.controls(feature)
    if (controls.isEmpty()) return
    Heading(Language.spoken.controls())
    controls.forEach { control -> ControlRow(control) { session.setControl(feature, control.id, it) } }
}
