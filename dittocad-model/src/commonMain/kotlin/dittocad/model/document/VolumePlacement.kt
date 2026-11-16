package dittocad.model.document

import kotlinx.serialization.Serializable

/**
 * Where the volumes a feature makes stand: a value of theirs, never a step of its own. Each is made where its own numbers put it, then grown [scale] times
 * about [pivot], the same every way, rotated by [angle], right-handed, about the line [about] names, and carried [by]
 * the three lengths given. Their faces keep their names, so what is made on them follows them. The move, rotate and
 * scale tools edit it; its handle stands at [pivot], carried with them. Where [mirror], they are first reflected in
 * that plane, as a mirror unlinked from what it reflected stands.
 */
@Serializable
data class VolumePlacement(
    val by: List<String> = AT_ORIGIN,
    val about: TurnAxis = TurnAxis.Principal(Axis.Z),
    val angle: String = NO_TURN,
    val pivot: List<String> = AT_ORIGIN,
    val scale: String = UNSCALED,
    val mirror: PlaneReference? = null,
) {
    /** Parameter names its expressions read. */
    val namesRead: Set<String>
        get() = (
            by.flatMap(::namesIn) + namesIn(angle) + about.namesRead + pivot.flatMap(::namesIn) + namesIn(scale) +
                (mirror as? PlaneReference.Principal)?.origin.orEmpty().flatMap(::namesIn)
            ).toSet()

    /** The faces the line it rotates about, and the plane it reflects in, are found by. */
    val facesRead: List<FaceReference> get() = about.faces +
        listOfNotNull((mirror as? PlaneReference.Face)?.link?.let { FaceReference(it.made) })
}

/** No turn at all: the angle a placement starts with. */
const val NO_TURN = "0 deg"

/** No growth at all: the scale a placement starts with. */
const val UNSCALED = "1"
