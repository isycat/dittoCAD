package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Cuts its targets with [plane], a plane parallel to the model's, a construction plane or a flat face, which it
 * follows: what lies in front of it, along its normal, is cut away, and what lies behind it kept, or the other way
 * where [flipped]. Its targets are the bodies the side cut away meets, as a cut's are those its volume meets, unless
 * its [operation]'s scope says otherwise.
 */
@Serializable
@SerialName("plane-cut")
data class PlaneCutFeature(
    val plane: PlaneReference,
    val flipped: Boolean = false,
    override val operation: Operation.Cut = Operation.Cut(),
) : FeatureDefinition {

    // A cut by a plane only cuts: another operation leaves it as it is.
    override fun withOperation(operation: Operation): PlaneCutFeature = (operation as? Operation.Cut)?.let { copy(operation = it) } ?: this

    override fun namesRead(scripts: Frontend?): Set<String> =
        (plane as? PlaneReference.Principal)?.origin?.flatMap(::namesIn).orEmpty().toSet()

    override fun relinking(from: FaceLink, to: FaceLink): PlaneCutFeature = copy(plane = plane.relinked(from, to))
}
