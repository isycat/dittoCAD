package dittocad.model.evaluation

import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature

/**
 * Whether [face], one of the two faces an edge of this chamfer lies between with [other], is the one its first distance
 * runs back along: the face [BlendFeature.along] names, else the one whose name sorts first. Never the order they were picked.
 */
fun BlendFeature.takesFirst(face: FaceName, other: FaceName): Boolean = when {
    face == other -> true
    along != null && baseOf(face) == along -> true
    along != null && baseOf(other) == along -> false
    else -> face < other
}
