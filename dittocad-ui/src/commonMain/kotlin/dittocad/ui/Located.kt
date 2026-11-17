package dittocad.ui

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import kotlin.concurrent.Volatile

/**
 * Where points lie on faces, as [Face.locate] says at the default tolerance, the last [KEPT] answers kept: the sizes
 * and handles that follow the view ask after the same few points of the picked face every frame it turns, and each
 * answer casts a scan across the face and makes lists of its crossings, a fifth of a turning frame's garbage
 * (FrameGarbageTest, 2026-11-17). A face is the same face only where it is the same object: an edit makes new ones.
 * Answers are kept whole and handed over by reference, so threads asking at once lose at most an answer kept.
 */
internal object Located {
    private class Answer(val face: Face, val point: Vec3, val containment: Containment)

    private const val KEPT = 64
    private val answers = arrayOfNulls<Answer>(KEPT)

    @Volatile
    private var next = 0

    /** Whether [point], near [face]'s surface, lies inside it, on its boundary or outside it. */
    fun on(face: Face, point: Vec3): Containment {
        for (answer in answers) {
            if (answer != null && answer.face === face && answer.point == point) return answer.containment
        }
        return face.locate(point, Tolerance.DEFAULT).also { answers[next++ % KEPT] = Answer(face, point, it) }
    }

    private class Middle(val face: Face, val mesh: FaceMesh, val middle: Vec3?)

    private val middles = arrayOfNulls<Middle>(MIDDLES)

    @Volatile
    private var nextMiddle = 0

    /**
     * [make]'s middle of [face] as [mesh] shows it, the last [MIDDLES] kept: asked for each handle, and for the face a
     * copy copies, every frame the view turns (a key ring's picked face, 1.1 MB a frame, BenchFrameProbe 2026-11-17).
     */
    fun middleOf(face: Face, mesh: FaceMesh, make: () -> Vec3?): Vec3? {
        for (kept in middles) if (kept != null && kept.face === face && kept.mesh === mesh) return kept.middle
        val made = make()
        middlesMade++
        val at = nextMiddle
        middles[at] = Middle(face, mesh, made)
        nextMiddle = (at + 1) % MIDDLES
        return made
    }

    /** How many middles were worked out, not found kept: what a turning frame should add none to. */
    var middlesMade = 0
        private set

    private const val MIDDLES = 4
}
