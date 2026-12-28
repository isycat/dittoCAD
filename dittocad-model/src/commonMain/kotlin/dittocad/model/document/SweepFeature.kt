package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A sketch's regions carried along [path], a sketch's curves or the part's edges, kept square to it: along each line of the path they move straight, and
 * round each arc they turn about its centre. An open path starts or ends on the regions' plane and a closed one
 * crosses it, square to it there. What they sweep is the feature's volume, made, cut, added or intersected as
 * [operation] says. [portion] is how much of the path's length they are carried along from its start, a number
 * above 0 and at most 1, as typed: 1, the whole of it, unless given.
 */
@Serializable
@SerialName("sweep")
data class SweepFeature(
    val profile: ProfileDefinition,
    val path: PathReference,
    override val operation: Operation = Operation.NewBody,
    val portion: String = "1",
) : FeatureDefinition {

    override fun withOperation(operation: Operation): SweepFeature = copy(operation = operation)

    override fun namesRead(scripts: Frontend?): Set<String> = namesIn(portion)

    override val pathRead: PathReference get() = path

    override val sketchesRead: List<FeatureId>
        get() = listOfNotNull((profile as? ProfileDefinition.Sketched)?.sketch, (path as? PathReference.Curves)?.sketch)
}
