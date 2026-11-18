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
data class ConstructionFeature(val datum: Datum, val cutting: Cutting? = null) : FeatureDefinition {

    override val targets: TargetScope? get() = cutting?.targets

    override fun withTargets(scope: TargetScope): ConstructionFeature =
        if (cutting != null) copy(cutting = cutting.copy(targets = scope)) else this

    override fun namesRead(scripts: Frontend?): Set<String> =
        (datum.origin + listOfNotNull((datum as? Datum.AtAngle)?.angle, (datum as? Datum.Between)?.along)).flatMap(::namesIn).toSet()

    // A point between places on the model reads every face they lie on, beyond the one it is placed after.
    override val faceLinksRead: List<FaceLink> get() = datum.linksRead.drop(1)

    // Each face it is found by, alone or among those a place it runs through meets on, is found by the face picked instead.
    override fun relinking(from: FaceLink, to: FaceLink): ConstructionFeature = when (datum) {
        is Datum.OnFace -> copy(datum = datum.copy(link = datum.link.relinked(from, to)))
        is Datum.OnAxis -> copy(datum = datum.copy(link = datum.link.relinked(from, to)))
        is Datum.Centroid -> copy(datum = datum.copy(faces = datum.faces.map { it.relinked(from, to) }))
        is Datum.Between -> copy(datum = datum.copy(ends = datum.ends.map { it.relinked(from, to) }))
        is Datum.Through -> copy(datum = datum.copy(places = datum.places.map { it.relinked(from, to) }))
        else -> this
    }
}
