package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.PropertyRow
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureId

/** What a code volume's code reads beside its values: the faces and sketches bound to it. */
@Composable
internal fun CodeBindings(session: Session, feature: FeatureId, definition: CodeFeature) {
    FaceInputs(session, feature, definition)
    SketchInputs(session, feature, definition)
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
        PropertyRow(input, Modifier.testTag("$FACE_INPUT:$input")) {
            Caption(definition.inputs[input]?.let(session::describe) ?: Language.spoken.noFaceIsPicked(), Modifier.weight(1f))
            Button(
                if (picking) Language.spoken.pickingAFace() else Language.spoken.pickAFace(),
                {
                    session.view.pickingInput = input.takeIf { !picking }
                    session.view.pickingFace = feature.takeIf { !picking }
                },
                kind = ButtonKind.Text,
            )
        }
    }
}

/** Marks a code feature's slot for each face input, followed by the input's name. */
const val FACE_INPUT = "face-input"
