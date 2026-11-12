package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A Kotlin script whose `param` declarations become parameters and whose `body` declarations become bodies, or, for
 * an [operation] other than a new body, together the volume it cuts, adds to or intersects its targets with. What it
 * makes stands at [origin], the script's own zero, so moving the origin moves what it makes as it is.
 */
@Serializable
@SerialName("code")
data class CodeFeature(val source: String, override val operation: Operation = Operation.NewBody, val origin: List<String> = AT_ORIGIN) :
    FeatureDefinition
