package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A profile on a plane, offset to [origin], swept along the plane's normal as far as its [extent]: [distance], or without end. */
@Serializable
@SerialName("extrude")
data class ExtrudeFeature(
    val profile: ProfileDefinition,
    val distance: String,
    val plane: SketchPlane = SketchPlane.XY,
    val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
    override val operation: Operation = Operation.NewBody,
    val extent: Extent = Extent.Distance,
) : FeatureDefinition {

    override fun withOperation(operation: Operation): ExtrudeFeature = copy(operation = operation)

    override fun namesRead(scripts: Frontend?): Set<String> = expressions.flatMap(::namesIn).toSet()

    override val sketchesRead: List<FeatureId> get() = listOfNotNull((profile as? ProfileDefinition.Sketched)?.sketch)

    override fun relinking(from: FaceLink, to: FaceLink): ExtrudeFeature = copy(
        profile = if (profile is ProfileDefinition.Face && profile.link == from) ProfileDefinition.Face(to) else profile,
        extent = if (extent is Extent.UpToFace && extent.link == from) Extent.UpToFace(to) else extent,
    )
}
