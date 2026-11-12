package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The faces [faces] tilted by [angle] for pulling from a mould: each turned about where it crosses the neutral plane,
 * the principal [plane] through [origin], so its body narrows along the plane's normal, or against it where
 * [flipped]. Flat faces and round ones about the pull draft; a hole widens.
 */
@Serializable
@SerialName("draft")
data class DraftFeature(
    val faces: List<FaceReference>,
    val angle: String = "3 deg",
    val plane: SketchPlane = SketchPlane.XY,
    val origin: List<String> = listOf("0 mm", "0 mm", "0 mm"),
    val flipped: Boolean = false,
) : FeatureDefinition
