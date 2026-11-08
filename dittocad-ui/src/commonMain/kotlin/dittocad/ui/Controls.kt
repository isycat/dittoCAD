package dittocad.ui

import dittocad.model.code.Control
import dittocad.model.code.checked
import dittocad.model.code.controlsOf
import dittocad.model.code.parseProgram
import dittocad.model.code.withControl
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.units.Quantity

/** The controls [feature]'s program offers: its literals, each a value the window can set; none for a visual feature. */
fun Session.controls(feature: FeatureId): List<Control> = (document.feature(feature).definition as? FeatureDefinition.Code)
    ?.let { checked { parseProgram(it.source) }.valueOrNull() }
    ?.let(::controlsOf)
    .orEmpty()

/** Sets a literal of [feature]'s program through its [control], keeping the rest of the source as written. */
fun Session.setControl(feature: FeatureId, control: String, value: Quantity) {
    val source = (document.feature(feature).definition as FeatureDefinition.Code).source
    val program = checked { parseProgram(source) }.valueOrNull() ?: return
    update(feature) { it.copy(definition = FeatureDefinition.Code(program.withControl(control, value))) }
}
