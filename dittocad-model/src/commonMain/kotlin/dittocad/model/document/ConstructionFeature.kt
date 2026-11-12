package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Construction geometry without bounds: it makes no body, and is there for sketches and extents to use. A plane that
 * is [cutting] also splits the volumes it crosses into the pieces it leaves on each side.
 */
@Serializable
@SerialName("construction")
data class ConstructionFeature(val datum: Datum, val cutting: Cutting? = null) : FeatureDefinition
