package dittocad.ui

import androidx.compose.runtime.Composable
import dittocad.code.units.Dimension
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId

/** Sets size [input] of [feature] to [written], as its field does: through the parameter it names, or the one size path. */
internal fun Session.setSize(feature: FeatureId, input: ToolInput.Size, written: String) =
    writeSize(input.start, written) { dragTo(feature, listOf(Change(Target.Size(input.number), it))) }

/** Makes [feature] [definition], as choosing an option or placing a point does. */
internal fun Session.setDefinition(feature: FeatureId, definition: FeatureDefinition) = update(feature) { it.copy(definition = definition) }

/** The fields of [feature]'s declared [values] ([FeatureDefinition.values]), each set as a tool given it sets it. */
@Composable
internal fun DeclaredFields(session: Session, feature: FeatureId, values: List<ToolInput>) {
    val scope = session.evaluation.parameters.inScope
    values.forEach { input ->
        when (input) {
            is ToolInput.Size -> NumberField(input.about, input.start, expressionCheck(scope, input.dimension), { written ->
                session.setSize(feature, input, written)
            })
            is ToolInput.Choice -> Choice(input.about, input.options, input.chosen, {
                it
            }) { session.setDefinition(feature, input.choose(it)) }
            is ToolInput.Point -> XyzField(input.about, input.coordinates, expressionCheck(scope, Dimension.LENGTH)) { index, written ->
                session.setDefinition(feature, input.place(input.coordinates.mapIndexed { at, old -> if (at == index) written else old }))
            }
            is ToolInput.Picks, is ToolInput.Text -> Unit
        }
    }
}
