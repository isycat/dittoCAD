package dittocad.ui

import androidx.compose.runtime.mutableStateMapOf
import dittocad.kernel.construct.Shells
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.concurrent.Volatile

/**
 * How far each face picked can be pressed or pulled, as distances of the press-pull that moves it: worked out once for
 * the bodies as they are, kept while a handle is held so the drag stops where it would have at the press, and let go of
 * when the bodies change. It holds the faces of one set of bodies at a time.
 *
 * Finding a reach takes many trial moves of the face (report 378: minutes on a large imported body), so it is worked
 * out [aside], never on the window's thread: until it comes, a face's reach is unknown and its handle drags freely.
 * Read as Compose state, so a handle takes its reach the moment it is known.
 */
class FaceReach(private val aside: (() -> ClosedFloatingPointRange<Double>, (ClosedFloatingPointRange<Double>) -> Unit) -> Unit) {
    // Read from where the reach is worked out, so work for bodies since replaced is skipped before it starts.
    @Volatile
    private var of: List<Body> = emptyList()
    private val reaches = mutableStateMapOf<Pair<Body, FaceName>, ClosedFloatingPointRange<Double>>()

    // The faces whose reach is being worked out, so each is asked for once.
    private val asked = HashSet<Pair<Body, FaceName>>()

    /**
     * The distances [face] of [body] can be moved to, its press-pull at [distance] now, among [bodies]: as [Shells.moveRange]
     * finds from where it is; while [held], as they were. Null while it is still being worked out.
     */
    fun of(bodies: List<Body>, held: Boolean, body: Body, face: FaceName, distance: Double): ClosedFloatingPointRange<Double>? {
        if (!held && bodies != of) {
            reaches.clear()
            asked.clear()
            of = bodies
        }
        val key = body to face
        if (asked.add(key)) {
            val from = of
            aside({
                // A reach for bodies since replaced is of no use: each edit, as each frame of a drag, replaces them.
                if (of !== from) {
                    STALE
                } else {
                    Shells.moveRange(body, face).let { (distance + it.start)..(distance + it.endInclusive) }
                }
            }) { range -> if (of === from && range !== STALE) reaches[key] = range }
        }
        return reaches[key]
    }

    private companion object {
        // What work for bodies since replaced answers, never kept.
        val STALE = 0.0..0.0
    }
}
