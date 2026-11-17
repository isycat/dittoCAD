package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A Kotlin script whose `param` declarations become parameters and whose `body` declarations become bodies, or, for
 * an [operation] other than a new body, together the volume it cuts, adds to or intersects its targets with. What it
 * makes stands at [origin], the script's own zero, so moving the origin moves what it makes as it is. Its [inputs] bind
 * the faces it declares (`val wall by face()`) to links, and its [sketches] the sketches it declares
 * (`val outline by sketch()`) to sketch elements, whose regions it extrudes where they lie.
 */
@Serializable
@SerialName("code")
data class CodeFeature(
    val source: String,
    override val operation: Operation = Operation.NewBody,
    val origin: List<String> = AT_ORIGIN,
    val inputs: Map<String, FaceLink> = emptyMap(),
    val sketches: Map<String, FeatureId> = emptyMap(),
) : FeatureDefinition {

    override fun withOperation(operation: Operation): CodeFeature = copy(operation = operation)

    override fun namesRead(scripts: Frontend?): Set<String> = scripts?.readNames(source).orEmpty() + origin.flatMap(::namesIn)

    override val sketchesRead: List<FeatureId> get() = sketches.values.toList()

    override val facesRead: List<FaceReference> get() = inputs.values.map { FaceReference(it.made) }

    override val faceLinksRead: List<FaceLink> get() = inputs.values.toList()

    override fun relinking(from: FaceLink, to: FaceLink): CodeFeature = copy(inputs = inputs.mapValues { it.value.relinked(from, to) })
}
