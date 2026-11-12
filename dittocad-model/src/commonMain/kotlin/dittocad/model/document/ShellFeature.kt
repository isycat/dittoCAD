package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The bodies the faces [open] lie on, and the [bodies] named, hollowed to walls [thickness] thick: what lies within
 * that of their outside kept, the rest cut away, and the faces [open] taken off so the hollow opens through them.
 */
@Serializable
@SerialName("shell")
data class ShellFeature(val thickness: String, val open: List<FaceReference> = emptyList(), val bodies: List<BodyId> = emptyList()) :
    FeatureDefinition
