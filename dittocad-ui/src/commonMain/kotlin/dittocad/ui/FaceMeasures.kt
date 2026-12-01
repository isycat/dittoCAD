package dittocad.ui

import androidx.compose.runtime.mutableStateMapOf
import dittocad.kernel.check.areaMoments
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.viewport.FaceKey

/**
 * The area and first moment of area of faces picked, each measured [aside], never on the window's thread: a B-spline
 * face's integral is hundreds of megabytes of work (a face of the beer bottle file, 270 MB, BenchPickTest), and the
 * inspector asks for it the frame a face is picked. Until it comes, a face's measure is unknown. The last [KEPT] faces
 * asked about are kept, each by identity: an edit makes new faces. Read as Compose state, so a row takes its value the
 * moment it is known.
 */
class FaceMeasures(private val aside: (() -> Pair<Double, Vec3>, (Pair<Double, Vec3>) -> Unit) -> Unit) {
    private val measured = mutableStateMapOf<Face, Pair<Double, Vec3>>()

    // The faces asked about, oldest first, so each is measured once and only the latest are kept.
    private val asked = LinkedHashSet<Face>()

    /** [face]'s area and its first moment of area, null while it is still being measured. */
    fun of(face: Face): Pair<Double, Vec3>? {
        // Measured with the evaluation that made it, as a picked face is ([Session]): had at once, never waited for.
        if (face.measured) return face.areaMoments()
        if (asked.add(face)) {
            while (asked.size > KEPT) asked.first().let { oldest -> asked.remove(oldest).also { measured.remove(oldest) } }
            aside({ face.areaMoments() }) { if (face in asked) measured[face] = it }
        }
        return measured[face]
    }

    /** How much area [faces] cover together, null while any is still being measured. */
    fun areaOf(faces: List<Face>): Double? = faces.sumOf { of(it)?.first ?: return null }

    /**
     * The centroid of [faces] by area, null while any is still being measured, or where they bound no area; each face
     * where [placementOf] it carries it, where it does ([placedMoment]).
     */
    fun centroidOf(faces: List<Face>, placementOf: (Face) -> Transform? = { null }): Vec3? {
        var area = 0.0
        var moment = Vec3.ZERO
        for (face in faces) {
            val (own, ownMoment) = of(face) ?: return null
            area += own
            moment += placedMoment(own, ownMoment, placementOf(face))
        }
        return centroidFrom(area, moment)
    }

    private companion object {
        // How many faces' measures are kept: those picked lately.
        const val KEPT = 64
    }
}

/**
 * The centroid of [faces] taken together: of their area, each face's exact. Null where they bound no area. Each face
 * where [placementOf] its body carries it, where it does: a part placed among others draws its solid's own volume moved.
 */
fun centroidOf(faces: List<FaceKey>, placementOf: (String) -> Transform? = { null }): Vec3? {
    val (area, moment) = faces.map { key ->
        key.face.areaMoments().let { (own, ownMoment) ->
            own to
                placedMoment(own, ownMoment, placementOf(key.body))
        }
    }
        .fold(0.0 to Vec3.ZERO) { (area, moment), (own, ownMoment) -> area + own to moment + ownMoment }
    return centroidFrom(area, moment)
}

/**
 * The first moment of an [area] whose own is [moment] where [placed] carries it, a rigid move: its centroid carried,
 * times the area, the same area.
 */
internal fun placedMoment(area: Double, moment: Vec3, placed: Transform?): Vec3 =
    placed?.let { it.direction(moment) + it.translation * area } ?: moment

/** The centroid of an [area] whose first moment is [moment]; null where it is no area. */
internal fun centroidFrom(area: Double, moment: Vec3): Vec3? =
    (moment / area).takeIf { area > Tolerance.DEFAULT.linear * Tolerance.DEFAULT.linear }
