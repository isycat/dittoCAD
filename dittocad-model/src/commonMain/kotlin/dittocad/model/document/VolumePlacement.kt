package dittocad.model.document

import kotlinx.serialization.Serializable

/**
 * Where the volumes a feature makes stand: a value of theirs, never a step of its own. Each is made where its own numbers put it, then grown [scale] times
 * about [pivot], the same every way, rotated by [angle], right-handed, about the line [about] names, and carried [by]
 * the three lengths given. Their faces keep their names, so what is made on them follows them. The move, rotate and
 * scale tools edit it; its handle stands at [pivot], carried with them.
 */
@Serializable
data class VolumePlacement(
    val by: List<String> = AT_ORIGIN,
    val about: TurnAxis = TurnAxis.Principal(Axis.Z),
    val angle: String = NO_TURN,
    val pivot: List<String> = AT_ORIGIN,
    val scale: String = UNSCALED,
) {
    /** Parameter names its expressions read. */
    val namesRead: Set<String>
        get() = (by.flatMap(::namesIn) + namesIn(angle) + about.namesRead + pivot.flatMap(::namesIn) + namesIn(scale)).toSet()

    /** The faces the line it rotates about is found by. */
    val facesRead: List<FaceReference> get() = about.faces
}

/** No turn at all: the angle a placement starts with. */
const val NO_TURN = "0 deg"

/** No growth at all: the scale a placement starts with. */
const val UNSCALED = "1"
