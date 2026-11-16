package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The volumes [bodies] moved whole, as the other features leave them: rotated by [angle], right-handed, about the line
 * [about] names, then carried [by] the three lengths given. Their faces keep their names, so what is made on them
 * follows them. Its handle stands at [pivot], carried with them. One element, edited as any other: its numbers are its
 * own.
 */
@Serializable
@SerialName("move")
data class MoveFeature(
    val bodies: List<BodyId>,
    val by: List<String> = AT_ORIGIN,
    val about: TurnAxis = TurnAxis.Principal(Axis.Z),
    val angle: String = NO_TURN,
    val pivot: List<String> = AT_ORIGIN,
) : FeatureDefinition {

    override fun namesRead(scripts: Frontend?): Set<String> =
        (by.flatMap(::namesIn) + namesIn(angle) + about.namesRead + pivot.flatMap(::namesIn)).toSet()

    override val facesRead: List<FaceReference> get() = about.faces

    override val bodiesRead: List<BodyId> get() = bodies

    override fun without(reference: FeatureReference): MoveFeature? = when (reference) {
        is FeatureReference.Body -> copy(bodies = bodies - reference.body).takeIf { it.bodies.isNotEmpty() }
        is FeatureReference.Face, is FeatureReference.Edge -> this
    }
}

/** No turn at all: the angle a move starts with. */
const val NO_TURN = "0 deg"
