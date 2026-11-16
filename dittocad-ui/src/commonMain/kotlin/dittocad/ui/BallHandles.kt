package dittocad.ui

import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec3
import dittocad.model.document.Feature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.sphere

/**
 * The handle that drags a ball's radius, as it is made and whenever it is picked after: out from its centre on the screen's [right], where its
 * radius and centre evaluate with [parameters]; none for any other feature. [scope] is where its element stands.
 */
internal fun ballHandlesOf(feature: Feature, parameters: Map<String, Quantity>, right: Vec3, scope: Vec3): List<Handle> {
    val definition = feature.definition as? ImportedFeature ?: return emptyList()
    val ball = definition.sphere ?: return emptyList()
    val radius = lengthOf(ball.radius, parameters) ?: return emptyList()
    val (x, y, z) = definition.origin.map { lengthOf(it, parameters) ?: return emptyList() }
    val out = right.normalized()
    val moves = termOf(Target.Size(SizeField.RADIUS), ball.radius, parameters, 1.0)?.let { Moves.Numbers(listOf(it)) } ?: Moves.Not(FORMULA)
    return listOf(Handle(HandleName.RADIUS, scope + Vec3(x, y, z) + out * radius, out, radius, moves))
}
