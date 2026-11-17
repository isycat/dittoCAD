package dittocad.model.document

import dittocad.code.Frontend
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A flat face turned by [angle], right-handed, about the line [about] names: the face's plane turns about it as a rigid
 * plane would, and the faces round it stretch or shrink to meet it, nothing added and nothing cut. About one of the
 * face's own edges the edge stays where it is and the face leans about it. Where [body] is named, only that body's face
 * turns.
 */
@Serializable
@SerialName("turn-face")
data class FaceTurnFeature(val face: FaceReference, val about: TurnAxis, val angle: String, val body: BodyId? = null) :
    FeatureDefinition {

    override fun namesRead(scripts: Frontend?): Set<String> = namesIn(angle) + about.namesRead

    override val facesMoved: List<FaceReference> get() = listOf(face)

    override val facesRead: List<FaceReference> get() = listOf(face) + about.faces

    override fun repointing(from: FaceReference, to: FaceReference) = copy(
        face = face.repointed(from, to),
        about = when (about) {
            is TurnAxis.Edge -> TurnAxis.Edge(about.edge.repointed(from, to))
            is TurnAxis.OfFace -> TurnAxis.OfFace(about.face.repointed(from, to))
            else -> about
        },
    )

    override fun without(reference: FeatureReference): FaceTurnFeature? =
        takeIf { (reference as? FeatureReference.Face)?.face.let { it != face && it !in about.faces } }
}

/**
 * The line a face turns about: a straight edge of the part, the axis of a round face, a construction line, or a line
 * through a point along X, Y or Z. An edge of the turned face is run the way the face's own loop runs it, so a positive
 * angle turns every face the same way out.
 */
@Serializable
sealed interface TurnAxis {
    /** The faces it is found by. */
    val faces: List<FaceReference>

    /** The parameters it reads. */
    val namesRead: Set<String> get() = emptySet()

    /** The straight edge between two faces. */
    @Serializable
    @SerialName("edge")
    data class Edge(val edge: EdgeReference) : TurnAxis {
        override val faces get() = listOf(edge.first, edge.second)
    }

    /** The axis of a cylinder or a cone, run along its face's own axis. */
    @Serializable
    @SerialName("face-axis")
    data class OfFace(val face: FaceReference) : TurnAxis {
        override val faces get() = listOf(face)
    }

    /** A construction line, by the feature that makes it, run the way it runs. */
    @Serializable
    @SerialName("construction")
    data class Construction(val feature: FeatureId) : TurnAxis {
        override val faces get() = emptyList<FaceReference>()
    }

    /**
     * The line through [origin] along [direction], in millimetres from the part's own origin, fixed where it lay: as a
     * copy along a path unlinked is turned to stand where the path put it.
     */
    @Serializable
    @SerialName("fixed")
    data class Fixed(val origin: List<Double>, val direction: List<Double>) : TurnAxis {
        override val faces get() = emptyList<FaceReference>()
    }

    /** The line through [origin] along [axis]. */
    @Serializable
    @SerialName("principal")
    data class Principal(val axis: Axis = Axis.X, val origin: List<String> = listOf("0 mm", "0 mm", "0 mm")) : TurnAxis {
        override val faces get() = emptyList<FaceReference>()
        override val namesRead get() = origin.flatMap(::namesIn).toSet()
    }
}
