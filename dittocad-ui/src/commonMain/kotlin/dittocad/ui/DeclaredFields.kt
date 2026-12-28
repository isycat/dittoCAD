package dittocad.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SnapshotMutationPolicy
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.PathReference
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
    if (definition is PatternFeature) {
        val path = (definition.placement as? Placement.Path)?.path
        if (path != null && view.pickingFace == feature) view.pickingFace = null
        if (path is PathReference.Edges && path.edges.isEmpty()) view.pickingCurves = CurvePicking(feature)
        if (path == null && view.pickingCurves?.feature == feature) view.pickingCurves = null
    }
}

/**
 * Whether [feature]'s pieces that do not touch are volumes of their own: beside its operation, where that can split a
 * volume, or where it is apart already, so it can be put back together.
 */
@Composable
internal fun ApartSwitch(session: Session, feature: FeatureId, operation: dittocad.model.document.Operation?) {
    val apart = watched(session, feature) { session.part.featureOrNull(feature)?.apart } ?: return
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
    // A scope of its own that what the values read composes again alone, and only where a field would show something
    // else: an edit elsewhere that leaves every value as it was composes none of them (PERF-72).
    val values = remember(session, feature, definition, face) {
        derivedStateOf(ShownInputs) { definition.values(session, feature, face) }
    }.value ?: return
    // What each field acts on, read again from the feature as it acts: the fields kept from before act on it as it is.
    val fresh = remember(session, feature, face) {
        { at: Int -> session.part.featureOrNull(feature)?.definition?.values(session, feature, face)?.getOrNull(at) }
    }
    if (definition is BlendFeature && definition.shape == BlendShape.CHAMFER) {
        DeclaredFields(session, feature, values.filterNot { it is ToolInput.Size }, fresh)
        ChamferFields(session, feature, definition, null)
    } else {
        DeclaredFields(session, feature, values, fresh)
    }
}

/** Inputs alike where every field shows the same, whatever their actions are made of ([ToolInput.shown]). */
private object ShownInputs : SnapshotMutationPolicy<List<ToolInput>?> {
    override fun equivalent(a: List<ToolInput>?, b: List<ToolInput>?) = a?.map(ToolInput::shown) == b?.map(ToolInput::shown)
}

/**
 * The fields of [feature]'s declared [values] ([FeatureDefinition.values]), each set as a tool given it sets it; the
 * constraints it holds after them, under one heading, so no field reads as one of its constraints (report 191).
 */
@Composable
internal fun DeclaredFields(session: Session, feature: FeatureId, values: List<ToolInput>, fresh: (Int) -> ToolInput? = { null }) {
    val scope = parametersInScope(session)
    val (constraints, fields) = values.withIndex().partition { (it.value as? ToolInput.OnOff)?.constraint == true }
    fields.forEach { (at, input) -> DeclaredField(session, feature, scope, input) { fresh(at) } }
    if (constraints.isEmpty()) return
    Heading(Language.spoken.constraints())
    constraints.forEach { (at, input) -> DeclaredField(session, feature, scope, input) { fresh(at) } }
}

/** The field of [input], one of [feature]'s declared values, acting on it as [fresh] reads it when it acts. */
@Composable
private fun DeclaredField(session: Session, feature: FeatureId, scope: Map<String, Quantity>, input: ToolInput, fresh: () -> ToolInput?) {
    // Each field is given only what it shows, and acts on the input as it is when it acts: an edit of one value
    // composes again only the field that shows it (PERF-72).
    val now = rememberUpdatedState(input)
    val current = { fresh() ?: now.value }
    when (input) {
        is ToolInput.Size -> NumberField(
            input.about,
            input.start,
            remember(scope, input.dimension) { expressionCheck(scope, input.dimension) },
            remember(session, feature) {
                { written: String -> session.setSize(feature, current() as? ToolInput.Size ?: input, written) }
            },
        )
        is ToolInput.Number -> NumberField(
            input.about,
            input.written,
            remember(scope, input.dimension, input.positive) { input.check(scope) },
            remember(session, feature) {
                { written: String -> session.setNumber(feature, current() as? ToolInput.Number ?: input, written) }
            },
        )
        is ToolInput.Choice -> Choice(
            input.about,
            remember(input.options) { input.options },
            input.chosen,
            { it },
            onChoose = remember(session, feature) {
                { option: String ->
                    val choice = current() as? ToolInput.Choice ?: input
                    val made = choice.choose(option)
                    when {
                        made != null -> session.setDefinition(feature, made)
                        choice.picks != null -> session.pickOnModel(feature, choice.picks)
                    }
                }
            },
        )
        is ToolInput.OnOff -> if (input.constraint) {
            HeldConstraint(input) { session.setDefinition(feature, (current() as? ToolInput.OnOff ?: input).set(it)) }
        } else {
            TippedSwitch(input.about, input.tip, input.on) {
                session.setDefinition(feature, (current() as? ToolInput.OnOff ?: input).set(it))
            }
        }
        is ToolInput.Point -> XyzField(input.about, input.coordinates, expressionCheck(scope, Dimension.LENGTH)) { index, written ->
            val point = current() as? ToolInput.Point ?: input
            session.setDefinition(
                feature,
                point.place(
                    point.coordinates.mapIndexed { place, old ->
                        if (place ==
                            index
                        ) {
                            written
                        } else {
                            old
                        }
                    },
                ),
            )
        }
        is ToolInput.Operation -> {
            Choice(input.about, Makes.entries, input.chosen, Makes::label, Makes::icon) { chosen ->
                val operation = current() as? ToolInput.Operation ?: input
                session.setDefinition(
                    feature,
                    operation.choose(chosen.operation(operation.operation.targets ?: dittocad.model.document.TargetScope())),
                )
            }
            // Beside what it does, where that can leave its volumes in pieces.
            ApartSwitch(session, feature, input.operation)
        }
        is ToolInput.Code -> {
            // What its code reads and declares stands over the code itself.
            watched(session, feature) { session.part.featureOrNull(feature)?.definition as? CodeFeature }?.let {
                CodeBindings(session, feature, it)
            }
            CodeField(session, feature, input) { (current() as? ToolInput.Code ?: input).set(it) }
        }
        is ToolInput.Targets -> Targets(session, feature, input.scope)
        is ToolInput.Reference -> ReferenceField(session, feature, input) { (current() as? ToolInput.Reference ?: input).choose(it) }
        is ToolInput.Reading -> when {
            input.opens != null -> SketchRow(input.text, session, input.opens)
            input.heading -> Heading(input.text)
            else -> Caption(input.text, Modifier.padding(vertical = 4.dp))
        }
        is ToolInput.Picks, is ToolInput.Text -> Unit
    }
}

/**
 * One of the part's things [reference] reads, in one select field: those there are, and where it takes one, the row
 * that waits for it picked on the model (report 672).
 */
@Composable
private fun ReferenceField(session: Session, feature: FeatureId, reference: ToolInput.Reference, choose: (String) -> FeatureDefinition) {
    val picks = reference.picks
    val kept = listOfNotNull(reference.chosen.takeIf { it !in reference.options })
    val named = { option: String -> if (option == ToolInput.ON_MODEL) picks?.word ?: option else reference.named(option) }
    val pick = picks?.let { PickOnModel(it.pick, it.waiting, session.pickingOnModel(feature, it)) { session.pickOnModel(feature, it) } }
    SelectField(reference.about, reference.options + kept, reference.chosen, named, pick) { option ->
        if (option in reference.options) {
            // A thing chosen ends a pick on the model it waited for.
            picks?.takeIf { session.pickingOnModel(feature, it) }?.let { session.pickOnModel(feature, it) }
            session.setDefinition(feature, choose(option))
        }
    }
}

/**
 * A script's code, under its heading, edited as typed and kept as a draft until Run, which makes the definition
 * [code] gives for it; what failed in it is marked where it is.
 */
@Composable
private fun CodeField(session: Session, feature: FeatureId, code: ToolInput.Code, set: (String) -> FeatureDefinition) {
    val source = code.source
    val drafted = session.drafts[feature]?.takeIf { it.source == source }?.value
    var text by remember(feature, source) { mutableStateOf(drafted ?: TextFieldValue(source)) }
    val write: (TextFieldValue) -> Unit = { value ->
        text = value
        if (value.text == source) session.drafts.remove(feature) else session.drafts[feature] = CodeDraft(source, value)
    }
    val run = {
        session.drafts.remove(feature)
        if (text.text != source) session.setDefinition(feature, set(text.text))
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
    Button(onClick = run, enabled = text.text != source, modifier = Modifier.padding(vertical = 8.dp)) { Text(Language.spoken.run()) }
}

private val CODE_HEIGHT = 220.dp
