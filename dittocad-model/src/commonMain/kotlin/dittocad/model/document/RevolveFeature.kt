package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A sketch's regions turned [angle] about [axis], a line in the sketch's plane: a full turn closes on itself, less
 * leaves the profile as a face at each end. What the turn sweeps is the feature's volume, made, cut, added or
 * intersected as [operation] says.
 */
@Serializable
@SerialName("revolve")
data class RevolveFeature(
    val profile: ProfileDefinition,
    val axis: RevolveAxis = RevolveAxis.OfSketch(SketchDirection.Y),
    val angle: String = FULL_TURN,
    override val operation: Operation = Operation.NewBody,
) : FeatureDefinition {

    override fun withOperation(operation: Operation): RevolveFeature = copy(operation = operation)

    override fun namesRead(scripts: Frontend?): Set<String> = namesIn(angle)

    override val sketchesRead: List<FeatureId> get() = listOfNotNull((profile as? ProfileDefinition.Sketched)?.sketch)
}

/** How far a revolve made turns its profile: all the way round. */
const val FULL_TURN = "360 deg"
