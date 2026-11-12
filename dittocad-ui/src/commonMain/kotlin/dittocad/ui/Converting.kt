package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ViewInAr
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureConversion
import dittocad.model.document.converting

/** The command that converts the selected element. */
const val CONVERT = "element.convert"

/** What converting a feature to code is called. */
const val CONVERT_TO_CODE = "Convert to code"

/** What converting a code feature to its visual form is called. */
const val CONVERT_TO_VISUAL = "Convert to visual"

/** The part with the selected element's feature in its other form, visual or code, or why it has none; null where none is selected. */
internal fun Session.selectedConversion(): FeatureConversion? = (view.selection as? Selection.Feature)?.id?.let { feature ->
    part.converting(feature, scripts, evaluation.parameters.inScope)
}

/** Whether the selected element's feature is code. */
internal fun Session.selectedIsCode(): Boolean =
    (view.selection as? Selection.Feature)?.id?.let { part.featureOrNull(it)?.definition is CodeFeature } == true

/** Puts the selected element's feature in its other form, as one step, where it has one. */
fun Session.convertSelected() {
    (selectedConversion() as? FeatureConversion.Done)?.let { change(it.part) }
}

/**
 * The selected element's action that gives it its other form, in [category]: an extrusion becomes the script that
 * declares it, and a script declaring one extrusion becomes it again. Available where the element has an exact other
 * form, outside a sketch.
 */
internal fun convertCommand(category: String) = Command(
    CONVERT,
    CONVERT_TO_CODE,
    category,
    Icons.Outlined.Code,
    forSelection = true,
    available = { workspace ->
        workspace.front?.let { it.view.sketch.feature == null && it.selectedConversion() is FeatureConversion.Done } == true
    },
    looks = { workspace -> workspace.front?.takeIf { it.selectedIsCode() }?.let { Look(CONVERT_TO_VISUAL, Icons.Outlined.ViewInAr) } },
) { workspace -> workspace.front?.convertSelected() }
