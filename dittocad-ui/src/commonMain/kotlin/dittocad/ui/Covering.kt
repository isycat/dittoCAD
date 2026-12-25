package dittocad.ui

import dittocad.kernel.geometry.Plane
import dittocad.model.document.FeatureId
import dittocad.viewport.FaceKey

/**
 * The flat face under the pointer, which a tool takes as well as a sketch's region: how far along the pointer's ray it
 * is, and the sketches [made] from: those alone it covers. Any other sketch is drawn over the model, and picked through it.
 */
class Covering(val depth: Double, val made: Set<FeatureId>)

/** The sketches [face]'s maker sweeps, where it is flat: what it was drawn as, which it covers. */
internal fun Session.sketchesBehind(face: FaceKey): Set<FeatureId> {
    if (!face.isOn(Plane::class) || toolOf(face.body) != null) return emptySet()
    val maker = makerOf(face)
    // A loft being edited shows its profiles through itself.
    if (maker == view.inContext?.feature) return emptySet()
    return definitionOf(maker)?.let(::profileOf)?.let { setOf(it.sketch) }.orEmpty()
}
