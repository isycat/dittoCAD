package dittocad.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dittocad.code.units.Dimension
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.evaluation.made
import dittocad.viewport.FaceKey

/** Sets size [input] of [feature] to [written], as its field does: through the parameter a shared one reads, or the one size path. */
internal fun Session.setSize(feature: FeatureId, input: ToolInput.Size, written: String) {
    val set = { typed: String -> dragTo(feature, listOf(Change(Target.Size(input.number), typed))) }
    if (input.shared) writeSize(input.start, written, set) else set(written)
}

/** Sets number [input] of [feature] to [written], as its field does: written as typed. */
internal fun Session.setNumber(feature: FeatureId, input: ToolInput.Number, written: String) = setDefinition(feature, input.set(written))

/**
 * Makes [feature] [definition], as choosing an option or placing a point does. Turned to an operation that splits from
 * one that does not, or back, its pieces go apart or together with it: apart where it cuts, never where it adds.
 */
internal fun Session.setDefinition(feature: FeatureId, definition: FeatureDefinition) {
    update(feature) {
        val splits = definition.operation?.splits == true
        // A face move is named anew for what it now is, an extension or a cut, where it kept the name it was given.
        it.made(definition).copy(apart = if (splits != (it.definition.operation?.splits == true)) splits else it.apart)
    }
    // A pattern set along a path is placed by its curves: a face or edge clicked has nothing left to give it.
    if (view.pickingFace == feature && (definition as? PatternFeature)?.placement is Placement.Path) view.pickingFace = null
}

/**
 * Whether [feature]'s pieces that do not touch are volumes of their own: beside its operation, where that can split a
 * volume, or where it is apart already, so it can be put back together.
 */
@Composable
internal fun ApartSwitch(session: Session, feature: FeatureId, operation: dittocad.model.document.Operation?) {
    val apart = session.part.featureOrNull(feature)?.apart ?: return
    if (operation?.splits != true && !apart) return
    TippedSwitch(SEPARATE_VOLUMES, SEPARATE_TIP, apart) { on ->
        if (on && session.regionGroupsOf(feature) != null) session.splitByRegions(feature) else session.setApart(feature, on)
    }
}

/** Has [feature] wait for [picks] on the model, or stop waiting where it already does. */
internal fun Session.pickOnModel(feature: FeatureId, picks: OnModel) = when (picks) {
    OnModel.PATH -> view.pickingCurves = if (pickingOnModel(feature, picks)) null else CurvePicking(feature)
    OnModel.FACE, OnModel.ROUND_FACE -> view.pickingFace = if (pickingOnModel(feature, picks)) null else feature
}

/** Whether [feature] waits for [picks] on the model now. */
internal fun Session.pickingOnModel(feature: FeatureId, picks: OnModel): Boolean = when (picks) {
    OnModel.PATH -> view.pickingCurves?.feature == feature
    OnModel.FACE, OnModel.ROUND_FACE -> view.pickingFace == feature
}

/** The fields of [feature]'s values as [definition] declares them, read in [session], for one of its faces where [face] names one. */
@Composable
internal fun DeclaredValues(session: Session, feature: FeatureId, definition: FeatureDefinition, face: FaceKey?) {
    // A block, so this is a scope of its own that what the values read composes again alone.
    definition.values(session, feature, face)?.let { DeclaredFields(session, feature, it) }
}

/** The fields of [feature]'s declared [values] ([FeatureDefinition.values]), each set as a tool given it sets it. */
@Composable
internal fun DeclaredFields(session: Session, feature: FeatureId, values: List<ToolInput>) {
    val scope = session.evaluation.parameters.inScope
    values.forEach { input ->
        when (input) {
            is ToolInput.Size -> NumberField(input.about, input.start, expressionCheck(scope, input.dimension), { written ->
                session.setSize(feature, input, written)
            })
            is ToolInput.Number -> NumberField(input.about, input.written, input.check(scope), { written ->
                session.setNumber(feature, input, written)
            })
            is ToolInput.Choice -> Choice(input.about, input.options, input.chosen, { it }) { option ->
                val made = input.choose(option)
                when {
                    made != null -> session.setDefinition(feature, made)
                    input.picks != null -> session.pickOnModel(feature, input.picks)
                }
            }
            is ToolInput.OnOff -> if (input.constraint) {
                HeldConstraint(input) { session.setDefinition(feature, input.set(it)) }
            } else {
                TippedSwitch(input.about, input.tip, input.on) { session.setDefinition(feature, input.set(it)) }
            }
            is ToolInput.Point -> XyzField(input.about, input.coordinates, expressionCheck(scope, Dimension.LENGTH)) { index, written ->
                session.setDefinition(feature, input.place(input.coordinates.mapIndexed { at, old -> if (at == index) written else old }))
            }
            is ToolInput.Operation -> {
                Choice(input.about, Makes.entries, input.chosen, Makes::label, Makes::icon) { chosen ->
                    session.setDefinition(
                        feature,
                        input.choose(chosen.operation(input.operation.targets ?: dittocad.model.document.TargetScope())),
                    )
                }
                // Beside what it does, where that can leave its volumes in pieces.
                ApartSwitch(session, feature, input.operation)
            }
            is ToolInput.Code -> {
                // What its code reads and declares stands over the code itself.
                (session.part.featureOrNull(feature)?.definition as? CodeFeature)?.let { CodeBindings(session, feature, it) }
                CodeField(session, feature, input)
            }
            is ToolInput.Targets -> Targets(session, feature, input.scope)
            is ToolInput.Reference -> ReferenceField(session, feature, input)
            is ToolInput.Reading -> when {
                input.opens != null -> SketchRow(input.text, session, input.opens)
                input.heading -> Heading(input.text)
                else -> Caption(input.text, Modifier.padding(vertical = 4.dp))
            }
            is ToolInput.Picks, is ToolInput.Text -> Unit
        }
    }
}

/**
 * One of the part's things [reference] reads, in one select field: those there are, and where it takes one, the row
 * that waits for it picked on the model (report 672).
 */
@Composable
private fun ReferenceField(session: Session, feature: FeatureId, reference: ToolInput.Reference) {
    val picks = reference.picks
    val kept = listOfNotNull(reference.chosen.takeIf { it !in reference.options })
    val named = { option: String -> if (option == ToolInput.ON_MODEL) picks?.word ?: option else reference.named(option) }
    val pick = picks?.let { PickOnModel(it.pick, it.waiting, session.pickingOnModel(feature, it)) { session.pickOnModel(feature, it) } }
    SelectField(reference.about, reference.options + kept, reference.chosen, named, pick) { option ->
        if (option in reference.options) {
            // A thing chosen ends a pick on the model it waited for.
            picks?.takeIf { session.pickingOnModel(feature, it) }?.let { session.pickOnModel(feature, it) }
            session.setDefinition(feature, reference.choose(option))
        }
    }
}

/**
 * A script's code, under its heading, edited as typed and kept as a draft until Run, which makes the definition
 * [code] gives for it; what failed in it is marked where it is.
 */
@Composable
private fun CodeField(session: Session, feature: FeatureId, code: ToolInput.Code) {
    val source = code.source
    val drafted = session.drafts[feature]?.takeIf { it.source == source }?.value
    var text by remember(feature, source) { mutableStateOf(drafted ?: TextFieldValue(source)) }
    val write: (TextFieldValue) -> Unit = { value ->
        text = value
        if (value.text == source) session.drafts.remove(feature) else session.drafts[feature] = CodeDraft(source, value)
    }
    val run = {
        session.drafts.remove(feature)
        if (text.text != source) session.setDefinition(feature, code.set(text.text))
    }
    Heading(code.about)
    ScriptEditor(
        text,
        write,
        session.scripts,
        session.evaluation.parameters.inScope,
        LocalCodeTheme.current,
        run,
        Modifier.fillMaxWidth().height(CODE_HEIGHT),
        toParameter = { session.goToParameter(it) },
        problem = session.evaluation.problems.firstOrNull { it.feature == feature && it.source != null }?.let { codeProblemOf(it, source) },
    )
    Button(onClick = run, enabled = text.text != source, modifier = Modifier.padding(vertical = 8.dp)) { Text("Run") }
}

private val CODE_HEIGHT = 220.dp
