package dittocad.ui

import androidx.compose.runtime.mutableStateMapOf
import dittocad.kernel.construct.Shells
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.concurrent.Volatile

/**
 * How far each face picked can be pressed or pulled, as distances of the press-pull that moves it: worked out once for
 * each body, and kept while a handle is held so the drag stops where it would have at the press.
 *
 * Finding a reach takes many trial moves of the face (report 378: minutes on a large imported body), so it is worked
 * out [aside], never on the window's thread: until it comes, a face's reach is unknown and its handle drags freely.
 * Only the faces asked for since what is [picked] last changed are worked out: a new pick drops the work for the faces
 * of the one before, even under way, so a run of picks never queues one face's trials behind another's (a flat face of
 * a door stop file took 23 s alone).
 * Nothing is worked out for a face only picked: its trials start when the pointer comes onto a handle, or a drag
 * begins, which is when its reach is wanted (report 552: each pick of a large file's face set seconds of trial moves
 * going, their garbage stalling the window).
 * Read as Compose state, so a handle takes its reach the moment it is known.
 */
class FaceReach(
    private val picked: () -> Any? = { null },
    private val aside: (() -> ClosedFloatingPointRange<Double>, (ClosedFloatingPointRange<Double>) -> Unit) -> Unit,
) {
    private val reaches = mutableStateMapOf<Pair<Body, FaceName>, ClosedFloatingPointRange<Double>>()

    // The faces whose reach is known or being worked out, oldest first, so each is asked for once and only the latest
    // [KEPT] are kept.
    private val asked = LinkedHashSet<Pair<Body, FaceName>>()

    // The faces asked for since the pick last changed, as the thread working out reaches sees them: work for any other
    // is dropped.
    @Volatile
    private var wanted: Set<Pair<Body, FaceName>> = emptySet()

    // The pick the faces in [wanted] were asked for under.
    private var pickedLast: Any? = null

    /**
     * The distances [face] of [body] can be moved to, its press-pull at [distance] now: as [Shells.moveRange] finds from
     * where it is. A body's reach is its own, whatever else changes, so a drag of another volume, which makes the
     * others anew but leaves this one as it was, keeps it. While [held], as it was at the press. Null while it is still
     * being worked out, and while not [wanted]: nothing is started for a face until it is.
     */
    fun of(body: Body, face: FaceName, distance: Double, held: Boolean, wanted: Boolean = true): ClosedFloatingPointRange<Double>? {
        if (held) pressed?.takeIf { it.first == face }?.let { return it.second }
        val reach = if (wanted || held) reachOf(body, face, distance) else reaches[body to face]
        return reach.also { if (!held) pressed = face to it }
    }

    // The reach last given while no handle was held: the one a drag keeps.
    private var pressed: Pair<FaceName, ClosedFloatingPointRange<Double>?>? = null

    private fun reachOf(body: Body, face: FaceName, distance: Double): ClosedFloatingPointRange<Double>? {
        val key = body to face
        val now = picked()
        if (now !== pickedLast) {
            pickedLast = now
            wanted = emptySet()
        }
        if (key !in wanted) wanted = wanted + key
        if (asked.add(key)) {
            while (asked.size > KEPT) {
                asked.first().let { oldest ->
                    asked.remove(oldest)
                    reaches.remove(oldest)
                }
            }
            workOut(key, distance)
        }
        return reaches[key]
    }

    private fun workOut(key: Pair<Body, FaceName>, distance: Double) {
        val (body, face) = key
        aside({
            Shells.moveRangeWhile(body, face) { key in wanted }?.let { (distance + it.start)..(distance + it.endInclusive) } ?: STALE
        }) { range ->
            when {
                range !== STALE -> if (key in asked) reaches[key] = range
                // Dropped as another was picked, and picked again since: worked out again.
                key in wanted -> workOut(key, distance)
                // Asked for again when it is picked again.
                else -> asked.remove(key)
            }
        }
    }

    private companion object {
        // What work for a face let go of answers, never kept.
        val STALE = 0.0..0.0

        // How many faces' reaches are kept: those picked lately.
        const val KEPT = 64
    }
}
