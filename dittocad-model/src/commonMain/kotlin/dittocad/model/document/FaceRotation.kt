package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The rotation of a flat face: an attribute of the element the face belongs to, never an element of its own. [angle],
 * right-handed, about the axis [about] picked, an edge, a round face's axis, a construction line or X, Y or Z through a
 * point. The face's plane rotates about it as a rigid plane would, and the faces round it stretch or shrink to meet it.
 * About one of the face's own edges the edge stays where it is and the face leans about it. Where [body] is named, only
 * that body's face rotates.
 */
@Serializable
data class FaceRotation(val face: FaceReference, val about: RotationAxis, val angle: String, val body: BodyId? = null) {

    /** The parameters it reads. */
    fun namesRead(): Set<String> = namesIn(angle) + about.namesRead

    /** The faces it is found by: its own, and those of the axis. */
    val facesRead: List<FaceReference> get() = listOf(face) + about.faces

    /** This, found by [to] wherever it was found by [from]. */
    fun repointing(from: FaceReference, to: FaceReference) = copy(
        face = face.repointed(from, to),
        about = when (about) {
            is RotationAxis.Edge -> RotationAxis.Edge(about.edge.repointed(from, to))
            is RotationAxis.OfFace -> RotationAxis.OfFace(about.face.repointed(from, to))
            is RotationAxis.OwnAxis -> about.copy(face = about.face.repointed(from, to))
            else -> about
        },
    )

    /** This, or none where it reads [reference]. */
    fun without(reference: FeatureReference): FaceRotation? =
        takeIf { (reference as? FeatureReference.Face)?.face.let { it != face && it !in about.faces } }
}

/**
 * The axis a face rotates about: a straight edge of the part, the axis of a round face, a construction line, or a line
 * through a point along X, Y or Z. An edge of the turned face is run the way the face's own loop runs it, so a positive
 * angle turns every face the same way out.
 */
@Serializable
sealed interface RotationAxis {
    /** The faces it is found by. */
    val faces: List<FaceReference>

    /** The parameters it reads. */
    val namesRead: Set<String> get() = emptySet()

    /** The straight edge between two faces. */
    @Serializable
    @SerialName("edge")
    data class Edge(val edge: EdgeReference) : RotationAxis {
        override val faces get() = listOf(edge.first, edge.second)
    }

    /** The axis of a cylinder or a cone, run along its face's own axis. */
    @Serializable
    @SerialName("face-axis")
    data class OfFace(val face: FaceReference) : RotationAxis {
        override val faces get() = listOf(face)
    }

    /**
     * One of the two axes of flat face [face] in its own plane, through the middle of its corners: [which] 0 its plane's
     * first, 1 its second. It follows the face wherever the face goes.
     */
    @Serializable
    @SerialName("own")
    data class OwnAxis(val face: FaceReference, val which: Int) : RotationAxis {
        override val faces get() = listOf(face)
    }

    /** A construction line, by the feature that makes it, run the way it runs. */
    @Serializable
    @SerialName("construction")
    data class Construction(val feature: FeatureId) : RotationAxis {
        override val faces get() = emptyList<FaceReference>()
    }

    /**
     * The line through [origin] along [direction], in millimetres from the part's own origin, fixed where it lay: as a
     * copy along a path unlinked is turned to stand where the path put it.
     */
    @Serializable
    @SerialName("fixed")
    data class Fixed(val origin: List<Double>, val direction: List<Double>) : RotationAxis {
        override val faces get() = emptyList<FaceReference>()
    }

    /** The line through [origin] along [axis]. */
    @Serializable
    @SerialName("principal")
    data class Principal(val axis: Axis = Axis.X, val origin: List<String> = listOf("0 mm", "0 mm", "0 mm")) : RotationAxis {
        override val faces get() = emptyList<FaceReference>()
        override val namesRead get() = origin.flatMap(::namesIn).toSet()
    }
}
