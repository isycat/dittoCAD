// It measures faces where their solids stand, drawn where their keys are ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import androidx.compose.runtime.mutableStateMapOf
import dittocad.kernel.check.areaMoments
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import dittocad.viewport.FaceKey
import dittocad.viewport.InPart
import dittocad.viewport.drawnMoment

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
     * The centroid of [faces] by area where their solids stand, null while any is still being measured, or where they
     * bound no area.
     */
    fun centroidOf(faces: List<Face>): Vec3? {
        var area = 0.0
        var moment = Vec3.ZERO
        for (face in faces) {
            val (own, ownMoment) = of(face) ?: return null
            area += own
            moment += ownMoment
        }
        return centroidFrom(area, moment)
    }

    /** [centroidOf] the faces of [keys] where they are drawn: each face's moment carried where its key is drawn. */
    fun drawnCentroidOf(keys: List<FaceKey>): Vec3? {
        var area = 0.0
        var moment = Vec3.ZERO
        for (key in keys) {
            val (own, ownMoment) = of(key.face) ?: return null
            area += own
            moment += key.drawnMoment(own, ownMoment)
        }
        return centroidFrom(area, moment)
    }

    private companion object {
        // How many faces' measures are kept: those picked lately.
        const val KEPT = 64
    }
}

/**
 * The centroid of [faces] taken together where their solids stand: of their area, each face's exact. Null where they
 * bound no area.
 */
fun centroidOf(faces: List<FaceKey>): Vec3? = centroidOfMoments(faces) { _, own, ownMoment -> own to ownMoment }

/**
 * [centroidOf] [faces] where they are drawn: each face's moment carried where its key is drawn, as a part placed among
 * others draws its solid's own volume, never moved for it.
 */
fun drawnCentroidOf(faces: List<FaceKey>): Vec3? =
    centroidOfMoments(faces) { key, own, ownMoment -> own to key.drawnMoment(own, ownMoment) }

private fun centroidOfMoments(faces: List<FaceKey>, each: (FaceKey, Double, Vec3) -> Pair<Double, Vec3>): Vec3? {
    val (area, moment) = faces.map { key -> key.face.areaMoments().let { (own, ownMoment) -> each(key, own, ownMoment) } }
        .fold(0.0 to Vec3.ZERO) { (area, moment), (own, ownMoment) -> area + own to moment + ownMoment }
    return centroidFrom(area, moment)
}

/** The centroid of an [area] whose first moment is [moment]; null where it is no area. */
internal fun centroidFrom(area: Double, moment: Vec3): Vec3? =
    (moment / area).takeIf { area > Tolerance.DEFAULT.linear * Tolerance.DEFAULT.linear }
