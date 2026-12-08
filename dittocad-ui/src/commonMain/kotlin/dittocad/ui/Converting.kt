package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.code.kotlin.KotlinScripts
import dittocad.code.units.Quantity
import dittocad.model.document.CodeFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureConversion
import dittocad.model.document.ImportedFeature
import dittocad.model.document.RevolveFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.converting
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.remadeAsFeatures

/** The command that converts the selected element. */
const val CONVERT = "element.convert"

/** What converting a feature to code is called. */
val CONVERT_TO_CODE: String get() = Language.spoken.convertToCode()

/** What converting a code feature to its visual form is called. */
val CONVERT_TO_VISUAL: String get() = Language.spoken.convertToVisual()

/** What converting is called where what it makes is not said: the inspector's button for a solid read from a file. */
val CONVERT_TITLE: String get() = Language.spoken.convert()

/** What Convert's tooltip says before why, where a solid read from a file cannot be converted. */
val CANNOT_BE_CONVERTED: String get() = Language.spoken.cannotBeConverted()

/** What making a turned solid read from a file again as a sketch and a revolve is called. */
val CONVERT_TO_REVOLVE: String get() = Language.spoken.convertToRevolve()

/** What making a prism read from a file again as a sketch and an extrusion is called. */
val CONVERT_TO_EXTRUSION: String get() = Language.spoken.convertToExtrusion()

/** What making a solid read from a file again as several extrusions, stacked or cutting it, is called. */
val CONVERT_TO_EXTRUSIONS: String get() = Language.spoken.convertToExtrusions()

/** What making a solid read from a file again as a revolve and extrusions cutting it is called. */
val CONVERT_TO_REVOLVE_AND_EXTRUSIONS: String get() = Language.spoken.convertToRevolveAndExtrusions()

/** What making a solid read from a file again as extrusions and revolves cutting it, as drilled holes, is called. */
val CONVERT_TO_EXTRUSIONS_AND_REVOLVES: String get() = Language.spoken.convertToExtrusionsAndRevolves()

/** What making a solid read from a file again as a revolve and revolves cutting it is called. */
val CONVERT_TO_REVOLVES: String get() = Language.spoken.convertToRevolves()

/** What making a solid read from a file again as a revolve, revolves and extrusions cutting it is called. */
val CONVERT_TO_REVOLVES_AND_EXTRUSIONS: String get() = Language.spoken.convertToRevolvesAndExtrusions()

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
    val read = asked.feature.definition.readFromFile
    return conversions.answer(asked) { done ->
        evaluations.runAside(
            {
                if (read) {
                    part.remadeAsFeatures(
                        asked.feature.id,
                        conversions.evaluator,
                    )
                } else {
                    part.converting(asked.feature.id, conversions.scripts, asked.values)
                }
            },
            done,
        )
    }
}

/** What whether a feature converts depends on: the feature, the names its parameters must not collide with, the values it reads. */
internal data class ConversionAsked(val feature: Feature, val names: List<String>, val values: Map<String, Quantity>)

/**
 * The last answer to what a feature converts to, kept with what it was asked of: one, so it holds nothing for long. Its
 * scripts run on [scripts], an interpreter of its own, one question at a time.
 */
internal class ConversionAnswers {
    /** The interpreter conversions run scripts on: never the engine's. */
    val scripts = KotlinScripts()

    /** What makes a solid read from a file again, keeping each file it read, so asking again reads none anew. */
    val evaluator = Evaluator()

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

/** How the convert command looks for a solid read from a file: as what it is made again as. */
private fun Session.remadeLook(): Look {
    val id = (view.selection as? Selection.Feature)?.id
    val remade = (selectedConversion() as? FeatureConversion.Done)?.part
    val made = remade?.featureOrNull(id)?.definition
    val before = part.features.mapTo(HashSet()) { it.id }
    val added = remade?.features.orEmpty().filter { it.id !in before && it.definition !is SketchFeature }.map { it.definition }
    val (extrusions, revolves) = added.any { it is ExtrudeFeature } to added.any { it is RevolveFeature }
    return if (made is ExtrudeFeature) {
        val title = when {
            revolves -> CONVERT_TO_EXTRUSIONS_AND_REVOLVES
            extrusions -> CONVERT_TO_EXTRUSIONS
            else -> CONVERT_TO_EXTRUSION
        }
        Look(title, Icons.Outlined.Upload)
    } else {
        val title = when {
            revolves && extrusions -> CONVERT_TO_REVOLVES_AND_EXTRUSIONS
            revolves -> CONVERT_TO_REVOLVES
            extrusions -> CONVERT_TO_REVOLVE_AND_EXTRUSIONS
            else -> CONVERT_TO_REVOLVE
        }
        Look(title, Icons.Outlined.Autorenew)
    }
}

/**
 * What Convert says on pointing at it for the selected solid read from a file: what it is made again as, or why it
 * cannot be; until that is worked out, its name alone.
 */
internal fun Session.convertTip(): String = when (val answer = selectedConversion()) {
    is FeatureConversion.Done -> remadeLook().title
    is FeatureConversion.Refused -> "$CANNOT_BE_CONVERTED: ${answer.reason}"
    null -> CONVERT_TITLE
}

/** Whether the selected element's feature is a solid read from a file. */
internal fun Session.selectedIsRead(): Boolean =
    (view.selection as? Selection.Feature)?.id?.let { part.featureOrNull(it)?.definition?.readFromFile } == true

private val dittocad.model.document.FeatureDefinition.readFromFile: Boolean get() = (this as? ImportedFeature)?.fromFile == true

/** Puts the selected element's feature in its other form, as one step, where it has one. */
fun Session.convertSelected() {
    (selectedConversion() as? FeatureConversion.Done)?.let { change(it.part) }
}

/**
 * The selected element's action that gives it its other form, in [category]: an extrusion becomes the script that
 * declares it, a script declaring one extrusion becomes it again, and a solid read from a file becomes a sketch and an
 * extrusion of it, where it is a prism, or a revolve, where it is turned, or several, stacked or cutting it, where one
 * does not make it. Available where the element has an exact other form, outside a sketch.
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
    looks = { workspace ->
        workspace.front?.let { session ->
            when {
                session.selectedIsCode() -> Look(CONVERT_TO_VISUAL, Icons.Outlined.ViewInAr)
                session.selectedIsRead() -> session.remadeLook()
                else -> null
            }
        }
    },
) { workspace -> workspace.front?.convertSelected() }
