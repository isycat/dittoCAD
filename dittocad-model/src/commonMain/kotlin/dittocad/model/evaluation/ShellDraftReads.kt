package dittocad.model.evaluation

import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.DraftFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ShellFeature

/** Whether a shell's walls go outward rather than inward; one taking both ways, or neither, is refused. */
internal fun ShellFeature.wallsOutward(): Boolean {
    val problem = when {
        inward && outward ->
            Problem("a shell whose walls go both inward and outward is not built yet", remedy = "pick inward or outward, one of the two")
        !inward && !outward ->
            Problem("a shell's walls go inward, outward or both, and it takes neither", remedy = "pick inward or outward")
        else -> return outward
    }
    throw FeatureFailure(problem)
}

/**
 * The neutral plane [definition] drafts about among [linkable], its normal the pull: a plane's own normal, a flat face's
 * the one pointing out of its solid, either turned round where the draft is flipped.
 */
internal fun Turning.neutralOf(definition: DraftFeature, linkable: Map<BodyId, Body>): Frame {
    val plane = frameOf(definition.plane, linkable, "drafts about")
    val pulled = (definition.plane as? PlaneReference.Face)?.let { planeOf(it.link, linkable) } ?: plane
    return if (definition.flipped) Frame(pulled.origin, pulled.x, -pulled.y) else pulled
}
