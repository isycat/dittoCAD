package dittocad.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Hexagon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.SnapshotMutationPolicy
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.ItemList
import com.isycat.compose.ditto.ListItem
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.CodeFeature
import dittocad.model.document.Feature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.TargetScope
import dittocad.model.evaluation.made
import dittocad.model.document.Axis as ModelAxis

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
        it.renamedFor(definition, part).made(definition).copy(
            apart = if (splits !=
                (it.definition.operation?.splits == true)
            ) {
                splits
            } else {
                it.apart
            },
        )
    }
    if (definition is PatternFeature) {
        val path = (definition.placement as? Placement.Path)?.path
        if (path != null && view.pickingFace == feature) view.pickingFace = null
        if (path is PathReference.Edges && path.edges.isEmpty()) view.pickingCurves = CurvePicking(feature)
        if (path == null && view.pickingCurves?.feature == feature) view.pickingCurves = null
    }
}

/** This feature of [part] about to be made [definition]: a fillet turned chamfer, or back, is named for it where its name is the one it was given. */
private fun Feature.renamedFor(definition: FeatureDefinition, part: Part): Feature {
    val was = (this.definition as? BlendFeature)?.shape?.title ?: return this
    val now = (definition as? BlendFeature)?.shape?.title?.takeIf { it != was } ?: return this
    val given = name == was || name.removePrefix("$was ").let { it != name && it.toIntOrNull() != null }
    return if (given) copy(name = freeName(now, part.features.filter { it.id != id }.map { it.name })) else this
}

/** What a fillet or a chamfer is called as it is made. */
internal val BlendShape.title: String get() = word.replaceFirstChar(Char::uppercase)

/**
 * Whether [feature]'s pieces that do not touch are volumes of their own: beside its operation, where that can split a
 * volume, or where it is apart already, so it can be put back together.
 */
@Composable
internal fun ApartSwitch(session: Session, feature: FeatureId, operation: dittocad.model.document.Operation?) {
    val apart = watched(session, feature) { session.part.featureOrNull(feature)?.apart } ?: return
    if (operation?.splits != true && !apart) return
    OnOffRow(SEPARATE_VOLUMES, apart, { on ->
        if (on && session.regionGroupsOf(feature) != null) session.splitByRegions(feature) else session.setApart(feature, on)
    }, tip = SEPARATE_TIP)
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

/**
 * What a feature's definition declares of itself, [values], each acting on it as [fresh] reads the one at its place when
 * it acts, so fields kept from before act on it as it is.
 */
internal class DeclaredInputs(val values: List<ToolInput>, val fresh: (Int) -> ToolInput? = { null }) {
    fun those(which: (ToolInput) -> Boolean): List<IndexedValue<ToolInput>> = values.withIndex().filter { which(it.value) }
}

/**
 * What the definition of [feature] declares, as its fields read it: found anew, and what reads it composed again, only
 * where a field would show something else, so an edit elsewhere that leaves every value as it was composes none of them
 * (PERF-72).
 */
@Composable
internal fun rememberDeclared(session: Session, feature: FeatureId): State<DeclaredInputs?> = remember(session, feature) {
    fun now() = session.part.featureOrNull(feature)?.definition?.values(session, feature, null)
    val values = derivedStateOf(ShownInputs) { now() }
    derivedStateOf { values.value?.let { shown -> DeclaredInputs(shown) { at -> now()?.getOrNull(at) } } }
}

/** The fields of what [definition] of [feature] declares, apart from the lists that are panels of their own ([DeclaredSections]). */
@Composable
internal fun DeclaredValues(session: Session, feature: FeatureId, definition: FeatureDefinition, declared: DeclaredInputs) {
    val chamfer = (definition as? BlendFeature)?.takeIf { it.shape == BlendShape.CHAMFER }
    DeclaredFields(session, feature, declared) { chamfer == null || it !is ToolInput.Size }
    if (chamfer != null) ChamferFields(session, feature, chamfer, null)
}

/** Inputs alike where every field shows the same, whatever their actions are made of ([ToolInput.shown]). */
private object ShownInputs : SnapshotMutationPolicy<List<ToolInput>?> {
    override fun equivalent(a: List<ToolInput>?, b: List<ToolInput>?) = a?.map(ToolInput::shown) == b?.map(ToolInput::shown)
}

/** The fields of [feature]'s [declared] values that [which] takes, each set as a tool given it sets it. */
@Composable
internal fun DeclaredFields(session: Session, feature: FeatureId, declared: DeclaredInputs, which: (ToolInput) -> Boolean = { true }) {
    val scope = parametersInScope(session)
    declared.those { which(it) && it !is ToolInput.Targets && !it.constrains }.forEach { (at, input) ->
        DeclaredField(session, feature, scope, input) { declared.fresh(at) }
    }
}

/**
 * The volumes [feature] acts on, and the constraints it holds, each a list in a panel of its own (report 191) with its
 * foot under it.
 */
@Composable
@NonRestartableComposable
internal fun PanelStack.DeclaredSections(
    session: Session,
    feature: FeatureId,
    declared: DeclaredInputs,
    volumesFoot: @Composable ColumnScope.() -> Unit,
    heldFoot: @Composable ColumnScope.() -> Unit,
) {
    if (declared.values.any { it.scoped }) {
        val decisions = watched(session, feature) { session.evaluation.targetsOf(feature)?.decisions.orEmpty() }
        TargetsSection(session, decisions, volumesFoot) { body, on ->
            session.setActsOn(feature, body, on)
        }
    }
    val constraints = declared.those { it.constrains }
    if (constraints.isEmpty()) return
    InspectorSection(Panel.CONSTRAINTS, Language.spoken.constraints()) {
        val (held, gone) = constraints.map { (at, input) -> at to input as ToolInput.OnOff }.partition { (_, input) -> input.on }
        val hold = { at: Int, constraint: ToolInput.OnOff, on: Boolean ->
            session.setDefinition(feature, (declared.fresh(at) as? ToolInput.OnOff ?: constraint).set(on))
        }
        ItemList(
            held.map { (at, constraint) ->
                ListItem(
                    at,
                    constraint.about,
                    trail = {
                        val removes = Language.spoken.removeThisConstraintSoEachWall()
                        IconButton(DittoIcons.Delete, removes, { hold(at, constraint, false) }, size = IconSize.Small)
                    },
                )
            },
            picked = null,
            onPick = {},
        )
        // Once removed, each can be held again.
        gone.forEach { (at, constraint) ->
            val again = Language.spoken.makeAgain(constraint.about.lowercase())
            Button(again, { hold(at, constraint, true) }, icon = Icons.Outlined.Hexagon, tip = constraint.tip)
        }
        heldFoot()
    }
}

/** Whether it is the volumes an element acts on, chosen by it or by hand. */
internal val ToolInput.scoped: Boolean get() = (this as? ToolInput.Targets)?.scope != null

internal val ToolInput.constrains: Boolean get() = (this as? ToolInput.OnOff)?.constraint == true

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
            colour = ::axisColourOf,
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
        is ToolInput.OnOff -> OnOffRow(
            input.about,
            input.on,
            { session.setDefinition(feature, (current() as? ToolInput.OnOff ?: input).set(it)) },
            tip = input.tip,
        )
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
            val choose = { chosen: Makes ->
                val operation = current() as? ToolInput.Operation ?: input
                session.setDefinition(feature, operation.choose(chosen.operation(operation.operation.targets ?: TargetScope())))
            }
            // An open tool says it in a word; a volume picked shows it by the four marks the elements list has.
            if (watched(session, feature) {
                    (session.openTool() is OpenTool.Operation || session.awaitsItsPick == feature) &&
                        session.part.featureOrNull(feature)?.definition !is CodeFeature
                }
            ) {
                ListChoice(input.about, Makes.entries, input.chosen, Makes::label, onChoose = choose)
            } else {
                Choice(input.about, Makes.entries, input.chosen, Makes::label, Makes::icon, Makes::colour, choose)
            }
            // Beside what it does, where that can leave its volumes in pieces.
            ApartSwitch(session, feature, input.operation)
        }
        // The code itself, and the controls it declares, are panels of their own ([CodeParts]).
        is ToolInput.Code -> watched(session, feature) { session.part.featureOrNull(feature)?.definition as? CodeFeature }?.let {
            CodeBindings(session, feature, it)
        }
        is ToolInput.Reference -> ReferenceChoice(session, feature, input) { (current() as? ToolInput.Reference ?: input).choose(it) }
        is ToolInput.Reading -> when {
            input.opens != null -> SketchRow(input.text, session, input.opens)
            input.heading -> Heading(input.text)
            else -> Caption(input.text, Modifier.padding(vertical = 4.dp))
        }
        is ToolInput.Picks, is ToolInput.Text, is ToolInput.Targets -> Unit
    }
}

/** An axis's own colour where a choice's [option] is one, else the choice's. */
private fun axisColourOf(option: String): Color = ModelAxis.entries.firstOrNull { it.name == option }?.let(::colourOf) ?: Color.Unspecified

/**
 * One of the part's things [reference] reads, in one select field: those there are, and where it takes one, the row
 * that waits for it picked on the model (report 672).
 */
@Composable
private fun ReferenceChoice(session: Session, feature: FeatureId, reference: ToolInput.Reference, choose: (String) -> FeatureDefinition) {
    val picks = reference.picks
    val kept = listOfNotNull(reference.chosen.takeIf { it !in reference.options })
    val named = { option: String -> if (option == ToolInput.ON_MODEL) picks?.word ?: option else reference.named(option) }
    val pick = picks?.let { PickOnModel(it.pick, it.waiting, session.pickingOnModel(feature, it)) { session.pickOnModel(feature, it) } }
    ListChoice(reference.about, reference.options + kept, reference.chosen, named, pick) { option ->
        if (option in reference.options) {
            // A thing chosen ends a pick on the model it waited for.
            picks?.takeIf { session.pickingOnModel(feature, it) }?.let { session.pickOnModel(feature, it) }
            session.setDefinition(feature, choose(option))
        }
    }
}
