package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.code.kotlin.KotlinScripts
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

/** What the selected element's feature is asked of, to know its other form; null where no feature is selected. */
private fun Session.conversionAsked(): ConversionAsked? =
    (view.selection as? Selection.Feature)?.id?.let(part::featureOrNull)?.let { feature ->
        ConversionAsked(feature, part.parameters.map { it.name }, evaluation.parameters.inScope)
    }

/**
 * Whether the selected element's feature has an exact other form, as the selection's actions ask at every edit, each
 * step of a drag among them. Finding out runs its script, so it is worked out beside the engine with an interpreter of
 * its own, never on the window's thread and never on the engine's interpreter (report 481: a code element selected
 * froze the window, and its script met the engine's, "only one can run at a time"). Worked out again only where what the
 * answer reads changed, the feature itself, the names of the part's parameters or their values, so a drag of anything
 * else runs no script; until the answer comes, there is none.
 */
internal fun Session.selectedConverts(): Boolean = selectedConversion() is FeatureConversion.Done

/** The selected element's feature in its other form, or why it has none, once worked out; null until then. */
internal fun Session.selectedConversion(): FeatureConversion? {
    val asked = conversionAsked() ?: return null
    val part = part
    return conversions.answer(asked) { done ->
        evaluations.runAside({ part.converting(asked.feature.id, conversions.scripts, asked.values) }, done)
    }
}

/** What whether a feature converts depends on: the feature, the names its parameters must not clash with, the values it reads. */
internal data class ConversionAsked(val feature: Feature, val names: List<String>, val values: Map<String, Quantity>)

/**
 * The last answer to what a feature converts to, kept with what it was asked of: one, so it holds nothing for long. Its
 * scripts run on [scripts], an interpreter of its own, one question at a time.
 */
internal class ConversionAnswers {
    /** The interpreter conversions run scripts on: never the engine's. */
    val scripts = KotlinScripts()

    private var asked: ConversionAsked? = null
    private var answer: FeatureConversion? = null
    private var working = false

    // Told when an answer comes later than it was asked for, so what showed none asks again; never written while
    // answering, which a window's composition may be doing.
    private var answers by mutableStateOf(0)
    private var wanted: Pair<ConversionAsked, ((FeatureConversion) -> Unit) -> Unit>? = null

    /** How many times an answer was worked out rather than kept: work counted, as a test asks a drag does none. */
    var worked = 0
        private set

    /** The answer to [question], once [work] has handed it over; [work] is started only where it was asked of something else. */
    fun answer(question: ConversionAsked, work: ((FeatureConversion) -> Unit) -> Unit): FeatureConversion? {
        answers
        if (question == asked) return answer
        if (working) wanted = question to work else start(question, work)
        // Where the work is done as it is asked, as in tests, the answer is here already.
        return answer.takeIf { asked == question }
    }

    private fun start(question: ConversionAsked, work: ((FeatureConversion) -> Unit) -> Unit) {
        working = true
        worked++
        var starting = true
        work { found ->
            working = false
            asked = question
            answer = found
            if (!starting) answers++
            wanted?.let { (next, itsWork) ->
                wanted = null
                if (next != question) start(next, itsWork)
            }
        }
        starting = false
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
    // A conversion, on the menu, not the bar (owner, 2026-11-18).
    inBar = false,
    available = { workspace ->
        workspace.front?.let { it.view.sketch.feature == null && it.selectedConverts() } == true
    },
    looks = { workspace -> workspace.front?.takeIf { it.selectedIsCode() }?.let { Look(CONVERT_TO_VISUAL, Icons.Outlined.ViewInAr) } },
) { workspace -> workspace.front?.convertSelected() }
