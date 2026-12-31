package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Construction geometry without bounds: it makes no body, and is there for sketches and extents to use. A plane that
 * is [cutting] also splits the volumes it crosses into the pieces it leaves on each side.
 */
@Serializable
@SerialName("construction")
data class ConstructionFeature(override val datum: Datum, val cutting: Cutting? = null) : FeatureDefinition {

    override val targets: TargetScope? get() = cutting?.targets

    override fun withTargets(scope: TargetScope): ConstructionFeature =
        if (cutting != null) copy(cutting = cutting.copy(targets = scope)) else this

    override fun namesRead(scripts: Frontend?): Set<String> = (datum.origin + datum.measures).flatMap(::namesIn).toSet()
}
