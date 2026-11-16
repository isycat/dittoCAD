package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ViewInAr
import dittocad.code.units.Quantity
import dittocad.model.document.CodeFeature
import dittocad.model.document.Feature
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

/**
 * Whether the selected element's feature has an exact other form, as the selection's actions ask at every edit, each
 * step of a drag among them: answered again only where what the answer reads changed, the feature itself, the names of
 * the part's parameters or their values, so a drag of anything else runs no script.
 */
internal fun Session.selectedConverts(): Boolean {
    val feature = (view.selection as? Selection.Feature)?.id?.let(part::featureOrNull) ?: return false
    return conversions.converts(ConversionAsked(feature, part.parameters.map { it.name }, evaluation.parameters.inScope)) {
        selectedConversion() is FeatureConversion.Done
    }
}

/** What whether a feature converts depends on: the feature, the names its parameters must not clash with, the values it reads. */
internal data class ConversionAsked(val feature: Feature, val names: List<String>, val values: Map<String, Quantity>)

/** The last answer to whether a feature converts, kept with what it was asked of: one, so it holds nothing for long. */
internal class ConversionAnswers {
    private var asked: ConversionAsked? = null
    private var answer = false

    /** How many times an answer was worked out rather than kept: work counted, as a test asks a drag does none. */
    var worked = 0
        private set

    fun converts(question: ConversionAsked, work: () -> Boolean): Boolean {
        if (question != asked) {
            answer = work()
            asked = question
            worked++
        }
        return answer
    }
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
        workspace.front?.let { it.view.sketch.feature == null && it.selectedConverts() } == true
    },
    looks = { workspace -> workspace.front?.takeIf { it.selectedIsCode() }?.let { Look(CONVERT_TO_VISUAL, Icons.Outlined.ViewInAr) } },
) { workspace -> workspace.front?.convertSelected() }
