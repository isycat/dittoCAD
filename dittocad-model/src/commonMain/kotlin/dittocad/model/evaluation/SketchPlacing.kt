package dittocad.model.evaluation

import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.FaceLink

/**
 * Where a solved sketch was found the last few times it was asked for, kept while what it was found from is still what
 * is there: the plane of its face on the volume that has it, and the regions its loops bound on a plane. An evaluation
 * that changes neither finds neither again, however many sketches the part holds.
 */
internal class SketchPlacing {
    private val volumes = arrayOfNulls<Volume>(KEPT)
    private val planes = arrayOfNulls<Frame>(KEPT)
    private var next = 0
    private var shownBy: SketchSolve? = null
    private var shown: SolvedSketch? = null

    /**
     * The plane of the flat face [link] finds among [bodies], read off the volume only when that is none of the last few
     * it was read off: a sketch is asked where it lies as each element that sweeps it applies and again as it is shown.
     */
    fun planeOn(link: FaceLink, bodies: Map<BodyId, Body>, keep: Boolean = true): Frame? {
        val volume = bodies.volumeOf(link.body) ?: return null
        val at = volumes.indexOfFirst { it == volume }
        if (at >= 0) return planes[at]
        // Read off the solid where it stands, the plane alone carried into the part.
        return planeOf(link, mapOf(link.body to volume.solid))?.let(volume::plane).also {
            if (!keep) return@also
            volumes[next] = volume
            planes[next] = it
            next = (next + 1) % KEPT
        }
    }

    /** [solve] on the plane [frame], its regions found only when either is another than last time, which [anew] is told. */
    fun shown(solve: SketchSolve, frame: Frame, keep: Boolean = true, anew: () -> Unit): SolvedSketch {
        shown?.takeIf { shownBy === solve && it.frame == frame }?.let { return it }
        anew()
        return solve.on(frame).also {
            if (!keep) return@also
            shownBy = solve
            shown = it
        }
    }

    private companion object {
        const val KEPT = 4
    }
}
