package dittocad.ui

import dittocad.code.units.Quantity
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.evaluation.SolvedSketch

/** How the view stands, for the handles placed by it: the screen's [right], and the way the eye [facing] looks. */
internal class HandleSight(val right: () -> Vec3, val facing: () -> Vec3)

/** The handles of [feature]'s faces ([handlesOf]) as a view whose screen's [right] and eye's [facing] are these sees them. */
fun handlesOf(
    feature: Feature,
    parameters: Map<String, Quantity>,
    sketches: Map<FeatureId, SolvedSketch>,
    right: Vec3,
    swept: ProfileDefinition.Frozen? = null,
    scope: Transform = Transform.IDENTITY,
    facing: Vec3 = Vec3.ZERO,
    locked: Set<String> = emptySet(),
    drawn: (FeatureId) -> SketchDefinition? = { null },
): List<Handle> = handlesOf(feature, parameters, sketches, HandleSight({ right }, { facing }), swept, scope, locked, drawn)
