package dittocad.model.document

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sqrt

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

/**
 * Whether this and [other] are one axis, however each was picked: an edge by its two faces in either order, a fixed
 * line wherever along it its point was taken, run the same way; any other axis only as itself. A face turned again
 * about one axis sets its one rotation about it, never adds a second.
 */
fun RotationAxis.sameAxisAs(other: RotationAxis): Boolean = when {
    this is RotationAxis.Edge && other is RotationAxis.Edge ->
        setOf(edge.first, edge.second) == setOf(other.edge.first, other.edge.second)
    this is RotationAxis.Fixed && other is RotationAxis.Fixed -> sameLineAs(other)
    else -> this == other
}

/**
 * The rotation of [face] a turn about [about] sets: its last one, where that is about the same axis ([sameAxisAs]) for
 * the same [body]; none where a turn about [about] adds one.
 */
fun Feature.lastRotationAbout(face: FaceReference, about: RotationAxis, body: BodyId? = null): FaceRotation? =
    rotationsHeld.lastOrNull { it.face == face }?.takeIf { it.about.sameAxisAs(about) && it.body == body }

private fun RotationAxis.Fixed.sameLineAs(other: RotationAxis.Fixed): Boolean {
    val along = unit(direction) ?: return false
    val otherAlong = unit(other.direction) ?: return false
    val apart = origin.zip(other.origin) { a, b -> b - a }
    val reach = maxOf(1.0, (origin + other.origin).maxOf { abs(it) })
    return dot(along, otherAlong) >= 1.0 - SAME_LINE && length(cross(apart, along)) <= SAME_LINE * reach
}

private fun unit(v: List<Double>): List<Double>? = length(v).takeIf { it > 0.0 }?.let { size -> v.map { it / size } }

private fun dot(a: List<Double>, b: List<Double>) = a.zip(b) { x, y -> x * y }.sum()

private fun length(v: List<Double>) = sqrt(dot(v, v))

private fun cross(a: List<Double>, b: List<Double>) =
    listOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])

// A fixed line is written from a point and a direction worked out in doubles: one line where they agree to this share
// of the model's size, as two turns about the same pivot written from different carries do.
private const val SAME_LINE = 1e-9
